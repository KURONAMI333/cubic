package com.kuronami.cubic.api.motion;

/**
 * Generic 2-axis damped pendulum simulator with conical clamp and angular hysteresis.
 */
public final class PendulumSim {
    private final PendulumConfig config;
    private final double omegaSq;
    private final double effectiveWindGain;
    private final double damping;
    private final double hysteresisThresholdRad;

    private double tiltX;
    private double tiltZ;
    private double velX;
    private double velZ;

    private double stableTiltX;
    private double stableTiltZ;
    private boolean initialized;
    private boolean stableChanged;

    public PendulumSim(PendulumConfig config) {
        if (config == null) {
            throw new IllegalArgumentException("config must not be null");
        }
        this.config = config;
        double length = config.length();
        this.omegaSq = config.gravity() / length;
        this.effectiveWindGain = config.windGain() / Math.sqrt(length);
        this.damping = 2.0 * config.dampingRatio() * Math.sqrt(this.omegaSq);
        this.hysteresisThresholdRad = (config.hysteresisCells() * config.cellSize()) / length;
    }

    public PendulumSim() {
        this(PendulumConfig.DEFAULT);
    }

    /**
     * Advances the pendulum state by {@code dt} seconds under the given wind vector.
     */
    public boolean step(float windX, float windY, float windZ, double timeSec, double dt) {
        if (!Double.isFinite(dt) || dt <= 0.0) {
            this.stableChanged = false;
            return false;
        }
        double clampedDt = Math.min(dt, 0.05);

        if (!Double.isFinite(tiltX) || !Double.isFinite(tiltZ)
            || !Double.isFinite(velX) || !Double.isFinite(velZ)) {
            reset();
        }

        double wx = Float.isFinite(windX) ? windX : 0.0;
        double wy = Float.isFinite(windY) ? windY : 0.0;
        double wz = Float.isFinite(windZ) ? windZ : 0.0;
        double tSec = Double.isFinite(timeSec) ? timeSec : 0.0;

        // Subtle wind-coupled harmonic sway so steady wind still feels alive.
        double windMag = Math.sqrt(wx * wx + wy * wy + wz * wz);
        double gustMod = windMag > 1e-5 ? 1.0 + 0.12 * Math.sin(tSec * 3.1 + wy * 0.5) : 1.0;

        double ax = -omegaSq * tiltX - damping * velX + effectiveWindGain * wx * gustMod;
        double az = -omegaSq * tiltZ - damping * velZ + effectiveWindGain * wz * gustMod;

        velX += ax * clampedDt;
        velZ += az * clampedDt;
        tiltX += velX * clampedDt;
        tiltZ += velZ * clampedDt;

        if (!Double.isFinite(tiltX) || !Double.isFinite(tiltZ)
            || !Double.isFinite(velX) || !Double.isFinite(velZ)) {
            reset();
        }

        double maxAngle = config.maxAngleRad();
        double angle = Math.hypot(tiltX, tiltZ);
        if (angle > maxAngle) {
            double nx = tiltX / angle;
            double nz = tiltZ / angle;
            tiltX = nx * maxAngle;
            tiltZ = nz * maxAngle;
            double radialVel = velX * nx + velZ * nz;
            if (radialVel > 0.0) {
                velX -= radialVel * nx;
                velZ -= radialVel * nz;
            }
        }

        double delta = Math.hypot(tiltX - stableTiltX, tiltZ - stableTiltZ);
        if (!initialized || delta > hysteresisThresholdRad) {
            this.stableTiltX = tiltX;
            this.stableTiltZ = tiltZ;
            this.initialized = true;
            this.stableChanged = true;
            return true;
        }
        this.stableChanged = false;
        return false;
    }

    /**
     * Applies an instantaneous angular velocity impulse, ignoring non-finite inputs.
     */
    public void applyImpulse(double ix, double iz) {
        if (!Double.isFinite(ix) || !Double.isFinite(iz)) {
            return;
        }
        this.velX += ix;
        this.velZ += iz;
    }

    public double tiltX() {
        return tiltX;
    }

    public double tiltZ() {
        return tiltZ;
    }

    public double stableTiltX() {
        return stableTiltX;
    }

    public double stableTiltZ() {
        return stableTiltZ;
    }

    public boolean wasStableChanged() {
        return stableChanged;
    }

    public void direction(double[] out3) {
        writeDirection(tiltX, tiltZ, 1.0, out3);
    }

    public void stableDirection(double[] out3) {
        writeDirection(stableTiltX, stableTiltZ, 1.0, out3);
    }

    public void pointAt(double distance, double[] out3) {
        writeDirection(tiltX, tiltZ, distance, out3);
    }

    public void stablePointAt(double distance, double[] out3) {
        writeDirection(stableTiltX, stableTiltZ, distance, out3);
    }

    public void reset() {
        this.tiltX = 0.0;
        this.tiltZ = 0.0;
        this.velX = 0.0;
        this.velZ = 0.0;
        this.stableTiltX = 0.0;
        this.stableTiltZ = 0.0;
        this.initialized = false;
        this.stableChanged = false;
    }

    public PendulumConfig config() {
        return config;
    }

    private static void writeDirection(double tx, double tz, double scale, double[] out3) {
        if (out3 == null || out3.length < 3) {
            throw new IllegalArgumentException("out3 must have length >= 3");
        }
        double angle = Math.hypot(tx, tz);
        if (angle < 1e-12) {
            out3[0] = 0.0;
            out3[1] = -scale;
            out3[2] = 0.0;
            return;
        }
        double sinA = Math.sin(angle);
        double cosA = Math.cos(angle);
        out3[0] = (tx / angle) * sinA * scale;
        out3[1] = -cosA * scale;
        out3[2] = (tz / angle) * sinA * scale;
    }
}
