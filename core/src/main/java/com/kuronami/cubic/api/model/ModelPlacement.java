package com.kuronami.cubic.api.model;

import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.internal.RigRasterizer;

/**
 * Immutable root placement descriptor positioning and orienting a Bedrock model in block or entity
 * space without injecting synthetic part names into the rig hierarchy.
 *
 * <p>Transforms are applied in {@code T * S * R} order (matching GeckoLib {@code GeoBlockRenderer}:
 * {@code translate -> scale(w, h, w) -> rotateBlock}). For {@link #BLOCK_CENTER_UP} and
 * {@link #BLOCK_CENTER_DOWN}, a pre-rotation offset of {@code (0, -0.5, 0)} keeps a standard
 * {@code [0, 1]^3} block model centered inside {@code [0, 1]^3} even under custom scaling.
 */
public final class ModelPlacement {
    private static final double HALF_PI = Math.PI * 0.5;

    /** Standard block facing North (unrotated model centered horizontally at {@code (0.5, 0, 0.5)}). */
    public static final ModelPlacement BLOCK_NORTH =
            new ModelPlacement(0.5, 0.0, 0.5, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);

    /** Standard block facing South ({@code YP(180°)} around {@code (0.5, 0, 0.5)}). */
    public static final ModelPlacement BLOCK_SOUTH =
            new ModelPlacement(0.5, 0.0, 0.5, 1.0, 1.0, 0.0, Math.PI, 0.0, 0.0, 0.0, 0.0);

    /** Standard block facing West ({@code YP(90°)} around {@code (0.5, 0, 0.5)}). */
    public static final ModelPlacement BLOCK_WEST =
            new ModelPlacement(0.5, 0.0, 0.5, 1.0, 1.0, 0.0, HALF_PI, 0.0, 0.0, 0.0, 0.0);

    /** Standard block facing East ({@code YP(270°)} around {@code (0.5, 0, 0.5)}). */
    public static final ModelPlacement BLOCK_EAST =
            new ModelPlacement(0.5, 0.0, 0.5, 1.0, 1.0, 0.0, 3.0 * HALF_PI, 0.0, 0.0, 0.0, 0.0);

    /**
     * Exact unmodified GeckoLib {@code GeoBlockRenderer} {@code Direction.UP} placement:
     * {@code XP(90°)} around {@code (0.5, 0.0, 0.5)}.
     */
    public static final ModelPlacement GECKOLIB_BLOCK_UP =
            new ModelPlacement(0.5, 0.0, 0.5, 1.0, 1.0, HALF_PI, 0.0, 0.0, 0.0, 0.0, 0.0);

    /**
     * Exact unmodified GeckoLib {@code GeoBlockRenderer} {@code Direction.DOWN} placement:
     * {@code XN(90°)} around {@code (0.5, 0.0, 0.5)}.
     */
    public static final ModelPlacement GECKOLIB_BLOCK_DOWN =
            new ModelPlacement(0.5, 0.0, 0.5, 1.0, 1.0, -HALF_PI, 0.0, 0.0, 0.0, 0.0, 0.0);

    /**
     * Center-pivoted {@code Direction.UP} placement: {@code XP(90°)} around block center
     * {@code (0.5, 0.5, 0.5)} so a {@code [0, 1]^3} block model remains inside {@code [0, 1]^3}.
     */
    public static final ModelPlacement BLOCK_CENTER_UP =
            new ModelPlacement(0.5, 0.5, 0.5, 1.0, 1.0, HALF_PI, 0.0, 0.0, 0.0, -0.5, 0.0);

    /**
     * Center-pivoted {@code Direction.DOWN} placement: {@code XN(90°)} around block center
     * {@code (0.5, 0.5, 0.5)} so a {@code [0, 1]^3} block model remains inside {@code [0, 1]^3}.
     */
    public static final ModelPlacement BLOCK_CENTER_DOWN =
            new ModelPlacement(0.5, 0.5, 0.5, 1.0, 1.0, -HALF_PI, 0.0, 0.0, 0.0, -0.5, 0.0);

    /** Unrotated entity origin {@code (0, 0, 0)} facing North. */
    public static final ModelPlacement ENTITY_ORIGIN =
            new ModelPlacement(0.0, 0.0, 0.0, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);

    private final double tx;
    private final double ty;
    private final double tz;
    private final double scaleW;
    private final double scaleH;
    private final double rotX;
    private final double rotY;
    private final double rotZ;
    private final double preOffsetX;
    private final double preOffsetY;
    private final double preOffsetZ;

    private ModelPlacement(
            double tx,
            double ty,
            double tz,
            double scaleW,
            double scaleH,
            double rotX,
            double rotY,
            double rotZ,
            double preOffsetX,
            double preOffsetY,
            double preOffsetZ) {
        validateFinite(tx, "tx");
        validateFinite(ty, "ty");
        validateFinite(tz, "tz");
        validateFinite(scaleW, "scaleW");
        validateFinite(scaleH, "scaleH");
        validateFinite(rotX, "rotX");
        validateFinite(rotY, "rotY");
        validateFinite(rotZ, "rotZ");
        validateFinite(preOffsetX, "preOffsetX");
        validateFinite(preOffsetY, "preOffsetY");
        validateFinite(preOffsetZ, "preOffsetZ");
        this.tx = tx;
        this.ty = ty;
        this.tz = tz;
        this.scaleW = scaleW;
        this.scaleH = scaleH;
        this.rotX = rotX;
        this.rotY = rotY;
        this.rotZ = rotZ;
        this.preOffsetX = preOffsetX;
        this.preOffsetY = preOffsetY;
        this.preOffsetZ = preOffsetZ;
    }

    /**
     * Entity placement matching GeckoLib {@code GeoEntityRenderer} yaw rotation
     * {@code YP(180° - bodyYawDeg)}.
     */
    public static ModelPlacement entityYaw(double bodyYawDeg) {
        validateFinite(bodyYawDeg, "bodyYawDeg");
        return new ModelPlacement(
                0.0, 0.0, 0.0, 1.0, 1.0,
                0.0, StrictMath.toRadians(180.0 - bodyYawDeg), 0.0,
                0.0, 0.0, 0.0);
    }

    /**
     * Creates a custom placement with translation {@code (tx, ty, tz)} in block units and intrinsic
     * ZYX Euler rotation {@code (rxRad, ryRad, rzRad)} in radians.
     */
    public static ModelPlacement of(
            double tx, double ty, double tz, double rxRad, double ryRad, double rzRad) {
        return new ModelPlacement(tx, ty, tz, 1.0, 1.0, rxRad, ryRad, rzRad, 0.0, 0.0, 0.0);
    }

    /**
     * Returns a copy of this placement with horizontal scale {@code scaleW} (X and Z) and vertical
     * scale {@code scaleH} (Y), applied in {@code T * S * R} order.
     */
    public ModelPlacement withScale(double scaleW, double scaleH) {
        return new ModelPlacement(
                tx, ty, tz, scaleW, scaleH, rotX, rotY, rotZ, preOffsetX, preOffsetY, preOffsetZ);
    }

    public double tx() {
        return tx;
    }

    public double ty() {
        return ty;
    }

    public double tz() {
        return tz;
    }

    public double scaleW() {
        return scaleW;
    }

    public double scaleH() {
        return scaleH;
    }

    public double rotX() {
        return rotX;
    }

    public double rotY() {
        return rotY;
    }

    public double rotZ() {
        return rotZ;
    }

    public boolean isIdentity() {
        return tx == 0.0
                && ty == 0.0
                && tz == 0.0
                && scaleW == 1.0
                && scaleH == 1.0
                && rotX == 0.0
                && rotY == 0.0
                && rotZ == 0.0
                && preOffsetX == 0.0
                && preOffsetY == 0.0
                && preOffsetZ == 0.0;
    }

    /**
     * Effective world translation including any pre-rotation pivot offset ({@code P + S * R * P_pre}).
     */
    public double[] effectiveTranslation() {
        if (preOffsetX == 0.0 && preOffsetY == 0.0 && preOffsetZ == 0.0) {
            return new double[] {tx, ty, tz};
        }
        double[] r = new double[9];
        RigRasterizer.eulerZYXToMat3(rotX, rotY, rotZ, r);
        double rx = r[0] * preOffsetX + r[1] * preOffsetY + r[2] * preOffsetZ;
        double ry = r[3] * preOffsetX + r[4] * preOffsetY + r[5] * preOffsetZ;
        double rz = r[6] * preOffsetX + r[7] * preOffsetY + r[8] * preOffsetZ;
        return new double[] {
            tx + scaleW * rx,
            ty + scaleH * ry,
            tz + scaleW * rz
        };
    }

    void applyTo(VoxelRigDef.Builder builder) {
        if (isIdentity()) {
            return;
        }
        double[] eff = effectiveTranslation();
        builder.rootPlacement(eff[0], eff[1], eff[2], scaleW, scaleH, rotX, rotY, rotZ);
    }

    private static void validateFinite(double v, String name) {
        if (!Double.isFinite(v)) {
            throw new IllegalArgumentException(name + " must be finite, got: " + v);
        }
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) return true;
        if (!(obj instanceof ModelPlacement o)) return false;
        return Double.compare(tx, o.tx) == 0
                && Double.compare(ty, o.ty) == 0
                && Double.compare(tz, o.tz) == 0
                && Double.compare(scaleW, o.scaleW) == 0
                && Double.compare(scaleH, o.scaleH) == 0
                && Double.compare(rotX, o.rotX) == 0
                && Double.compare(rotY, o.rotY) == 0
                && Double.compare(rotZ, o.rotZ) == 0
                && Double.compare(preOffsetX, o.preOffsetX) == 0
                && Double.compare(preOffsetY, o.preOffsetY) == 0
                && Double.compare(preOffsetZ, o.preOffsetZ) == 0;
    }

    @Override
    public int hashCode() {
        int h = Double.hashCode(tx);
        h = 31 * h + Double.hashCode(ty);
        h = 31 * h + Double.hashCode(tz);
        h = 31 * h + Double.hashCode(scaleW);
        h = 31 * h + Double.hashCode(scaleH);
        h = 31 * h + Double.hashCode(rotX);
        h = 31 * h + Double.hashCode(rotY);
        h = 31 * h + Double.hashCode(rotZ);
        h = 31 * h + Double.hashCode(preOffsetX);
        h = 31 * h + Double.hashCode(preOffsetY);
        h = 31 * h + Double.hashCode(preOffsetZ);
        return h;
    }

    @Override
    public String toString() {
        return "ModelPlacement[t=(" + tx + "," + ty + "," + tz
                + "), s=(" + scaleW + "," + scaleH
                + "), r=(" + rotX + "," + rotY + "," + rotZ + ")]";
    }
}
