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

    /**
     * Translates an existing {@link VoxelCollider} by an exact integer voxel delta without
     * re-rasterizing geometry, while preserving 64-bit {@code geometryHash} parity with
     * {@link SparseTiledGrid#computeGeometryHash(GridSpec)}.
     */
    public static VoxelCollider translate(VoxelCollider base, int shiftVx, int shiftVy, int shiftVz) {
        if (base.isEmpty() || (shiftVx == 0 && shiftVy == 0 && shiftVz == 0)) {
            return base;
        }
        GridSpec spec = base.spec();
        int n = spec.cellsPerBlock();
        double cellSize = spec.cellSizeDouble();
        int volume = n * n * n;
        int words = (volume + 63) >>> 6;

        // 1. Shift bounds
        VoxelBounds oldB = base.bounds();
        VoxelBounds newBounds = VoxelBounds.of(
                oldB.minVx() + shiftVx,
                oldB.minVy() + shiftVy,
                oldB.minVz() + shiftVz,
                oldB.maxVx() + shiftVx,
                oldB.maxVy() + shiftVy,
                oldB.maxVz() + shiftVz,
                cellSize);

        // 2. Shift 3D greedy-merged boxes directly (O(boxCount))
        int boxCount = base.boxCount();
        Box3d[] newBoxes = new Box3d[boxCount];
        double dxBlocks = shiftVx * cellSize;
        double dyBlocks = shiftVy * cellSize;
        double dzBlocks = shiftVz * cellSize;
        for (int i = 0; i < boxCount; i++) {
            Box3d b = base.box(i);
            if (b.hasVoxelCoords()) {
                newBoxes[i] = Box3d.ofVoxels(
                        b.minVx() + shiftVx, b.minVy() + shiftVy, b.minVz() + shiftVz,
                        b.maxVx() + shiftVx, b.maxVy() + shiftVy, b.maxVz() + shiftVz,
                        cellSize);
            } else {
                newBoxes[i] = b.offset(dxBlocks, dyBlocks, dzBlocks);
            }
        }

        // 3. Shift per-block slices
        BlockSliceCollider[] newSlices;
        if (shiftVx % n == 0 && shiftVy % n == 0 && shiftVz % n == 0) {
            // Fast path: exact whole-block shift preserves per-block bitsets and local boxes verbatim
            int dbx = shiftVx / n;
            int dby = shiftVy / n;
            int dbz = shiftVz / n;
            int sc = base.blockSliceCount();
            newSlices = new BlockSliceCollider[sc];
            for (int i = 0; i < sc; i++) {
                BlockSliceCollider s = base.blockSlice(i);
                Box3d[] localArr = new Box3d[s.boxCount()];
                for (int j = 0; j < localArr.length; j++) {
                    localArr[j] = s.box(j);
                }
                newSlices[i] = new BlockSliceCollider(
                        s.blockX() + dbx, s.blockY() + dby, s.blockZ() + dbz,
                        n, s.copyOccupancyBits(), s.occupiedCount(), localArr);
            }
        } else {
            // General sub-block crossing re-slice from existing bitsets (no re-rasterization)
            newSlices = resliceShiftedBlocks(base, n, volume, words, cellSize, shiftVx, shiftVy, shiftVz);
        }

        // 4. Compute exact 32^3-tile canonical geometryHash matching SparseTiledGrid.computeGeometryHash
        long newGeomHash = computeCanonicalGeometryHashFromSlices(newSlices, spec, base.occupiedVoxelCount());
        return new VoxelCollider(spec, newGeomHash, newBounds, base.occupiedVoxelCount(), newBoxes, newSlices);
    }

    private static BlockSliceCollider[] resliceShiftedBlocks(
            VoxelCollider base,
            int n,
            int volume,
            int words,
            double cellSize,
            int shiftVx,
            int shiftVy,
            int shiftVz) {
        boolean pow2 = (n & (n - 1)) == 0;
        int shift = pow2 ? Integer.numberOfTrailingZeros(n) : 0;
        int mask = n - 1;
        int nn = n * n;

        Map<Long, SliceAccum> packedSlices = new HashMap<>();
        Map<BlockKey, SliceAccum> overflowSlices = null;
        ArrayList<SliceAccum> sliceList = new ArrayList<>(base.blockSliceCount() * 2);

        SliceAccum lastSlice = null;
        int lastBx = Integer.MIN_VALUE;
        int lastBy = Integer.MIN_VALUE;
        int lastBz = Integer.MIN_VALUE;

        for (int si = 0, sc = base.blockSliceCount(); si < sc; si++) {
            BlockSliceCollider src = base.blockSlice(si);
            int baseVx = src.blockX() * n + shiftVx;
            int baseVy = src.blockY() * n + shiftVy;
            int baseVz = src.blockZ() * n + shiftVz;
            int wCount = src.bitWordCount();

            for (int w = 0; w < wCount; w++) {
                long bits = src.bitWord(w);
                if (bits == 0L) {
                    continue;
                }
                int wordBase = w << 6;
                while (bits != 0L) {
                    int idx = wordBase + Long.numberOfTrailingZeros(bits);
                    bits &= bits - 1L;

                    int ly0 = idx / nn;
                    int rem = idx - ly0 * nn;
                    int lz0 = rem / n;
                    int lx0 = rem - lz0 * n;

                    int vx = baseVx + lx0;
                    int vy = baseVy + ly0;
                    int vz = baseVz + lz0;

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

        BlockSliceCollider[] out = new BlockSliceCollider[sliceList.size()];
        long[] remScratch = new long[words];
        ArrayList<Box3d> localScratch = new ArrayList<>();
        for (int i = 0, sc = sliceList.size(); i < sc; i++) {
            SliceAccum s = sliceList.get(i);
            localScratch.clear();
            if (s.occupied == volume) {
                localScratch.add(Box3d.ofVoxels(0, 0, 0, n - 1, n - 1, n - 1, cellSize));
            } else {
                greedyMergeLocalOnly(s.bits, remScratch, n, words, cellSize, localScratch);
            }
            out[i] = new BlockSliceCollider(
                    s.bx, s.by, s.bz, n, s.bits, s.occupied,
                    localScratch.toArray(new Box3d[0]));
        }
        return out;
    }

    private static void greedyMergeLocalOnly(
            long[] bits,
            long[] rem,
            int n,
            int words,
            double cellSize,
            ArrayList<Box3d> localOut) {
        System.arraycopy(bits, 0, rem, 0, words);
        for (int ly = 0; ly < n; ly++) {
            for (int lz = 0; lz < n; lz++) {
                int rowBase = (ly * n + lz) * n;
                for (int lx = 0; lx < n; ) {
                    int idx = rowBase + lx;
                    if ((rem[idx >>> 6] & (1L << (idx & 63))) == 0L) {
                        lx++;
                        continue;
                    }
                    int w = 1;
                    while (lx + w < n) {
                        int nIdx = rowBase + lx + w;
                        if ((rem[nIdx >>> 6] & (1L << (nIdx & 63))) == 0L) {
                            break;
                        }
                        w++;
                    }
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
                    localOut.add(Box3d.ofVoxels(lx, ly, lz, lx + w - 1, ly + h - 1, lz + d - 1, cellSize));
                    lx += w;
                }
            }
        }
    }

    private static final class TileBitsAccum {
        final int tx;
        final int ty;
        final int tz;
        final long[] bits = new long[Tile32.BITSET_WORDS];
        int occupied;

        TileBitsAccum(int tx, int ty, int tz) {
            this.tx = tx;
            this.ty = ty;
            this.tz = tz;
        }
    }

    private static long computeCanonicalGeometryHashFromSlices(
            BlockSliceCollider[] slices, GridSpec spec, int totalOccupied) {
        int n = spec.cellsPerBlock();
        int nn = n * n;

        Map<Long, TileBitsAccum> packedTiles = new HashMap<>();
        Map<BlockKey, TileBitsAccum> overflowTiles = null;
        ArrayList<TileBitsAccum> tileList = new ArrayList<>();

        TileBitsAccum lastTile = null;
        int lastTx = Integer.MIN_VALUE;
        int lastTy = Integer.MIN_VALUE;
        int lastTz = Integer.MIN_VALUE;

        for (BlockSliceCollider s : slices) {
            int baseVx = s.blockX() * n;
            int baseVy = s.blockY() * n;
            int baseVz = s.blockZ() * n;
            int wCount = s.bitWordCount();
            for (int w = 0; w < wCount; w++) {
                long bits = s.bitWord(w);
                if (bits == 0L) {
                    continue;
                }
                int wordBase = w << 6;
                while (bits != 0L) {
                    int idx = wordBase + Long.numberOfTrailingZeros(bits);
                    bits &= bits - 1L;

                    int ly = idx / nn;
                    int rem = idx - ly * nn;
                    int lz = rem / n;
                    int lx = rem - lz * n;

                    int vx = baseVx + lx;
                    int vy = baseVy + ly;
                    int vz = baseVz + lz;

                    int tx = vx >> 5;
                    int ty = vy >> 5;
                    int tz = vz >> 5;

                    TileBitsAccum tile;
                    if (lastTile != null && lastTx == tx && lastTy == ty && lastTz == tz) {
                        tile = lastTile;
                    } else {
                        if (isPackable(tx, ty, tz)) {
                            long key = packBlockKey(tx, ty, tz);
                            tile = packedTiles.get(key);
                            if (tile == null) {
                                tile = new TileBitsAccum(tx, ty, tz);
                                packedTiles.put(key, tile);
                                tileList.add(tile);
                            }
                        } else {
                            if (overflowTiles == null) {
                                overflowTiles = new HashMap<>();
                            }
                            BlockKey key = new BlockKey(tx, ty, tz);
                            tile = overflowTiles.get(key);
                            if (tile == null) {
                                tile = new TileBitsAccum(tx, ty, tz);
                                overflowTiles.put(key, tile);
                                tileList.add(tile);
                            }
                        }
                        lastTile = tile;
                        lastTx = tx;
                        lastTy = ty;
                        lastTz = tz;
                    }

                    int tIdx = ((vy & 31) << 10) | ((vz & 31) << 5) | (vx & 31);
                    long tMask = 1L << (tIdx & 63);
                    int tWord = tIdx >>> 6;
                    if ((tile.bits[tWord] & tMask) == 0L) {
                        tile.bits[tWord] |= tMask;
                        tile.occupied++;
                    }
                }
            }
        }

        tileList.sort((a, b) -> {
            int c = Integer.compare(a.tx, b.tx);
            if (c != 0) return c;
            c = Integer.compare(a.ty, b.ty);
            if (c != 0) return c;
            return Integer.compare(a.tz, b.tz);
        });

        long h = SparseTiledGrid.fnvOffsetBasis();
        h = SparseTiledGrid.mixHashInt(h, spec.cellsPerBlock());
        h = SparseTiledGrid.mixHashInt(h, spec.fillMode().ordinal());
        h = SparseTiledGrid.mixHashInt(h, tileList.size());
        h = SparseTiledGrid.mixHashInt(h, totalOccupied);

        for (int i = 0, tc = tileList.size(); i < tc; i++) {
            TileBitsAccum tile = tileList.get(i);
            h = SparseTiledGrid.mixHashInt(h, tile.tx);
            h = SparseTiledGrid.mixHashInt(h, tile.ty);
            h = SparseTiledGrid.mixHashInt(h, tile.tz);
            h = SparseTiledGrid.mixHashInt(h, tile.occupied);

            long[] bitsArr = tile.bits;
            for (int w = 0; w < Tile32.BITSET_WORDS; w++) {
                long bits = bitsArr[w];
                if (bits == 0L) {
                    continue;
                }
                h = SparseTiledGrid.mixHashInt(h, w);
                h = SparseTiledGrid.mixHashInt(h, (int) bits);
                h = SparseTiledGrid.mixHashInt(h, (int) (bits >>> 32));
            }
        }
        return SparseTiledGrid.finalizeHash(h);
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
