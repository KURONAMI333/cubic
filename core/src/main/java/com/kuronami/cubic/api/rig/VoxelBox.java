package com.kuronami.cubic.api.rig;

import com.kuronami.cubic.api.voxel.VoxelTexture;
import java.util.Objects;

/**
 * Immutable local-space box primitive in block units covering
 * {@code [ox, ox + sx] x [oy, oy + sy] x [oz, oz + sz]}.
 */
public final class VoxelBox {
    private static final VoxelTexture TRANSPARENT_FALLBACK = VoxelTexture.of(1, 1, new int[] {0});

    private final double ox;
    private final double oy;
    private final double oz;
    private final double sx;
    private final double sy;
    private final double sz;
    private final VoxelTexture sideTex;
    private final VoxelTexture topTex;
    private final BoxUvLayout uvLayout;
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
        this(
                ox, oy, oz, sx, sy, sz,
                Objects.requireNonNull(sideTex, "sideTex"),
                Objects.requireNonNull(topTex, "topTex"),
                BoxUvLayout.ofSideTop(sideTex, topTex),
                detectEmissive);
    }

    public VoxelBox(
            double ox,
            double oy,
            double oz,
            double sx,
            double sy,
            double sz,
            BoxUvLayout uvLayout,
            boolean detectEmissive) {
        this(
                ox, oy, oz, sx, sy, sz,
                resolveSideFallback(Objects.requireNonNull(uvLayout, "uvLayout")),
                resolveTopFallback(uvLayout),
                uvLayout,
                detectEmissive);
    }

    private VoxelBox(
            double ox,
            double oy,
            double oz,
            double sx,
            double sy,
            double sz,
            VoxelTexture sideTex,
            VoxelTexture topTex,
            BoxUvLayout uvLayout,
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
        this.sideTex = sideTex;
        this.topTex = topTex;
        this.uvLayout = uvLayout;
        this.detectEmissive = detectEmissive;
    }

    private static VoxelTexture resolveSideFallback(BoxUvLayout layout) {
        if (layout.posZ().visible()) return layout.posZ().texture();
        if (layout.negZ().visible()) return layout.negZ().texture();
        if (layout.posX().visible()) return layout.posX().texture();
        if (layout.negX().visible()) return layout.negX().texture();
        if (layout.posY().visible()) return layout.posY().texture();
        if (layout.negY().visible()) return layout.negY().texture();
        return TRANSPARENT_FALLBACK;
    }

    private static VoxelTexture resolveTopFallback(BoxUvLayout layout) {
        if (layout.posY().visible()) return layout.posY().texture();
        if (layout.negY().visible()) return layout.negY().texture();
        return resolveSideFallback(layout);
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

    public static VoxelBox of(
            double ox,
            double oy,
            double oz,
            double sx,
            double sy,
            double sz,
            BoxUvLayout uvLayout,
            boolean detectEmissive) {
        return new VoxelBox(ox, oy, oz, sx, sy, sz, uvLayout, detectEmissive);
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

    /**
     * Returns the 6-face UV layout for this box.
     */
    public BoxUvLayout uvLayout() {
        return uvLayout;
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
                && uvLayout.equals(other.uvLayout);
    }

    @Override
    public int hashCode() {
        int h = Double.hashCode(ox);
        h = 31 * h + Double.hashCode(oy);
        h = 31 * h + Double.hashCode(oz);
        h = 31 * h + Double.hashCode(sx);
        h = 31 * h + Double.hashCode(sy);
        h = 31 * h + Double.hashCode(sz);
        h = 31 * h + uvLayout.hashCode();
        h = 31 * h + Boolean.hashCode(detectEmissive);
        return h;
    }

    @Override
    public String toString() {
        return "VoxelBox[o=(" + ox + "," + oy + "," + oz + "), s=(" + sx + "," + sy + "," + sz + ")]";
    }
}
