package com.kuronami.cubic.api.collision;

import com.kuronami.cubic.api.voxel.GridSpec;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Immutable per-block collision slice for relative block coordinate {@code (blockX, blockY, blockZ)},
 * holding packed {@code n x n x n} occupancy bits and 3D greedy-merged local {@link Box3d} boxes
 * clipped to {@code [0, 1]^3}.
 *
 * <p>Bit index layout is {@code ((ly * n) + lz) * n + lx} for {@code lx, ly, lz in [0, n - 1]}.
 */
public final class BlockSliceCollider {
    private static final Box3d[] EMPTY_BOXES = new Box3d[0];

    private final int blockX;
    private final int blockY;
    private final int blockZ;
    private final int cellsPerBlock;
    private final long[] occupancyBits;
    private final int occupiedCount;
    private final Box3d[] localBoxes;

    public BlockSliceCollider(
            int blockX,
            int blockY,
            int blockZ,
            int cellsPerBlock,
            long[] occupancyBits,
            int occupiedCount,
            Box3d[] localBoxes) {
        if (cellsPerBlock < GridSpec.MIN_CELLS_PER_BLOCK || cellsPerBlock > GridSpec.MAX_CELLS_PER_BLOCK) {
            throw new IllegalArgumentException("cellsPerBlock out of range: " + cellsPerBlock);
        }
        Objects.requireNonNull(occupancyBits, "occupancyBits");
        int volume = cellsPerBlock * cellsPerBlock * cellsPerBlock;
        int expectedWords = (volume + 63) >>> 6;
        if (occupancyBits.length != expectedWords) {
            throw new IllegalArgumentException(
                    "occupancyBits length " + occupancyBits.length + " != expected " + expectedWords);
        }
        if (occupiedCount < 0 || occupiedCount > volume) {
            throw new IllegalArgumentException("occupiedCount out of range: " + occupiedCount);
        }
        this.blockX = blockX;
        this.blockY = blockY;
        this.blockZ = blockZ;
        this.cellsPerBlock = cellsPerBlock;
        this.occupancyBits = Arrays.copyOf(occupancyBits, expectedWords);
        this.occupiedCount = occupiedCount;
        if (localBoxes == null || localBoxes.length == 0) {
            this.localBoxes = EMPTY_BOXES;
        } else {
            Box3d[] copy = Arrays.copyOf(localBoxes, localBoxes.length);
            for (int i = 0; i < copy.length; i++) {
                Objects.requireNonNull(copy[i], "localBoxes[" + i + "]");
            }
            this.localBoxes = copy;
        }
    }

    public int blockX() {
        return blockX;
    }

    public int blockY() {
        return blockY;
    }

    public int blockZ() {
        return blockZ;
    }

    public int cellsPerBlock() {
        return cellsPerBlock;
    }

    public int occupiedCount() {
        return occupiedCount;
    }

    public boolean isEmpty() {
        return occupiedCount == 0;
    }

    public boolean isFullBlock() {
        int volume = cellsPerBlock * cellsPerBlock * cellsPerBlock;
        return occupiedCount == volume;
    }

    /**
     * Returns {@code true} if the local cell {@code (lx, ly, lz)} in {@code [0, cellsPerBlock)} is
     * occupied, or {@code false} if empty or out of bounds.
     */
    public boolean isFull(int lx, int ly, int lz) {
        int n = cellsPerBlock;
        if (lx < 0 || lx >= n || ly < 0 || ly >= n || lz < 0 || lz >= n) {
            return false;
        }
        int idx = (ly * n + lz) * n + lx;
        return (occupancyBits[idx >>> 6] & (1L << (idx & 63))) != 0L;
    }

    /**
     * Number of 64-bit words backing the packed {@code n x n x n} occupancy bitset.
     */
    public int bitWordCount() {
        return occupancyBits.length;
    }

    /**
     * Returns the {@code wordIndex}-th 64-bit occupancy word. Bit {@code b} corresponds to cell
     * index {@code idx = (wordIndex << 6) + b}, where {@code lx = idx % n},
     * {@code lz = (idx / n) % n}, {@code ly = idx / (n * n)}.
     */
    public long bitWord(int wordIndex) {
        return occupancyBits[wordIndex];
    }

    public long[] copyOccupancyBits() {
        return occupancyBits.clone();
    }

    public int boxCount() {
        return localBoxes.length;
    }

    public Box3d box(int index) {
        return localBoxes[index];
    }

    public List<Box3d> boxes() {
        return Collections.unmodifiableList(Arrays.asList(localBoxes));
    }

    public long estimatedMemoryBytes() {
        return 64L + (long) occupancyBits.length * 8L + (long) localBoxes.length * 88L;
    }

    @Override
    public String toString() {
        return "BlockSliceCollider[block=(" + blockX + "," + blockY + "," + blockZ
                + "), n=" + cellsPerBlock + ", occupied=" + occupiedCount
                + ", boxes=" + localBoxes.length + "]";
    }
}
