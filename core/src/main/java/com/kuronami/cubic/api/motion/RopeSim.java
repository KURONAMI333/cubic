package com.kuronami.cubic.api.motion;

import java.util.Arrays;

/**
 * Generic pinned-ends PBD rope simulator with catenary initialization and hysteresis output.
 */
public final class RopeSim {
    private static final double DAMPING = 0.94;
    private static final double BEND_STIFFNESS = 0.25;

    private final RopeConfig config;
    private final int nodeCount;
    private final double[] pos;
    private final double[] prev;
    private final double[] stable;
    private final double hysteresisDistSq;

    private boolean initialized;
    private boolean stableChanged;

    public RopeSim(RopeConfig config) {
        if (config == null) {
            throw new IllegalArgumentException("config must not be null");
        }
        this.config = config;
        this.nodeCount = config.nodeCount();
        this.pos = new double[nodeCount * 3];
        this.prev = new double[nodeCount * 3];
        this.stable = new double[nodeCount * 3];

        double hDist = config.hysteresisCells() * config.cellSize();
        this.hysteresisDistSq = hDist * hDist;
    }

    public RopeSim() {
        this(RopeConfig.DEFAULT);
    }

    /**
     * Advances the rope simulation with strictly pinned endpoints {@code (x0,y0,z0)} and {@code (x1,y1,z1)}.
     */
    public boolean step(
        double x0,
        double y0,
        double z0,
        double x1,
        double y1,
        double z1,
        float windX,
        float windY,
        float windZ,
        double timeSec,
        double dt,
        double slackFactor
    ) {
        if (!Double.isFinite(x0) || !Double.isFinite(y0) || !Double.isFinite(z0)
            || !Double.isFinite(x1) || !Double.isFinite(y1) || !Double.isFinite(z1)) {
            this.stableChanged = false;
            return false;
        }

        double slack = Double.isFinite(slackFactor) ? Math.max(1.0, slackFactor) : 1.0;
        double chord = Math.sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0) + (z1 - z0) * (z1 - z0));
        double totalLen = Math.max(chord * slack, 1e-4);
        double segLen = totalLen / (nodeCount - 1);

        boolean needsCatenary = !initialized || hasNonFiniteNodes() || endpointsJumped(x0, y0, z0, x1, y1, z1, totalLen);
        if (needsCatenary) {
            placeCatenary(x0, y0, z0, x1, y1, z1, totalLen, chord);
            this.initialized = true;
            this.stableChanged = true;
            return true;
        }

        if (!Double.isFinite(dt) || dt <= 0.0) {
            this.stableChanged = false;
            return false;
        }

        double clampedDt = Math.min(dt, 0.05);
        double dtSq = clampedDt * clampedDt;
        double damp = Math.pow(DAMPING, clampedDt * 20.0);
        double maxDisp = config.maxDispPerStep();
        double maxDispSq = maxDisp * maxDisp;

        double wx = Float.isFinite(windX) ? windX : 0.0;
        double wy = Float.isFinite(windY) ? windY : 0.0;
        double wz = Float.isFinite(windZ) ? windZ : 0.0;
        double tSec = Double.isFinite(timeSec) ? timeSec : 0.0;
        double windMag = Math.sqrt(wx * wx + wy * wy + wz * wz);
        double gravity = config.gravity();

        // Pin endpoints strictly.
        setPinnedEnd(0, x0, y0, z0);
        setPinnedEnd(nodeCount - 1, x1, y1, z1);

        for (int i = 1; i < nodeCount - 1; i++) {
            int idx = i * 3;
            double px = pos[idx];
            double py = pos[idx + 1];
            double pz = pos[idx + 2];

            double dx = px - prev[idx];
            double dy = py - prev[idx + 1];
            double dz = pz - prev[idx + 2];

            double dSq = dx * dx + dy * dy + dz * dz;
            if (dSq > maxDispSq) {
                double s = maxDisp / Math.sqrt(dSq);
                dx *= s;
                dy *= s;
                dz *= s;
            }

            double frac = (double) i / (nodeCount - 1);
            double wave = windMag > 1e-5
                ? 1.0 + 0.28 * Math.sin(tSec * (4.5 + windMag * 0.7) + frac * 4.2)
                : 1.0;

            double ax = wx * wave * 2.5;
            double ay = wy * wave * 2.5 - gravity;
            double az = wz * wave * 2.5;

            double stepX = dx * damp + ax * dtSq;
            double stepY = dy * damp + ay * dtSq;
            double stepZ = dz * damp + az * dtSq;

            double stepSq = stepX * stepX + stepY * stepY + stepZ * stepZ;
            if (stepSq > maxDispSq) {
                double s = maxDisp / Math.sqrt(stepSq);
                stepX *= s;
                stepY *= s;
                stepZ *= s;
            }

            prev[idx] = px;
            prev[idx + 1] = py;
            prev[idx + 2] = pz;
            pos[idx] = px + stepX;
            pos[idx + 1] = py + stepY;
            pos[idx + 2] = pz + stepZ;
        }

        double segLenSq = segLen * segLen;
        double bendLenSq = (2.0 * segLen) * (2.0 * segLen);
        int iterations = config.pbdIterations();

        for (int iter = 0; iter < iterations; iter++) {
            for (int i = 0; i < nodeCount - 1; i++) {
                double invMassA = i == 0 ? 0.0 : 1.0;
                double invMassB = (i + 1) == (nodeCount - 1) ? 0.0 : 1.0;
                solveDistancePade(i * 3, (i + 1) * 3, segLenSq, invMassA, invMassB, 1.0);
            }
            for (int i = 0; i < nodeCount - 2; i++) {
                double invMassA = i == 0 ? 0.0 : 1.0;
                double invMassB = (i + 2) == (nodeCount - 1) ? 0.0 : 1.0;
                solveDistancePade(i * 3, (i + 2) * 3, bendLenSq, invMassA, invMassB, BEND_STIFFNESS);
            }
            setPinnedEnd(0, x0, y0, z0);
            setPinnedEnd(nodeCount - 1, x1, y1, z1);
        }

        if (hasNonFiniteNodes()) {
            placeCatenary(x0, y0, z0, x1, y1, z1, totalLen, chord);
            this.stableChanged = true;
            return true;
        }

        boolean changed = false;
        for (int i = 0; i < nodeCount; i++) {
            int idx = i * 3;
            double dx = pos[idx] - stable[idx];
            double dy = pos[idx + 1] - stable[idx + 1];
            double dz = pos[idx + 2] - stable[idx + 2];
            if (dx * dx + dy * dy + dz * dz > hysteresisDistSq) {
                stable[idx] = pos[idx];
                stable[idx + 1] = pos[idx + 1];
                stable[idx + 2] = pos[idx + 2];
                changed = true;
            }
        }
        this.stableChanged = changed;
        return changed;
    }

    private void solveDistancePade(
        int idxA,
        int idxB,
        double restSq,
        double invMassA,
        double invMassB,
        double stiffness
    ) {
        double invMassSum = invMassA + invMassB;
        if (invMassSum <= 0.0) {
            return;
        }
        double dx = pos[idxB] - pos[idxA];
        double dy = pos[idxB + 1] - pos[idxA + 1];
        double dz = pos[idxB + 2] - pos[idxA + 2];
        double distSq = dx * dx + dy * dy + dz * dz;
        double denom = restSq + 3.0 * distSq;
        if (denom <= 1e-12) {
            return;
        }
        double corr = (2.0 * (distSq - restSq) / denom) * (stiffness / invMassSum);
        if (invMassA > 0.0) {
            double sA = corr * invMassA;
            pos[idxA] += dx * sA;
            pos[idxA + 1] += dy * sA;
            pos[idxA + 2] += dz * sA;
        }
        if (invMassB > 0.0) {
            double sB = corr * invMassB;
            pos[idxB] -= dx * sB;
            pos[idxB + 1] -= dy * sB;
            pos[idxB + 2] -= dz * sB;
        }
    }

    private void placeCatenary(
        double x0,
        double y0,
        double z0,
        double x1,
        double y1,
        double z1,
        double totalLen,
        double chord
    ) {
        double sag = Math.sqrt(Math.max(0.0, totalLen * totalLen - chord * chord)) * 0.35;
        for (int i = 0; i < nodeCount; i++) {
            double t = (double) i / (nodeCount - 1);
            double x = x0 + (x1 - x0) * t;
            double y = y0 + (y1 - y0) * t - 4.0 * sag * t * (1.0 - t);
            double z = z0 + (z1 - z0) * t;
            int idx = i * 3;
            pos[idx] = x;
            pos[idx + 1] = y;
            pos[idx + 2] = z;
            prev[idx] = x;
            prev[idx + 1] = y;
            prev[idx + 2] = z;
            stable[idx] = x;
            stable[idx + 1] = y;
            stable[idx + 2] = z;
        }
    }

    private void setPinnedEnd(int nodeIndex, double x, double y, double z) {
        int idx = nodeIndex * 3;
        pos[idx] = x;
        pos[idx + 1] = y;
        pos[idx + 2] = z;
        prev[idx] = x;
        prev[idx + 1] = y;
        prev[idx + 2] = z;
    }

    private boolean endpointsJumped(
        double x0,
        double y0,
        double z0,
        double x1,
        double y1,
        double z1,
        double totalLen
    ) {
        double limit = Math.max(2.0, totalLen * 0.75);
        double limitSq = limit * limit;
        int endIdx = (nodeCount - 1) * 3;
        double d0Sq = (x0 - pos[0]) * (x0 - pos[0])
            + (y0 - pos[1]) * (y0 - pos[1])
            + (z0 - pos[2]) * (z0 - pos[2]);
        double d1Sq = (x1 - pos[endIdx]) * (x1 - pos[endIdx])
            + (y1 - pos[endIdx + 1]) * (y1 - pos[endIdx + 1])
            + (z1 - pos[endIdx + 2]) * (z1 - pos[endIdx + 2]);
        return d0Sq > limitSq || d1Sq > limitSq;
    }

    private boolean hasNonFiniteNodes() {
        for (int i = 0; i < pos.length; i++) {
            if (!Double.isFinite(pos[i]) || !Double.isFinite(prev[i])) {
                return true;
            }
        }
        return false;
    }

    public RopeConfig config() {
        return config;
    }

    public int nodeCount() {
        return nodeCount;
    }

    public double[] positions() {
        return pos;
    }

    public double[] stablePositions() {
        return stable;
    }

    public boolean wasStableChanged() {
        return stableChanged;
    }

    public boolean isInitialized() {
        return initialized;
    }

    public void reset() {
        Arrays.fill(pos, 0.0);
        Arrays.fill(prev, 0.0);
        Arrays.fill(stable, 0.0);
        this.initialized = false;
        this.stableChanged = false;
    }
}
