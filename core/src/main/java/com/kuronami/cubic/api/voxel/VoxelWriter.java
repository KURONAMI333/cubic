package com.kuronami.cubic.api.voxel;

/**
 * Scoped voxel drawing interface provided exclusively inside {@code GridBaker.bakeCustom(...)}.
 * Invoking any method after the bake callback returns throws {@link IllegalStateException}.
 */
public interface VoxelWriter {
    GridSpec spec();

    void setVoxel(int vx, int vy, int vz, int packedColor);

    void clearVoxel(int vx, int vy, int vz);

    int getVoxel(int vx, int vy, int vz);

    boolean hasVoxel(int vx, int vy, int vz);

    VoxelBounds currentBounds();

    void drawLine(double x0, double y0, double z0, double x1, double y1, double z1, int packedColor);

    void drawPolyline(double[] points, int pointCount, int[] colorPattern, int patternRepeatVoxels);

    void drawQuad(
            double x00, double y00, double z00,
            double x10, double y10, double z10,
            double x01, double y01, double z01,
            double x11, double y11, double z11,
            VoxelTexture tex,
            double u0, double v0, double u1, double v1);

    void drawClothGrid(double[] positions, int cols, int rows, VoxelTexture texture);

    void drawClothGrid(double[] positions, int cols, int rows, VoxelTexture texture, VoxelCoordFilter filter);

    void drawBox(
            double cx, double cy, double cz,
            double[] rotMat3x3,
            double sizeX, double sizeY, double sizeZ,
            VoxelTexture sideTex, VoxelTexture topTex, boolean detectEmissive);

    void drawBox(
            double cx, double cy, double cz,
            double qx, double qy, double qz, double qw,
            double sizeX, double sizeY, double sizeZ,
            VoxelTexture sideTex, VoxelTexture topTex, boolean detectEmissive);
}
