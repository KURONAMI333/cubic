package com.kuronami.cubic.internal;

import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelBounds;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;

/**
 * Unlimited-coordinate sparse 3D grid backed by {@code 32x32x32} {@link Tile32} blocks.
 *
 * <p>Coordinates within {@code [-1,048,576, 1,048,575]} tiles per axis (over +/-33 million voxels)
 * use a zero-boxing open-addressing {@code long}-keyed hash table. Coordinates beyond that range
 * transparently spill into an overflow map so no voxel is ever silently dropped.
 */
public final class SparseTiledGrid {
    private static final int MIN_PACKED_TILE = -(1 << 20);
    private static final int MAX_PACKED_TILE = (1 << 20) - 1;
    private static final long COORD_MASK = 0x1FFFFFL;

    private static final long EMPTY_KEY = -1L;
    private static final long TOMBSTONE_KEY = -2L;

    private static final long FNV_OFFSET_BASIS = 0xcbf29ce484222325L;
    private static final long FNV_PRIME = 0x100000001b3L;

    private static final Comparator<Tile32> TILE_ORDER = (a, b) -> {
        int c = Integer.compare(a.tileX, b.tileX);
        if (c != 0) return c;
        c = Integer.compare(a.tileY, b.tileY);
        if (c != 0) return c;
        return Integer.compare(a.tileZ, b.tileZ);
    };

    private static final class TileKey {
        final int tx;
        final int ty;
        final int tz;

        TileKey(int tx, int ty, int tz) {
            this.tx = tx;
            this.ty = ty;
            this.tz = tz;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) return true;
            if (!(obj instanceof TileKey o)) return false;
            return tx == o.tx && ty == o.ty && tz == o.tz;
        }

        @Override
        public int hashCode() {
            int h = tx;
            h = 31 * h + ty;
            h = 31 * h + tz;
            return h;
        }
    }

    private final TilePool pool;
    private final ArrayList<Tile32> activeTiles = new ArrayList<>();
    private final ArrayList<Tile32> sortedScratch = new ArrayList<>();

    private long[] tableKeys;
    private Tile32[] tableVals;
    private int tableMask;
    private int tableSize;
    private int tableTombstones;
    private HashMap<TileKey, Tile32> overflowMap;

    private int totalOccupied;

    private Tile32 lastTile;
    private int lastTx;
    private int lastTy;
    private int lastTz;

    public SparseTiledGrid(TilePool pool) {
        this.pool = Objects.requireNonNull(pool, "pool");
        initTable(32);
    }

    private void initTable(int capacity) {
        this.tableKeys = new long[capacity];
        this.tableVals = new Tile32[capacity];
        Arrays.fill(this.tableKeys, EMPTY_KEY);
        this.tableMask = capacity - 1;
        this.tableSize = 0;
        this.tableTombstones = 0;
    }

    public void clear() {
        for (int i = 0, n = activeTiles.size(); i < n; i++) {
            pool.release(activeTiles.get(i));
        }
        activeTiles.clear();
        sortedScratch.clear();
        if (tableSize > 0 || tableTombstones > 0) {
            Arrays.fill(tableKeys, EMPTY_KEY);
            Arrays.fill(tableVals, null);
            tableSize = 0;
            tableTombstones = 0;
        }
        if (overflowMap != null && !overflowMap.isEmpty()) {
            overflowMap.clear();
        }
        totalOccupied = 0;
        lastTile = null;
    }

    public boolean isEmpty() {
        return totalOccupied == 0;
    }

    public int occupiedVoxelCount() {
        return totalOccupied;
    }

    public int tileCount() {
        return activeTiles.size();
    }

    public long estimatedMemoryBytes() {
        long tileBytes = (long) activeTiles.size() * Tile32.ESTIMATED_BYTES;
        long tableBytes = (long) tableKeys.length * 12L;
        return tileBytes + tableBytes;
    }

    public void setVoxel(int vx, int vy, int vz, int packedColor) {
        if (packedColor == 0) {
            clearVoxel(vx, vy, vz);
            return;
        }
        int tx = Math.floorDiv(vx, 32);
        int ty = Math.floorDiv(vy, 32);
        int tz = Math.floorDiv(vz, 32);
        Tile32 tile = getOrCreateTile(tx, ty, tz);
        if (tile.set(vx & 31, vy & 31, vz & 31, packedColor)) {
            totalOccupied++;
        }
    }

    public void clearVoxel(int vx, int vy, int vz) {
        int tx = Math.floorDiv(vx, 32);
        int ty = Math.floorDiv(vy, 32);
        int tz = Math.floorDiv(vz, 32);
        Tile32 tile = getTile(tx, ty, tz);
        if (tile == null) {
            return;
        }
        if (tile.clear(vx & 31, vy & 31, vz & 31)) {
            totalOccupied--;
            if (tile.occupiedCount == 0) {
                removeTile(tile);
            }
        }
    }

    public int getVoxel(int vx, int vy, int vz) {
        int tx = Math.floorDiv(vx, 32);
        int ty = Math.floorDiv(vy, 32);
        int tz = Math.floorDiv(vz, 32);
        Tile32 tile = getTile(tx, ty, tz);
        return tile != null ? tile.get(vx & 31, vy & 31, vz & 31) : 0;
    }

    public boolean hasVoxel(int vx, int vy, int vz) {
        return getVoxel(vx, vy, vz) != 0;
    }

    public Tile32 getTile(int tx, int ty, int tz) {
        if (lastTile != null && lastTx == tx && lastTy == ty && lastTz == tz) {
            return lastTile;
        }
        Tile32 found;
        if (isPackable(tx, ty, tz)) {
            found = tableGet(packKey(tx, ty, tz));
        } else {
            found = overflowMap != null ? overflowMap.get(new TileKey(tx, ty, tz)) : null;
        }
        if (found != null) {
            lastTile = found;
            lastTx = tx;
            lastTy = ty;
            lastTz = tz;
        }
        return found;
    }

    public List<Tile32> getSortedTiles() {
        sortedScratch.clear();
        sortedScratch.addAll(activeTiles);
        sortedScratch.sort(TILE_ORDER);
        return sortedScratch;
    }

    public VoxelBounds computeBounds(GridSpec spec) {
        if (totalOccupied == 0) {
            return VoxelBounds.EMPTY;
        }
        int minVx = Integer.MAX_VALUE;
        int minVy = Integer.MAX_VALUE;
        int minVz = Integer.MAX_VALUE;
        int maxVx = Integer.MIN_VALUE;
        int maxVy = Integer.MIN_VALUE;
        int maxVz = Integer.MIN_VALUE;

        for (int i = 0, n = activeTiles.size(); i < n; i++) {
            Tile32 t = activeTiles.get(i);
            if (t.occupiedCount == 0) {
                continue;
            }
            t.ensureBounds();
            int bx = t.tileX << 5;
            int by = t.tileY << 5;
            int bz = t.tileZ << 5;
            int tMinX = bx + t.minLx;
            int tMaxX = bx + t.maxLx;
            int tMinY = by + t.minLy;
            int tMaxY = by + t.maxLy;
            int tMinZ = bz + t.minLz;
            int tMaxZ = bz + t.maxLz;
            if (tMinX < minVx) minVx = tMinX;
            if (tMaxX > maxVx) maxVx = tMaxX;
            if (tMinY < minVy) minVy = tMinY;
            if (tMaxY > maxVy) maxVy = tMaxY;
            if (tMinZ < minVz) minVz = tMinZ;
            if (tMaxZ > maxVz) maxVz = tMaxZ;
        }

        if (minVx > maxVx) {
            return VoxelBounds.EMPTY;
        }
        return VoxelBounds.of(minVx, minVy, minVz, maxVx, maxVy, maxVz, spec.cellSizeDouble());
    }

    /**
     * Computes a deterministic 64-bit canonical hash independent of voxel insertion order.
     */
    public long computeCanonicalHash(GridSpec spec) {
        List<Tile32> sorted = getSortedTiles();
        long h = FNV_OFFSET_BASIS;
        h = mixInt(h, spec.cellsPerBlock());
        h = mixInt(h, spec.fillMode().ordinal());
        h = mixInt(h, sorted.size());
        h = mixInt(h, totalOccupied);

        for (int i = 0, n = sorted.size(); i < n; i++) {
            Tile32 tile = sorted.get(i);
            h = mixInt(h, tile.tileX);
            h = mixInt(h, tile.tileY);
            h = mixInt(h, tile.tileZ);
            h = mixInt(h, tile.occupiedCount);

            long[] bitsArr = tile.occupancyBits;
            int[] cells = tile.cells;
            for (int w = 0; w < Tile32.BITSET_WORDS; w++) {
                long bits = bitsArr[w];
                if (bits == 0L) {
                    continue;
                }
                int base = w << 6;
                while (bits != 0L) {
                    int idx = base + Long.numberOfTrailingZeros(bits);
                    h = mixInt(h, idx);
                    h = mixInt(h, cells[idx]);
                    bits &= bits - 1L;
                }
            }
        }
        return splitmix64(h);
    }

    /**
     * Computes a deterministic 64-bit hash of pure voxel occupancy geometry, completely independent
     * of voxel color, emissive flags, and insertion order.
     */
    public long computeGeometryHash(GridSpec spec) {
        List<Tile32> sorted = getSortedTiles();
        long h = FNV_OFFSET_BASIS;
        h = mixInt(h, spec.cellsPerBlock());
        h = mixInt(h, spec.fillMode().ordinal());
        h = mixInt(h, sorted.size());
        h = mixInt(h, totalOccupied);

        for (int i = 0, n = sorted.size(); i < n; i++) {
            Tile32 tile = sorted.get(i);
            h = mixInt(h, tile.tileX);
            h = mixInt(h, tile.tileY);
            h = mixInt(h, tile.tileZ);
            h = mixInt(h, tile.occupiedCount);

            long[] bitsArr = tile.occupancyBits;
            for (int w = 0; w < Tile32.BITSET_WORDS; w++) {
                long bits = bitsArr[w];
                if (bits == 0L) {
                    continue;
                }
                h = mixInt(h, w);
                h = mixInt(h, (int) bits);
                h = mixInt(h, (int) (bits >>> 32));
            }
        }
        return splitmix64(h);
    }

    private Tile32 getOrCreateTile(int tx, int ty, int tz) {
        if (lastTile != null && lastTx == tx && lastTy == ty && lastTz == tz) {
            return lastTile;
        }
        Tile32 tile;
        if (isPackable(tx, ty, tz)) {
            long key = packKey(tx, ty, tz);
            tile = tableGet(key);
            if (tile == null) {
                tile = pool.acquire(tx, ty, tz);
                tablePut(key, tile);
                tile.activeListIndex = activeTiles.size();
                activeTiles.add(tile);
            }
        } else {
            if (overflowMap == null) {
                overflowMap = new HashMap<>();
            }
            TileKey key = new TileKey(tx, ty, tz);
            tile = overflowMap.get(key);
            if (tile == null) {
                tile = pool.acquire(tx, ty, tz);
                overflowMap.put(key, tile);
                tile.activeListIndex = activeTiles.size();
                activeTiles.add(tile);
            }
        }
        lastTile = tile;
        lastTx = tx;
        lastTy = ty;
        lastTz = tz;
        return tile;
    }

    private void removeTile(Tile32 tile) {
        if (lastTile == tile) {
            lastTile = null;
        }
        if (isPackable(tile.tileX, tile.tileY, tile.tileZ)) {
            tableRemove(packKey(tile.tileX, tile.tileY, tile.tileZ));
        } else if (overflowMap != null) {
            overflowMap.remove(new TileKey(tile.tileX, tile.tileY, tile.tileZ));
        }
        int idx = tile.activeListIndex;
        int lastIdx = activeTiles.size() - 1;
        if (idx >= 0 && idx <= lastIdx) {
            if (idx != lastIdx) {
                Tile32 moved = activeTiles.get(lastIdx);
                activeTiles.set(idx, moved);
                moved.activeListIndex = idx;
            }
            activeTiles.remove(lastIdx);
        }
        pool.release(tile);
    }

    private static boolean isPackable(int tx, int ty, int tz) {
        return tx >= MIN_PACKED_TILE && tx <= MAX_PACKED_TILE
                && ty >= MIN_PACKED_TILE && ty <= MAX_PACKED_TILE
                && tz >= MIN_PACKED_TILE && tz <= MAX_PACKED_TILE;
    }

    private static long packKey(int tx, int ty, int tz) {
        return (((long) tx & COORD_MASK) << 42)
                | (((long) ty & COORD_MASK) << 21)
                | ((long) tz & COORD_MASK);
    }

    private Tile32 tableGet(long key) {
        int slot = (int) splitmix64(key) & tableMask;
        while (true) {
            long k = tableKeys[slot];
            if (k == key) {
                return tableVals[slot];
            }
            if (k == EMPTY_KEY) {
                return null;
            }
            slot = (slot + 1) & tableMask;
        }
    }

    private void tablePut(long key, Tile32 value) {
        if ((tableSize + tableTombstones + 1) * 2 > tableKeys.length) {
            int newCap = (tableSize * 4 < tableKeys.length) ? tableKeys.length : tableKeys.length << 1;
            rehash(newCap);
        }
        int slot = (int) splitmix64(key) & tableMask;
        int firstTombstone = -1;
        while (true) {
            long k = tableKeys[slot];
            if (k == EMPTY_KEY) {
                int target = firstTombstone >= 0 ? firstTombstone : slot;
                if (firstTombstone >= 0) {
                    tableTombstones--;
                }
                tableKeys[target] = key;
                tableVals[target] = value;
                tableSize++;
                return;
            }
            if (k == key) {
                tableVals[slot] = value;
                return;
            }
            if (k == TOMBSTONE_KEY && firstTombstone < 0) {
                firstTombstone = slot;
            }
            slot = (slot + 1) & tableMask;
        }
    }

    private void tableRemove(long key) {
        int slot = (int) splitmix64(key) & tableMask;
        while (true) {
            long k = tableKeys[slot];
            if (k == key) {
                tableKeys[slot] = TOMBSTONE_KEY;
                tableVals[slot] = null;
                tableSize--;
                tableTombstones++;
                return;
            }
            if (k == EMPTY_KEY) {
                return;
            }
            slot = (slot + 1) & tableMask;
        }
    }

    private void rehash(int newCapacity) {
        long[] oldKeys = tableKeys;
        Tile32[] oldVals = tableVals;
        initTable(newCapacity);
        for (int i = 0; i < oldKeys.length; i++) {
            long k = oldKeys[i];
            if (k >= 0L) {
                int slot = (int) splitmix64(k) & tableMask;
                while (tableKeys[slot] != EMPTY_KEY) {
                    slot = (slot + 1) & tableMask;
                }
                tableKeys[slot] = k;
                tableVals[slot] = oldVals[i];
                tableSize++;
            }
        }
    }

    public static long mixHashInt(long hash, int value) {
        return mixInt(hash, value);
    }

    public static long finalizeHash(long hash) {
        return splitmix64(hash);
    }

    public static long fnvOffsetBasis() {
        return FNV_OFFSET_BASIS;
    }

    private static long mixInt(long hash, int value) {
        long h = (hash ^ (value & 0xFFFFFFFFL)) * FNV_PRIME;
        return h ^ (h >>> 29);
    }

    private static long splitmix64(long z) {
        z += 0x9e3779b97f4a7c15L;
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }
}
