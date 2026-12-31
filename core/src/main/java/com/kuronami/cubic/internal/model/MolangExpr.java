package com.kuronami.cubic.internal.model;

import java.util.HashMap;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/**
 * Compiled deterministic Pure Java 17 Molang expression AST node evaluated with {@link StrictMath}
 * in degree-mode trigonometry and a hard step budget ({@value #MAX_STEPS}) to guarantee bounded
 * runtime on untrusted animation assets.
 */
public abstract class MolangExpr {
    public static final int MAX_STEPS = 512;

    /**
     * Mutable per-evaluation state holding step budget, read-only external variable lookup, and
     * statement-local temporary variables ({@code temp.*} / {@code t.*} / {@code variable.*}).
     */
    public static final class EvalState {
        private final ToDoubleFunction<String> resolver;
        private Map<String, Double> locals;
        private int steps;
        private boolean returned;
        private double returnValue;

        public EvalState(ToDoubleFunction<String> resolver) {
            this.resolver = resolver;
        }

        void tick() {
            if (++steps > MAX_STEPS) {
                throw new StepLimitExceededException("Molang evaluation exceeded " + MAX_STEPS + " steps");
            }
        }

        double readVar(String canonicalName) {
            if (locals != null) {
                Double local = locals.get(canonicalName);
                if (local != null) {
                    return local;
                }
            }
            double val = resolver != null ? resolver.applyAsDouble(canonicalName) : 0.0;
            return Double.isFinite(val) ? val : 0.0;
        }

        void writeLocal(String canonicalName, double value) {
            if (locals == null) {
                locals = new HashMap<>(8);
            }
            locals.put(canonicalName, Double.isFinite(value) ? value : 0.0);
        }

        void setReturn(double value) {
            this.returned = true;
            this.returnValue = Double.isFinite(value) ? value : 0.0;
        }

        boolean isReturned() {
            return returned;
        }

        double returnValue() {
            return returnValue;
        }
    }

    public static final class StepLimitExceededException extends RuntimeException {
        StepLimitExceededException(String message) {
            super(message);
        }
    }

    /**
     * Evaluates this expression deterministically. Non-finite results or step-budget overruns
     * safely clamp to {@code 0.0}.
     */
    public final double evaluate(ToDoubleFunction<String> resolver) {
        if (this instanceof Constant c) {
            return c.value;
        }
        EvalState state = new EvalState(resolver);
        try {
            double result = eval(state);
            double finalVal = state.isReturned() ? state.returnValue() : result;
            return Double.isFinite(finalVal) ? finalVal : 0.0;
        } catch (StepLimitExceededException ex) {
            return 0.0;
        }
    }

    public boolean isConstant() {
        return false;
    }

    public double constantValue() {
        throw new UnsupportedOperationException("Expression is not constant");
    }

    protected abstract double eval(EvalState state);

    public static MolangExpr constant(double value) {
        return new Constant(Double.isFinite(value) ? value : 0.0);
    }

    static final class Constant extends MolangExpr {
        final double value;

        Constant(double value) {
            this.value = value;
        }

        @Override
        public boolean isConstant() {
            return true;
        }

        @Override
        public double constantValue() {
            return value;
        }

        @Override
        protected double eval(EvalState state) {
            return value;
        }
    }

    static final class Variable extends MolangExpr {
        final String name;

        Variable(String name) {
            this.name = name;
        }

        @Override
        protected double eval(EvalState state) {
            state.tick();
            return state.readVar(name);
        }
    }

    static final class Assign extends MolangExpr {
        final String name;
        final MolangExpr rhs;

        Assign(String name, MolangExpr rhs) {
            this.name = name;
            this.rhs = rhs;
        }

        @Override
        protected double eval(EvalState state) {
            state.tick();
            double v = rhs.eval(state);
            state.writeLocal(name, v);
            return v;
        }
    }

    static final class ReturnStmt extends MolangExpr {
        final MolangExpr expr;

        ReturnStmt(MolangExpr expr) {
            this.expr = expr;
        }

        @Override
        protected double eval(EvalState state) {
            state.tick();
            double v = expr.eval(state);
            state.setReturn(v);
            return v;
        }
    }

    static final class Sequence extends MolangExpr {
        final MolangExpr[] stmts;

        Sequence(MolangExpr[] stmts) {
            this.stmts = stmts;
        }

        @Override
        protected double eval(EvalState state) {
            double last = 0.0;
            for (MolangExpr stmt : stmts) {
                state.tick();
                last = stmt.eval(state);
                if (state.isReturned()) {
                    return state.returnValue();
                }
            }
            return last;
        }
    }

    static final class Unary extends MolangExpr {
        static final int NEG = 0;
        static final int NOT = 1;

        final int op;
        final MolangExpr expr;

        Unary(int op, MolangExpr expr) {
            this.op = op;
            this.expr = expr;
        }

        @Override
        protected double eval(EvalState state) {
            state.tick();
            double v = expr.eval(state);
            return op == NEG ? -v : (v == 0.0 ? 1.0 : 0.0);
        }
    }

    static final class Binary extends MolangExpr {
        static final int ADD = 0;
        static final int SUB = 1;
        static final int MUL = 2;
        static final int DIV = 3;
        static final int MOD = 4;
        static final int LT = 5;
        static final int LE = 6;
        static final int GT = 7;
        static final int GE = 8;
        static final int EQ = 9;
        static final int NE = 10;
        static final int AND = 11;
        static final int OR = 12;
        static final int COALESCE = 13;

        final int op;
        final MolangExpr left;
        final MolangExpr right;

        Binary(int op, MolangExpr left, MolangExpr right) {
            this.op = op;
            this.left = left;
            this.right = right;
        }

        @Override
        protected double eval(EvalState state) {
            state.tick();
            if (op == AND) {
                double lv = left.eval(state);
                return lv == 0.0 ? 0.0 : (right.eval(state) != 0.0 ? 1.0 : 0.0);
            }
            if (op == OR) {
                double lv = left.eval(state);
                return lv != 0.0 ? 1.0 : (right.eval(state) != 0.0 ? 1.0 : 0.0);
            }
            if (op == COALESCE) {
                double lv = left.eval(state);
                return lv != 0.0 ? lv : right.eval(state);
            }
            double l = left.eval(state);
            double r = right.eval(state);
            return switch (op) {
                case ADD -> l + r;
                case SUB -> l - r;
                case MUL -> l * r;
                case DIV -> r == 0.0 ? 0.0 : l / r;
                case MOD -> r == 0.0 ? 0.0 : l % r;
                case LT -> l < r ? 1.0 : 0.0;
                case LE -> l <= r ? 1.0 : 0.0;
                case GT -> l > r ? 1.0 : 0.0;
                case GE -> l >= r ? 1.0 : 0.0;
                case EQ -> Math.abs(l - r) <= 1e-12 ? 1.0 : 0.0;
                case NE -> Math.abs(l - r) > 1e-12 ? 1.0 : 0.0;
                default -> 0.0;
            };
        }
    }

    static final class Ternary extends MolangExpr {
        final MolangExpr cond;
        final MolangExpr thenExpr;
        final MolangExpr elseExpr;

        Ternary(MolangExpr cond, MolangExpr thenExpr, MolangExpr elseExpr) {
            this.cond = cond;
            this.thenExpr = thenExpr;
            this.elseExpr = elseExpr;
        }

        @Override
        protected double eval(EvalState state) {
            state.tick();
            return cond.eval(state) != 0.0 ? thenExpr.eval(state) : elseExpr.eval(state);
        }
    }

    static final class MathCall extends MolangExpr {
        final String func;
        final MolangExpr[] args;

        MathCall(String func, MolangExpr[] args) {
            this.func = func;
            this.args = args;
        }

        @Override
        protected double eval(EvalState state) {
            state.tick();
            double a0 = args.length > 0 ? args[0].eval(state) : 0.0;
            double a1 = args.length > 1 ? args[1].eval(state) : 0.0;
            double a2 = args.length > 2 ? args[2].eval(state) : 0.0;
            return switch (func) {
                case "abs" -> Math.abs(a0);
                case "acos" -> StrictMath.toDegrees(StrictMath.acos(Math.max(-1.0, Math.min(1.0, a0))));
                case "asin" -> StrictMath.toDegrees(StrictMath.asin(Math.max(-1.0, Math.min(1.0, a0))));
                case "atan" -> StrictMath.toDegrees(StrictMath.atan(a0));
                case "atan2" -> StrictMath.toDegrees(StrictMath.atan2(a0, a1));
                case "ceil" -> StrictMath.ceil(a0);
                case "clamp" -> Math.max(a1, Math.min(a2, a0));
                case "cos" -> StrictMath.cos(StrictMath.toRadians(a0));
                case "copy_sign" -> Math.copySign(a0, a1);
                case "die_roll" -> a0 * (a1 + a2) * 0.5;
                case "die_roll_integer" -> StrictMath.floor(a0 * (a1 + a2) * 0.5);
                case "exp" -> StrictMath.exp(a0);
                case "floor" -> StrictMath.floor(a0);
                case "hermite_blend" -> {
                    double t = Math.max(0.0, Math.min(1.0, a0));
                    yield 3.0 * t * t - 2.0 * t * t * t;
                }
                case "lerp" -> a0 + (a1 - a0) * a2;
                case "lerp_rotate" -> {
                    double diff = (((a1 - a0) % 360.0) + 540.0) % 360.0 - 180.0;
                    yield a0 + diff * a2;
                }
                case "ln" -> a0 > 0.0 ? StrictMath.log(a0) : 0.0;
                case "max" -> Math.max(a0, a1);
                case "min" -> Math.min(a0, a1);
                case "min_angle" -> {
                    double r = ((a0 % 360.0) + 540.0) % 360.0 - 180.0;
                    yield r;
                }
                case "mod" -> a1 == 0.0 ? 0.0 : a0 % a1;
                case "pi" -> Math.PI;
                case "pow" -> {
                    double res = StrictMath.pow(a0, a1);
                    yield Double.isFinite(res) ? res : 0.0;
                }
                case "random" -> (a0 + a1) * 0.5;
                case "random_integer" -> StrictMath.floor((a0 + a1) * 0.5);
                case "round" -> StrictMath.rint(a0);
                case "sign" -> a0 > 0.0 ? 1.0 : (a0 < 0.0 ? -1.0 : 0.0);
                case "sin" -> StrictMath.sin(StrictMath.toRadians(a0));
                case "sqrt" -> a0 > 0.0 ? StrictMath.sqrt(a0) : 0.0;
                case "tan" -> StrictMath.tan(StrictMath.toRadians(a0));
                case "trunc" -> a0 >= 0.0 ? StrictMath.floor(a0) : StrictMath.ceil(a0);
                default -> 0.0;
            };
        }
    }
}
