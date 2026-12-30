package com.kuronami.cubic.client.v1;

/**
 * Immutable rendering options for {@link CubicRenderer}.
 */
public final class RenderOptions {

    /** Default options: non-emissive, Overworld shading, vanilla directional shade enabled, zero offset. */
    public static final RenderOptions DEFAULT = builder().build();

    /** Default Nether options: same as {@link #DEFAULT} with {@code isNether = true}. */
    public static final RenderOptions NETHER_DEFAULT = builder().isNether(true).build();

    private final boolean forceEmissive;
    private final boolean isNether;
    private final boolean vanillaDirectionalShade;
    private final float offsetX;
    private final float offsetY;
    private final float offsetZ;

    private RenderOptions(
            boolean forceEmissive,
            boolean isNether,
            boolean vanillaDirectionalShade,
            float offsetX,
            float offsetY,
            float offsetZ) {
        this.forceEmissive = forceEmissive;
        this.isNether = isNether;
        this.vanillaDirectionalShade = vanillaDirectionalShade;
        this.offsetX = offsetX;
        this.offsetY = offsetY;
        this.offsetZ = offsetZ;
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

    /**
     * Returns a copy of these options with the given translation offset.
     */
    public RenderOptions withOffset(float x, float y, float z) {
        return new RenderOptions(forceEmissive, isNether, vanillaDirectionalShade, x, y, z);
    }

    /**
     * Returns a copy of these options with the given Nether shading flag.
     */
    public RenderOptions withNether(boolean isNether) {
        return new RenderOptions(forceEmissive, isNether, vanillaDirectionalShade, offsetX, offsetY, offsetZ);
    }

    /**
     * Returns a copy of these options with the given vanilla directional shade toggle.
     */
    public RenderOptions withVanillaDirectionalShade(boolean vanillaDirectionalShade) {
        return new RenderOptions(forceEmissive, isNether, vanillaDirectionalShade, offsetX, offsetY, offsetZ);
    }

    /**
     * Returns a copy of these options with the given force-emissive toggle.
     */
    public RenderOptions withForceEmissive(boolean forceEmissive) {
        return new RenderOptions(forceEmissive, isNether, vanillaDirectionalShade, offsetX, offsetY, offsetZ);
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
                && Float.compare(offsetZ, other.offsetZ) == 0;
    }

    @Override
    public int hashCode() {
        int h = Boolean.hashCode(forceEmissive);
        h = 31 * h + Boolean.hashCode(isNether);
        h = 31 * h + Boolean.hashCode(vanillaDirectionalShade);
        h = 31 * h + Float.hashCode(offsetX);
        h = 31 * h + Float.hashCode(offsetY);
        h = 31 * h + Float.hashCode(offsetZ);
        return h;
    }

    @Override
    public String toString() {
        return "RenderOptions[forceEmissive=" + forceEmissive
                + ", isNether=" + isNether
                + ", vanillaDirectionalShade=" + vanillaDirectionalShade
                + ", offset=(" + offsetX + "," + offsetY + "," + offsetZ + ")]";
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

        public RenderOptions build() {
            return new RenderOptions(
                    forceEmissive, isNether, vanillaDirectionalShade, offsetX, offsetY, offsetZ);
        }
    }
}
