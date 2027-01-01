package com.kuronami.cubic.api.rig;

/**
 * Immutable world-space capsule represented by segment endpoints {@code A}, {@code B} and a
 * non-negative radius in block units.
 */
public final class PartCapsule {
    private final double ax;
    private final double ay;
    private final double az;
    private final double bx;
    private final double by;
    private final double bz;
    private final double radius;

    public PartCapsule(
            double ax, double ay, double az,
            double bx, double by, double bz,
            double radius) {
        if (!Double.isFinite(ax) || !Double.isFinite(ay) || !Double.isFinite(az)
                || !Double.isFinite(bx) || !Double.isFinite(by) || !Double.isFinite(bz)) {
            throw new IllegalArgumentException("Capsule endpoints must be finite");
        }
        if (!Double.isFinite(radius) || radius < 0.0) {
            throw new IllegalArgumentException("Capsule radius must be finite and >= 0: " + radius);
        }
        this.ax = ax;
        this.ay = ay;
        this.az = az;
        this.bx = bx;
        this.by = by;
        this.bz = bz;
        this.radius = radius;
    }

    public static PartCapsule of(
            double ax, double ay, double az,
            double bx, double by, double bz,
            double radius) {
        return new PartCapsule(ax, ay, az, bx, by, bz, radius);
    }

    public double ax() {
        return ax;
    }

    public double ay() {
        return ay;
    }

    public double az() {
        return az;
    }

    public double bx() {
        return bx;
    }

    public double by() {
        return by;
    }

    public double bz() {
        return bz;
    }

    public double radius() {
        return radius;
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (!(obj instanceof PartCapsule other)) {
            return false;
        }
        return Double.compare(ax, other.ax) == 0
                && Double.compare(ay, other.ay) == 0
                && Double.compare(az, other.az) == 0
                && Double.compare(bx, other.bx) == 0
                && Double.compare(by, other.by) == 0
                && Double.compare(bz, other.bz) == 0
                && Double.compare(radius, other.radius) == 0;
    }

    @Override
    public int hashCode() {
        int h = Double.hashCode(ax);
        h = 31 * h + Double.hashCode(ay);
        h = 31 * h + Double.hashCode(az);
        h = 31 * h + Double.hashCode(bx);
        h = 31 * h + Double.hashCode(by);
        h = 31 * h + Double.hashCode(bz);
        h = 31 * h + Double.hashCode(radius);
        return h;
    }

    @Override
    public String toString() {
        return "PartCapsule[a=(" + ax + "," + ay + "," + az + "), b=(" + bx + "," + by + "," + bz
                + "), radius=" + radius + "]";
    }
}
