package com.kuronami.cubic.api.motion;

/**
 * Immutable configuration for {@link RopeSim}.
 */
public final class RopeConfig {
    public static final RopeConfig DEFAULT = builder().build();

    private final int nodeCount;
    private final double cellSize;
    private final double gravity;
    private final double hysteresisCells;
    private final int pbdIterations;
    private final double maxDispPerStep;

    private RopeConfig(Builder builder) {
        this.nodeCount = builder.nodeCount;
        this.cellSize = builder.cellSize;
        this.gravity = builder.gravity;
        this.hysteresisCells = builder.hysteresisCells;
        this.pbdIterations = builder.pbdIterations;
        this.maxDispPerStep = builder.maxDispPerStep;
    }

    public static Builder builder() {
        return new Builder();
    }

    public int nodeCount() {
        return nodeCount;
    }

    public double cellSize() {
        return cellSize;
    }

    public double gravity() {
        return gravity;
    }

    public double hysteresisCells() {
        return hysteresisCells;
    }

    public int pbdIterations() {
        return pbdIterations;
    }

    public double maxDispPerStep() {
        return maxDispPerStep;
    }

    public static final class Builder {
        private int nodeCount = 16;
        private double cellSize = 1.0 / 16.0;
        private double gravity = 9.8;
        private double hysteresisCells = 0.62;
        private int pbdIterations = 4;
        private double maxDispPerStep = 0.25;

        private Builder() {
        }

        public Builder nodeCount(int nodeCount) {
            if (nodeCount < 2 || nodeCount > 64) {
                throw new IllegalArgumentException("nodeCount must be within [2, 64]");
            }
            this.nodeCount = nodeCount;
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
            if (!Double.isFinite(gravity)) {
                throw new IllegalArgumentException("gravity must be finite");
            }
            this.gravity = gravity;
            return this;
        }

        public Builder hysteresisCells(double hysteresisCells) {
            if (!Double.isFinite(hysteresisCells) || hysteresisCells < 0.0) {
                throw new IllegalArgumentException("hysteresisCells must be finite and >= 0");
            }
            this.hysteresisCells = hysteresisCells;
            return this;
        }

        public Builder pbdIterations(int pbdIterations) {
            if (pbdIterations < 1) {
                throw new IllegalArgumentException("pbdIterations must be >= 1");
            }
            this.pbdIterations = pbdIterations;
            return this;
        }

        public Builder maxDispPerStep(double maxDispPerStep) {
            if (!Double.isFinite(maxDispPerStep) || maxDispPerStep <= 0.0) {
                throw new IllegalArgumentException("maxDispPerStep must be finite and > 0");
            }
            this.maxDispPerStep = maxDispPerStep;
            return this;
        }

        public RopeConfig build() {
            return new RopeConfig(this);
        }
    }
}
