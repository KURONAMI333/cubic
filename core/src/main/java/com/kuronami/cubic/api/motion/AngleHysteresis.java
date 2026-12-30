package com.kuronami.cubic.api.motion;

/**
 * Generic angular hysteresis filter to suppress micro-jitter.
 */
public final class AngleHysteresis {
    private final double thresholdRad;
    private double stableAngle;
    private boolean initialized;
    private boolean changed;

    public AngleHysteresis(double thresholdRad) {
        if (!Double.isFinite(thresholdRad) || thresholdRad < 0.0) {
            throw new IllegalArgumentException("thresholdRad must be finite and >= 0");
        }
        this.thresholdRad = thresholdRad;
    }

    /**
     * Updates the filter with {@code angleRad} and returns {@code true} if the stable angle changed.
     */
    public boolean update(double angleRad) {
        if (!Double.isFinite(angleRad)) {
            this.changed = false;
            return false;
        }
        if (!initialized || Math.abs(angleRad - stableAngle) > thresholdRad) {
            this.stableAngle = angleRad;
            this.initialized = true;
            this.changed = true;
            return true;
        }
        this.changed = false;
        return false;
    }

    public double stableAngle() {
        return stableAngle;
    }

    public boolean changed() {
        return changed;
    }

    public double thresholdRad() {
        return thresholdRad;
    }

    public void reset(double angleRad) {
        if (Double.isFinite(angleRad)) {
            this.stableAngle = angleRad;
            this.initialized = true;
        } else {
            this.stableAngle = 0.0;
            this.initialized = false;
        }
        this.changed = false;
    }
}
