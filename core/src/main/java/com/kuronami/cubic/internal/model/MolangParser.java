package com.kuronami.cubic.internal.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Recursive-descent Molang expression parser supporting Bedrock animation expressions:
 * degree-mode {@code math.*} (24+ functions), queries/variables/temps ({@code q.}/{@code query.},
 * {@code v.}/{@code variable.}, {@code t.}/{@code temp.}), statements with {@code ;} and
 * {@code return}, ternary {@code ?:}, boolean/comparison/arithmetic operators, and constant folding.
 */
public final class MolangParser {
    private static final int MAX_EXPR_LENGTH = 4096;
    private static final int MAX_AST_DEPTH = 64;

    private static final Set<String> KNOWN_MATH_FUNCS = Set.of(
            "abs", "acos", "asin", "atan", "atan2", "ceil", "clamp", "copy_sign", "cos",
            "die_roll", "die_roll_integer", "exp", "floor", "hermite_blend", "lerp",
            "lerp_rotate", "ln", "max", "min", "min_angle", "mod", "pi", "pow",
            "random", "random_integer", "round", "sign", "sin", "sqrt", "tan", "trunc");

    private static final Set<String> NON_DETERMINISTIC_FUNCS = Set.of(
            "random", "random_integer", "die_roll", "die_roll_integer");

    public static final class ParseResult {
        private final MolangExpr expr;
        private final boolean dynamic;
        private final List<String> warnings;

        ParseResult(MolangExpr expr, boolean dynamic, List<String> warnings) {
            this.expr = expr;
            this.dynamic = dynamic;
            this.warnings = warnings.isEmpty()
                    ? Collections.emptyList()
                    : Collections.unmodifiableList(warnings);
        }

        public MolangExpr expr() {
            return expr;
        }

        public boolean isDynamic() {
            return dynamic;
        }

        public List<String> warnings() {
            return warnings;
        }
    }

    private enum TokType {
        NUM, IDENT,
        PLUS, MINUS, STAR, SLASH, PERCENT,
        BANG, LT, LE, GT, GE, EQ, NE,
        AND, OR, COALESCE, ASSIGN,
        QMARK, COLON, SEMI, COMMA,
        LPAREN, RPAREN,
        EOF
    }

    private record Token(TokType type, String text, double numValue) {
    }

    private final List<Token> tokens;
    private int idx;
    private int depth;
    private boolean sawDynamic;
    private final List<String> warnings = new ArrayList<>();

    private MolangParser(List<Token> tokens) {
        this.tokens = tokens;
    }

    public static ParseResult parse(String input) {
        if (input == null) {
            return new ParseResult(MolangExpr.constant(0.0), false, Collections.emptyList());
        }
        String trimmed = input.trim();
        if (trimmed.isEmpty()) {
            return new ParseResult(MolangExpr.constant(0.0), false, Collections.emptyList());
        }
        if (trimmed.length() > MAX_EXPR_LENGTH) {
            throw new IllegalArgumentException(
                    "Molang expression exceeds max length of " + MAX_EXPR_LENGTH + ": " + trimmed.length());
        }
        // Fast path for plain numeric strings (most keyframes)
        Double plain = tryParsePlainNumber(trimmed);
        if (plain != null) {
            return new ParseResult(MolangExpr.constant(plain), false, Collections.emptyList());
        }

        List<Token> toks = tokenize(trimmed);
        MolangParser parser = new MolangParser(toks);
        MolangExpr ast = parser.parseProgram();
        if (parser.peek().type() != TokType.EOF) {
            throw new IllegalArgumentException(
                    "Unexpected token '" + parser.peek().text() + "' in Molang expression: " + trimmed);
        }
        // Constant-fold purely static expressions
        if (!parser.sawDynamic && !ast.isConstant()) {
            double folded = ast.evaluate(null);
            ast = MolangExpr.constant(folded);
        }
        return new ParseResult(ast, parser.sawDynamic, parser.warnings);
    }

    private static Double tryParsePlainNumber(String s) {
        int len = s.length();
        int i = 0;
        if (s.charAt(0) == '-' || s.charAt(0) == '+') {
            if (len == 1) return null;
            i = 1;
        }
        boolean hasDigit = false;
        boolean hasDot = false;
        for (; i < len; i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') {
                hasDigit = true;
            } else if (c == '.' && !hasDot) {
                hasDot = true;
            } else {
                return null;
            }
        }
        if (!hasDigit) {
            return null;
        }
        try {
            double d = Double.parseDouble(s);
            return Double.isFinite(d) ? d : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static List<Token> tokenize(String s) {
        List<Token> out = new ArrayList<>();
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                i++;
                continue;
            }
            if ((c >= '0' && c <= '9') || (c == '.' && i + 1 < n && isDigit(s.charAt(i + 1)))) {
                int start = i;
                while (i < n && isDigit(s.charAt(i))) i++;
                if (i < n && s.charAt(i) == '.') {
                    i++;
                    while (i < n && isDigit(s.charAt(i))) i++;
                }
                if (i < n && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                    i++;
                    if (i < n && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
                    while (i < n && isDigit(s.charAt(i))) i++;
                }
                // Optional trailing float suffix f/F/d/D used in some Blockbench scripts
                int numEnd = i;
                if (i < n && (s.charAt(i) == 'f' || s.charAt(i) == 'F' || s.charAt(i) == 'd' || s.charAt(i) == 'D')) {
                    i++;
                }
                String raw = s.substring(start, numEnd);
                double v = Double.parseDouble(raw);
                out.add(new Token(TokType.NUM, raw, Double.isFinite(v) ? v : 0.0));
                continue;
            }
            if (isIdentStart(c)) {
                int start = i;
                i++;
                while (i < n && isIdentPart(s.charAt(i))) i++;
                out.add(new Token(TokType.IDENT, s.substring(start, i), 0.0));
                continue;
            }
            if (i + 1 < n) {
                char c2 = s.charAt(i + 1);
                if (c == '<' && c2 == '=') { out.add(new Token(TokType.LE, "<=", 0)); i += 2; continue; }
                if (c == '>' && c2 == '=') { out.add(new Token(TokType.GE, ">=", 0)); i += 2; continue; }
                if (c == '=' && c2 == '=') { out.add(new Token(TokType.EQ, "==", 0)); i += 2; continue; }
                if (c == '!' && c2 == '=') { out.add(new Token(TokType.NE, "!=", 0)); i += 2; continue; }
                if (c == '&' && c2 == '&') { out.add(new Token(TokType.AND, "&&", 0)); i += 2; continue; }
                if (c == '|' && c2 == '|') { out.add(new Token(TokType.OR, "||", 0)); i += 2; continue; }
                if (c == '?' && c2 == '?') { out.add(new Token(TokType.COALESCE, "??", 0)); i += 2; continue; }
            }
            switch (c) {
                case '+' -> out.add(new Token(TokType.PLUS, "+", 0));
                case '-' -> out.add(new Token(TokType.MINUS, "-", 0));
                case '*' -> out.add(new Token(TokType.STAR, "*", 0));
                case '/' -> out.add(new Token(TokType.SLASH, "/", 0));
                case '%' -> out.add(new Token(TokType.PERCENT, "%", 0));
                case '!' -> out.add(new Token(TokType.BANG, "!", 0));
                case '<' -> out.add(new Token(TokType.LT, "<", 0));
                case '>' -> out.add(new Token(TokType.GT, ">", 0));
                case '=' -> out.add(new Token(TokType.ASSIGN, "=", 0));
                case '?' -> out.add(new Token(TokType.QMARK, "?", 0));
                case ':' -> out.add(new Token(TokType.COLON, ":", 0));
                case ';' -> out.add(new Token(TokType.SEMI, ";", 0));
                case ',' -> out.add(new Token(TokType.COMMA, ",", 0));
                case '(' -> out.add(new Token(TokType.LPAREN, "(", 0));
                case ')' -> out.add(new Token(TokType.RPAREN, ")", 0));
                default -> throw new IllegalArgumentException(
                        "Unexpected character '" + c + "' in Molang expression: " + s);
            }
            i++;
        }
        out.add(new Token(TokType.EOF, "", 0));
        return out;
    }

    private MolangExpr parseProgram() {
        List<MolangExpr> stmts = new ArrayList<>();
        while (peek().type() != TokType.EOF) {
            if (peek().type() == TokType.SEMI) {
                consume();
                continue;
            }
            stmts.add(parseStatement());
            if (peek().type() == TokType.SEMI) {
                consume();
            } else {
                break;
            }
        }
        if (stmts.isEmpty()) {
            return MolangExpr.constant(0.0);
        }
        return stmts.size() == 1 ? stmts.get(0) : new MolangExpr.Sequence(stmts.toArray(new MolangExpr[0]));
    }

    private MolangExpr parseStatement() {
        enterDepth();
        try {
            if (peek().type() == TokType.IDENT && peek().text().equalsIgnoreCase("return")) {
                consume();
                return new MolangExpr.ReturnStmt(parseTernary());
            }
            // Assignment: ident = expr
            if (peek().type() == TokType.IDENT && peekAt(1).type() == TokType.ASSIGN) {
                String canonical = canonicalizeVarName(consume().text());
                consume(); // '='
                MolangExpr rhs = parseTernary();
                return new MolangExpr.Assign(canonical, rhs);
            }
            return parseTernary();
        } finally {
            depth--;
        }
    }

    private MolangExpr parseTernary() {
        MolangExpr expr = parseCoalesce();
        if (peek().type() == TokType.QMARK) {
            consume();
            MolangExpr thenExpr = parseTernary();
            if (peek().type() != TokType.COLON) {
                throw new IllegalArgumentException("Expected ':' in ternary expression");
            }
            consume();
            MolangExpr elseExpr = parseTernary();
            return new MolangExpr.Ternary(expr, thenExpr, elseExpr);
        }
        return expr;
    }

    private MolangExpr parseCoalesce() {
        MolangExpr expr = parseOr();
        while (peek().type() == TokType.COALESCE) {
            consume();
            expr = new MolangExpr.Binary(MolangExpr.Binary.COALESCE, expr, parseOr());
        }
        return expr;
    }

    private MolangExpr parseOr() {
        MolangExpr expr = parseAnd();
        while (peek().type() == TokType.OR) {
            consume();
            expr = new MolangExpr.Binary(MolangExpr.Binary.OR, expr, parseAnd());
        }
        return expr;
    }

    private MolangExpr parseAnd() {
        MolangExpr expr = parseEquality();
        while (peek().type() == TokType.AND) {
            consume();
            expr = new MolangExpr.Binary(MolangExpr.Binary.AND, expr, parseEquality());
        }
        return expr;
    }

    private MolangExpr parseEquality() {
        MolangExpr expr = parseRelational();
        while (peek().type() == TokType.EQ || peek().type() == TokType.NE) {
            TokType op = consume().type();
            int code = op == TokType.EQ ? MolangExpr.Binary.EQ : MolangExpr.Binary.NE;
            expr = new MolangExpr.Binary(code, expr, parseRelational());
        }
        return expr;
    }

    private MolangExpr parseRelational() {
        MolangExpr expr = parseAdditive();
        while (peek().type() == TokType.LT
                || peek().type() == TokType.LE
                || peek().type() == TokType.GT
                || peek().type() == TokType.GE) {
            TokType op = consume().type();
            int code = switch (op) {
                case LT -> MolangExpr.Binary.LT;
                case LE -> MolangExpr.Binary.LE;
                case GT -> MolangExpr.Binary.GT;
                default -> MolangExpr.Binary.GE;
            };
            expr = new MolangExpr.Binary(code, expr, parseAdditive());
        }
        return expr;
    }

    private MolangExpr parseAdditive() {
        MolangExpr expr = parseMultiplicative();
        while (peek().type() == TokType.PLUS || peek().type() == TokType.MINUS) {
            TokType op = consume().type();
            int code = op == TokType.PLUS ? MolangExpr.Binary.ADD : MolangExpr.Binary.SUB;
            expr = new MolangExpr.Binary(code, expr, parseMultiplicative());
        }
        return expr;
    }

    private MolangExpr parseMultiplicative() {
        MolangExpr expr = parseUnary();
        while (peek().type() == TokType.STAR
                || peek().type() == TokType.SLASH
                || peek().type() == TokType.PERCENT) {
            TokType op = consume().type();
            int code = switch (op) {
                case STAR -> MolangExpr.Binary.MUL;
                case SLASH -> MolangExpr.Binary.DIV;
                default -> MolangExpr.Binary.MOD;
            };
            expr = new MolangExpr.Binary(code, expr, parseUnary());
        }
        return expr;
    }

    private MolangExpr parseUnary() {
        enterDepth();
        try {
            if (peek().type() == TokType.PLUS) {
                consume();
                return parseUnary();
            }
            if (peek().type() == TokType.MINUS) {
                consume();
                return new MolangExpr.Unary(MolangExpr.Unary.NEG, parseUnary());
            }
            if (peek().type() == TokType.BANG) {
                consume();
                return new MolangExpr.Unary(MolangExpr.Unary.NOT, parseUnary());
            }
            return parsePrimary();
        } finally {
            depth--;
        }
    }

    private MolangExpr parsePrimary() {
        Token t = peek();
        if (t.type() == TokType.NUM) {
            consume();
            return MolangExpr.constant(t.numValue());
        }
        if (t.type() == TokType.LPAREN) {
            consume();
            MolangExpr inner = parseTernary();
            if (peek().type() != TokType.RPAREN) {
                throw new IllegalArgumentException("Expected ')' in Molang expression");
            }
            consume();
            return inner;
        }
        if (t.type() == TokType.IDENT) {
            consume();
            String raw = t.text();
            String lower = raw.toLowerCase(Locale.ROOT);
            if (lower.equals("true")) {
                return MolangExpr.constant(1.0);
            }
            if (lower.equals("false")) {
                return MolangExpr.constant(0.0);
            }
            if (lower.equals("math.pi") || lower.equals("pi")) {
                if (peek().type() == TokType.LPAREN) {
                    consume();
                    if (peek().type() == TokType.RPAREN) {
                        consume();
                    }
                }
                return MolangExpr.constant(Math.PI);
            }
            // Function call (math.* or query.* with optional parens)
            if (peek().type() == TokType.LPAREN) {
                consume();
                List<MolangExpr> args = new ArrayList<>();
                if (peek().type() != TokType.RPAREN) {
                    args.add(parseTernary());
                    while (peek().type() == TokType.COMMA) {
                        consume();
                        args.add(parseTernary());
                    }
                }
                if (peek().type() != TokType.RPAREN) {
                    throw new IllegalArgumentException("Expected ')' after arguments to " + raw);
                }
                consume();
                if (lower.startsWith("math.")) {
                    String fn = lower.substring("math.".length());
                    if (NON_DETERMINISTIC_FUNCS.contains(fn)) {
                        warnings.add("Non-deterministic Molang function 'math." + fn
                                + "' replaced with deterministic midpoint fallback");
                    } else if (!KNOWN_MATH_FUNCS.contains(fn)) {
                        warnings.add("Unsupported Molang math function 'math." + fn + "' evaluates to 0.0");
                    }
                    return new MolangExpr.MathCall(fn, args.toArray(new MolangExpr[0]));
                }
                // Zero-arg query call like query.anim_time()
                String canonical = canonicalizeVarName(raw);
                if (isExternalDynamic(canonical)) {
                    sawDynamic = true;
                }
                if (!args.isEmpty()) {
                    warnings.add("Arguments to non-math Molang call '" + raw + "' ignored");
                }
                return new MolangExpr.Variable(canonical);
            }

            String canonical = canonicalizeVarName(raw);
            if (isExternalDynamic(canonical)) {
                sawDynamic = true;
            }
            return new MolangExpr.Variable(canonical);
        }
        throw new IllegalArgumentException("Unexpected token '" + t.text() + "' in Molang expression");
    }

    public static String canonicalizeVarName(String raw) {
        String lower = raw.toLowerCase(Locale.ROOT);
        if (lower.startsWith("q.")) {
            return "query." + lower.substring(2);
        }
        if (lower.startsWith("v.")) {
            return "variable." + lower.substring(2);
        }
        if (lower.startsWith("t.")) {
            return "temp." + lower.substring(2);
        }
        if (lower.startsWith("c.")) {
            return "context." + lower.substring(2);
        }
        return lower;
    }

    private static boolean isExternalDynamic(String canonical) {
        return !canonical.startsWith("temp.");
    }

    private void enterDepth() {
        if (++depth > MAX_AST_DEPTH) {
            throw new IllegalArgumentException("Molang expression nesting exceeds " + MAX_AST_DEPTH);
        }
    }

    private Token peek() {
        return tokens.get(idx);
    }

    private Token peekAt(int offset) {
        int target = idx + offset;
        return target < tokens.size() ? tokens.get(target) : tokens.get(tokens.size() - 1);
    }

    private Token consume() {
        Token t = tokens.get(idx);
        if (idx + 1 < tokens.size()) {
            idx++;
        }
        return t;
    }

    private static boolean isDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private static boolean isIdentStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_';
    }

    private static boolean isIdentPart(char c) {
        return isIdentStart(c) || isDigit(c) || c == '.';
    }
}
