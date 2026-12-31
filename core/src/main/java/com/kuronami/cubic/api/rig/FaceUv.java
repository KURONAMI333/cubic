package com.kuronami.cubic.api.rig;

import com.kuronami.cubic.api.voxel.VoxelTexture;
import java.util.Objects;

/**
 * Immutable UV mapping descriptor for a single box face, supporting sub-rectangles,
 * 90-degree clockwise rotations ({@code 0}, {@code 90}, {@code 180}, {@code 270}),
 * per-face textures, and visibility toggling.
 */
public final class FaceUv {
    private static final FaceUv HIDDEN = new FaceUv(null, 0.0, 0.0, 1.0, 1.0, 0, false);

    private final VoxelTexture texture;
    private final double u0;
    private final double v0;
    private final double u1;
    private final double v1;
    private final int rotationDeg;
    private final boolean visible;

    private FaceUv(
            VoxelTexture texture,
            double u0,
            double v0,
            double u1,
            double v1,
            int rotationDeg,
            boolean visible) {
        if (visible && texture == null) {
            throw new NullPointerException("texture");
        }
        if (!Double.isFinite(u0) || !Double.isFinite(v0) || !Double.isFinite(u1) || !Double.isFinite(v1)) {
            throw new IllegalArgumentException("UV coordinates must be finite");
        }
        if (rotationDeg != 0 && rotationDeg != 90 && rotationDeg != 180 && rotationDeg != 270) {
            throw new IllegalArgumentException("rotationDeg must be 0, 90, 180, or 270, got: " + rotationDeg);
        }
        this.texture = texture;
        this.u0 = u0;
        this.v0 = v0;
        this.u1 = u1;
        this.v1 = v1;
        this.rotationDeg = rotationDeg;
        this.visible = visible;
    }

    /**
     * Full-texture face mapping covering {@code [0, 1] x [0, 1]} with 0-degree rotation.
     */
    public static FaceUv of(VoxelTexture texture) {
        return new FaceUv(Objects.requireNonNull(texture, "texture"), 0.0, 0.0, 1.0, 1.0, 0, true);
    }

    /**
     * Normalized sub-rectangle face mapping with 0-degree rotation.
     */
    public static FaceUv of(VoxelTexture texture, double u0, double v0, double u1, double v1) {
        return new FaceUv(Objects.requireNonNull(texture, "texture"), u0, v0, u1, v1, 0, true);
    }

    /**
     * Normalized sub-rectangle face mapping with explicit clockwise rotation ({@code 0/90/180/270}).
     */
    public static FaceUv of(
            VoxelTexture texture, double u0, double v0, double u1, double v1, int rotationDeg) {
        return new FaceUv(Objects.requireNonNull(texture, "texture"), u0, v0, u1, v1, rotationDeg, true);
    }

    /**
     * Texel-space sub-rectangle face mapping converted against {@code texture.width()} and
     * {@code texture.height()} with 0-degree rotation.
     */
    public static FaceUv ofTexels(VoxelTexture texture, double tx0, double ty0, double tx1, double ty1) {
        return ofTexels(texture, tx0, ty0, tx1, ty1, 0);
    }

    /**
     * Texel-space sub-rectangle face mapping converted against {@code texture.width()} and
     * {@code texture.height()} with explicit clockwise rotation ({@code 0/90/180/270}).
     */
    public static FaceUv ofTexels(
            VoxelTexture texture, double tx0, double ty0, double tx1, double ty1, int rotationDeg) {
        Objects.requireNonNull(texture, "texture");
        double invW = 1.0 / texture.width();
        double invH = 1.0 / texture.height();
        return new FaceUv(texture, tx0 * invW, ty0 * invH, tx1 * invW, ty1 * invH, rotationDeg, true);
    }

    /**
     * Returns an invisible face mapping whose voxels are skipped during visual rasterization.
     */
    public static FaceUv hidden() {
        return HIDDEN;
    }

    public VoxelTexture texture() {
        return texture;
    }

    public double u0() {
        return u0;
    }

    public double v0() {
        return v0;
    }

    public double u1() {
        return u1;
    }

    public double v1() {
        return v1;
    }

    public int rotationDeg() {
        return rotationDeg;
    }

    public boolean visible() {
        return visible;
    }

    /**
     * Samples the face texture at local face UV coordinates {@code (faceU01, faceV01)} in
     * {@code [0, 1]^2}, applying {@link #rotationDeg()} clockwise before interpolating across
     * {@code [u0, u1] x [v0, v1]}. Returns {@code 0} when {@link #visible()} is {@code false}.
     */
    public int sampleArgb(double faceU01, double faceV01) {
        if (!visible) {
            return 0;
        }
        double u = Math.max(0.0, Math.min(1.0, faceU01));
        double v = Math.max(0.0, Math.min(1.0, faceV01));
        double su;
        double sv;
        switch (rotationDeg) {
            case 90 -> {
                su = v;
                sv = 1.0 - u;
            }
            case 180 -> {
                su = 1.0 - u;
                sv = 1.0 - v;
            }
            case 270 -> {
                su = 1.0 - v;
                sv = u;
            }
            default -> {
                su = u;
                sv = v;
            }
        }
        double finalU = u0 + (u1 - u0) * su;
        double finalV = v0 + (v1 - v0) * sv;
        int x = sampleHalfOpenTexel(finalU, u0, u1, texture.width());
        int y = sampleHalfOpenTexel(finalV, v0, v1, texture.height());
        return texture.argb(x, y);
    }

    /**
     * Converts a normalized coordinate within {@code [min(a, b), max(a, b)]} into a texel index
     * using half-open clamping at the upper bound so boundary samples ({@code su == 1.0} or
     * inverted {@code su == 0.0}) never bleed 1px into an adjacent atlas region.
     */
    private static int sampleHalfOpenTexel(double val, double a, double b, int dim) {
        double minBound = Math.min(a, b);
        double maxBound = Math.max(a, b);
        double clamped = val;
        if (maxBound > minBound) {
            double upper = Math.nextDown(maxBound);
            if (clamped >= maxBound) {
                clamped = Math.max(minBound, upper);
            } else if (clamped < minBound) {
                clamped = minBound;
            }
            int idx = (int) Math.floor(clamped * dim);
            double maxTex = maxBound * dim;
            double nearestInt = Math.rint(maxTex);
            if (Math.abs(maxTex - nearestInt) <= 1e-12) {
                int excl = (int) nearestInt;
                int minIdx = (int) Math.floor(minBound * dim);
                if (idx >= excl && excl - 1 >= minIdx) {
                    idx = excl - 1;
                }
            }
            return Math.min(dim - 1, Math.max(0, idx));
        }
        int idx = (int) Math.floor(minBound * dim);
        return Math.min(dim - 1, Math.max(0, idx));
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof FaceUv other)) {
            return false;
        }
        return visible == other.visible
                && rotationDeg == other.rotationDeg
                && Double.compare(u0, other.u0) == 0
                && Double.compare(v0, other.v0) == 0
                && Double.compare(u1, other.u1) == 0
                && Double.compare(v1, other.v1) == 0
                && Objects.equals(texture, other.texture);
    }

    @Override
    public int hashCode() {
        int h = Boolean.hashCode(visible);
        h = 31 * h + rotationDeg;
        h = 31 * h + Double.hashCode(u0);
        h = 31 * h + Double.hashCode(v0);
        h = 31 * h + Double.hashCode(u1);
        h = 31 * h + Double.hashCode(v1);
        h = 31 * h + Objects.hashCode(texture);
        return h;
    }

    @Override
    public String toString() {
        if (!visible) {
            return "FaceUv[HIDDEN]";
        }
        return "FaceUv[uv=(" + u0 + "," + v0 + ")..(" + u1 + "," + v1 + "), rot=" + rotationDeg + ", tex=" + texture + "]";
    }
}
