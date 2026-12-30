package com.kuronami.cubic.api.wind;

/**
 * Immutable 3D wind velocity vector sample.
 */
public record WindSample(float x, float y, float z) {
    public static final WindSample ZERO = new WindSample(0.0f, 0.0f, 0.0f);

    /**
     * Returns the Euclidean magnitude of this wind vector.
     */
    public float magnitude() {
        return (float) Math.sqrt((double) x * x + (double) y * y + (double) z * z);
    }
}
