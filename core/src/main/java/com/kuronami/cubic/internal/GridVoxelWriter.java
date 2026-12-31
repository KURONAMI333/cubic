package com.kuronami.cubic.internal;

import com.kuronami.cubic.api.rig.BoxUvLayout;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelBounds;
import com.kuronami.cubic.api.voxel.VoxelColor;
import com.kuronami.cubic.api.voxel.VoxelCoordFilter;
import com.kuronami.cubic.api.voxel.VoxelTexture;
import com.kuronami.cubic.api.voxel.VoxelWriter;
import java.util.Objects;

/**
 * Scoped {@link VoxelWriter} backed by a {@link SparseTiledGrid}. Becomes permanently inactive
 * once its enclosing {@code GridBaker.bakeCustom} call finishes.
 */
public final class GridVoxelWriter implements VoxelWriter {
    private static final int MAX_BRIDGE_MANHATTAN = 16;
    private static final double MAX_VOXEL_COORD = 1_000_000.0;
    private static final int MAX_LINE_MANHATTAN = 4096;
    private static final int MAX_QUAD_STEPS = 4096;
    private static final int MAX_CLOTH_DIM = 256;

    private final SparseTiledGrid grid;
    private final GridSpec spec;
    private final double[] quatMatScratch = new double[9];
    private final int[] filterOut = new int[3];
    private boolean active = true;

    public GridVoxelWriter(SparseTiledGrid grid, GridSpec spec) {
        this.grid = Objects.requireNonNull(grid, "grid");
        this.spec = Objects.requireNonNull(spec, "spec");
    }

    public void deactivate() {
        this.active = false;
    }

    private void checkActive() {
        if (!active) {
            throw new IllegalStateException("VoxelWriter cannot be used after bakeCustom has completed");
        }
    }

    @Override
    public GridSpec spec() {
        checkActive();
        return spec;
    }

    @Override
    public void setVoxel(int vx, int vy, int vz, int packedColor) {
        checkActive();
        grid.setVoxel(vx, vy, vz, packedColor);
    }

    @Override
    public void clearVoxel(int vx, int vy, int vz) {
        checkActive();
        grid.clearVoxel(vx, vy, vz);
    }

    @Override
    public int getVoxel(int vx, int vy, int vz) {
        checkActive();
        return grid.getVoxel(vx, vy, vz);
    }

    @Override
    public boolean hasVoxel(int vx, int vy, int vz) {
        checkActive();
        return grid.hasVoxel(vx, vy, vz);
    }

    @Override
    public VoxelBounds currentBounds() {
        checkActive();
        return grid.computeBounds(spec);
    }

    @Override
    public void drawLine(double x0, double y0, double z0, double x1, double y1, double z1, int packedColor) {
        checkActive();
        if (!Double.isFinite(x0) || !Double.isFinite(y0) || !Double.isFinite(z0)
                || !Double.isFinite(x1) || !Double.isFinite(y1) || !Double.isFinite(z1)) {
            return;
        }
        int n = spec.cellsPerBlock();
        rasterizeLine6Connected(
                x0 * n, y0 * n, z0 * n,
                x1 * n, y1 * n, z1 * n,
                packedColor | VoxelColor.FLAG_OCCUPIED, null, 1, 0, false);
    }

    @Override
    public void drawPolyline(double[] points, int pointCount, int[] colorPattern, int patternRepeatVoxels) {
        checkActive();
        Objects.requireNonNull(points, "points");
        Objects.requireNonNull(colorPattern, "colorPattern");
        if (pointCount < 0) {
            throw new IllegalArgumentException("pointCount must be non-negative: " + pointCount);
        }
        long requiredLen = (long) pointCount * 3L;
        if (points.length < requiredLen) {
            throw new IllegalArgumentException("points array too small for pointCount=" + pointCount);
        }
        if (colorPattern.length == 0) {
            throw new IllegalArgumentException("colorPattern must not be empty");
        }
        if (pointCount == 0) {
            return;
        }
        int repeat = Math.max(1, patternRepeatVoxels);
        int n = spec.cellsPerBlock();
        if (pointCount == 1) {
            double px = points[0] * n;
            double py = points[1] * n;
            double pz = points[2] * n;
            if (!isWithinVoxelRange(px, py, pz)) {
                return;
            }
            int vx = (int) Math.floor(px);
            int vy = (int) Math.floor(py);
            int vz = (int) Math.floor(pz);
            grid.setVoxel(vx, vy, vz, colorPattern[0] | VoxelColor.FLAG_OCCUPIED);
            return;
        }
        int stepCounter = 0;
        for (int i = 0; i < pointCount - 1; i++) {
            int o0 = i * 3;
            int o1 = o0 + 3;
            stepCounter = rasterizeLine6Connected(
                    points[o0] * n, points[o0 + 1] * n, points[o0 + 2] * n,
                    points[o1] * n, points[o1 + 1] * n, points[o1 + 2] * n,
                    0, colorPattern, repeat, stepCounter, i > 0);
        }
    }

    @Override
    public void drawQuad(
            double x00, double y00, double z00,
            double x10, double y10, double z10,
            double x01, double y01, double z01,
            double x11, double y11, double z11,
            VoxelTexture tex,
            double u0, double v0, double u1, double v1) {
        checkActive();
        Objects.requireNonNull(tex, "tex");
        if (!Double.isFinite(x00) || !Double.isFinite(y00) || !Double.isFinite(z00)
                || !Double.isFinite(x10) || !Double.isFinite(y10) || !Double.isFinite(z10)
                || !Double.isFinite(x01) || !Double.isFinite(y01) || !Double.isFinite(z01)
                || !Double.isFinite(x11) || !Double.isFinite(y11) || !Double.isFinite(z11)
                || !Double.isFinite(u0) || !Double.isFinite(v0)
                || !Double.isFinite(u1) || !Double.isFinite(v1)) {
            return;
        }
        int n = spec.cellsPerBlock();
        if (!isWithinVoxelRange(x00 * n, y00 * n, z00 * n)
                || !isWithinVoxelRange(x10 * n, y10 * n, z10 * n)
                || !isWithinVoxelRange(x01 * n, y01 * n, z01 * n)
                || !isWithinVoxelRange(x11 * n, y11 * n, z11 * n)) {
            return;
        }

        double lenU0 = dist3(x10 - x00, y10 - y00, z10 - z00) * n;
        double lenU1 = dist3(x11 - x01, y11 - y01, z11 - z01) * n;
        double lenV0 = dist3(x01 - x00, y01 - y00, z01 - z00) * n;
        double lenV1 = dist3(x11 - x10, y11 - y10, z11 - z10) * n;

        double maxLenU = Math.max(lenU0, lenU1);
        double maxLenV = Math.max(lenV0, lenV1);
        if (!Double.isFinite(maxLenU) || !Double.isFinite(maxLenV)
                || maxLenU > MAX_QUAD_STEPS || maxLenV > MAX_QUAD_STEPS) {
            return;
        }

        int stepsU = Math.min(MAX_QUAD_STEPS, Math.max(1, (int) Math.ceil(maxLenU)));
        int stepsV = Math.min(MAX_QUAD_STEPS, Math.max(1, (int) Math.ceil(maxLenV)));

        boolean[] prevRowValid = new boolean[stepsU];
        int[] prevRowVx = new int[stepsU];
        int[] prevRowVy = new int[stepsU];
        int[] prevRowVz = new int[stepsU];

        boolean solidEmissive = tex.isSolidEmissive();

        for (int iv = 0; iv < stepsV; iv++) {
            double sv = (iv + 0.5) / stepsV;
            double v = v0 + (v1 - v0) * sv;
            double oneMinusV = 1.0 - sv;

            double lx0 = x00 * oneMinusV + x01 * sv;
            double ly0 = y00 * oneMinusV + y01 * sv;
            double lz0 = z00 * oneMinusV + z01 * sv;
            double lx1 = x10 * oneMinusV + x11 * sv;
            double ly1 = y10 * oneMinusV + y11 * sv;
            double lz1 = z10 * oneMinusV + z11 * sv;

            boolean prevColValid = false;
            int prevColVx = 0;
            int prevColVy = 0;
            int prevColVz = 0;

            for (int iu = 0; iu < stepsU; iu++) {
                double su = (iu + 0.5) / stepsU;
                double u = u0 + (u1 - u0) * su;
                int argb = tex.sampleArgb(u, v);
                if (VoxelTexture.isTransparent(argb)) {
                    prevColValid = false;
                    prevRowValid[iu] = false;
                    continue;
                }

                int packed = VoxelColor.packRgb(argb, solidEmissive);
                double oneMinusU = 1.0 - su;
                double px = (lx0 * oneMinusU + lx1 * su) * n;
                double py = (ly0 * oneMinusU + ly1 * su) * n;
                double pz = (lz0 * oneMinusU + lz1 * su) * n;

                int vx = (int) Math.floor(px);
                int vy = (int) Math.floor(py);
                int vz = (int) Math.floor(pz);
                grid.setVoxel(vx, vy, vz, packed);

                if (prevColValid) {
                    bridge6Connected(prevColVx, prevColVy, prevColVz, vx, vy, vz, packed, null);
                }
                if (prevRowValid[iu]) {
                    bridge6Connected(prevRowVx[iu], prevRowVy[iu], prevRowVz[iu], vx, vy, vz, packed, null);
                }

                prevColValid = true;
                prevColVx = vx;
                prevColVy = vy;
                prevColVz = vz;

                prevRowValid[iu] = true;
                prevRowVx[iu] = vx;
                prevRowVy[iu] = vy;
                prevRowVz[iu] = vz;
            }
        }
    }

    @Override
    public void drawClothGrid(double[] positions, int cols, int rows, VoxelTexture texture) {
        drawClothGrid(positions, cols, rows, texture, null);
    }

    @Override
    public void drawClothGrid(
            double[] positions, int cols, int rows, VoxelTexture texture, VoxelCoordFilter filter) {
        checkActive();
        Objects.requireNonNull(positions, "positions");
        Objects.requireNonNull(texture, "texture");
        if (cols < 2 || rows < 2 || cols > MAX_CLOTH_DIM || rows > MAX_CLOTH_DIM) {
            throw new IllegalArgumentException(
                    "Cloth grid requires cols and rows within [2, " + MAX_CLOTH_DIM + "], got: " + cols + "x" + rows);
        }
        long requiredLen = (long) cols * (long) rows * 3L;
        if (positions.length < requiredLen) {
            throw new IllegalArgumentException("positions array too small for " + cols + "x" + rows + " cloth grid");
        }

        int n = spec.cellsPerBlock();
        for (int i = 0; i < requiredLen; i += 3) {
            if (!isWithinVoxelRange(positions[i] * n, positions[i + 1] * n, positions[i + 2] * n)) {
                return;
            }
        }

        int cellCols = cols - 1;
        int cellRows = rows - 1;

        int[] colSubU = new int[cellCols];
        int[] rowSubV = new int[cellRows];
        long totalSubUL = 0L;

        for (int c = 0; c < cellCols; c++) {
            double maxLenU = 0.0;
            for (int r = 0; r < rows; r++) {
                int i0 = (r * cols + c) * 3;
                int i1 = i0 + 3;
                double d = dist3(
                        positions[i1] - positions[i0],
                        positions[i1 + 1] - positions[i0 + 1],
                        positions[i1 + 2] - positions[i0 + 2]) * n;
                if (d > maxLenU) {
                    maxLenU = d;
                }
            }
            if (!Double.isFinite(maxLenU) || maxLenU > MAX_QUAD_STEPS) {
                return;
            }
            int subU = Math.min(MAX_QUAD_STEPS, Math.max(2, (int) Math.ceil(maxLenU)));
            colSubU[c] = subU;
            totalSubUL += subU;
            if (totalSubUL > MAX_QUAD_STEPS) {
                return;
            }
        }
        int totalSubU = (int) totalSubUL;

        long totalSubVL = 0L;
        for (int r = 0; r < cellRows; r++) {
            double maxLenV = 0.0;
            for (int c = 0; c < cols; c++) {
                int i0 = (r * cols + c) * 3;
                int i1 = ((r + 1) * cols + c) * 3;
                double d = dist3(
                        positions[i1] - positions[i0],
                        positions[i1 + 1] - positions[i0 + 1],
                        positions[i1 + 2] - positions[i0 + 2]) * n;
                if (d > maxLenV) {
                    maxLenV = d;
                }
            }
            if (!Double.isFinite(maxLenV) || maxLenV > MAX_QUAD_STEPS) {
                return;
            }
            int subV = Math.min(MAX_QUAD_STEPS, Math.max(2, (int) Math.ceil(maxLenV)));
            rowSubV[r] = subV;
            totalSubVL += subV;
            if (totalSubVL > MAX_QUAD_STEPS) {
                return;
            }
        }

        boolean[] prevRowValid = new boolean[totalSubU];
        int[] prevRowVx = new int[totalSubU];
        int[] prevRowVy = new int[totalSubU];
        int[] prevRowVz = new int[totalSubU];

        boolean solidEmissive = texture.isSolidEmissive();
        double invCellCols = 1.0 / cellCols;
        double invCellRows = 1.0 / cellRows;

        for (int r = 0; r < cellRows; r++) {
            int subV = rowSubV[r];
            double vStart = r * invCellRows;

            for (int iv = 0; iv < subV; iv++) {
                double sv = (iv + 0.5) / subV;
                double oneMinusV = 1.0 - sv;
                double v = vStart + sv * invCellRows;

                boolean prevColValid = false;
                int prevColVx = 0;
                int prevColVy = 0;
                int prevColVz = 0;
                int gx = 0;

                for (int c = 0; c < cellCols; c++) {
                    int subU = colSubU[c];
                    double uStart = c * invCellCols;

                    int i00 = (r * cols + c) * 3;
                    int i10 = i00 + 3;
                    int i01 = ((r + 1) * cols + c) * 3;
                    int i11 = i01 + 3;

                    double lx0 = positions[i00] * oneMinusV + positions[i01] * sv;
                    double ly0 = positions[i00 + 1] * oneMinusV + positions[i01 + 1] * sv;
                    double lz0 = positions[i00 + 2] * oneMinusV + positions[i01 + 2] * sv;

                    double lx1 = positions[i10] * oneMinusV + positions[i11] * sv;
                    double ly1 = positions[i10 + 1] * oneMinusV + positions[i11 + 1] * sv;
                    double lz1 = positions[i10 + 2] * oneMinusV + positions[i11 + 2] * sv;

                    for (int iu = 0; iu < subU; iu++, gx++) {
                        double su = (iu + 0.5) / subU;
                        double u = uStart + su * invCellCols;
                        int argb = texture.sampleArgb(u, v);
                        if (VoxelTexture.isTransparent(argb)) {
                            prevColValid = false;
                            prevRowValid[gx] = false;
                            continue;
                        }

                        int packed = VoxelColor.packRgb(argb, solidEmissive);
                        double oneMinusU = 1.0 - su;
                        double px = (lx0 * oneMinusU + lx1 * su) * n;
                        double py = (ly0 * oneMinusU + ly1 * su) * n;
                        double pz = (lz0 * oneMinusU + lz1 * su) * n;

                        int vx = (int) Math.floor(px);
                        int vy = (int) Math.floor(py);
                        int vz = (int) Math.floor(pz);

                        if (filter != null) {
                            if (!filter.accept(vx, vy, vz, filterOut)) {
                                prevColValid = false;
                                prevRowValid[gx] = false;
                                continue;
                            }
                            vx = filterOut[0];
                            vy = filterOut[1];
                            vz = filterOut[2];
                        }

                        grid.setVoxel(vx, vy, vz, packed);

                        if (prevColValid) {
                            bridge6Connected(prevColVx, prevColVy, prevColVz, vx, vy, vz, packed, filter);
                        }
                        if (prevRowValid[gx]) {
                            bridge6Connected(prevRowVx[gx], prevRowVy[gx], prevRowVz[gx], vx, vy, vz, packed, filter);
                        }

                        prevColValid = true;
                        prevColVx = vx;
                        prevColVy = vy;
                        prevColVz = vz;

                        prevRowValid[gx] = true;
                        prevRowVx[gx] = vx;
                        prevRowVy[gx] = vy;
                        prevRowVz[gx] = vz;
                    }
                }
            }
        }
    }

    @Override
    public void drawBox(
            double cx, double cy, double cz,
            double[] rotMat3x3,
            double sizeX, double sizeY, double sizeZ,
            VoxelTexture sideTex, VoxelTexture topTex, boolean detectEmissive) {
        checkActive();
        Objects.requireNonNull(sideTex, "sideTex");
        Objects.requireNonNull(topTex, "topTex");
        if (rotMat3x3 != null && rotMat3x3.length < 9) {
            throw new IllegalArgumentException("rotMat3x3 must have length >= 9, got: " + rotMat3x3.length);
        }
        if (!Double.isFinite(cx) || !Double.isFinite(cy) || !Double.isFinite(cz)
                || !Double.isFinite(sizeX) || !Double.isFinite(sizeY) || !Double.isFinite(sizeZ)
                || sizeX <= 0.0 || sizeY <= 0.0 || sizeZ <= 0.0) {
            return;
        }
        if (rotMat3x3 != null) {
            for (int i = 0; i < 9; i++) {
                if (!Double.isFinite(rotMat3x3[i])) {
                    return;
                }
            }
        }
        RigRasterizer.rasterizeBox(
                cx, cy, cz, rotMat3x3, sizeX, sizeY, sizeZ, sideTex, topTex, detectEmissive, spec, grid);
    }

    @Override
    public void drawBox(
            double cx, double cy, double cz,
            double qx, double qy, double qz, double qw,
            double sizeX, double sizeY, double sizeZ,
            VoxelTexture sideTex, VoxelTexture topTex, boolean detectEmissive) {
        checkActive();
        Objects.requireNonNull(sideTex, "sideTex");
        Objects.requireNonNull(topTex, "topTex");
        if (!Double.isFinite(qx) || !Double.isFinite(qy) || !Double.isFinite(qz) || !Double.isFinite(qw)) {
            return;
        }
        RigRasterizer.quatToMat3(qx, qy, qz, qw, quatMatScratch);
        drawBox(cx, cy, cz, quatMatScratch, sizeX, sizeY, sizeZ, sideTex, topTex, detectEmissive);
    }

    @Override
    public void drawBox(
            double cx, double cy, double cz,
            double[] rotMat3x3,
            double sizeX, double sizeY, double sizeZ,
            BoxUvLayout uvLayout, boolean detectEmissive) {
        checkActive();
        Objects.requireNonNull(uvLayout, "uvLayout");
        if (rotMat3x3 != null && rotMat3x3.length < 9) {
            throw new IllegalArgumentException("rotMat3x3 must have length >= 9, got: " + rotMat3x3.length);
        }
        if (!Double.isFinite(cx) || !Double.isFinite(cy) || !Double.isFinite(cz)
                || !Double.isFinite(sizeX) || !Double.isFinite(sizeY) || !Double.isFinite(sizeZ)
                || sizeX <= 0.0 || sizeY <= 0.0 || sizeZ <= 0.0) {
            return;
        }
        if (rotMat3x3 != null) {
            for (int i = 0; i < 9; i++) {
                if (!Double.isFinite(rotMat3x3[i])) {
                    return;
                }
            }
        }
        RigRasterizer.rasterizeBox(
                cx, cy, cz, rotMat3x3, sizeX, sizeY, sizeZ, uvLayout, detectEmissive, spec, grid);
    }

    @Override
    public void drawBox(
            double cx, double cy, double cz,
            double qx, double qy, double qz, double qw,
            double sizeX, double sizeY, double sizeZ,
            BoxUvLayout uvLayout, boolean detectEmissive) {
        checkActive();
        Objects.requireNonNull(uvLayout, "uvLayout");
        if (!Double.isFinite(qx) || !Double.isFinite(qy) || !Double.isFinite(qz) || !Double.isFinite(qw)) {
            return;
        }
        RigRasterizer.quatToMat3(qx, qy, qz, qw, quatMatScratch);
        drawBox(cx, cy, cz, quatMatScratch, sizeX, sizeY, sizeZ, uvLayout, detectEmissive);
    }

    private int rasterizeLine6Connected(
            double sx, double sy, double sz,
            double ex, double ey, double ez,
            int solidColor,
            int[] pattern,
            int repeat,
            int stepCounter,
            boolean skipStartVoxel) {
        if (!isWithinVoxelRange(sx, sy, sz) || !isWithinVoxelRange(ex, ey, ez)) {
            return stepCounter;
        }
        int vx = (int) Math.floor(sx);
        int vy = (int) Math.floor(sy);
        int vz = (int) Math.floor(sz);

        int evx = (int) Math.floor(ex);
        int evy = (int) Math.floor(ey);
        int evz = (int) Math.floor(ez);

        long manhattanL = Math.abs((long) evx - vx) + Math.abs((long) evy - vy) + Math.abs((long) evz - vz);
        if (manhattanL > MAX_LINE_MANHATTAN) {
            return stepCounter;
        }

        if (!skipStartVoxel) {
            int color = (pattern != null ? pattern[(stepCounter / repeat) % pattern.length] : solidColor)
                    | VoxelColor.FLAG_OCCUPIED;
            grid.setVoxel(vx, vy, vz, color);
            stepCounter++;
        }

        if (vx == evx && vy == evy && vz == evz) {
            return stepCounter;
        }

        double dx = ex - sx;
        double dy = ey - sy;
        double dz = ez - sz;

        int stepX = Integer.compare(evx, vx);
        int stepY = Integer.compare(evy, vy);
        int stepZ = Integer.compare(evz, vz);

        double tDeltaX = (stepX != 0 && Math.abs(dx) > 1e-12) ? Math.abs(1.0 / dx) : Double.POSITIVE_INFINITY;
        double tDeltaY = (stepY != 0 && Math.abs(dy) > 1e-12) ? Math.abs(1.0 / dy) : Double.POSITIVE_INFINITY;
        double tDeltaZ = (stepZ != 0 && Math.abs(dz) > 1e-12) ? Math.abs(1.0 / dz) : Double.POSITIVE_INFINITY;

        double tMaxX = computeInitialTMax(vx, evx, sx, dx, stepX);
        double tMaxY = computeInitialTMax(vy, evy, sy, dy, stepY);
        double tMaxZ = computeInitialTMax(vz, evz, sz, dz, stepZ);

        int maxSteps = (int) manhattanL;
        for (int s = 0; s < maxSteps; s++) {
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ && vx != evx) {
                vx += stepX;
                tMaxX = (vx == evx) ? Double.POSITIVE_INFINITY : (tMaxX + tDeltaX);
            } else if (tMaxY <= tMaxZ && vy != evy) {
                vy += stepY;
                tMaxY = (vy == evy) ? Double.POSITIVE_INFINITY : (tMaxY + tDeltaY);
            } else if (vz != evz) {
                vz += stepZ;
                tMaxZ = (vz == evz) ? Double.POSITIVE_INFINITY : (tMaxZ + tDeltaZ);
            } else if (vx != evx) {
                vx += stepX;
                tMaxX = (vx == evx) ? Double.POSITIVE_INFINITY : (tMaxX + tDeltaX);
            } else if (vy != evy) {
                vy += stepY;
                tMaxY = (vy == evy) ? Double.POSITIVE_INFINITY : (tMaxY + tDeltaY);
            } else {
                break;
            }
            int color = (pattern != null ? pattern[(stepCounter / repeat) % pattern.length] : solidColor)
                    | VoxelColor.FLAG_OCCUPIED;
            grid.setVoxel(vx, vy, vz, color);
            stepCounter++;
        }
        return stepCounter;
    }

    private static boolean isWithinVoxelRange(double x, double y, double z) {
        return Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Math.abs(x) <= MAX_VOXEL_COORD
                && Math.abs(y) <= MAX_VOXEL_COORD
                && Math.abs(z) <= MAX_VOXEL_COORD;
    }

    private static double computeInitialTMax(int v, int ev, double start, double delta, int step) {
        if (v == ev || step == 0) {
            return Double.POSITIVE_INFINITY;
        }
        if (Math.abs(delta) <= 1e-12) {
            return 0.0;
        }
        double nextBoundary = step > 0 ? (v + 1.0) : v;
        return (nextBoundary - start) / delta;
    }

    /**
     * Bridges two voxel coordinates with strictly 6-connected face-adjacent intermediate steps
     * whenever their Manhattan distance exceeds 1.
     */
    private void bridge6Connected(
            int x0, int y0, int z0, int x1, int y1, int z1, int packedColor, VoxelCoordFilter filter) {
        int manhattan = Math.abs(x1 - x0) + Math.abs(y1 - y0) + Math.abs(z1 - z0);
        if (manhattan <= 1 || manhattan > MAX_BRIDGE_MANHATTAN) {
            return;
        }
        int cx = x0;
        int cy = y0;
        int cz = z0;
        for (int step = 1; step < manhattan; step++) {
            int dx = x1 - cx;
            int dy = y1 - cy;
            int dz = z1 - cz;
            int ax = Math.abs(dx);
            int ay = Math.abs(dy);
            int az = Math.abs(dz);
            if (ax >= ay && ax >= az) {
                cx += Integer.signum(dx);
            } else if (ay >= az) {
                cy += Integer.signum(dy);
            } else {
                cz += Integer.signum(dz);
            }
            if (filter != null) {
                if (filter.accept(cx, cy, cz, filterOut)) {
                    grid.setVoxel(filterOut[0], filterOut[1], filterOut[2], packedColor);
                }
            } else {
                grid.setVoxel(cx, cy, cz, packedColor);
            }
        }
    }

    private static double dist3(double dx, double dy, double dz) {
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
