package com.kuronami.cubic.api.rig;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable rigid-body pose (unit quaternion rotation and translation per part; no scale or shear).
 */
public final class RigPose {
    public static final RigPose IDENTITY = new RigPose(Collections.emptyMap());
    private static final double MAX_TRANSLATION = 1_000_000.0;

    private static final class PartTransform {
        final double qx;
        final double qy;
        final double qz;
        final double qw;
        final double tx;
        final double ty;
        final double tz;

        PartTransform(double qx, double qy, double qz, double qw, double tx, double ty, double tz) {
            this.qx = qx;
            this.qy = qy;
            this.qz = qz;
            this.qw = qw;
            this.tx = tx;
            this.ty = ty;
            this.tz = tz;
        }
    }

    private final Map<String, PartTransform> transforms;

    private RigPose(Map<String, PartTransform> transforms) {
        this.transforms = transforms;
    }

    public static Builder builder() {
        return new Builder();
    }

    public boolean hasTransform(String part) {
        return part != null && transforms.containsKey(part);
    }

    public double qx(String part) {
        PartTransform t = part != null ? transforms.get(part) : null;
        return t != null ? t.qx : 0.0;
    }

    public double qy(String part) {
        PartTransform t = part != null ? transforms.get(part) : null;
        return t != null ? t.qy : 0.0;
    }

    public double qz(String part) {
        PartTransform t = part != null ? transforms.get(part) : null;
        return t != null ? t.qz : 0.0;
    }

    public double qw(String part) {
        PartTransform t = part != null ? transforms.get(part) : null;
        return t != null ? t.qw : 1.0;
    }

    public double tx(String part) {
        PartTransform t = part != null ? transforms.get(part) : null;
        return t != null ? t.tx : 0.0;
    }

    public double ty(String part) {
        PartTransform t = part != null ? transforms.get(part) : null;
        return t != null ? t.ty : 0.0;
    }

    public double tz(String part) {
        PartTransform t = part != null ? transforms.get(part) : null;
        return t != null ? t.tz : 0.0;
    }

    public static final class Builder {
        private static final class MutableTransform {
            double qx = 0.0;
            double qy = 0.0;
            double qz = 0.0;
            double qw = 1.0;
            double tx = 0.0;
            double ty = 0.0;
            double tz = 0.0;

            void composeQuat(double rx, double ry, double rz, double rw) {
                double nw = qw * rw - qx * rx - qy * ry - qz * rz;
                double nx = qw * rx + qx * rw + qy * rz - qz * ry;
                double ny = qw * ry - qx * rz + qy * rw + qz * rx;
                double nz = qw * rz + qx * ry - qy * rx + qz * rw;
                double lenSq = nx * nx + ny * ny + nz * nz + nw * nw;
                if (lenSq <= 1e-24) {
                    qx = 0.0;
                    qy = 0.0;
                    qz = 0.0;
                    qw = 1.0;
                    return;
                }
                double invLen = 1.0 / StrictMath.sqrt(lenSq);
                qx = nx * invLen;
                qy = ny * invLen;
                qz = nz * invLen;
                qw = nw * invLen;
            }
        }

        private final Map<String, MutableTransform> entries = new HashMap<>();

        private Builder() {
        }

        public Builder rotateX(String part, double rad) {
            validateFinite(rad, "rad");
            double half = rad * 0.5;
            return composeNormalizedQuat(part, StrictMath.sin(half), 0.0, 0.0, StrictMath.cos(half));
        }

        public Builder rotateY(String part, double rad) {
            validateFinite(rad, "rad");
            double half = rad * 0.5;
            return composeNormalizedQuat(part, 0.0, StrictMath.sin(half), 0.0, StrictMath.cos(half));
        }

        public Builder rotateZ(String part, double rad) {
            validateFinite(rad, "rad");
            double half = rad * 0.5;
            return composeNormalizedQuat(part, 0.0, 0.0, StrictMath.sin(half), StrictMath.cos(half));
        }

        public Builder rotateAxis(String part, double ax, double ay, double az, double rad) {
            validateFinite(ax, "ax");
            validateFinite(ay, "ay");
            validateFinite(az, "az");
            validateFinite(rad, "rad");
            double lenSq = ax * ax + ay * ay + az * az;
            if (lenSq <= 1e-24) {
                throw new IllegalArgumentException("Rotation axis must be non-zero");
            }
            double invLen = 1.0 / StrictMath.sqrt(lenSq);
            double half = rad * 0.5;
            double s = StrictMath.sin(half) * invLen;
            return composeNormalizedQuat(part, ax * s, ay * s, az * s, StrictMath.cos(half));
        }

        public Builder rotateQuat(String part, double qx, double qy, double qz, double qw) {
            validateFinite(qx, "qx");
            validateFinite(qy, "qy");
            validateFinite(qz, "qz");
            validateFinite(qw, "qw");
            double lenSq = qx * qx + qy * qy + qz * qz + qw * qw;
            if (lenSq <= 1e-24) {
                throw new IllegalArgumentException("Quaternion must be non-zero");
            }
            double invLen = 1.0 / StrictMath.sqrt(lenSq);
            return composeNormalizedQuat(part, qx * invLen, qy * invLen, qz * invLen, qw * invLen);
        }

        public Builder translate(String part, double dx, double dy, double dz) {
            Objects.requireNonNull(part, "part");
            validateTranslation(dx, "dx");
            validateTranslation(dy, "dy");
            validateTranslation(dz, "dz");
            MutableTransform mt = entries.computeIfAbsent(part, k -> new MutableTransform());
            double nx = mt.tx + dx;
            double ny = mt.ty + dy;
            double nz = mt.tz + dz;
            validateTranslation(nx, "tx");
            validateTranslation(ny, "ty");
            validateTranslation(nz, "tz");
            mt.tx = nx;
            mt.ty = ny;
            mt.tz = nz;
            return this;
        }

        private static void validateTranslation(double value, String name) {
            if (!Double.isFinite(value) || Math.abs(value) > MAX_TRANSLATION) {
                throw new IllegalArgumentException(
                        name + " must be finite and within +/-" + MAX_TRANSLATION + ", got: " + value);
            }
        }

        public RigPose build() {
            if (entries.isEmpty()) {
                return IDENTITY;
            }
            Map<String, PartTransform> frozen = new HashMap<>(entries.size() * 2);
            for (Map.Entry<String, MutableTransform> e : entries.entrySet()) {
                MutableTransform m = e.getValue();
                frozen.put(e.getKey(), new PartTransform(m.qx, m.qy, m.qz, m.qw, m.tx, m.ty, m.tz));
            }
            return new RigPose(Collections.unmodifiableMap(frozen));
        }

        private Builder composeNormalizedQuat(String part, double rx, double ry, double rz, double rw) {
            Objects.requireNonNull(part, "part");
            MutableTransform mt = entries.computeIfAbsent(part, k -> new MutableTransform());
            mt.composeQuat(rx, ry, rz, rw);
            return this;
        }

        private static void validateFinite(double value, String name) {
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException(name + " must be finite, got: " + value);
            }
        }
    }
}
