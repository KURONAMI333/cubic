package com.kuronami.cubic.internal.collision;

import com.kuronami.cubic.api.collision.BlockSliceCollider;
import com.kuronami.cubic.api.collision.Box3d;
import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelBounds;
import com.kuronami.cubic.internal.SparseTiledGrid;
import com.kuronami.cubic.internal.Tile32;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds an immutable {@link VoxelCollider} directly from a {@link SparseTiledGrid}: extracts
 * per-block bitset slices, runs 3D greedy box merging within each block, and merges face-aligned
 * boxes across neighboring blocks.
 */
public final class VoxelColliderBuilder {
    private static final int MIN_PACKED_BLOCK = -(1 << 20);
    private static final int MAX_PACKED_BLOCK = (1 << 20) - 1;
    private static final long COORD_MASK = 0x1FFFFFL;

    private static final Comparator<SliceAccum> SLICE_ORDER = (a, b) -> {
        int c = Integer.compare(a.bx, b.bx);
        if (c != 0) return c;
        c = Integer.compare(a.by, b.by);
        if (c != 0) return c;
        return Integer.compare(a.bz, b.bz);
    };

    private static final class BlockKey {
        final int bx;
        final int by;
        final int bz;

        BlockKey(int bx, int by, int bz) {
            this.bx = bx;
            this.by = by;
            this.bz = bz;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof BlockKey o)) return false;
            return bx == o.bx && by == o.by && bz == o.bz;
        }

        @Override
        public int hashCode() {
            int h = bx;
            h = 31 * h + by;
            h = 31 * h + bz;
            return h;
        }
    }

    private static final class SliceAccum {
        final int bx;
        final int by;
        final int bz;
        final long[] bits;
        int occupied;

        SliceAccum(int bx, int by, int bz, int words) {
            this.bx = bx;
            this.by = by;
            this.bz = bz;
            this.bits = new long[words];
        }
    }

    private static final class MutableVoxelBox {
        int minVx;
        int minVy;
        int minVz;
        int maxVx;
        int maxVy;
        int maxVz;

        MutableVoxelBox(int minVx, int minVy, int minVz, int maxVx, int maxVy, int maxVz) {
            this.minVx = minVx;
            this.minVy = minVy;
            this.minVz = minVz;
            this.maxVx = maxVx;
            this.maxVy = maxVy;
            this.maxVz = maxVz;
        }
    }

    private long[] scratchRemBits = new long[512];

    public VoxelCollider build(SparseTiledGrid grid, GridSpec spec, long geometryHash) {
        if (grid.isEmpty()) {
            return VoxelCollider.EMPTY;
        }

        int n = spec.cellsPerBlock();
        int volume = n * n * n;
        int words = (volume + 63) >>> 6;
        double cellSize = spec.cellSizeDouble();

        boolean pow2 = (n & (n - 1)) == 0;
        int shift = pow2 ? Integer.numberOfTrailingZeros(n) : 0;
        int mask = n - 1;

        Map<Long, SliceAccum> packedSlices = new HashMap<>();
        Map<BlockKey, SliceAccum> overflowSlices = null;
        ArrayList<SliceAccum> sliceList = new ArrayList<>();

        SliceAccum lastSlice = null;
        int lastBx = Integer.MIN_VALUE;
        int lastBy = Integer.MIN_VALUE;
        int lastBz = Integer.MIN_VALUE;

        List<Tile32> tiles = grid.getSortedTiles();
        for (int i = 0, tileCount = tiles.size(); i < tileCount; i++) {
            Tile32 tile = tiles.get(i);
            if (tile.occupiedCount() == 0) {
                continue;
            }
            int baseVx = tile.tileX() << 5;
            int baseVy = tile.tileY() << 5;
            int baseVz = tile.tileZ() << 5;
            long[] tileBits = tile.occupancyBits();

            for (int w = 0; w < Tile32.BITSET_WORDS; w++) {
                long bits = tileBits[w];
                if (bits == 0L) {
                    continue;
                }
                int wordBase = w << 6;
                while (bits != 0L) {
                    int idx = wordBase + Long.numberOfTrailingZeros(bits);
                    bits &= bits - 1L;

                    int vx = baseVx + (idx & 31);
                    int vz = baseVz + ((idx >>> 5) & 31);
                    int vy = baseVy + (idx >>> 10);

                    int bx;
                    int by;
                    int bz;
                    int lx;
                    int ly;
                    int lz;
                    if (pow2) {
                        bx = vx >> shift;
                        by = vy >> shift;
                        bz = vz >> shift;
                        lx = vx & mask;
                        ly = vy & mask;
                        lz = vz & mask;
                    } else {
                        bx = Math.floorDiv(vx, n);
                        by = Math.floorDiv(vy, n);
                        bz = Math.floorDiv(vz, n);
                        lx = vx - bx * n;
                        ly = vy - by * n;
                        lz = vz - bz * n;
                    }

                    SliceAccum accum;
                    if (lastSlice != null && lastBx == bx && lastBy == by && lastBz == bz) {
                        accum = lastSlice;
                    } else {
                        if (isPackable(bx, by, bz)) {
                            long key = packBlockKey(bx, by, bz);
                            accum = packedSlices.get(key);
                            if (accum == null) {
                                accum = new SliceAccum(bx, by, bz, words);
                                packedSlices.put(key, accum);
                                sliceList.add(accum);
                            }
                        } else {
                            if (overflowSlices == null) {
                                overflowSlices = new HashMap<>();
                            }
                            BlockKey key = new BlockKey(bx, by, bz);
                            accum = overflowSlices.get(key);
                            if (accum == null) {
                                accum = new SliceAccum(bx, by, bz, words);
                                overflowSlices.put(key, accum);
                                sliceList.add(accum);
                            }
                        }
                        lastSlice = accum;
                        lastBx = bx;
                        lastBy = by;
                        lastBz = bz;
                    }

                    int bIdx = (ly * n + lz) * n + lx;
                    long bitMask = 1L << (bIdx & 63);
                    int wordIdx = bIdx >>> 6;
                    if ((accum.bits[wordIdx] & bitMask) == 0L) {
                        accum.bits[wordIdx] |= bitMask;
                        accum.occupied++;
                    }
                }
            }
        }

        sliceList.sort(SLICE_ORDER);

        BlockSliceCollider[] blockSlices = new BlockSliceCollider[sliceList.size()];
        ArrayList<MutableVoxelBox> worldBoxes = new ArrayList<>(sliceList.size() * 2);
        ArrayList<Box3d> localBoxScratch = new ArrayList<>();

        for (int i = 0, sc = sliceList.size(); i < sc; i++) {
            SliceAccum s = sliceList.get(i);
            localBoxScratch.clear();

            if (s.occupied == volume) {
                // Fast path: full block produces a single [0, 1]^3 box.
                localBoxScratch.add(Box3d.ofVoxels(0, 0, 0, n - 1, n - 1, n - 1, cellSize));
                int wvx = s.bx * n;
                int wvy = s.by * n;
                int wvz = s.bz * n;
                worldBoxes.add(new MutableVoxelBox(wvx, wvy, wvz, wvx + n - 1, wvy + n - 1, wvz + n - 1));
            } else {
                greedyMergeBlock(s, n, words, cellSize, localBoxScratch, worldBoxes);
            }

            blockSlices[i] = new BlockSliceCollider(
                    s.bx, s.by, s.bz, n, s.bits, s.occupied,
                    localBoxScratch.toArray(new Box3d[0]));
        }

        List<MutableVoxelBox> merged = mergeCrossBlockBoxes(worldBoxes);
        Box3d[] finalBoxes = new Box3d[merged.size()];
        for (int i = 0; i < finalBoxes.length; i++) {
            MutableVoxelBox b = merged.get(i);
            finalBoxes[i] = Box3d.ofVoxels(b.minVx, b.minVy, b.minVz, b.maxVx, b.maxVy, b.maxVz, cellSize);
        }

        VoxelBounds bounds = grid.computeBounds(spec);
        return new VoxelCollider(spec, geometryHash, bounds, grid.occupiedVoxelCount(), finalBoxes, blockSlices);
    }

    private void greedyMergeBlock(
            SliceAccum slice,
            int n,
            int words,
            double cellSize,
            ArrayList<Box3d> localOut,
            ArrayList<MutableVoxelBox> worldOut) {
        if (scratchRemBits.length < words) {
            scratchRemBits = new long[words];
        }
        System.arraycopy(slice.bits, 0, scratchRemBits, 0, words);
        long[] rem = scratchRemBits;

        int baseVx = slice.bx * n;
        int baseVy = slice.by * n;
        int baseVz = slice.bz * n;

        for (int ly = 0; ly < n; ly++) {
            for (int lz = 0; lz < n; lz++) {
                int rowBase = (ly * n + lz) * n;
                for (int lx = 0; lx < n; ) {
                    int idx = rowBase + lx;
                    if ((rem[idx >>> 6] & (1L << (idx & 63))) == 0L) {
                        lx++;
                        continue;
                    }

                    // Expand along +X
                    int w = 1;
                    while (lx + w < n) {
                        int nIdx = rowBase + lx + w;
                        if ((rem[nIdx >>> 6] & (1L << (nIdx & 63))) == 0L) {
                            break;
                        }
                        w++;
                    }

                    // Expand along +Z
                    int d = 1;
                    expandZ:
                    while (lz + d < n) {
                        int zRowBase = (ly * n + (lz + d)) * n + lx;
                        for (int dx = 0; dx < w; dx++) {
                            int nIdx = zRowBase + dx;
                            if ((rem[nIdx >>> 6] & (1L << (nIdx & 63))) == 0L) {
                                break expandZ;
                            }
                        }
                        d++;
                    }

                    // Expand along +Y
                    int h = 1;
                    expandY:
                    while (ly + h < n) {
                        int yPlane = (ly + h) * n;
                        for (int dz = 0; dz < d; dz++) {
                            int zRowBase = (yPlane + (lz + dz)) * n + lx;
                            for (int dx = 0; dx < w; dx++) {
                                int nIdx = zRowBase + dx;
                                if ((rem[nIdx >>> 6] & (1L << (nIdx & 63))) == 0L) {
                                    break expandY;
                                }
                            }
                        }
                        h++;
                    }

                    // Clear consumed bits
                    for (int dy = 0; dy < h; dy++) {
                        int yPlane = (ly + dy) * n;
                        for (int dz = 0; dz < d; dz++) {
                            int zRowBase = (yPlane + (lz + dz)) * n + lx;
                            for (int dx = 0; dx < w; dx++) {
                                int nIdx = zRowBase + dx;
                                rem[nIdx >>> 6] &= ~(1L << (nIdx & 63));
                            }
                        }
                    }

                    int lx1 = lx + w - 1;
                    int ly1 = ly + h - 1;
                    int lz1 = lz + d - 1;
                    localOut.add(Box3d.ofVoxels(lx, ly, lz, lx1, ly1, lz1, cellSize));
                    worldOut.add(new MutableVoxelBox(
                            baseVx + lx, baseVy + ly, baseVz + lz,
                            baseVx + lx1, baseVy + ly1, baseVz + lz1));

                    lx += w;
                }
            }
        }
    }

    /**
     * Merges face-aligned boxes across block boundaries along X, then Z, then Y.
     */
    private static List<MutableVoxelBox> mergeCrossBlockBoxes(List<MutableVoxelBox> input) {
        if (input.size() <= 1) {
            return input;
        }
        List<MutableVoxelBox> cur = mergeAlongX(input);
        cur = mergeAlongZ(cur);
        cur = mergeAlongY(cur);
        return cur;
    }

    private static List<MutableVoxelBox> mergeAlongX(List<MutableVoxelBox> boxes) {
        boxes.sort((a, b) -> {
            int c = Integer.compare(a.minVy, b.minVy);
            if (c != 0) return c;
            c = Integer.compare(a.maxVy, b.maxVy);
            if (c != 0) return c;
            c = Integer.compare(a.minVz, b.minVz);
            if (c != 0) return c;
            c = Integer.compare(a.maxVz, b.maxVz);
            if (c != 0) return c;
            return Integer.compare(a.minVx, b.minVx);
        });
        ArrayList<MutableVoxelBox> out = new ArrayList<>(boxes.size());
        MutableVoxelBox prev = boxes.get(0);
        for (int i = 1, n = boxes.size(); i < n; i++) {
            MutableVoxelBox cur = boxes.get(i);
            if (prev.minVy == cur.minVy && prev.maxVy == cur.maxVy
                    && prev.minVz == cur.minVz && prev.maxVz == cur.maxVz
                    && prev.maxVx + 1 == cur.minVx) {
                prev.maxVx = cur.maxVx;
            } else {
                out.add(prev);
                prev = cur;
            }
        }
        out.add(prev);
        return out;
    }

    private static List<MutableVoxelBox> mergeAlongZ(List<MutableVoxelBox> boxes) {
        boxes.sort((a, b) -> {
            int c = Integer.compare(a.minVx, b.minVx);
            if (c != 0) return c;
            c = Integer.compare(a.maxVx, b.maxVx);
            if (c != 0) return c;
            c = Integer.compare(a.minVy, b.minVy);
            if (c != 0) return c;
            c = Integer.compare(a.maxVy, b.maxVy);
            if (c != 0) return c;
            return Integer.compare(a.minVz, b.minVz);
        });
        ArrayList<MutableVoxelBox> out = new ArrayList<>(boxes.size());
        MutableVoxelBox prev = boxes.get(0);
        for (int i = 1, n = boxes.size(); i < n; i++) {
            MutableVoxelBox cur = boxes.get(i);
            if (prev.minVx == cur.minVx && prev.maxVx == cur.maxVx
                    && prev.minVy == cur.minVy && prev.maxVy == cur.maxVy
                    && prev.maxVz + 1 == cur.minVz) {
                prev.maxVz = cur.maxVz;
            } else {
                out.add(prev);
                prev = cur;
            }
        }
        out.add(prev);
        return out;
    }

    private static List<MutableVoxelBox> mergeAlongY(List<MutableVoxelBox> boxes) {
        boxes.sort((a, b) -> {
            int c = Integer.compare(a.minVx, b.minVx);
            if (c != 0) return c;
            c = Integer.compare(a.maxVx, b.maxVx);
            if (c != 0) return c;
            c = Integer.compare(a.minVz, b.minVz);
            if (c != 0) return c;
            c = Integer.compare(a.maxVz, b.maxVz);
            if (c != 0) return c;
            return Integer.compare(a.minVy, b.minVy);
        });
        ArrayList<MutableVoxelBox> out = new ArrayList<>(boxes.size());
        MutableVoxelBox prev = boxes.get(0);
        for (int i = 1, n = boxes.size(); i < n; i++) {
            MutableVoxelBox cur = boxes.get(i);
            if (prev.minVx == cur.minVx && prev.maxVx == cur.maxVx
                    && prev.minVz == cur.minVz && prev.maxVz == cur.maxVz
                    && prev.maxVy + 1 == cur.minVy) {
                prev.maxVy = cur.maxVy;
            } else {
                out.add(prev);
                prev = cur;
            }
        }
        out.add(prev);
        return out;
    }

    private static boolean isPackable(int bx, int by, int bz) {
        return bx >= MIN_PACKED_BLOCK && bx <= MAX_PACKED_BLOCK
                && by >= MIN_PACKED_BLOCK && by <= MAX_PACKED_BLOCK
                && bz >= MIN_PACKED_BLOCK && bz <= MAX_PACKED_BLOCK;
    }

    private static long packBlockKey(int bx, int by, int bz) {
        return (((long) bx & COORD_MASK) << 42)
                | (((long) by & COORD_MASK) << 21)
                | ((long) bz & COORD_MASK);
    }
}
