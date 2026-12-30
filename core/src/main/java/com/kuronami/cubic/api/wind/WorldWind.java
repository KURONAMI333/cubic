package com.kuronami.cubic.api.wind;

import com.kuronami.cubic.internal.wind.SimplexNoise;

/**
 * Completely immutable procedural 3D world wind field implementing {@link WindSampler}.
 */
public final class WorldWind implements WindSampler {
    public static final float WEATHER_CLEAR = 1.0f;
    public static final float WEATHER_RAIN = 2.2f;
    public static final float WEATHER_THUNDER = 3.6f;

    public static final double MIN_WAVE_SPEED = 4.0;
    public static final double MAX_WAVE_SPEED = 8.0;

    public static final WorldWind DEFAULT = builder()
        .seed(0xC0FFEE01L)
        .direction(1.0, 0.0)
        .baseSpeed(2.2)
        .waveSpeed(5.6)
        .build();

    private final long seed;
    private final double dirX;
    private final double dirZ;
    private final double perpX;
    private final double perpZ;
    private final double baseSpeed;
    private final double waveSpeed;
    private final SimplexNoise gustNoise;
    private final SimplexNoise lateralNoise;
    private final SimplexNoise verticalNoise;

    private WorldWind(long seed, double dirX, double dirZ, double baseSpeed, double waveSpeed) {
        this.seed = seed;
        this.dirX = dirX;
        this.dirZ = dirZ;
        this.perpX = -dirZ;
        this.perpZ = dirX;
        this.baseSpeed = baseSpeed;
        this.waveSpeed = waveSpeed;
        this.gustNoise = new SimplexNoise(seed ^ 0x517CC1B727220A95L);
        this.lateralNoise = new SimplexNoise(seed ^ 0x9E3779B97F4A7C15L);
        this.verticalNoise = new SimplexNoise(seed ^ 0xBF58476D1CE4E5B9L);
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * Computes weather multiplier from normalized rain and thunder intensities in {@code [0, 1]}.
     */
    public static float weatherFactor(float rain, float thunder) {
        float r = clamp01(rain);
        float t = clamp01(thunder);
        float rainScale = WEATHER_CLEAR + (WEATHER_RAIN - WEATHER_CLEAR) * r;
        return rainScale + (WEATHER_THUNDER - rainScale) * t;
    }

    /**
     * Maps normalized sky light {@code [0, 1]} via smoothstep over sky-light levels {@code 4..13} to {@code [0.05, 1.0]}.
     */
    public static float shelterFactor(float skyLight01) {
        float lightLevel = clamp01(skyLight01) * 15.0f;
        if (lightLevel <= 4.0f) {
            return 0.05f;
        }
        if (lightLevel >= 13.0f) {
            return 1.0f;
        }
        float t = (lightLevel - 4.0f) / 9.0f;
        float smooth = t * t * (3.0f - 2.0f * t);
        return 0.05f + 0.95f * smooth;
    }

    @Override
    public void sampleInto(
        double x,
        double y,
        double z,
        double timeSec,
        float skyLight01,
        float rain,
        float thunder,
        int dimensionKind,
        float[] out3
    ) {
        if (out3 == null || out3.length < 3) {
            throw new IllegalArgumentException("out3 must have length >= 3");
        }
        double sx = Double.isFinite(x) ? x : 0.0;
        double sy = Double.isFinite(y) ? y : 0.0;
        double sz = Double.isFinite(z) ? z : 0.0;
        double st = Double.isFinite(timeSec) ? timeSec : 0.0;

        if (dimensionKind == DIM_NETHER) {
            double nx = gustNoise.noise(sx * 0.07 + st * 0.25, sy * 0.05, sz * 0.07);
            double nz = lateralNoise.noise(sx * 0.07, sy * 0.05, sz * 0.07 + st * 0.25);
            double ny = verticalNoise.noise(sx * 0.06, sy * 0.04 - st * 0.4, sz * 0.06);
            double updraftFloor = Math.max(0.25, baseSpeed * 0.45);
            double updraft = updraftFloor + Math.max(0.25, baseSpeed * 0.35) * ((ny + 1.0) * 0.5);
            out3[0] = (float) (nx * baseSpeed * 0.35);
            out3[1] = (float) updraft;
            out3[2] = (float) (nz * baseSpeed * 0.35);
            return;
        }

        if (dimensionKind == DIM_END) {
            double freq = 0.035;
            double t = st * 0.35;
            double nx = gustNoise.noise(sx * freq + t, sy * freq, sz * freq);
            double ny = verticalNoise.noise(sx * freq, sy * freq + t * 0.8, sz * freq);
            double nz = lateralNoise.noise(sx * freq, sy * freq, sz * freq + t);
            double amp = baseSpeed * 0.55;
            out3[0] = (float) (nx * amp);
            out3[1] = (float) (ny * amp * 0.45);
            out3[2] = (float) (nz * amp);
            return;
        }

        double along = sx * dirX + sz * dirZ;
        double across = sx * perpX + sz * perpZ;
        double phase = along - waveSpeed * st;

        double gustWave = gustNoise.noise(phase * 0.045, sy * 0.035, across * 0.045);
        double detailWave = gustNoise.noise(phase * 0.11 + 17.3, sy * 0.08, across * 0.11 - 9.1);
        double latWave = lateralNoise.noise(phase * 0.055 - 5.2, sy * 0.04, across * 0.06);
        double vertWave = verticalNoise.noise(phase * 0.06, sy * 0.05 + st * 0.3, across * 0.06);

        double scale = baseSpeed * weatherFactor(rain, thunder) * shelterFactor(skyLight01);
        double alongSpeed = scale * (0.65 + 0.45 * gustWave + 0.20 * detailWave);
        double acrossSpeed = scale * (0.35 * latWave);
        double upSpeed = scale * (0.18 * vertWave);

        out3[0] = (float) (dirX * alongSpeed + perpX * acrossSpeed);
        out3[1] = (float) upSpeed;
        out3[2] = (float) (dirZ * alongSpeed + perpZ * acrossSpeed);
    }

    public long seed() {
        return seed;
    }

    public double dirX() {
        return dirX;
    }

    public double dirZ() {
        return dirZ;
    }

    public double baseSpeed() {
        return baseSpeed;
    }

    public double waveSpeed() {
        return waveSpeed;
    }

    private static float clamp01(float value) {
        if (!Float.isFinite(value) || value <= 0.0f) {
            return 0.0f;
        }
        return Math.min(1.0f, value);
    }

    public static final class Builder {
        private long seed = 0xC0FFEE01L;
        private double dirX = 1.0;
        private double dirZ = 0.0;
        private double baseSpeed = 2.2;
        private double waveSpeed = 5.6;

        private Builder() {
        }

        public Builder seed(long seed) {
            this.seed = seed;
            return this;
        }

        public Builder direction(double dx, double dz) {
            if (!Double.isFinite(dx) || !Double.isFinite(dz)) {
                throw new IllegalArgumentException("Direction components must be finite");
            }
            double len = Math.hypot(dx, dz);
            if (len <= 1e-9) {
                throw new IllegalArgumentException("Direction must be non-zero");
            }
            this.dirX = dx / len;
            this.dirZ = dz / len;
            return this;
        }

        public Builder baseSpeed(double baseSpeed) {
            if (!Double.isFinite(baseSpeed) || baseSpeed < 0.0) {
                throw new IllegalArgumentException("baseSpeed must be finite and >= 0");
            }
            this.baseSpeed = baseSpeed;
            return this;
        }

        public Builder waveSpeed(double waveSpeed) {
            if (!Double.isFinite(waveSpeed) || waveSpeed < MIN_WAVE_SPEED || waveSpeed > MAX_WAVE_SPEED) {
                throw new IllegalArgumentException(
                    "waveSpeed must be within [" + MIN_WAVE_SPEED + ", " + MAX_WAVE_SPEED + "]"
                );
            }
            this.waveSpeed = waveSpeed;
            return this;
        }

        public WorldWind build() {
            return new WorldWind(seed, dirX, dirZ, baseSpeed, waveSpeed);
        }
    }
}
