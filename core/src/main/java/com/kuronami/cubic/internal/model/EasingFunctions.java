package com.kuronami.cubic.internal.model;

import java.util.Locale;

/**
 * Deterministic {@link StrictMath} easing and spline curves matching GeckoLib 4.8.4
 * {@code EasingType} (including custom {@code elastic(b)}, {@code bounce(b)}, {@code back(b)},
 * {@code step(n)}, and Catmull-Rom spline interpolation).
 */
public final class EasingFunctions {
    public enum Kind {
        LINEAR,
        STEP,
        EASE_IN_SINE,
        EASE_OUT_SINE,
        EASE_IN_OUT_SINE,
        EASE_IN_QUAD,
        EASE_OUT_QUAD,
        EASE_IN_OUT_QUAD,
        EASE_IN_CUBIC,
        EASE_OUT_CUBIC,
        EASE_IN_OUT_CUBIC,
        EASE_IN_QUART,
        EASE_OUT_QUART,
        EASE_IN_OUT_QUART,
        EASE_IN_QUINT,
        EASE_OUT_QUINT,
        EASE_IN_OUT_QUINT,
        EASE_IN_EXPO,
        EASE_OUT_EXPO,
        EASE_IN_OUT_EXPO,
        EASE_IN_CIRC,
        EASE_OUT_CIRC,
        EASE_IN_OUT_CIRC,
        EASE_IN_BACK,
        EASE_OUT_BACK,
        EASE_IN_OUT_BACK,
        EASE_IN_ELASTIC,
        EASE_OUT_ELASTIC,
        EASE_IN_OUT_ELASTIC,
        EASE_IN_BOUNCE,
        EASE_OUT_BOUNCE,
        EASE_IN_OUT_BOUNCE,
        CATMULLROM
    }

    private EasingFunctions() {
    }

    /**
     * Parses a GeckoLib / Blockbench easing or lerp_mode name case-insensitively.
     * Returns {@code null} if unknown so callers can record a warning and fall back to LINEAR.
     */
    public static Kind parseOrNull(String name) {
        if (name == null || name.isBlank()) {
            return Kind.LINEAR;
        }
        String key = name.trim().toLowerCase(Locale.ROOT);
        return switch (key) {
            case "linear", "none" -> Kind.LINEAR;
            case "step" -> Kind.STEP;
            case "easeinsine" -> Kind.EASE_IN_SINE;
            case "easeoutsine" -> Kind.EASE_OUT_SINE;
            case "easeinoutsine" -> Kind.EASE_IN_OUT_SINE;
            case "easeinquad" -> Kind.EASE_IN_QUAD;
            case "easeoutquad" -> Kind.EASE_OUT_QUAD;
            case "easeinoutquad" -> Kind.EASE_IN_OUT_QUAD;
            case "easeincubic" -> Kind.EASE_IN_CUBIC;
            case "easeoutcubic" -> Kind.EASE_OUT_CUBIC;
            case "easeinoutcubic" -> Kind.EASE_IN_OUT_CUBIC;
            case "easeinquart" -> Kind.EASE_IN_QUART;
            case "easeoutquart" -> Kind.EASE_OUT_QUART;
            case "easeinoutquart" -> Kind.EASE_IN_OUT_QUART;
            case "easeinquint" -> Kind.EASE_IN_QUINT;
            case "easeoutquint" -> Kind.EASE_OUT_QUINT;
            case "easeinoutquint" -> Kind.EASE_IN_OUT_QUINT;
            case "easeinexpo" -> Kind.EASE_IN_EXPO;
            case "easeoutexpo" -> Kind.EASE_OUT_EXPO;
            case "easeinoutexpo" -> Kind.EASE_IN_OUT_EXPO;
            case "easeincirc" -> Kind.EASE_IN_CIRC;
            case "easeoutcirc" -> Kind.EASE_OUT_CIRC;
            case "easeinoutcirc" -> Kind.EASE_IN_OUT_CIRC;
            case "easeinback" -> Kind.EASE_IN_BACK;
            case "easeoutback" -> Kind.EASE_OUT_BACK;
            case "easeinoutback" -> Kind.EASE_IN_OUT_BACK;
            case "easeinelastic" -> Kind.EASE_IN_ELASTIC;
            case "easeoutelastic" -> Kind.EASE_OUT_ELASTIC;
            case "easeinoutelastic" -> Kind.EASE_IN_OUT_ELASTIC;
            case "easeinbounce" -> Kind.EASE_IN_BOUNCE;
            case "easeoutbounce" -> Kind.EASE_OUT_BOUNCE;
            case "easeinoutbounce" -> Kind.EASE_IN_OUT_BOUNCE;
            case "catmullrom" -> Kind.CATMULLROM;
            default -> null;
        };
    }

    /**
     * Evaluates a scalar easing factor for normalized time {@code t in [0, 1]} with optional
     * {@code easingArg} (from GeckoLib {@code easingArgs[0]}).
     */
    public static double ease(Kind kind, double t, Double easingArg) {
        if (kind == null || kind == Kind.LINEAR) {
            return t;
        }
        return switch (kind) {
            case STEP -> step(t, easingArg);
            case EASE_IN_SINE -> sine(t);
            case EASE_OUT_SINE -> 1.0 - sine(1.0 - t);
            case EASE_IN_OUT_SINE -> t < 0.5 ? sine(t * 2.0) * 0.5 : 1.0 - sine((1.0 - t) * 2.0) * 0.5;
            case EASE_IN_QUAD -> t * t;
            case EASE_OUT_QUAD -> {
                double u = 1.0 - t;
                yield 1.0 - u * u;
            }
            case EASE_IN_OUT_QUAD -> t < 0.5 ? (t * 2.0) * (t * 2.0) * 0.5 : 1.0 - ((1.0 - t) * 2.0) * ((1.0 - t) * 2.0) * 0.5;
            case EASE_IN_CUBIC -> t * t * t;
            case EASE_OUT_CUBIC -> {
                double u = 1.0 - t;
                yield 1.0 - u * u * u;
            }
            case EASE_IN_OUT_CUBIC -> {
                if (t < 0.5) {
                    double u = t * 2.0;
                    yield u * u * u * 0.5;
                }
                double u = (1.0 - t) * 2.0;
                yield 1.0 - u * u * u * 0.5;
            }
            case EASE_IN_QUART -> pow4(t);
            case EASE_OUT_QUART -> 1.0 - pow4(1.0 - t);
            case EASE_IN_OUT_QUART -> t < 0.5 ? pow4(t * 2.0) * 0.5 : 1.0 - pow4((1.0 - t) * 2.0) * 0.5;
            // GeckoLib 4.8.4 bytecode parity: EASE_IN_QUINT delegates to pow(4), while OUT/IN_OUT use pow(5).
            case EASE_IN_QUINT -> pow4(t);
            case EASE_OUT_QUINT -> 1.0 - pow5(1.0 - t);
            case EASE_IN_OUT_QUINT -> t < 0.5 ? pow5(t * 2.0) * 0.5 : 1.0 - pow5((1.0 - t) * 2.0) * 0.5;
            case EASE_IN_EXPO -> expo(t);
            case EASE_OUT_EXPO -> 1.0 - expo(1.0 - t);
            case EASE_IN_OUT_EXPO -> t < 0.5 ? expo(t * 2.0) * 0.5 : 1.0 - expo((1.0 - t) * 2.0) * 0.5;
            case EASE_IN_CIRC -> circ(t);
            case EASE_OUT_CIRC -> 1.0 - circ(1.0 - t);
            case EASE_IN_OUT_CIRC -> t < 0.5 ? circ(t * 2.0) * 0.5 : 1.0 - circ((1.0 - t) * 2.0) * 0.5;
            case EASE_IN_BACK -> back(t, easingArg);
            case EASE_OUT_BACK -> 1.0 - back(1.0 - t, easingArg);
            case EASE_IN_OUT_BACK -> t < 0.5 ? back(t * 2.0, easingArg) * 0.5 : 1.0 - back((1.0 - t) * 2.0, easingArg) * 0.5;
            case EASE_IN_ELASTIC -> elastic(t, easingArg);
            case EASE_OUT_ELASTIC -> 1.0 - elastic(1.0 - t, easingArg);
            case EASE_IN_OUT_ELASTIC -> t < 0.5 ? elastic(t * 2.0, easingArg) * 0.5 : 1.0 - elastic((1.0 - t) * 2.0, easingArg) * 0.5;
            case EASE_IN_BOUNCE -> bounce(t, easingArg);
            case EASE_OUT_BOUNCE -> 1.0 - bounce(1.0 - t, easingArg);
            case EASE_IN_OUT_BOUNCE -> t < 0.5 ? bounce(t * 2.0, easingArg) * 0.5 : 1.0 - bounce((1.0 - t) * 2.0, easingArg) * 0.5;
            default -> t;
        };
    }

    /**
     * Standard Catmull-Rom spline evaluation between {@code p1} (at {@code t = 0}) and {@code p2}
     * (at {@code t = 1}) with neighbor anchors {@code p0} and {@code p3}.
     */
    public static double catmullRom(double t, double p0, double p1, double p2, double p3) {
        double t2 = t * t;
        double t3 = t2 * t;
        return 0.5 * (2.0 * p1
                + (p2 - p0) * t
                + (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t2
                + (3.0 * p1 - p0 - 3.0 * p2 + p3) * t3);
    }

    private static double sine(double t) {
        return 1.0 - StrictMath.cos(t * (Math.PI * 0.5));
    }

    private static double pow4(double t) {
        double t2 = t * t;
        return t2 * t2;
    }

    private static double pow5(double t) {
        double t2 = t * t;
        return t2 * t2 * t;
    }

    private static double expo(double t) {
        return StrictMath.pow(2.0, 10.0 * (t - 1.0));
    }

    private static double circ(double t) {
        double inside = Math.max(0.0, 1.0 - t * t);
        return 1.0 - StrictMath.sqrt(inside);
    }

    private static double back(double t, Double arg) {
        double c = (arg == null || !Double.isFinite(arg)) ? 1.70158 : arg * 1.70158;
        return t * t * ((c + 1.0) * t - c);
    }

    /**
     * GeckoLib 4.8.4 custom elastic base curve: {@code 1 - cos(t * pi / 2)^3 * cos(t * b * pi)}.
     */
    private static double elastic(double t, Double arg) {
        double b = (arg == null || !Double.isFinite(arg)) ? 1.0 : arg;
        double c = StrictMath.cos(t * (Math.PI * 0.5));
        return 1.0 - (c * c * c) * StrictMath.cos(t * b * Math.PI);
    }

    /**
     * GeckoLib 4.8.4 custom 4-parabola minimum bounce base curve (default {@code b = 0.5}).
     */
    private static double bounce(double t, Double arg) {
        double b = (arg == null || !Double.isFinite(arg)) ? 0.5 : arg;
        double b2 = b * b;
        double b3 = b2 * b;
        double p1 = (121.0 / 16.0) * t * t;
        double d2 = t - (6.0 / 11.0);
        double p2 = (121.0 / 4.0) * b * d2 * d2 + (1.0 - b);
        double d3 = t - (9.0 / 11.0);
        double p3 = 121.0 * b2 * d3 * d3 + (1.0 - b2);
        double d4 = t - (10.5 / 11.0);
        double p4 = 484.0 * b3 * d4 * d4 + (1.0 - b3);
        return Math.min(Math.min(p1, p2), Math.min(p3, p4));
    }

    /**
     * GeckoLib 4.8.4 stepped quantization: {@code STEP = easeIn(step(arg))}, default 2 steps.
     */
    private static double step(double t, Double arg) {
        int steps = (arg == null || !Double.isFinite(arg) || arg < 2.0) ? 2 : (int) Math.min(10000.0, arg);
        if (t < 0.0) {
            return 0.0;
        }
        double stepLen = 1.0 / steps;
        double maxStep = (steps - 1) * stepLen;
        if (t > maxStep) {
            return maxStep;
        }
        int left = 0;
        int right = steps - 1;
        while (right - left != 1) {
            int mid = left + (right - left) / 2;
            if (t >= mid * stepLen) {
                left = mid;
            } else {
                right = mid;
            }
        }
        return left * stepLen;
    }
}
