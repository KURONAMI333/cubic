package com.kuronami.cubic.api.motion;

/**
 * Immutable configuration for {@link ClothSim}.
 */
public final class ClothConfig {
    public static final ClothConfig DEFAULT = builder().build();

    private final int cols;
    private final int rows;
    private final double width;
    private final double height;
    private final double cellSize;
    private final double dragNormal;
    private final double dragTangential;
    private final double velocityDamping;
    private final double gravity;
    private final double hysteresisCells;
    private final int pbdIterations;
    private final double maxDispPerStep;

    private ClothConfig(Builder builder) {
        this.cols = builder.cols;
        this.rows = builder.rows;
        this.width = builder.width;
        this.height = builder.height;
        this.cellSize = builder.cellSize;
        this.dragNormal = builder.dragNormal;
        this.dragTangential = builder.dragTangential;
        this.velocityDamping = builder.velocityDamping;
        this.gravity = builder.gravity;
        this.hysteresisCells = builder.hysteresisCells;
        this.pbdIterations = builder.pbdIterations;
        this.maxDispPerStep = builder.maxDispPerStep;
    }

    public static Builder builder() {
        return new Builder();
    }

    public int cols() {
        return cols;
    }

    public int rows() {
        return rows;
    }

    public double width() {
        return width;
    }

    public double height() {
        return height;
    }

    public double cellSize() {
        return cellSize;
    }

    public double dragNormal() {
        return dragNormal;
    }

    public double dragTangential() {
        return dragTangential;
    }

    public double velocityDamping() {
        return velocityDamping;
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
        private int cols = 8;
        private int rows = 14;
        private double width = 1.0;
        private double height = 1.5;
        private double cellSize = 1.0 / 16.0;
        private double dragNormal = 3.8;
        private double dragTangential = 2.6;
        private double velocityDamping = 0.92;
        private double gravity = 9.8;
        private double hysteresisCells = 0.62;
        private int pbdIterations = 3;
        private double maxDispPerStep = 0.25;

        private Builder() {
        }

        public Builder cols(int cols) {
            if (cols < 2 || cols > 128) {
                throw new IllegalArgumentException("cols must be within [2, 128], got: " + cols);
            }
            this.cols = cols;
            return this;
        }

        public Builder rows(int rows) {
            if (rows < 2 || rows > 128) {
                throw new IllegalArgumentException("rows must be within [2, 128], got: " + rows);
            }
            this.rows = rows;
            return this;
        }

        public Builder width(double width) {
            if (!Double.isFinite(width) || width <= 0.0) {
                throw new IllegalArgumentException("width must be finite and > 0");
            }
            this.width = width;
            return this;
        }

        public Builder height(double height) {
            if (!Double.isFinite(height) || height <= 0.0) {
                throw new IllegalArgumentException("height must be finite and > 0");
            }
            this.height = height;
            return this;
        }

        public Builder cellSize(double cellSize) {
            if (!Double.isFinite(cellSize) || cellSize <= 0.0) {
                throw new IllegalArgumentException("cellSize must be finite and > 0");
            }
            this.cellSize = cellSize;
            return this;
        }

        public Builder dragNormal(double dragNormal) {
            if (!Double.isFinite(dragNormal) || dragNormal < 0.0) {
                throw new IllegalArgumentException("dragNormal must be finite and >= 0");
            }
            this.dragNormal = dragNormal;
            return this;
        }

        public Builder dragTangential(double dragTangential) {
            if (!Double.isFinite(dragTangential) || dragTangential < 0.0) {
                throw new IllegalArgumentException("dragTangential must be finite and >= 0");
            }
            this.dragTangential = dragTangential;
            return this;
        }

        public Builder velocityDamping(double velocityDamping) {
            if (!Double.isFinite(velocityDamping) || velocityDamping < 0.0 || velocityDamping > 1.0) {
                throw new IllegalArgumentException("velocityDamping must be within [0, 1]");
            }
            this.velocityDamping = velocityDamping;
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

        public ClothConfig build() {
            return new ClothConfig(this);
        }
    }
}
