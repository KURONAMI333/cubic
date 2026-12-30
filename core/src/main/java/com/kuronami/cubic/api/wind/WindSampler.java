package com.kuronami.cubic.api.wind;

/**
 * Read-only spatial-temporal wind field sampler.
 */
public interface WindSampler {
    int DIM_OVERWORLD = 0;
    int DIM_NETHER = 1;
    int DIM_END = 2;

    /**
     * Samples wind velocity at {@code (x, y, z)} and {@code timeSec} into {@code out3[0..2]}.
     */
    void sampleInto(
        double x,
        double y,
        double z,
        double timeSec,
        float skyLight01,
        float rain,
        float thunder,
        int dimensionKind,
        float[] out3
    );

    /**
     * Samples wind velocity as an immutable {@link WindSample}.
     */
    default WindSample sample(
        double x,
        double y,
        double z,
        double timeSec,
        float skyLight01,
        float rain,
        float thunder,
        int dimensionKind
    ) {
        float[] out3 = new float[3];
        sampleInto(x, y, z, timeSec, skyLight01, rain, thunder, dimensionKind, out3);
        return new WindSample(out3[0], out3[1], out3[2]);
    }

    /**
     * Returns {@code true} when the position is considered sheltered from surface wind.
     */
    default boolean isSheltered(float skyLight01, int dimensionKind) {
        return dimensionKind == DIM_OVERWORLD && skyLight01 <= (1.0f / 15.0f);
    }
}
