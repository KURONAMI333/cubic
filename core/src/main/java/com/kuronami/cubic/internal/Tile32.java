package com.kuronami.cubic.internal;

/**
 * Internal mutable {@code 32x32x32} sparse voxel tile with bitset occupancy tracking.
 *
 * <p>Cell indexing uses 5-bit packing: {@code (ly << 10) | (lz << 5) | lx}.
 */
public final class Tile32 {
    public static final int SIZE = 32;
    public static final int MASK = 31;
    public static final int SHIFT = 5;
    public static final int VOLUME = 32768;
    public static final int BITSET_WORDS = 512;
    public static final long ESTIMATED_BYTES = (VOLUME * 4L) + (BITSET_WORDS * 8L) + 96L;

    final int[] cells = new int[VOLUME];
    final long[] occupancyBits = new long[BITSET_WORDS];

    int tileX;
    int tileY;
    int tileZ;
    int occupiedCount;

    int minLx = SIZE;
    int maxLx = -1;
    int minLy = SIZE;
    int maxLy = -1;
    int minLz = SIZE;
    int maxLz = -1;
    boolean boundsDirty;

    int activeListIndex = -1;

    public static int cellIndex(int lx, int ly, int lz) {
        return (ly << 10) | (lz << 5) | lx;
    }

    public void reset(int tx, int ty, int tz) {
        clearCells();
        this.tileX = tx;
        this.tileY = ty;
        this.tileZ = tz;
        this.activeListIndex = -1;
    }

    public void clearCells() {
        if (occupiedCount > 0) {
            for (int w = 0; w < BITSET_WORDS; w++) {
                long bits = occupancyBits[w];
                if (bits != 0L) {
                    occupancyBits[w] = 0L;
                    int base = w << 6;
                    while (bits != 0L) {
                        int idx = base + Long.numberOfTrailingZeros(bits);
                        cells[idx] = 0;
                        bits &= bits - 1L;
                    }
                }
            }
            occupiedCount = 0;
        }
        minLx = SIZE;
        maxLx = -1;
        minLy = SIZE;
        maxLy = -1;
        minLz = SIZE;
        maxLz = -1;
        boundsDirty = false;
    }

    /**
     * Sets a non-zero packed voxel value. Returns {@code true} if the cell transitioned from empty
     * to occupied.
     */
    public boolean set(int lx, int ly, int lz, int packedColor) {
        int idx = (ly << 10) | (lz << 5) | lx;
        int prev = cells[idx];
        cells[idx] = packedColor;
        if (prev == 0) {
            occupancyBits[idx >>> 6] |= (1L << (idx & 63));
            occupiedCount++;
            if (!boundsDirty) {
                if (lx < minLx) minLx = lx;
                if (lx > maxLx) maxLx = lx;
                if (ly < minLy) minLy = ly;
                if (ly > maxLy) maxLy = ly;
                if (lz < minLz) minLz = lz;
                if (lz > maxLz) maxLz = lz;
            }
            return true;
        }
        return false;
    }

    /**
     * Clears a voxel cell. Returns {@code true} if the cell transitioned from occupied to empty.
     */
    public boolean clear(int lx, int ly, int lz) {
        int idx = (ly << 10) | (lz << 5) | lx;
        if (cells[idx] == 0) {
            return false;
        }
        cells[idx] = 0;
        occupancyBits[idx >>> 6] &= ~(1L << (idx & 63));
        occupiedCount--;
        if (occupiedCount == 0) {
            minLx = SIZE;
            maxLx = -1;
            minLy = SIZE;
            maxLy = -1;
            minLz = SIZE;
            maxLz = -1;
            boundsDirty = false;
        } else if (!boundsDirty
                && (lx == minLx || lx == maxLx || ly == minLy || ly == maxLy || lz == minLz || lz == maxLz)) {
            boundsDirty = true;
        }
        return true;
    }

    public int get(int lx, int ly, int lz) {
        return cells[(ly << 10) | (lz << 5) | lx];
    }

    public boolean has(int lx, int ly, int lz) {
        return cells[(ly << 10) | (lz << 5) | lx] != 0;
    }

    public int tileX() {
        return tileX;
    }

    public int tileY() {
        return tileY;
    }

    public int tileZ() {
        return tileZ;
    }

    public int occupiedCount() {
        return occupiedCount;
    }

    public long[] occupancyBits() {
        return occupancyBits;
    }

    public void ensureBounds() {
        if (!boundsDirty || occupiedCount == 0) {
            return;
        }
        int nMinX = SIZE;
        int nMaxX = -1;
        int nMinY = SIZE;
        int nMaxY = -1;
        int nMinZ = SIZE;
        int nMaxZ = -1;

        for (int w = 0; w < BITSET_WORDS; w++) {
            long bits = occupancyBits[w];
            if (bits == 0L) {
                continue;
            }
            int base = w << 6;
            while (bits != 0L) {
                int idx = base + Long.numberOfTrailingZeros(bits);
                int lx = idx & 31;
                int lz = (idx >>> 5) & 31;
                int ly = idx >>> 10;
                if (lx < nMinX) nMinX = lx;
                if (lx > nMaxX) nMaxX = lx;
                if (ly < nMinY) nMinY = ly;
                if (ly > nMaxY) nMaxY = ly;
                if (lz < nMinZ) nMinZ = lz;
                if (lz > nMaxZ) nMaxZ = lz;
                bits &= bits - 1L;
            }
        }
        minLx = nMinX;
        maxLx = nMaxX;
        minLy = nMinY;
        maxLy = nMaxY;
        minLz = nMinZ;
        maxLz = nMaxZ;
        boundsDirty = false;
    }
}
