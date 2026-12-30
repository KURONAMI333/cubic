package com.kuronami.cubic.api.motion;

/**
 * Immutable configuration for {@link PendulumSim}.
 */
public final class PendulumConfig {
    public static final PendulumConfig DEFAULT = builder().build();

    private final double length;
    private final double maxAngleRad;
    private final double cellSize;
    private final double gravity;
    private final double windGain;
    private final double dampingRatio;
    private final double hysteresisCells;

    private PendulumConfig(Builder builder) {
        this.length = builder.length;
        this.maxAngleRad = builder.maxAngleRad;
        this.cellSize = builder.cellSize;
        this.gravity = builder.gravity;
        this.windGain = builder.windGain;
        this.dampingRatio = builder.dampingRatio;
        this.hysteresisCells = builder.hysteresisCells;
    }

    public static Builder builder() {
        return new Builder();
    }

    public double length() {
        return length;
    }

    public double maxAngleRad() {
        return maxAngleRad;
    }

    public double cellSize() {
        return cellSize;
    }

    public double gravity() {
        return gravity;
    }

    public double windGain() {
        return windGain;
    }

    public double dampingRatio() {
        return dampingRatio;
    }

    public double hysteresisCells() {
        return hysteresisCells;
    }

    public static final class Builder {
        private double length = 1.0;
        private double maxAngleRad = Math.toRadians(28.0);
        private double cellSize = 1.0 / 16.0;
        private double gravity = 9.8;
        private double windGain = 0.22;
        private double dampingRatio = 0.40;
        private double hysteresisCells = 0.62;

        private Builder() {
        }

        public Builder length(double length) {
            if (!Double.isFinite(length) || length <= 0.0) {
                throw new IllegalArgumentException("length must be finite and > 0");
            }
            this.length = length;
            return this;
        }

        public Builder maxAngleRad(double maxAngleRad) {
            if (!Double.isFinite(maxAngleRad) || maxAngleRad <= 0.0 || maxAngleRad > Math.PI * 0.5) {
                throw new IllegalArgumentException("maxAngleRad must be within (0, PI/2]");
            }
            this.maxAngleRad = maxAngleRad;
            return this;
        }

        public Builder cellSize(double cellSize) {
            if (!Double.isFinite(cellSize) || cellSize <= 0.0) {
                throw new IllegalArgumentException("cellSize must be finite and > 0");
            }
            this.cellSize = cellSize;
            return this;
        }

        public Builder gravity(double gravity) {
            if (!Double.isFinite(gravity) || gravity <= 0.0) {
                throw new IllegalArgumentException("gravity must be finite and > 0");
            }
            this.gravity = gravity;
            return this;
        }

        public Builder windGain(double windGain) {
            if (!Double.isFinite(windGain) || windGain < 0.0) {
                throw new IllegalArgumentException("windGain must be finite and >= 0");
            }
            this.windGain = windGain;
            return this;
        }

        public Builder dampingRatio(double dampingRatio) {
            if (!Double.isFinite(dampingRatio) || dampingRatio < 0.0) {
                throw new IllegalArgumentException("dampingRatio must be finite and >= 0");
            }
            this.dampingRatio = dampingRatio;
            return this;
        }

        public Builder hysteresisCells(double hysteresisCells) {
            if (!Double.isFinite(hysteresisCells) || hysteresisCells < 0.0) {
                throw new IllegalArgumentException("hysteresisCells must be finite and >= 0");
            }
            this.hysteresisCells = hysteresisCells;
            return this;
        }

        public PendulumConfig build() {
            return new PendulumConfig(this);
        }
    }
}
