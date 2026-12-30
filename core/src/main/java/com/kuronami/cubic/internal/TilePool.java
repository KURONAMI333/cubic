package com.kuronami.cubic.internal;

import java.util.ArrayDeque;

/**
 * Instance-owned pool of reusable {@link Tile32} instances. Never uses static or shared state.
 */
public final class TilePool {
    private static final int DEFAULT_MAX_POOLED = 32;

    private final ArrayDeque<Tile32> pool = new ArrayDeque<>();
    private final int maxPooled;

    public TilePool() {
        this(DEFAULT_MAX_POOLED);
    }

    public TilePool(int maxPooled) {
        if (maxPooled < 0) {
            throw new IllegalArgumentException("maxPooled must be non-negative: " + maxPooled);
        }
        this.maxPooled = maxPooled;
    }

    public Tile32 acquire(int tx, int ty, int tz) {
        Tile32 tile = pool.pollLast();
        if (tile == null) {
            tile = new Tile32();
        }
        tile.reset(tx, ty, tz);
        return tile;
    }

    public void release(Tile32 tile) {
        if (tile == null) {
            return;
        }
        tile.clearCells();
        tile.activeListIndex = -1;
        if (pool.size() < maxPooled) {
            pool.addLast(tile);
        }
    }

    public void trim(int maxRetained) {
        if (maxRetained < 0) {
            throw new IllegalArgumentException("maxRetained must be non-negative: " + maxRetained);
        }
        while (pool.size() > maxRetained) {
            pool.pollLast();
        }
    }

    public int pooledCount() {
        return pool.size();
    }
}
