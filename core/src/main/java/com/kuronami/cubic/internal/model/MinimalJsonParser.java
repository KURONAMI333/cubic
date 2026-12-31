package com.kuronami.cubic.internal.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Zero-dependency strict RFC 8259 JSON parser with bounded recursion depth ({@value #MAX_DEPTH}),
 * bounded input size ({@value #MAX_INPUT_CHARS} chars / 16 MiB ASCII), and line/column diagnostics.
 */
public final class MinimalJsonParser {
    public static final int MAX_DEPTH = 64;
    public static final int MAX_INPUT_CHARS = 16 * 1024 * 1024;

    private final String src;
    private final int len;
    private int pos;
    private int line = 1;
    private int col = 1;

    private MinimalJsonParser(String src) {
        this.src = src;
        this.len = src.length();
    }

    public static Object parse(String json) {
        if (json == null) {
            throw new IllegalArgumentException("JSON input must not be null");
        }
        if (json.length() > MAX_INPUT_CHARS) {
            throw new IllegalArgumentException(
                    "JSON input exceeds maximum size of " + MAX_INPUT_CHARS + " characters: " + json.length());
        }
        MinimalJsonParser parser = new MinimalJsonParser(json);
        // Strip optional UTF-8 BOM
        if (parser.pos < parser.len && parser.src.charAt(parser.pos) == '\uFEFF') {
            parser.advance();
        }
        parser.skipWhitespace();
        if (parser.pos >= parser.len) {
            throw parser.error("Empty JSON document");
        }
        Object value = parser.parseValue(0);
        parser.skipWhitespace();
        if (parser.pos < parser.len) {
            throw parser.error("Unexpected trailing character '" + parser.src.charAt(parser.pos) + "'");
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String json) {
        Object root = parse(json);
        if (!(root instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("Expected JSON object at root");
        }
        return (Map<String, Object>) map;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asObject(Object value) {
        return value instanceof Map<?, ?> map ? (Map<String, Object>) map : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> asArray(Object value) {
        return value instanceof List<?> list ? (List<Object>) list : null;
    }

    public static String asString(Object value) {
        return value instanceof String s ? s : null;
    }

    public static Double asDouble(Object value) {
        if (value instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? d : null;
        }
        return null;
    }

    public static Boolean asBoolean(Object value) {
        return value instanceof Boolean b ? b : null;
    }

    private Object parseValue(int depth) {
        skipWhitespace();
        if (pos >= len) {
            throw error("Unexpected end of JSON input");
        }
        char c = src.charAt(pos);
        return switch (c) {
            case '{' -> parseObjectNode(depth + 1);
            case '[' -> parseArrayNode(depth + 1);
            case '"' -> parseString();
            case 't' -> parseLiteral("true", Boolean.TRUE);
            case 'f' -> parseLiteral("false", Boolean.FALSE);
            case 'n' -> parseLiteral("null", null);
            default -> {
                if (c == '-' || (c >= '0' && c <= '9')) {
                    yield parseNumber();
                }
                throw error("Unexpected character '" + c + "'");
            }
        };
    }

    private Map<String, Object> parseObjectNode(int depth) {
        if (depth > MAX_DEPTH) {
            throw error("JSON nesting depth exceeds maximum of " + MAX_DEPTH);
        }
        advance(); // '{'
        skipWhitespace();
        if (pos < len && src.charAt(pos) == '}') {
            advance();
            return Collections.emptyMap();
        }
        Map<String, Object> map = new LinkedHashMap<>();
        while (true) {
            skipWhitespace();
            if (pos >= len || src.charAt(pos) != '"') {
                throw error("Expected string key in JSON object");
            }
            String key = parseString();
            skipWhitespace();
            if (pos >= len || src.charAt(pos) != ':') {
                throw error("Expected ':' after object key '" + key + "'");
            }
            advance();
            Object val = parseValue(depth);
            map.put(key, val);
            skipWhitespace();
            if (pos >= len) {
                throw error("Unterminated JSON object");
            }
            char next = src.charAt(pos);
            if (next == '}') {
                advance();
                return map;
            }
            if (next != ',') {
                throw error("Expected ',' or '}' in JSON object, got '" + next + "'");
            }
            advance();
        }
    }

    private List<Object> parseArrayNode(int depth) {
        if (depth > MAX_DEPTH) {
            throw error("JSON nesting depth exceeds maximum of " + MAX_DEPTH);
        }
        advance(); // '['
        skipWhitespace();
        if (pos < len && src.charAt(pos) == ']') {
            advance();
            return Collections.emptyList();
        }
        List<Object> list = new ArrayList<>();
        while (true) {
            list.add(parseValue(depth));
            skipWhitespace();
            if (pos >= len) {
                throw error("Unterminated JSON array");
            }
            char next = src.charAt(pos);
            if (next == ']') {
                advance();
                return list;
            }
            if (next != ',') {
                throw error("Expected ',' or ']' in JSON array, got '" + next + "'");
            }
            advance();
        }
    }

    private String parseString() {
        advance(); // '"'
        int start = pos;
        StringBuilder sb = null;
        while (pos < len) {
            char c = src.charAt(pos);
            if (c == '"') {
                String result = sb == null ? src.substring(start, pos) : sb.append(src, start, pos).toString();
                advance();
                return result;
            }
            if (c < 0x20) {
                throw error("Unescaped control character U+" + Integer.toHexString(c) + " in string");
            }
            if (c == '\\') {
                if (sb == null) {
                    sb = new StringBuilder(32);
                }
                sb.append(src, start, pos);
                advance();
                if (pos >= len) {
                    throw error("Unterminated escape sequence in string");
                }
                char esc = src.charAt(pos);
                advance();
                switch (esc) {
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case '/' -> sb.append('/');
                    case 'b' -> sb.append('\b');
                    case 'f' -> sb.append('\f');
                    case 'n' -> sb.append('\n');
                    case 'r' -> sb.append('\r');
                    case 't' -> sb.append('\t');
                    case 'u' -> {
                        if (pos + 4 > len) {
                            throw error("Truncated unicode escape in string");
                        }
                        int code = 0;
                        for (int i = 0; i < 4; i++) {
                            char hc = src.charAt(pos);
                            int digit = hexVal(hc);
                            if (digit < 0) {
                                throw error("Invalid hex digit '" + hc + "' in unicode escape");
                            }
                            code = (code << 4) | digit;
                            advance();
                        }
                        sb.append((char) code);
                    }
                    default -> throw error("Invalid escape sequence '\\" + esc + "'");
                }
                start = pos;
            } else {
                advance();
            }
        }
        throw error("Unterminated JSON string");
    }

    private Double parseNumber() {
        int start = pos;
        if (src.charAt(pos) == '-') {
            advance();
            if (pos >= len) {
                throw error("Invalid number: bare '-'");
            }
        }
        char first = src.charAt(pos);
        if (first == '0') {
            advance();
            if (pos < len) {
                char afterZero = src.charAt(pos);
                if (afterZero >= '0' && afterZero <= '9') {
                    throw error("Leading zeros are not permitted in JSON numbers");
                }
            }
        } else if (first >= '1' && first <= '9') {
            advance();
            while (pos < len && isDigit(src.charAt(pos))) {
                advance();
            }
        } else {
            throw error("Invalid number start '" + first + "'");
        }
        if (pos < len && src.charAt(pos) == '.') {
            advance();
            if (pos >= len || !isDigit(src.charAt(pos))) {
                throw error("Expected digit after decimal point");
            }
            while (pos < len && isDigit(src.charAt(pos))) {
                advance();
            }
        }
        if (pos < len && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
            advance();
            if (pos < len && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) {
                advance();
            }
            if (pos >= len || !isDigit(src.charAt(pos))) {
                throw error("Expected digit in exponent");
            }
            while (pos < len && isDigit(src.charAt(pos))) {
                advance();
            }
        }
        String token = src.substring(start, pos);
        double d;
        try {
            d = Double.parseDouble(token);
        } catch (NumberFormatException ex) {
            throw error("Malformed number '" + token + "'");
        }
        if (!Double.isFinite(d)) {
            throw error("Number out of finite double range: '" + token + "'");
        }
        return d;
    }

    private Object parseLiteral(String literal, Object value) {
        int n = literal.length();
        if (pos + n > len || !src.regionMatches(pos, literal, 0, n)) {
            throw error("Expected literal '" + literal + "'");
        }
        for (int i = 0; i < n; i++) {
            advance();
        }
        return value;
    }

    private void skipWhitespace() {
        while (pos < len) {
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                advance();
            } else {
                break;
            }
        }
    }

    private void advance() {
        char c = src.charAt(pos++);
        if (c == '\n') {
            line++;
            col = 1;
        } else {
            col++;
        }
    }

    private IllegalArgumentException error(String message) {
        return new IllegalArgumentException(
                "JSON parse error at line " + line + ", column " + col + ": " + message);
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static int hexVal(char c) {
        if (c >= '0' && c <= '9') return c - '0';
        if (c >= 'a' && c <= 'f') return c - 'a' + 10;
        if (c >= 'A' && c <= 'F') return c - 'A' + 10;
        return -1;
    }
}
