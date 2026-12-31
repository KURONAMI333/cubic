package com.kuronami.cubic.api.motion;

import java.util.Arrays;

/**
 * Generic pinned-ends PBD rope simulator with catenary initialization, hysteresis output,
 * optional per-node masses and external point loads (stabilized via substepping and dual-end
 * tether constraints), collider pushout, and continuous point/tangent sampling.
 */
public final class RopeSim {
    private static final double DAMPING = 0.94;
    private static final double BEND_STIFFNESS = 0.25;
    private static final int LOADED_SUBSTEPS = 4;
    private static final int LOADED_MIN_ITERATIONS = 8;
    private static final double TETHER_SLACK = 1.005;

    private final RopeConfig config;
    private final int nodeCount;
    private final double[] pos;
    private final double[] prev;
    private final double[] stable;
    private final double[] nodeMass;
    private final double[] invMass;
    private final double[] extraForce;
    private final double hysteresisDistSq;

    private boolean hasCustomLoads;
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
        this.nodeMass = new double[nodeCount];
        this.invMass = new double[nodeCount];
        this.extraForce = new double[nodeCount * 3];
        Arrays.fill(this.nodeMass, 1.0);
        Arrays.fill(this.invMass, 1.0);
        this.invMass[0] = 0.0;
        this.invMass[nodeCount - 1] = 0.0;

        double hDist = config.hysteresisCells() * config.cellSize();
        this.hysteresisDistSq = hDist * hDist;
    }

    public RopeSim() {
        this(RopeConfig.DEFAULT);
    }

    /**
     * Sets the relative mass of a rope node (default {@code 1.0}). Interior nodes with larger mass
     * resist PBD displacement more strongly while dual-end tether and substepping prevent stretch.
     */
    public void setNodeMass(int node, double mass) {
        checkNodeIndex(node);
        if (!Double.isFinite(mass) || mass <= 0.0) {
            throw new IllegalArgumentException("mass must be finite and > 0: " + mass);
        }
        nodeMass[node] = mass;
        if (node > 0 && node < nodeCount - 1) {
            invMass[node] = 1.0 / mass;
        }
        recomputeCustomLoadsFlag();
    }

    public double nodeMass(int node) {
        checkNodeIndex(node);
        return nodeMass[node];
    }

    /**
     * Sets a persistent external force vector (in mass * block / s^2 units) applied to {@code node}.
     */
    public void setNodeExtraForce(int node, double fx, double fy, double fz) {
        checkNodeIndex(node);
        if (!Double.isFinite(fx) || !Double.isFinite(fy) || !Double.isFinite(fz)) {
            throw new IllegalArgumentException("extra force components must be finite");
        }
        int idx = node * 3;
        extraForce[idx] = fx;
        extraForce[idx + 1] = fy;
        extraForce[idx + 2] = fz;
        recomputeCustomLoadsFlag();
    }

    /**
     * Resets all node masses to {@code 1.0} and clears all extra node forces.
     */
    public void clearNodeLoads() {
        Arrays.fill(nodeMass, 1.0);
        Arrays.fill(invMass, 1.0);
        invMass[0] = 0.0;
        invMass[nodeCount - 1] = 0.0;
        Arrays.fill(extraForce, 0.0);
        hasCustomLoads = false;
    }

    /**
     * Evaluates position and unit tangent along the current simulated rope polyline at normalized
     * parameter {@code t01 in [0, 1]}. Either output array may be {@code null}.
     */
    public void samplePointAndTangent(double t01, double[] posOut3, double[] tanOut3) {
        double t = Double.isFinite(t01) ? Math.max(0.0, Math.min(1.0, t01)) : 0.0;
        double segPos = t * (nodeCount - 1);
        int i0 = Math.min(nodeCount - 2, Math.max(0, (int) Math.floor(segPos)));
        int i1 = i0 + 1;
        double frac = Math.max(0.0, Math.min(1.0, segPos - i0));

        int o0 = i0 * 3;
        int o1 = i1 * 3;
        double ax = pos[o0];
        double ay = pos[o0 + 1];
        double az = pos[o0 + 2];
        double bx = pos[o1];
        double by = pos[o1 + 1];
        double bz = pos[o1 + 2];

        if (posOut3 != null) {
            if (posOut3.length < 3) {
                throw new IllegalArgumentException("posOut3 must have length >= 3");
            }
            posOut3[0] = ax + (bx - ax) * frac;
            posOut3[1] = ay + (by - ay) * frac;
            posOut3[2] = az + (bz - az) * frac;
        }
        if (tanOut3 != null) {
            if (tanOut3.length < 3) {
                throw new IllegalArgumentException("tanOut3 must have length >= 3");
            }
            double dx = bx - ax;
            double dy = by - ay;
            double dz = bz - az;
            double lenSq = dx * dx + dy * dy + dz * dz;
            if (lenSq > 1e-24) {
                double invLen = 1.0 / Math.sqrt(lenSq);
                tanOut3[0] = dx * invLen;
                tanOut3[1] = dy * invLen;
                tanOut3[2] = dz * invLen;
            } else {
                tanOut3[0] = 1.0;
                tanOut3[1] = 0.0;
                tanOut3[2] = 0.0;
            }
        }
    }

    /**
     * Advances the rope simulation using wind, timing, and collision constraints (capsules, sphere,
     * plane, cylinder) from {@code motionStep}.
     */
    public boolean step(
            double x0, double y0, double z0,
            double x1, double y1, double z1,
            MotionStep motionStep,
            double slackFactor) {
        if (motionStep == null) {
            this.stableChanged = false;
            return false;
        }
        return stepInternal(
                x0, y0, z0, x1, y1, z1,
                motionStep.windX, motionStep.windY, motionStep.windZ,
                motionStep.timeSec, motionStep.dt, slackFactor, motionStep);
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
        return stepInternal(x0, y0, z0, x1, y1, z1, windX, windY, windZ, timeSec, dt, slackFactor, null);
    }

    private boolean stepInternal(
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
        double slackFactor,
        MotionStep colliderStep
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
        int subSteps = hasCustomLoads ? LOADED_SUBSTEPS : 1;
        double subDt = clampedDt / subSteps;
        double dtSq = subDt * subDt;
        double damp = Math.pow(DAMPING, subDt * 20.0);
        double maxDisp = config.maxDispPerStep();
        double maxDispSq = maxDisp * maxDisp;

        double wx = Float.isFinite(windX) ? windX : 0.0;
        double wy = Float.isFinite(windY) ? windY : 0.0;
        double wz = Float.isFinite(windZ) ? windZ : 0.0;
        double tSec = Double.isFinite(timeSec) ? timeSec : 0.0;
        double windMag = Math.sqrt(wx * wx + wy * wy + wz * wz);
        double gravity = config.gravity();

        double segLenSq = segLen * segLen;
        double bendLenSq = (2.0 * segLen) * (2.0 * segLen);
        int iterations = hasCustomLoads
                ? Math.max(config.pbdIterations(), LOADED_MIN_ITERATIONS)
                : config.pbdIterations();

        for (int sub = 0; sub < subSteps; sub++) {
            double curTime = tSec + sub * subDt;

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
                    ? 1.0 + 0.28 * Math.sin(curTime * (4.5 + windMag * 0.7) + frac * 4.2)
                    : 1.0;

                double im = invMass[i];
                double ax = wx * wave * 2.5 * im + extraForce[idx] * im;
                double ay = wy * wave * 2.5 * im - gravity + extraForce[idx + 1] * im;
                double az = wz * wave * 2.5 * im + extraForce[idx + 2] * im;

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

            for (int iter = 0; iter < iterations; iter++) {
                for (int i = 0; i < nodeCount - 1; i++) {
                    solveDistancePade(i * 3, (i + 1) * 3, segLenSq, invMass[i], invMass[i + 1], 1.0);
                }
                if (hasCustomLoads) {
                    for (int i = nodeCount - 2; i >= 0; i--) {
                        solveDistancePade(i * 3, (i + 1) * 3, segLenSq, invMass[i], invMass[i + 1], 1.0);
                    }
                    solveDualEndTether(segLen);
                }
                for (int i = 0; i < nodeCount - 2; i++) {
                    solveDistancePade(i * 3, (i + 2) * 3, bendLenSq, invMass[i], invMass[i + 2], BEND_STIFFNESS);
                }
                if (colliderStep != null) {
                    applyColliders(colliderStep);
                }
                setPinnedEnd(0, x0, y0, z0);
                setPinnedEnd(nodeCount - 1, x1, y1, z1);
            }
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

    /**
     * Bounds every interior node's distance to both pinned endpoints and prevents runaway stretch
     * under heavy intermediate point loads (e.g. 10x mass ratio).
     */
    private void solveDualEndTether(double segLen) {
        int lastNode = nodeCount - 1;
        int endIdx = lastNode * 3;
        double x0 = pos[0], y0 = pos[1], z0 = pos[2];
        double x1 = pos[endIdx], y1 = pos[endIdx + 1], z1 = pos[endIdx + 2];

        for (int i = 1; i < lastNode; i++) {
            int idx = i * 3;
            double maxDist0 = i * segLen * TETHER_SLACK;
            double dx0 = pos[idx] - x0;
            double dy0 = pos[idx + 1] - y0;
            double dz0 = pos[idx + 2] - z0;
            double d0Sq = dx0 * dx0 + dy0 * dy0 + dz0 * dz0;
            if (d0Sq > maxDist0 * maxDist0 && d0Sq > 1e-12) {
                double s = maxDist0 / Math.sqrt(d0Sq);
                pos[idx] = x0 + dx0 * s;
                pos[idx + 1] = y0 + dy0 * s;
                pos[idx + 2] = z0 + dz0 * s;
            }

            double maxDist1 = (lastNode - i) * segLen * TETHER_SLACK;
            double dx1 = pos[idx] - x1;
            double dy1 = pos[idx + 1] - y1;
            double dz1 = pos[idx + 2] - z1;
            double d1Sq = dx1 * dx1 + dy1 * dy1 + dz1 * dz1;
            if (d1Sq > maxDist1 * maxDist1 && d1Sq > 1e-12) {
                double s = maxDist1 / Math.sqrt(d1Sq);
                pos[idx] = x1 + dx1 * s;
                pos[idx + 1] = y1 + dy1 * s;
                pos[idx + 2] = z1 + dz1 * s;
            }
        }
    }

    private void applyColliders(MotionStep step) {
        boolean hasSphere = step.sphereActive;
        int capCount = step.colliderCount();
        boolean hasPlane = step.planeActive;
        boolean hasCylinder = step.cylinderActive;
        if (!hasSphere && capCount == 0 && !hasPlane && !hasCylinder) {
            return;
        }

        double sr = step.sphereRadius;
        double srSq = sr * sr;
        double cylR = step.cylinderRadius;
        double cylRSq = cylR * cylR;

        for (int i = 1; i < nodeCount - 1; i++) {
            int idx = i * 3;
            double px = pos[idx];
            double py = pos[idx + 1];
            double pz = pos[idx + 2];

            if (hasSphere) {
                double dx = px - step.sphereX;
                double dy = py - step.sphereY;
                double dz = pz - step.sphereZ;
                double dSq = dx * dx + dy * dy + dz * dz;
                if (dSq < srSq) {
                    if (dSq > 1e-12) {
                        double scale = sr / Math.sqrt(dSq);
                        px = step.sphereX + dx * scale;
                        py = step.sphereY + dy * scale;
                        pz = step.sphereZ + dz * scale;
                    } else {
                        py = step.sphereY + sr;
                    }
                }
            }

            for (int k = 0; k < capCount; k++) {
                double cx = step.capsuleX(k);
                double cy0 = step.capsuleY0(k);
                double cy1 = step.capsuleY1(k);
                double cz = step.capsuleZ(k);
                double cr = step.capsuleRadius(k);
                double crSq = cr * cr;

                double closestY = Math.max(cy0, Math.min(cy1, py));
                double dx = px - cx;
                double dy = py - closestY;
                double dz = pz - cz;
                double dSq = dx * dx + dy * dy + dz * dz;
                if (dSq < crSq) {
                    if (dSq > 1e-12) {
                        double scale = cr / Math.sqrt(dSq);
                        px = cx + dx * scale;
                        py = closestY + dy * scale;
                        pz = cz + dz * scale;
                    } else {
                        px = cx + cr;
                    }
                }
            }

            if (hasCylinder && py >= step.cylinderMinY && py <= step.cylinderMaxY) {
                double dx = px - step.cylinderX;
                double dz = pz - step.cylinderZ;
                double dSq = dx * dx + dz * dz;
                if (dSq < cylRSq) {
                    if (dSq > 1e-12) {
                        double scale = cylR / Math.sqrt(dSq);
                        px = step.cylinderX + dx * scale;
                        pz = step.cylinderZ + dz * scale;
                    } else {
                        px = step.cylinderX + cylR;
                    }
                }
            }

            if (hasPlane) {
                double dist = (px - step.planePointX) * step.planeNormalX
                    + (py - step.planePointY) * step.planeNormalY
                    + (pz - step.planePointZ) * step.planeNormalZ;
                if (dist < step.planeMinDist) {
                    double push = step.planeMinDist - dist;
                    px += step.planeNormalX * push;
                    py += step.planeNormalY * push;
                    pz += step.planeNormalZ * push;
                }
            }

            pos[idx] = px;
            pos[idx + 1] = py;
            pos[idx + 2] = pz;
        }
    }

    private void recomputeCustomLoadsFlag() {
        boolean custom = false;
        for (int i = 1; i < nodeCount - 1; i++) {
            if (Double.compare(nodeMass[i], 1.0) != 0) {
                custom = true;
                break;
            }
            int idx = i * 3;
            if (extraForce[idx] != 0.0 || extraForce[idx + 1] != 0.0 || extraForce[idx + 2] != 0.0) {
                custom = true;
                break;
            }
        }
        this.hasCustomLoads = custom;
    }

    private void checkNodeIndex(int node) {
        if (node < 0 || node >= nodeCount) {
            throw new IndexOutOfBoundsException("Node index out of range [0, " + nodeCount + "): " + node);
        }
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
