package com.kuronami.cubic.api.voxel;

import java.util.Objects;

/**
 * Immutable specification of a voxel grid resolution and rasterization fill mode.
 */
public final class GridSpec {
    public static final int MIN_CELLS_PER_BLOCK = 1;
    public static final int MAX_CELLS_PER_BLOCK = 32;

    public static final GridSpec SUB_16 = of(16);
    public static final GridSpec SUB_8 = of(8);
    public static final GridSpec SUB_4 = of(4);
    public static final GridSpec SUB_2 = of(2);
    public static final GridSpec BLOCK_1 = of(1);

    private final int cellsPerBlock;
    private final float cellSize;
    private final double cellSizeDouble;
    private final FillMode fillMode;

    private GridSpec(int cellsPerBlock, FillMode fillMode) {
        if (cellsPerBlock < MIN_CELLS_PER_BLOCK || cellsPerBlock > MAX_CELLS_PER_BLOCK) {
            throw new IllegalArgumentException(
                    "cellsPerBlock must be in [" + MIN_CELLS_PER_BLOCK + ", " + MAX_CELLS_PER_BLOCK + "], got: " + cellsPerBlock);
        }
        this.cellsPerBlock = cellsPerBlock;
        this.cellSize = 1.0f / cellsPerBlock;
        this.cellSizeDouble = 1.0 / cellsPerBlock;
        this.fillMode = Objects.requireNonNull(fillMode, "fillMode");
    }

    public static GridSpec of(int cellsPerBlock) {
        return of(cellsPerBlock, FillMode.THIN_SAFE_CENTER);
    }

    public static GridSpec of(int cellsPerBlock, FillMode fillMode) {
        return new GridSpec(cellsPerBlock, fillMode);
    }

    public int cellsPerBlock() {
        return cellsPerBlock;
    }

    public float cellSize() {
        return cellSize;
    }

    public double cellSizeDouble() {
        return cellSizeDouble;
    }

    public FillMode fillMode() {
        return fillMode;
    }

    public GridSpec withFillMode(FillMode fillMode) {
        Objects.requireNonNull(fillMode, "fillMode");
        if (this.fillMode == fillMode) {
            return this;
        }
        return new GridSpec(this.cellsPerBlock, fillMode);
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof GridSpec other)) {
            return false;
        }
        return this.cellsPerBlock == other.cellsPerBlock && this.fillMode == other.fillMode;
    }

    @Override
    public int hashCode() {
        return 31 * cellsPerBlock + fillMode.hashCode();
    }

    @Override
    public String toString() {
        return "GridSpec[cellsPerBlock=" + cellsPerBlock + ", fillMode=" + fillMode + "]";
    }
}
