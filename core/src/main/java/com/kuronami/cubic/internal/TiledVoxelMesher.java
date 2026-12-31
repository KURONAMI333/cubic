package com.kuronami.cubic.internal;

import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelBounds;
import com.kuronami.cubic.api.voxel.VoxelColor;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Greedy voxel mesher operating per {@code 32x32x32} tile with full cross-tile boundary culling
 * and optional simultaneous shadow-silhouette greedy merging.
 */
public final class TiledVoxelMesher {
    private static final VoxelTile[] EMPTY_TILES = new VoxelTile[0];

    private final int[] colorMask = new int[1024];
    private final int[] shadowMask = new int[1024];
    private final QuadBuffer colorBuf = new QuadBuffer();
    private final QuadBuffer shadowBuf = new QuadBuffer();
    private final ArrayList<VoxelTile> outColorTiles = new ArrayList<>();
    private final ArrayList<VoxelTile> outShadowTiles = new ArrayList<>();

    public VoxelFrame mesh(SparseTiledGrid grid, GridSpec spec, long occupancyHash, boolean buildShadow) {
        return mesh(grid, spec, occupancyHash, grid.computeGeometryHash(spec), buildShadow);
    }

    public VoxelFrame mesh(
            SparseTiledGrid grid, GridSpec spec, long occupancyHash, long geometryHash, boolean buildShadow) {
        if (grid.isEmpty()) {
            return VoxelFrame.EMPTY;
        }

        outColorTiles.clear();
        outShadowTiles.clear();

        double cellSize = spec.cellSizeDouble();
        List<Tile32> tiles = grid.getSortedTiles();

        for (int i = 0, n = tiles.size(); i < n; i++) {
            Tile32 tile = tiles.get(i);
            if (tile.occupiedCount == 0) {
                continue;
            }
            tile.ensureBounds();
            meshTile(grid, tile, cellSize, buildShadow);
        }

        VoxelBounds bounds = grid.computeBounds(spec);
        VoxelTile[] colorArr = outColorTiles.isEmpty()
                ? EMPTY_TILES
                : outColorTiles.toArray(new VoxelTile[0]);
        VoxelTile[] shadowArr = (!buildShadow || outShadowTiles.isEmpty())
                ? EMPTY_TILES
                : outShadowTiles.toArray(new VoxelTile[0]);

        return new VoxelFrame(spec, occupancyHash, geometryHash, colorArr, shadowArr, bounds, grid.occupiedVoxelCount());
    }

    private void meshTile(SparseTiledGrid grid, Tile32 tile, double cellSize, boolean buildShadow) {
        int tx = tile.tileX;
        int ty = tile.tileY;
        int tz = tile.tileZ;

        Tile32 nPosX = grid.getTile(tx + 1, ty, tz);
        Tile32 nNegX = grid.getTile(tx - 1, ty, tz);
        Tile32 nPosY = grid.getTile(tx, ty + 1, tz);
        Tile32 nNegY = grid.getTile(tx, ty - 1, tz);
        Tile32 nPosZ = grid.getTile(tx, ty, tz + 1);
        Tile32 nNegZ = grid.getTile(tx, ty, tz - 1);

        int[] cells = tile.cells;
        int[] nPosXCells = nPosX != null ? nPosX.cells : null;
        int[] nNegXCells = nNegX != null ? nNegX.cells : null;
        int[] nPosYCells = nPosY != null ? nPosY.cells : null;
        int[] nNegYCells = nNegY != null ? nNegY.cells : null;
        int[] nPosZCells = nPosZ != null ? nPosZ.cells : null;
        int[] nNegZCells = nNegZ != null ? nNegZ.cells : null;

        long baseVx = (long) tx << 5;
        long baseVy = (long) ty << 5;
        long baseVz = (long) tz << 5;

        int minLx = tile.minLx;
        int maxLx = tile.maxLx;
        int minLy = tile.minLy;
        int maxLy = tile.maxLy;
        int minLz = tile.minLz;
        int maxLz = tile.maxLz;

        colorBuf.reset();
        shadowBuf.reset();

        // Dir 0 (+X): u = lz, v = ly
        for (int lx = minLx; lx <= maxLx; lx++) {
            boolean any = false;
            boolean atEdge = (lx == 31);
            for (int ly = minLy; ly <= maxLy; ly++) {
                int yShift = ly << 10;
                int vRow = ly << 5;
                for (int lz = minLz; lz <= maxLz; lz++) {
                    int idx = yShift | (lz << 5) | lx;
                    int c = cells[idx];
                    if (c == 0) {
                        continue;
                    }
                    boolean occluded = atEdge
                            ? (nPosXCells != null && nPosXCells[yShift | (lz << 5)] != 0)
                            : (cells[idx + 1] != 0);
                    if (!occluded) {
                        int mIdx = vRow | lz;
                        colorMask[mIdx] = c;
                        if (buildShadow) {
                            shadowMask[mIdx] = VoxelColor.SHADOW_SILHOUETTE;
                        }
                        any = true;
                    }
                }
            }
            if (any) {
                greedyMerge(colorMask, colorBuf, VoxelTile.FACE_POS_X, lx, minLz, maxLz, minLy, maxLy, baseVx, baseVy, baseVz, cellSize);
                if (buildShadow) {
                    greedyMerge(shadowMask, shadowBuf, VoxelTile.FACE_POS_X, lx, minLz, maxLz, minLy, maxLy, baseVx, baseVy, baseVz, cellSize);
                }
            }
        }

        // Dir 1 (-X): u = lz, v = ly
        for (int lx = minLx; lx <= maxLx; lx++) {
            boolean any = false;
            boolean atEdge = (lx == 0);
            for (int ly = minLy; ly <= maxLy; ly++) {
                int yShift = ly << 10;
                int vRow = ly << 5;
                for (int lz = minLz; lz <= maxLz; lz++) {
                    int idx = yShift | (lz << 5) | lx;
                    int c = cells[idx];
                    if (c == 0) {
                        continue;
                    }
                    boolean occluded = atEdge
                            ? (nNegXCells != null && nNegXCells[yShift | (lz << 5) | 31] != 0)
                            : (cells[idx - 1] != 0);
                    if (!occluded) {
                        int mIdx = vRow | lz;
                        colorMask[mIdx] = c;
                        if (buildShadow) {
                            shadowMask[mIdx] = VoxelColor.SHADOW_SILHOUETTE;
                        }
                        any = true;
                    }
                }
            }
            if (any) {
                greedyMerge(colorMask, colorBuf, VoxelTile.FACE_NEG_X, lx, minLz, maxLz, minLy, maxLy, baseVx, baseVy, baseVz, cellSize);
                if (buildShadow) {
                    greedyMerge(shadowMask, shadowBuf, VoxelTile.FACE_NEG_X, lx, minLz, maxLz, minLy, maxLy, baseVx, baseVy, baseVz, cellSize);
                }
            }
        }

        // Dir 2 (+Y): u = lx, v = lz
        for (int ly = minLy; ly <= maxLy; ly++) {
            boolean any = false;
            boolean atEdge = (ly == 31);
            int yShift = ly << 10;
            for (int lz = minLz; lz <= maxLz; lz++) {
                int zShift = lz << 5;
                for (int lx = minLx; lx <= maxLx; lx++) {
                    int idx = yShift | zShift | lx;
                    int c = cells[idx];
                    if (c == 0) {
                        continue;
                    }
                    boolean occluded = atEdge
                            ? (nPosYCells != null && nPosYCells[zShift | lx] != 0)
                            : (cells[idx + 1024] != 0);
                    if (!occluded) {
                        int mIdx = zShift | lx;
                        colorMask[mIdx] = c;
                        if (buildShadow) {
                            shadowMask[mIdx] = VoxelColor.SHADOW_SILHOUETTE;
                        }
                        any = true;
                    }
                }
            }
            if (any) {
                greedyMerge(colorMask, colorBuf, VoxelTile.FACE_POS_Y, ly, minLx, maxLx, minLz, maxLz, baseVx, baseVy, baseVz, cellSize);
                if (buildShadow) {
                    greedyMerge(shadowMask, shadowBuf, VoxelTile.FACE_POS_Y, ly, minLx, maxLx, minLz, maxLz, baseVx, baseVy, baseVz, cellSize);
                }
            }
        }

        // Dir 3 (-Y): u = lx, v = lz
        for (int ly = minLy; ly <= maxLy; ly++) {
            boolean any = false;
            boolean atEdge = (ly == 0);
            int yShift = ly << 10;
            for (int lz = minLz; lz <= maxLz; lz++) {
                int zShift = lz << 5;
                for (int lx = minLx; lx <= maxLx; lx++) {
                    int idx = yShift | zShift | lx;
                    int c = cells[idx];
                    if (c == 0) {
                        continue;
                    }
                    boolean occluded = atEdge
                            ? (nNegYCells != null && nNegYCells[(31 << 10) | zShift | lx] != 0)
                            : (cells[idx - 1024] != 0);
                    if (!occluded) {
                        int mIdx = zShift | lx;
                        colorMask[mIdx] = c;
                        if (buildShadow) {
                            shadowMask[mIdx] = VoxelColor.SHADOW_SILHOUETTE;
                        }
                        any = true;
                    }
                }
            }
            if (any) {
                greedyMerge(colorMask, colorBuf, VoxelTile.FACE_NEG_Y, ly, minLx, maxLx, minLz, maxLz, baseVx, baseVy, baseVz, cellSize);
                if (buildShadow) {
                    greedyMerge(shadowMask, shadowBuf, VoxelTile.FACE_NEG_Y, ly, minLx, maxLx, minLz, maxLz, baseVx, baseVy, baseVz, cellSize);
                }
            }
        }

        // Dir 4 (+Z): u = lx, v = ly
        for (int lz = minLz; lz <= maxLz; lz++) {
            boolean any = false;
            boolean atEdge = (lz == 31);
            int zShift = lz << 5;
            for (int ly = minLy; ly <= maxLy; ly++) {
                int yShift = ly << 10;
                int vRow = ly << 5;
                for (int lx = minLx; lx <= maxLx; lx++) {
                    int idx = yShift | zShift | lx;
                    int c = cells[idx];
                    if (c == 0) {
                        continue;
                    }
                    boolean occluded = atEdge
                            ? (nPosZCells != null && nPosZCells[yShift | lx] != 0)
                            : (cells[idx + 32] != 0);
                    if (!occluded) {
                        int mIdx = vRow | lx;
                        colorMask[mIdx] = c;
                        if (buildShadow) {
                            shadowMask[mIdx] = VoxelColor.SHADOW_SILHOUETTE;
                        }
                        any = true;
                    }
                }
            }
            if (any) {
                greedyMerge(colorMask, colorBuf, VoxelTile.FACE_POS_Z, lz, minLx, maxLx, minLy, maxLy, baseVx, baseVy, baseVz, cellSize);
                if (buildShadow) {
                    greedyMerge(shadowMask, shadowBuf, VoxelTile.FACE_POS_Z, lz, minLx, maxLx, minLy, maxLy, baseVx, baseVy, baseVz, cellSize);
                }
            }
        }

        // Dir 5 (-Z): u = lx, v = ly
        for (int lz = minLz; lz <= maxLz; lz++) {
            boolean any = false;
            boolean atEdge = (lz == 0);
            int zShift = lz << 5;
            for (int ly = minLy; ly <= maxLy; ly++) {
                int yShift = ly << 10;
                int vRow = ly << 5;
                for (int lx = minLx; lx <= maxLx; lx++) {
                    int idx = yShift | zShift | lx;
                    int c = cells[idx];
                    if (c == 0) {
                        continue;
                    }
                    boolean occluded = atEdge
                            ? (nNegZCells != null && nNegZCells[yShift | (31 << 5) | lx] != 0)
                            : (cells[idx - 32] != 0);
                    if (!occluded) {
                        int mIdx = vRow | lx;
                        colorMask[mIdx] = c;
                        if (buildShadow) {
                            shadowMask[mIdx] = VoxelColor.SHADOW_SILHOUETTE;
                        }
                        any = true;
                    }
                }
            }
            if (any) {
                greedyMerge(colorMask, colorBuf, VoxelTile.FACE_NEG_Z, lz, minLx, maxLx, minLy, maxLy, baseVx, baseVy, baseVz, cellSize);
                if (buildShadow) {
                    greedyMerge(shadowMask, shadowBuf, VoxelTile.FACE_NEG_Z, lz, minLx, maxLx, minLy, maxLy, baseVx, baseVy, baseVz, cellSize);
                }
            }
        }

        float centerX = (float) ((baseVx + (minLx + maxLx + 1) * 0.5) * cellSize);
        float centerY = (float) ((baseVy + (minLy + maxLy + 1) * 0.5) * cellSize);
        float centerZ = (float) ((baseVz + (minLz + maxLz + 1) * 0.5) * cellSize);

        if (colorBuf.count > 0) {
            outColorTiles.add(new VoxelTile(
                    tx, ty, tz, colorBuf.count, colorBuf.positions, colorBuf.colors, colorBuf.faceDirs,
                    centerX, centerY, centerZ));
        }
        if (buildShadow && shadowBuf.count > 0) {
            outShadowTiles.add(new VoxelTile(
                    tx, ty, tz, shadowBuf.count, shadowBuf.positions, shadowBuf.colors, shadowBuf.faceDirs,
                    centerX, centerY, centerZ));
        }
    }

    private static void greedyMerge(
            int[] mask,
            QuadBuffer out,
            int dir,
            int slice,
            int minU,
            int maxU,
            int minV,
            int maxV,
            long baseVx,
            long baseVy,
            long baseVz,
            double cellSize) {
        int endU = maxU + 1;
        int endV = maxV + 1;
        for (int v = minV; v < endV; v++) {
            int rowOffset = v << 5;
            for (int u = minU; u < endU; ) {
                int c = mask[rowOffset + u];
                if (c == 0) {
                    u++;
                    continue;
                }
                int w = 1;
                while (u + w < endU && mask[rowOffset + u + w] == c) {
                    w++;
                }
                int h = 1;
                expandV:
                while (v + h < endV) {
                    int nextRow = (v + h) << 5;
                    for (int du = 0; du < w; du++) {
                        if (mask[nextRow + u + du] != c) {
                            break expandV;
                        }
                    }
                    h++;
                }
                for (int dv = 0; dv < h; dv++) {
                    int clearRow = (v + dv) << 5;
                    for (int du = 0; du < w; du++) {
                        mask[clearRow + u + du] = 0;
                    }
                }
                emitQuad(out, dir, slice, u, u + w, v, v + h, c, baseVx, baseVy, baseVz, cellSize);
                u += w;
            }
        }
    }

    private static void emitQuad(
            QuadBuffer out,
            int dir,
            int slice,
            int u0,
            int u1,
            int v0,
            int v1,
            int color,
            long baseVx,
            long baseVy,
            long baseVz,
            double cellSize) {
        switch (dir) {
            case VoxelTile.FACE_POS_X -> {
                float x = (float) ((baseVx + slice + 1L) * cellSize);
                float za = (float) ((baseVz + u0) * cellSize);
                float zb = (float) ((baseVz + u1) * cellSize);
                float ya = (float) ((baseVy + v0) * cellSize);
                float yb = (float) ((baseVy + v1) * cellSize);
                out.addQuad(
                        x, ya, zb,
                        x, ya, za,
                        x, yb, za,
                        x, yb, zb,
                        color, (byte) dir);
            }
            case VoxelTile.FACE_NEG_X -> {
                float x = (float) ((baseVx + slice) * cellSize);
                float za = (float) ((baseVz + u0) * cellSize);
                float zb = (float) ((baseVz + u1) * cellSize);
                float ya = (float) ((baseVy + v0) * cellSize);
                float yb = (float) ((baseVy + v1) * cellSize);
                out.addQuad(
                        x, ya, za,
                        x, ya, zb,
                        x, yb, zb,
                        x, yb, za,
                        color, (byte) dir);
            }
            case VoxelTile.FACE_POS_Y -> {
                float y = (float) ((baseVy + slice + 1L) * cellSize);
                float xa = (float) ((baseVx + u0) * cellSize);
                float xb = (float) ((baseVx + u1) * cellSize);
                float za = (float) ((baseVz + v0) * cellSize);
                float zb = (float) ((baseVz + v1) * cellSize);
                out.addQuad(
                        xa, y, za,
                        xa, y, zb,
                        xb, y, zb,
                        xb, y, za,
                        color, (byte) dir);
            }
            case VoxelTile.FACE_NEG_Y -> {
                float y = (float) ((baseVy + slice) * cellSize);
                float xa = (float) ((baseVx + u0) * cellSize);
                float xb = (float) ((baseVx + u1) * cellSize);
                float za = (float) ((baseVz + v0) * cellSize);
                float zb = (float) ((baseVz + v1) * cellSize);
                out.addQuad(
                        xa, y, za,
                        xb, y, za,
                        xb, y, zb,
                        xa, y, zb,
                        color, (byte) dir);
            }
            case VoxelTile.FACE_POS_Z -> {
                float z = (float) ((baseVz + slice + 1L) * cellSize);
                float xa = (float) ((baseVx + u0) * cellSize);
                float xb = (float) ((baseVx + u1) * cellSize);
                float ya = (float) ((baseVy + v0) * cellSize);
                float yb = (float) ((baseVy + v1) * cellSize);
                out.addQuad(
                        xa, ya, z,
                        xb, ya, z,
                        xb, yb, z,
                        xa, yb, z,
                        color, (byte) dir);
            }
            case VoxelTile.FACE_NEG_Z -> {
                float z = (float) ((baseVz + slice) * cellSize);
                float xa = (float) ((baseVx + u0) * cellSize);
                float xb = (float) ((baseVx + u1) * cellSize);
                float ya = (float) ((baseVy + v0) * cellSize);
                float yb = (float) ((baseVy + v1) * cellSize);
                out.addQuad(
                        xb, ya, z,
                        xa, ya, z,
                        xa, yb, z,
                        xb, yb, z,
                        color, (byte) dir);
            }
            default -> throw new IllegalStateException("Unexpected face direction: " + dir);
        }
    }

    private static final class QuadBuffer {
        float[] positions = new float[256 * 12];
        int[] colors = new int[256];
        byte[] faceDirs = new byte[256];
        int count;

        void reset() {
            count = 0;
        }

        void addQuad(
                float x0, float y0, float z0,
                float x1, float y1, float z1,
                float x2, float y2, float z2,
                float x3, float y3, float z3,
                int color, byte dir) {
            int idx = count;
            if (idx >= colors.length) {
                int newCap = colors.length << 1;
                positions = Arrays.copyOf(positions, newCap * 12);
                colors = Arrays.copyOf(colors, newCap);
                faceDirs = Arrays.copyOf(faceDirs, newCap);
            }
            int p = idx * 12;
            positions[p] = x0;
            positions[p + 1] = y0;
            positions[p + 2] = z0;
            positions[p + 3] = x1;
            positions[p + 4] = y1;
            positions[p + 5] = z1;
            positions[p + 6] = x2;
            positions[p + 7] = y2;
            positions[p + 8] = z2;
            positions[p + 9] = x3;
            positions[p + 10] = y3;
            positions[p + 11] = z3;
            colors[idx] = color;
            faceDirs[idx] = dir;
            count = idx + 1;
        }
    }
}
