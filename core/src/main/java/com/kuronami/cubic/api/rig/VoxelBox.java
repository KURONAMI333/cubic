package com.kuronami.cubic.api.rig;

import com.kuronami.cubic.api.voxel.VoxelTexture;
import java.util.Objects;

/**
 * Immutable local-space box primitive in block units covering
 * {@code [ox, ox + sx] x [oy, oy + sy] x [oz, oz + sz]}.
 */
public final class VoxelBox {
    private final double ox;
    private final double oy;
    private final double oz;
    private final double sx;
    private final double sy;
    private final double sz;
    private final VoxelTexture sideTex;
    private final VoxelTexture topTex;
    private final boolean detectEmissive;

    public VoxelBox(
            double ox,
            double oy,
            double oz,
            double sx,
            double sy,
            double sz,
            VoxelTexture sideTex,
            VoxelTexture topTex,
            boolean detectEmissive) {
        if (!Double.isFinite(ox) || !Double.isFinite(oy) || !Double.isFinite(oz)) {
            throw new IllegalArgumentException("Box origin must be finite");
        }
        if (!(sx > 0.0 && Double.isFinite(sx))
                || !(sy > 0.0 && Double.isFinite(sy))
                || !(sz > 0.0 && Double.isFinite(sz))) {
            throw new IllegalArgumentException(
                    "Box dimensions must be finite and positive, got: (" + sx + ", " + sy + ", " + sz + ")");
        }
        this.ox = ox;
        this.oy = oy;
        this.oz = oz;
        this.sx = sx;
        this.sy = sy;
        this.sz = sz;
        this.sideTex = Objects.requireNonNull(sideTex, "sideTex");
        this.topTex = Objects.requireNonNull(topTex, "topTex");
        this.detectEmissive = detectEmissive;
    }

    public static VoxelBox of(
            double ox,
            double oy,
            double oz,
            double sx,
            double sy,
            double sz,
            VoxelTexture sideTex,
            VoxelTexture topTex,
            boolean detectEmissive) {
        return new VoxelBox(ox, oy, oz, sx, sy, sz, sideTex, topTex, detectEmissive);
    }

    public static VoxelBox solid(double ox, double oy, double oz, double sx, double sy, double sz, int rgb) {
        return solid(ox, oy, oz, sx, sy, sz, rgb, false);
    }

    public static VoxelBox solid(
            double ox, double oy, double oz, double sx, double sy, double sz, int rgb, boolean emissive) {
        VoxelTexture tex = emissive ? VoxelTexture.solidEmissive(rgb) : VoxelTexture.solid(rgb);
        return new VoxelBox(ox, oy, oz, sx, sy, sz, tex, tex, false);
    }

    public double ox() {
        return ox;
    }

    public double oy() {
        return oy;
    }

    public double oz() {
        return oz;
    }

    public double sx() {
        return sx;
    }

    public double sy() {
        return sy;
    }

    public double sz() {
        return sz;
    }

    public double centerX() {
        return ox + sx * 0.5;
    }

    public double centerY() {
        return oy + sy * 0.5;
    }

    public double centerZ() {
        return oz + sz * 0.5;
    }

    public VoxelTexture sideTex() {
        return sideTex;
    }

    public VoxelTexture topTex() {
        return topTex;
    }

    public boolean detectEmissive() {
        return detectEmissive;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof VoxelBox other)) {
            return false;
        }
        return Double.compare(ox, other.ox) == 0
                && Double.compare(oy, other.oy) == 0
                && Double.compare(oz, other.oz) == 0
                && Double.compare(sx, other.sx) == 0
                && Double.compare(sy, other.sy) == 0
                && Double.compare(sz, other.sz) == 0
                && detectEmissive == other.detectEmissive
                && sideTex.equals(other.sideTex)
                && topTex.equals(other.topTex);
    }

    @Override
    public int hashCode() {
        int h = Double.hashCode(ox);
        h = 31 * h + Double.hashCode(oy);
        h = 31 * h + Double.hashCode(oz);
        h = 31 * h + Double.hashCode(sx);
        h = 31 * h + Double.hashCode(sy);
        h = 31 * h + Double.hashCode(sz);
        h = 31 * h + sideTex.hashCode();
        h = 31 * h + topTex.hashCode();
        h = 31 * h + Boolean.hashCode(detectEmissive);
        return h;
    }

    @Override
    public String toString() {
        return "VoxelBox[o=(" + ox + "," + oy + "," + oz + "), s=(" + sx + "," + sy + "," + sz + ")]";
    }
}
