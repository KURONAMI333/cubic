package com.kuronami.cubic.client.v1;

import net.minecraft.client.renderer.texture.OverlayTexture;

/**
 * Immutable rendering options for {@link CubicRenderer}.
 */
public final class RenderOptions {

    /** Default options: non-emissive, Overworld shading, vanilla directional shade enabled, zero offset, opaque white, no overlay. */
    public static final RenderOptions DEFAULT = builder().build();

    /** Default Nether options: same as {@link #DEFAULT} with {@code isNether = true}. */
    public static final RenderOptions NETHER_DEFAULT = builder().isNether(true).build();

    private final boolean forceEmissive;
    private final boolean isNether;
    private final boolean vanillaDirectionalShade;
    private final float offsetX;
    private final float offsetY;
    private final float offsetZ;
    private final int red;
    private final int green;
    private final int blue;
    private final int alpha;
    private final int packedOverlay;

    private RenderOptions(
            boolean forceEmissive,
            boolean isNether,
            boolean vanillaDirectionalShade,
            float offsetX,
            float offsetY,
            float offsetZ,
            int red,
            int green,
            int blue,
            int alpha,
            int packedOverlay) {
        this.forceEmissive = forceEmissive;
        this.isNether = isNether;
        this.vanillaDirectionalShade = vanillaDirectionalShade;
        this.offsetX = offsetX;
        this.offsetY = offsetY;
        this.offsetZ = offsetZ;
        this.red = clampColor(red);
        this.green = clampColor(green);
        this.blue = clampColor(blue);
        this.alpha = clampColor(alpha);
        this.packedOverlay = packedOverlay;
    }

    /**
     * Creates a new {@link Builder} initialized with default values.
     *
     * @return new builder instance
     */
    public static Builder builder() {
        return new Builder();
    }

    public boolean forceEmissive() {
        return forceEmissive;
    }

    public boolean isNether() {
        return isNether;
    }

    public boolean vanillaDirectionalShade() {
        return vanillaDirectionalShade;
    }

    public float offsetX() {
        return offsetX;
    }

    public float offsetY() {
        return offsetY;
    }

    public float offsetZ() {
        return offsetZ;
    }

    public int red() {
        return red;
    }

    public int green() {
        return green;
    }

    public int blue() {
        return blue;
    }

    public int alpha() {
        return alpha;
    }

    public int packedOverlay() {
        return packedOverlay;
    }

    /**
     * Returns a copy of these options with the given translation offset.
     */
    public RenderOptions withOffset(float x, float y, float z) {
        return new RenderOptions(
                forceEmissive, isNether, vanillaDirectionalShade, x, y, z,
                red, green, blue, alpha, packedOverlay);
    }

    /**
     * Returns a copy of these options with the given Nether shading flag.
     */
    public RenderOptions withNether(boolean isNether) {
        return new RenderOptions(
                forceEmissive, isNether, vanillaDirectionalShade, offsetX, offsetY, offsetZ,
                red, green, blue, alpha, packedOverlay);
    }

    /**
     * Returns a copy of these options with the given vanilla directional shade toggle.
     */
    public RenderOptions withVanillaDirectionalShade(boolean vanillaDirectionalShade) {
        return new RenderOptions(
                forceEmissive, isNether, vanillaDirectionalShade, offsetX, offsetY, offsetZ,
                red, green, blue, alpha, packedOverlay);
    }

    /**
     * Returns a copy of these options with the given force-emissive toggle.
     */
    public RenderOptions withForceEmissive(boolean forceEmissive) {
        return new RenderOptions(
                forceEmissive, isNether, vanillaDirectionalShade, offsetX, offsetY, offsetZ,
                red, green, blue, alpha, packedOverlay);
    }

    /**
     * Returns a copy of these options tinted by the given ARGB color. Vertex colors are multiplied
     * by the RGB channels and the alpha channel is used directly for translucency.
     */
    public RenderOptions withColor(int argb) {
        return new RenderOptions(
                forceEmissive, isNether, vanillaDirectionalShade, offsetX, offsetY, offsetZ,
                (argb >> 16) & 0xFF,
                (argb >> 8) & 0xFF,
                argb & 0xFF,
                (argb >>> 24) & 0xFF,
                packedOverlay);
    }

    /**
     * Returns a copy of these options with the given packed overlay value
     * (for example damage flash or burning).
     */
    public RenderOptions withOverlay(int packedOverlay) {
        return new RenderOptions(
                forceEmissive, isNether, vanillaDirectionalShade, offsetX, offsetY, offsetZ,
                red, green, blue, alpha, packedOverlay);
    }

    private static int clampColor(int value) {
        return Math.max(0, Math.min(255, value));
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof RenderOptions other)) {
            return false;
        }
        return forceEmissive == other.forceEmissive
                && isNether == other.isNether
                && vanillaDirectionalShade == other.vanillaDirectionalShade
                && Float.compare(offsetX, other.offsetX) == 0
                && Float.compare(offsetY, other.offsetY) == 0
                && Float.compare(offsetZ, other.offsetZ) == 0
                && red == other.red
                && green == other.green
                && blue == other.blue
                && alpha == other.alpha
                && packedOverlay == other.packedOverlay;
    }

    @Override
    public int hashCode() {
        int h = Boolean.hashCode(forceEmissive);
        h = 31 * h + Boolean.hashCode(isNether);
        h = 31 * h + Boolean.hashCode(vanillaDirectionalShade);
        h = 31 * h + Float.hashCode(offsetX);
        h = 31 * h + Float.hashCode(offsetY);
        h = 31 * h + Float.hashCode(offsetZ);
        h = 31 * h + red;
        h = 31 * h + green;
        h = 31 * h + blue;
        h = 31 * h + alpha;
        h = 31 * h + packedOverlay;
        return h;
    }

    @Override
    public String toString() {
        return "RenderOptions[forceEmissive=" + forceEmissive
                + ", isNether=" + isNether
                + ", vanillaDirectionalShade=" + vanillaDirectionalShade
                + ", offset=(" + offsetX + "," + offsetY + "," + offsetZ + ")"
                + ", color=(" + red + "," + green + "," + blue + "," + alpha + ")"
                + ", overlay=" + packedOverlay + "]";
    }

    /**
     * Mutable builder for {@link RenderOptions}.
     */
    public static final class Builder {
        private boolean forceEmissive = false;
        private boolean isNether = false;
        private boolean vanillaDirectionalShade = true;
        private float offsetX = 0.0f;
        private float offsetY = 0.0f;
        private float offsetZ = 0.0f;
        private int red = 255;
        private int green = 255;
        private int blue = 255;
        private int alpha = 255;
        private int packedOverlay = OverlayTexture.NO_OVERLAY;

        private Builder() {
        }

        public Builder forceEmissive(boolean forceEmissive) {
            this.forceEmissive = forceEmissive;
            return this;
        }

        public Builder isNether(boolean isNether) {
            this.isNether = isNether;
            return this;
        }

        public Builder vanillaDirectionalShade(boolean vanillaDirectionalShade) {
            this.vanillaDirectionalShade = vanillaDirectionalShade;
            return this;
        }

        public Builder offset(float x, float y, float z) {
            this.offsetX = x;
            this.offsetY = y;
            this.offsetZ = z;
            return this;
        }

        public Builder color(int argb) {
            this.red = clampColor((argb >> 16) & 0xFF);
            this.green = clampColor((argb >> 8) & 0xFF);
            this.blue = clampColor(argb & 0xFF);
            this.alpha = clampColor((argb >>> 24) & 0xFF);
            return this;
        }

        public Builder overlay(int packedOverlay) {
            this.packedOverlay = packedOverlay;
            return this;
        }

        public RenderOptions build() {
            return new RenderOptions(
                    forceEmissive, isNether, vanillaDirectionalShade, offsetX, offsetY, offsetZ,
                    red, green, blue, alpha, packedOverlay);
        }
    }
}
