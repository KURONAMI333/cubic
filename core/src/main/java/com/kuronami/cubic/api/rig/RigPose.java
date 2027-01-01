package com.kuronami.cubic.api.rig;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable hierarchical pose specifying per-part rotation (unit quaternion and/or additive
 * intrinsic ZYX Euler delta), local translation, and optional local scale (including zero or
 * negative finite scales).
 */
public final class RigPose {
    public static final RigPose IDENTITY =
            new RigPose(Collections.emptyMap(), false, Collections.emptySet(), Collections.emptySet());
    private static final double MAX_TRANSLATION = 1_000_000.0;
    private static final double MAX_SCALE = 1_000_000.0;

    private static final class PartTransform {
        final double qx;
        final double qy;
        final double qz;
        final double qw;
        final double tx;
        final double ty;
        final double tz;
        final double erx;
        final double ery;
        final double erz;
        final double sx;
        final double sy;
        final double sz;

        PartTransform(
                double qx,
                double qy,
                double qz,
                double qw,
                double tx,
                double ty,
                double tz,
                double erx,
                double ery,
                double erz,
                double sx,
                double sy,
                double sz) {
            this.qx = qx;
            this.qy = qy;
            this.qz = qz;
            this.qw = qw;
            this.tx = tx;
            this.ty = ty;
            this.tz = tz;
            this.erx = erx;
            this.ery = ery;
            this.erz = erz;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
        }
    }

    private final Map<String, PartTransform> transforms;
    private final boolean hasNonUnitScale;
    private final Set<String> hiddenSelf;
    private final Set<String> hiddenSubtree;

    private RigPose(
            Map<String, PartTransform> transforms,
            boolean hasNonUnitScale,
            Set<String> hiddenSelf,
            Set<String> hiddenSubtree) {
        this.transforms = transforms;
        this.hasNonUnitScale = hasNonUnitScale;
        this.hiddenSelf = hiddenSelf;
        this.hiddenSubtree = hiddenSubtree;
    }

    public static Builder builder() {
        return new Builder();
    }

    public boolean hasTransform(String part) {
        return part != null && transforms.containsKey(part);
    }

    /**
     * Returns {@code true} if {@code part}'s own boxes are hidden while its children keep their
     * transforms.
     */
    public boolean isSelfHidden(String part) {
        return part != null && hiddenSelf.contains(part);
    }

    /**
     * Returns {@code true} if {@code part} and its entire subtree are hidden.
     */
    public boolean isSubtreeHidden(String part) {
        return part != null && hiddenSubtree.contains(part);
    }

    public boolean hasHiddenParts() {
        return !hiddenSelf.isEmpty() || !hiddenSubtree.isEmpty();
    }

    /**
     * Returns the names of all parts carrying a transform (rotation, translation, or scale) entry.
     */
    public Set<String> partNames() {
        return transforms.keySet();
    }

    public Set<String> hiddenSelfParts() {
        return hiddenSelf;
    }

    public Set<String> hiddenSubtreeParts() {
        return hiddenSubtree;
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

    /**
     * Additive intrinsic ZYX Euler X delta (radians) composed onto the part's rest Euler angle.
     */
    public double erx(String part) {
        PartTransform t = part != null ? transforms.get(part) : null;
        return t != null ? t.erx : 0.0;
    }

    /**
     * Additive intrinsic ZYX Euler Y delta (radians) composed onto the part's rest Euler angle.
     */
    public double ery(String part) {
        PartTransform t = part != null ? transforms.get(part) : null;
        return t != null ? t.ery : 0.0;
    }

    /**
     * Additive intrinsic ZYX Euler Z delta (radians) composed onto the part's rest Euler angle.
     */
    public double erz(String part) {
        PartTransform t = part != null ? transforms.get(part) : null;
        return t != null ? t.erz : 0.0;
    }

    /**
     * Local X scale factor for {@code part}; defaults to {@code 1.0}.
     */
    public double sx(String part) {
        PartTransform t = part != null ? transforms.get(part) : null;
        return t != null ? t.sx : 1.0;
    }

    /**
     * Local Y scale factor for {@code part}; defaults to {@code 1.0}.
     */
    public double sy(String part) {
        PartTransform t = part != null ? transforms.get(part) : null;
        return t != null ? t.sy : 1.0;
    }

    /**
     * Local Z scale factor for {@code part}; defaults to {@code 1.0}.
     */
    public double sz(String part) {
        PartTransform t = part != null ? transforms.get(part) : null;
        return t != null ? t.sz : 1.0;
    }

    /**
     * Returns {@code true} if any part in this pose specifies a local scale other than {@code (1, 1, 1)}.
     */
    public boolean hasNonUnitScale() {
        return hasNonUnitScale;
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
            double erx = 0.0;
            double ery = 0.0;
            double erz = 0.0;
            double sx = 1.0;
            double sy = 1.0;
            double sz = 1.0;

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
        private final Set<String> hiddenSelf = new HashSet<>();
        private final Set<String> hiddenSubtree = new HashSet<>();

        private Builder() {
        }

        public Builder hideSelf(String part) {
            Objects.requireNonNull(part, "part");
            hiddenSelf.add(part);
            return this;
        }

        public Builder hideSubtree(String part) {
            Objects.requireNonNull(part, "part");
            hiddenSubtree.add(part);
            return this;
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

        /**
         * Adds an intrinsic ZYX Euler delta (radians) to {@code part}, evaluated together with
         * {@link VoxelRigDef#restEulerX(int)}/{@code Y}/{@code Z} as
         * {@code Rz(restZ + erz) * Ry(restY + ery) * Rx(restX + erx)}.
         */
        public Builder addEulerXYZ(String part, double drx, double dry, double drz) {
            Objects.requireNonNull(part, "part");
            validateFinite(drx, "drx");
            validateFinite(dry, "dry");
            validateFinite(drz, "drz");
            MutableTransform mt = entries.computeIfAbsent(part, k -> new MutableTransform());
            mt.erx += drx;
            mt.ery += dry;
            mt.erz += drz;
            return this;
        }

        /**
         * Multiplies local scale {@code (sx, sy, sz)} onto {@code part}. Finite zero and negative
         * scales are permitted (for hiding subtrees or elastic/back overshoot).
         */
        public Builder scale(String part, double sx, double sy, double sz) {
            Objects.requireNonNull(part, "part");
            validateScale(sx, "sx");
            validateScale(sy, "sy");
            validateScale(sz, "sz");
            MutableTransform mt = entries.computeIfAbsent(part, k -> new MutableTransform());
            double nsx = mt.sx * sx;
            double nsy = mt.sy * sy;
            double nsz = mt.sz * sz;
            validateScale(nsx, "sx");
            validateScale(nsy, "sy");
            validateScale(nsz, "sz");
            mt.sx = nsx;
            mt.sy = nsy;
            mt.sz = nsz;
            return this;
        }

        private static void validateScale(double value, String name) {
            if (!Double.isFinite(value) || Math.abs(value) > MAX_SCALE) {
                throw new IllegalArgumentException(
                        name + " must be finite and within +/-" + MAX_SCALE + ", got: " + value);
            }
        }

        private static void validateTranslation(double value, String name) {
            if (!Double.isFinite(value) || Math.abs(value) > MAX_TRANSLATION) {
                throw new IllegalArgumentException(
                        name + " must be finite and within +/-" + MAX_TRANSLATION + ", got: " + value);
            }
        }

        public RigPose build() {
            if (entries.isEmpty() && hiddenSelf.isEmpty() && hiddenSubtree.isEmpty()) {
                return IDENTITY;
            }
            Map<String, PartTransform> frozen = new HashMap<>(entries.size() * 2);
            boolean nonUnitScale = false;
            for (Map.Entry<String, MutableTransform> e : entries.entrySet()) {
                MutableTransform m = e.getValue();
                if (m.sx != 1.0 || m.sy != 1.0 || m.sz != 1.0) {
                    nonUnitScale = true;
                }
                frozen.put(
                        e.getKey(),
                        new PartTransform(
                                m.qx, m.qy, m.qz, m.qw,
                                m.tx, m.ty, m.tz,
                                m.erx, m.ery, m.erz,
                                m.sx, m.sy, m.sz));
            }
            return new RigPose(
                    Collections.unmodifiableMap(frozen),
                    nonUnitScale,
                    Collections.unmodifiableSet(new HashSet<>(hiddenSelf)),
                    Collections.unmodifiableSet(new HashSet<>(hiddenSubtree)));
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
