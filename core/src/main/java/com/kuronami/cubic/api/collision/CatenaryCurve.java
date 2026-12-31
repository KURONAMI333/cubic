package com.kuronami.cubic.api.collision;

import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelColor;
import java.util.Objects;

/**
 * Deterministic closed-form catenary curve using {@link StrictMath} for client/server-identical
 * walkable rope bridges, suspension cables, and loaded hanging spans.
 *
 * <p>Because the curve is evaluated analytically with {@link StrictMath}, both client and dedicated
 * server produce bit-identical polylines and {@link VoxelCollider} instances without network sync
 * of simulation state.
 */
public final class CatenaryCurve {
    private static final double CATENARY_SHAPE_K = 1.5;
    private static final double COSH_K = StrictMath.cosh(CATENARY_SHAPE_K);
    private static final double INV_COSH_K_MINUS_1 = 1.0 / (COSH_K - 1.0);
    private static final int COLLIDER_COLOR = VoxelColor.FLAG_OCCUPIED | 0x00FFFFFF;

    private final double x0;
    private final double y0;
    private final double z0;
    private final double x1;
    private final double y1;
    private final double z1;
    private final double sag;
    private final double loadT;
    private final double loadExtraSag;

    private CatenaryCurve(
            double x0, double y0, double z0,
            double x1, double y1, double z1,
            double sag,
            double loadT,
            double loadExtraSag) {
        if (!Double.isFinite(x0) || !Double.isFinite(y0) || !Double.isFinite(z0)
                || !Double.isFinite(x1) || !Double.isFinite(y1) || !Double.isFinite(z1)) {
            throw new IllegalArgumentException("Catenary endpoints must be finite");
        }
        if (!Double.isFinite(sag) || sag < 0.0) {
            throw new IllegalArgumentException("sag must be finite and >= 0: " + sag);
        }
        if (!Double.isFinite(loadExtraSag) || loadExtraSag < 0.0) {
            throw new IllegalArgumentException("loadExtraSag must be finite and >= 0: " + loadExtraSag);
        }
        if (loadExtraSag > 0.0 && (!Double.isFinite(loadT) || loadT <= 0.0 || loadT >= 1.0)) {
            throw new IllegalArgumentException("loadT must be in (0, 1) when loadExtraSag > 0: " + loadT);
        }
        this.x0 = x0;
        this.y0 = y0;
        this.z0 = z0;
        this.x1 = x1;
        this.y1 = y1;
        this.z1 = z1;
        this.sag = sag;
        this.loadT = loadExtraSag > 0.0 ? loadT : 0.5;
        this.loadExtraSag = loadExtraSag;
    }

    /**
     * Creates an unloaded deterministic catenary between {@code (x0, y0, z0)} and {@code (x1, y1, z1)}
     * with maximum midpoint drop {@code sag} in block units.
     */
    public static CatenaryCurve of(
            double x0, double y0, double z0,
            double x1, double y1, double z1,
            double sag) {
        return new CatenaryCurve(x0, y0, z0, x1, y1, z1, sag, 0.5, 0.0);
    }

    /**
     * Creates a loaded deterministic catenary with an additional concentrated point load at
     * normalized span position {@code loadT in (0, 1)} causing extra drop {@code loadExtraSag}.
     */
    public static CatenaryCurve ofLoaded(
            double x0, double y0, double z0,
            double x1, double y1, double z1,
            double sag,
            double loadT,
            double loadExtraSag) {
        return new CatenaryCurve(x0, y0, z0, x1, y1, z1, sag, loadT, loadExtraSag);
    }

    public double x0() {
        return x0;
    }

    public double y0() {
        return y0;
    }

    public double z0() {
        return z0;
    }

    public double x1() {
        return x1;
    }

    public double y1() {
        return y1;
    }

    public double z1() {
        return z1;
    }

    public double sag() {
        return sag;
    }

    public double loadT() {
        return loadT;
    }

    public double loadExtraSag() {
        return loadExtraSag;
    }

    /**
     * Evaluates position and normalized tangent at {@code t01 in [0, 1]} using {@link StrictMath}.
     * Either output array may be {@code null} if not needed.
     */
    public void samplePointAndTangent(double t01, double[] posOut3, double[] tanOut3) {
        double t = Double.isFinite(t01) ? Math.max(0.0, Math.min(1.0, t01)) : 0.0;
        double dx = x1 - x0;
        double dy = y1 - y0;
        double dz = z1 - z0;

        double s = 2.0 * t - 1.0;
        double catBasis = (COSH_K - StrictMath.cosh(CATENARY_SHAPE_K * s)) * INV_COSH_K_MINUS_1;
        double loadBasis = 0.0;
        if (loadExtraSag > 0.0) {
            loadBasis = t <= loadT ? (t / loadT) : ((1.0 - t) / (1.0 - loadT));
        }

        if (posOut3 != null) {
            if (posOut3.length < 3) {
                throw new IllegalArgumentException("posOut3 must have length >= 3");
            }
            posOut3[0] = x0 + dx * t;
            posOut3[1] = y0 + dy * t - sag * catBasis - loadExtraSag * loadBasis;
            posOut3[2] = z0 + dz * t;
        }

        if (tanOut3 != null) {
            if (tanOut3.length < 3) {
                throw new IllegalArgumentException("tanOut3 must have length >= 3");
            }
            // d/dt of (-sag * catBasis) = +sag * (2 * k * sinh(k * s)) / (cosh(k) - 1)
            double dCatDt = 2.0 * CATENARY_SHAPE_K * StrictMath.sinh(CATENARY_SHAPE_K * s) * INV_COSH_K_MINUS_1;
            double dLoadDt = 0.0;
            if (loadExtraSag > 0.0) {
                if (t < loadT) {
                    dLoadDt = -loadExtraSag / loadT;
                } else if (t > loadT) {
                    dLoadDt = loadExtraSag / (1.0 - loadT);
                }
            }
            double tx = dx;
            double ty = dy + sag * dCatDt + dLoadDt;
            double tz = dz;
            double lenSq = tx * tx + ty * ty + tz * tz;
            if (lenSq > 1e-24) {
                double invLen = 1.0 / StrictMath.sqrt(lenSq);
                tanOut3[0] = tx * invLen;
                tanOut3[1] = ty * invLen;
                tanOut3[2] = tz * invLen;
            } else {
                tanOut3[0] = 1.0;
                tanOut3[1] = 0.0;
                tanOut3[2] = 0.0;
            }
        }
    }

    /**
     * Samples {@code sampleCount >= 2} points uniformly in parameter {@code t in [0, 1]} into a
     * flat {@code [x0, y0, z0, x1, y1, z1, ...]} array.
     */
    public double[] samplePolyline(int sampleCount) {
        if (sampleCount < 2) {
            throw new IllegalArgumentException("sampleCount must be >= 2: " + sampleCount);
        }
        double[] out = new double[sampleCount * 3];
        double[] pt = new double[3];
        double inv = 1.0 / (sampleCount - 1);
        for (int i = 0; i < sampleCount; i++) {
            samplePointAndTangent(i * inv, pt, null);
            int o = i * 3;
            out[o] = pt[0];
            out[o + 1] = pt[1];
            out[o + 2] = pt[2];
        }
        return out;
    }

    /**
     * Bakes a thin 1-voxel-wide deterministic {@link VoxelCollider} along this catenary curve.
     */
    public VoxelCollider bakeCollider(GridBaker baker, GridSpec spec) {
        return bakeCollider(baker, spec, 0.0, 0.0);
    }

    /**
     * Bakes a deterministic {@link VoxelCollider} along this catenary curve with optional lateral
     * {@code halfWidth} (perpendicular to the horizontal span) and downward {@code thickness}
     * (block units), suitable for walkable rope bridges.
     */
    public VoxelCollider bakeCollider(GridBaker baker, GridSpec spec, double halfWidth, double thickness) {
        Objects.requireNonNull(baker, "baker");
        Objects.requireNonNull(spec, "spec");
        if (!Double.isFinite(halfWidth) || halfWidth < 0.0) {
            throw new IllegalArgumentException("halfWidth must be finite and >= 0: " + halfWidth);
        }
        if (!Double.isFinite(thickness) || thickness < 0.0) {
            throw new IllegalArgumentException("thickness must be finite and >= 0: " + thickness);
        }

        double spanLen = StrictMath.sqrt(
                (x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0) + (z1 - z0) * (z1 - z0));
        double approxArcLen = spanLen + 2.0 * (sag + loadExtraSag);
        int n = spec.cellsPerBlock();
        int samples = Math.max(4, Math.min(4096, (int) Math.ceil(approxArcLen * n * 2.0) + 2));

        double hx = x1 - x0;
        double hz = z1 - z0;
        double hLen = StrictMath.hypot(hx, hz);
        double perpX = hLen > 1e-9 ? (-hz / hLen) : 0.0;
        double perpZ = hLen > 1e-9 ? (hx / hLen) : 1.0;

        int widthSteps = halfWidth > 0.0
                ? Math.max(1, (int) Math.ceil((2.0 * halfWidth) * n))
                : 0;
        int thickSteps = thickness > 0.0
                ? Math.max(1, (int) Math.ceil(thickness * n))
                : 0;

        double[] centerLine = samplePolyline(samples);
        int[] pattern = {COLLIDER_COLOR};

        return baker.bakeCustomCollider(spec, null, writer -> {
            if (widthSteps == 0 && thickSteps == 0) {
                writer.drawPolyline(centerLine, samples, pattern, 1);
                return;
            }
            double[] offsetLine = new double[samples * 3];
            int wCount = widthSteps == 0 ? 1 : (widthSteps + 1);
            int tCount = thickSteps == 0 ? 1 : (thickSteps + 1);
            for (int iw = 0; iw < wCount; iw++) {
                double wOff = widthSteps == 0
                        ? 0.0
                        : (-halfWidth + (2.0 * halfWidth * iw) / widthSteps);
                double ox = perpX * wOff;
                double oz = perpZ * wOff;
                for (int it = 0; it < tCount; it++) {
                    double yOff = thickSteps == 0 ? 0.0 : (-thickness * it / thickSteps);
                    for (int i = 0; i < samples; i++) {
                        int o = i * 3;
                        offsetLine[o] = centerLine[o] + ox;
                        offsetLine[o + 1] = centerLine[o + 1] + yOff;
                        offsetLine[o + 2] = centerLine[o + 2] + oz;
                    }
                    writer.drawPolyline(offsetLine, samples, pattern, 1);
                }
            }
        });
    }
}
