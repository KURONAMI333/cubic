package com.kuronami.cubic.api.model;

/**
 * Controls subtle UV mirror compatibility differences between GeckoLib 4 and strict Bedrock 1.12.
 */
public enum UvCompatibilityMode {
    /**
     * Default mode matching GeckoLib 4.8.x: per-face UV with {@code cube.mirror == true} swaps
     * {@code UP <-> DOWN} faces and does not inherit {@code bone.mirror}.
     */
    GECKOLIB_4,

    /**
     * Strict Bedrock 1.12 mode: per-face UV ignores {@code mirror}, and cubes inherit
     * {@code bone.mirror} when {@code cube.mirror} is omitted.
     */
    BEDROCK_STRICT
}
