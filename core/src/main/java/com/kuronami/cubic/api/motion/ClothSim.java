package com.kuronami.cubic.api.motion;

/**
 * Generic W x H Verlet + sqrt-free Pade PBD cloth simulator.
 */
public final class ClothSim {
    private static final double STRUCTURAL_X_STIFFNESS = 0.95;
    private static final double STRUCTURAL_Y_STIFFNESS = 1.00;
    private static final double SHEAR_STIFFNESS = 0.55;
    private static final double BEND_STIFFNESS = 0.35;
    private static final double TETHER_SLACK = 1.04;

    private final ClothConfig config;
    private final int cols;
    private final int rows;
    private final int particleCount;

    private final double[] pos;
    private final double[] prev;
    private final double[] stable;

    private final double restDx;
    private final double restDy;
    private final double restDiag;
    private final double restBendX;
    private final double restBendY;
    private final double hysteresisDistSq;

    private boolean initialized;
    private boolean stableChanged;

    public ClothSim(ClothConfig config) {
        if (config == null) {
            throw new IllegalArgumentException("config must not be null");
        }
        this.config = config;
        this.cols = config.cols();
        this.rows = config.rows();
        this.particleCount = cols * rows;

        this.pos = new double[particleCount * 3];
        this.prev = new double[particleCount * 3];
        this.stable = new double[particleCount * 3];

        this.restDx = config.width() / (cols - 1);
        this.restDy = config.height() / (rows - 1);
        this.restDiag = Math.hypot(restDx, restDy);
        this.restBendX = 2.0 * restDx;
        this.restBendY = 2.0 * restDy;

        double hDist = config.hysteresisCells() * config.cellSize();
        this.hysteresisDistSq = hDist * hDist;
    }

    public ClothSim() {
        this(ClothConfig.DEFAULT);
    }

    /**
     * Initializes a vertical strip with row 0 pinned along {@code (rightX, 0, rightZ)} centered at {@code (centerX, topY, centerZ)}.
     */
    public void initPinnedStrip(double centerX, double topY, double centerZ, double rightX, double rightZ) {
        double rLen = Math.hypot(rightX, rightZ);
        double rx = rLen > 1e-9 ? rightX / rLen : 1.0;
        double rz = rLen > 1e-9 ? rightZ / rLen : 0.0;
        double width = config.width();

        for (int r = 0; r < rows; r++) {
            double y = topY - r * restDy;
            for (int c = 0; c < cols; c++) {
                double u = ((double) c / (cols - 1)) - 0.5;
                double x = centerX + rx * (u * width);
                double z = centerZ + rz * (u * width);
                int idx = (r * cols + c) * 3;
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
        this.initialized = true;
        this.stableChanged = true;
    }

    /**
     * Advances the fixed-anchor cloth simulation by one step.
     */
    public boolean step(MotionStep step) {
        if (!initialized || step == null) {
            this.stableChanged = false;
            return false;
        }
        return stepInternal(step, 0.0, 0.0, 0.0, false, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0);
    }

    /**
     * Advances the cloth with a moving top anchor line and an arbitrary back-plane pushout constraint.
     */
    public boolean stepMovingPinStrip(
        MotionStep step,
        double anchorX,
        double anchorY,
        double anchorZ,
        double rightX,
        double rightZ,
        double backNx,
        double backNy,
        double backNz,
        double backOffset,
        double velX,
        double velY,
        double velZ
    ) {
        if (step == null) {
            this.stableChanged = false;
            return false;
        }
        if (!initialized) {
            initPinnedStrip(anchorX, anchorY, anchorZ, rightX, rightZ);
        }

        double rLen = Math.hypot(rightX, rightZ);
        double rx = rLen > 1e-9 ? rightX / rLen : 1.0;
        double rz = rLen > 1e-9 ? rightZ / rLen : 0.0;
        double width = config.width();

        int midCol = cols / 2;
        int midIdx = midCol * 3;
        double oldMidX = pos[midIdx];
        double oldMidY = pos[midIdx + 1];
        double oldMidZ = pos[midIdx + 2];
        double jumpSq = (anchorX - oldMidX) * (anchorX - oldMidX)
            + (anchorY - oldMidY) * (anchorY - oldMidY)
            + (anchorZ - oldMidZ) * (anchorZ - oldMidZ);
        double resetLimit = Math.max(2.0, config.height() * 2.0);
        if (!Double.isFinite(jumpSq) || jumpSq > resetLimit * resetLimit) {
            initPinnedStrip(anchorX, anchorY, anchorZ, rx, rz);
        } else {
            for (int c = 0; c < cols; c++) {
                double u = ((double) c / (cols - 1)) - 0.5;
                double px = anchorX + rx * (u * width);
                double pz = anchorZ + rz * (u * width);
                int idx = c * 3;
                pos[idx] = px;
                pos[idx + 1] = anchorY;
                pos[idx + 2] = pz;
                prev[idx] = px;
                prev[idx + 1] = anchorY;
                prev[idx + 2] = pz;
            }
        }

        double bnLen = Math.sqrt(backNx * backNx + backNy * backNy + backNz * backNz);
        boolean hasBackPlane = bnLen > 1e-9 && Double.isFinite(bnLen) && Double.isFinite(backOffset);
        double bnx = hasBackPlane ? backNx / bnLen : 0.0;
        double bny = hasBackPlane ? backNy / bnLen : 0.0;
        double bnz = hasBackPlane ? backNz / bnLen : 0.0;

        double evx = Double.isFinite(velX) ? -velX : 0.0;
        double evy = Double.isFinite(velY) ? -velY : 0.0;
        double evz = Double.isFinite(velZ) ? -velZ : 0.0;

        return stepInternal(step, evx, evy, evz, hasBackPlane, anchorX, anchorY, anchorZ, bnx, bny, bnz, backOffset);
    }

    private boolean stepInternal(
        MotionStep step,
        double extraWindX,
        double extraWindY,
        double extraWindZ,
        boolean hasBackPlane,
        double backPx,
        double backPy,
        double backPz,
        double backNx,
        double backNy,
        double backNz,
        double backOffset
    ) {
        double rawDt = step.dt;
        if (!Double.isFinite(rawDt) || rawDt <= 0.0) {
            this.stableChanged = false;
            return false;
        }
        double dt = Math.min(rawDt, 0.05);
        double dtSq = dt * dt;
        double damping = Math.pow(config.velocityDamping(), dt * 20.0);
        double maxDisp = config.maxDispPerStep();
        double maxDispSq = maxDisp * maxDisp;

        double wx = step.windX + extraWindX;
        double wy = step.windY + extraWindY;
        double wz = step.windZ + extraWindZ;
        double windMag = Math.sqrt(wx * wx + wy * wy + wz * wz);
        double timeSec = Double.isFinite(step.timeSec) ? step.timeSec : 0.0;

        recoverNonFiniteParticles();

        // Pin row 0 previous position to current position.
        for (int c = 0; c < cols; c++) {
            int idx = c * 3;
            prev[idx] = pos[idx];
            prev[idx + 1] = pos[idx + 1];
            prev[idx + 2] = pos[idx + 2];
        }

        double dragN = config.dragNormal();
        double dragT = config.dragTangential();
        double gravity = config.gravity();
        double invDt = 1.0 / dt;

        for (int r = 1; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int idx = (r * cols + c) * 3;
                double px = pos[idx];
                double py = pos[idx + 1];
                double pz = pos[idx + 2];

                double dxPrev = px - prev[idx];
                double dyPrev = py - prev[idx + 1];
                double dzPrev = pz - prev[idx + 2];

                double dispLenSq = dxPrev * dxPrev + dyPrev * dyPrev + dzPrev * dzPrev;
                if (dispLenSq > maxDispSq) {
                    double scale = maxDisp / Math.sqrt(dispLenSq);
                    dxPrev *= scale;
                    dyPrev *= scale;
                    dzPrev *= scale;
                }

                double vx = dxPrev * invDt;
                double vy = dyPrev * invDt;
                double vz = dzPrev * invDt;

                // Estimate local surface normal from neighbors.
                int cL = Math.max(0, c - 1);
                int cR = Math.min(cols - 1, c + 1);
                int rU = Math.max(0, r - 1);
                int rD = Math.min(rows - 1, r + 1);
                int idxL = (r * cols + cL) * 3;
                int idxR = (r * cols + cR) * 3;
                int idxU = (rU * cols + c) * 3;
                int idxD = (rD * cols + c) * 3;

                double tx = pos[idxR] - pos[idxL];
                double ty = pos[idxR + 1] - pos[idxL + 1];
                double tz = pos[idxR + 2] - pos[idxL + 2];

                double bx = pos[idxD] - pos[idxU];
                double by = pos[idxD + 1] - pos[idxU + 1];
                double bz = pos[idxD + 2] - pos[idxU + 2];

                double nx = ty * bz - tz * by;
                double ny = tz * bx - tx * bz;
                double nz = tx * by - ty * bx;
                double nLenSq = nx * nx + ny * ny + nz * nz;
                if (nLenSq > 1e-12) {
                    double invN = 1.0 / Math.sqrt(nLenSq);
                    nx *= invN;
                    ny *= invN;
                    nz *= invN;
                } else {
                    nx = 0.0;
                    ny = 0.0;
                    nz = 1.0;
                }

                double relVx = wx - vx;
                double relVy = wy - vy;
                double relVz = wz - vz;
                double vDotN = relVx * nx + relVy * ny + relVz * nz;

                double tanVx = relVx - vDotN * nx;
                double tanVy = relVy - vDotN * ny;
                double tanVz = relVz - vDotN * nz;

                double flutter = windMag > 1e-5
                    ? Math.sin(timeSec * (5.5 + windMag * 0.8) + r * 0.65 + c * 0.45) * 0.35 * windMag
                    : 0.0;

                double ax = dragN * vDotN * nx + dragT * tanVx + flutter * nx;
                double ay = dragN * vDotN * ny + dragT * tanVy + flutter * ny - gravity;
                double az = dragN * vDotN * nz + dragT * tanVz + flutter * nz;

                double stepX = dxPrev * damping + ax * dtSq;
                double stepY = dyPrev * damping + ay * dtSq;
                double stepZ = dzPrev * damping + az * dtSq;

                double stepLenSq = stepX * stepX + stepY * stepY + stepZ * stepZ;
                if (stepLenSq > maxDispSq) {
                    double scale = maxDisp / Math.sqrt(stepLenSq);
                    stepX *= scale;
                    stepY *= scale;
                    stepZ *= scale;
                }

                prev[idx] = px;
                prev[idx + 1] = py;
                prev[idx + 2] = pz;
                pos[idx] = px + stepX;
                pos[idx + 1] = py + stepY;
                pos[idx + 2] = pz + stepZ;
            }
        }

        int iterations = config.pbdIterations();
        for (int iter = 0; iter < iterations; iter++) {
            solveStructuralAndShear();
            solveBend();
            solveVerticalTether();
            applyColliders(step);
            if (hasBackPlane) {
                applyBackPlane(backPx, backPy, backPz, backNx, backNy, backNz, backOffset);
            }
        }

        recoverNonFiniteParticles();

        boolean changed = false;
        for (int i = 0; i < particleCount; i++) {
            int idx = i * 3;
            double dx = pos[idx] - stable[idx];
            double dy = pos[idx + 1] - stable[idx + 1];
            double dz = pos[idx + 2] - stable[idx + 2];
            double dSq = dx * dx + dy * dy + dz * dz;
            if (dSq > hysteresisDistSq) {
                stable[idx] = pos[idx];
                stable[idx + 1] = pos[idx + 1];
                stable[idx + 2] = pos[idx + 2];
                changed = true;
            }
        }
        this.stableChanged = changed;
        return changed;
    }

    private void solveStructuralAndShear() {
        double restDxSq = restDx * restDx;
        double restDySq = restDy * restDy;
        double restDiagSq = restDiag * restDiag;

        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int idxA = (r * cols + c) * 3;
                double invMassA = r == 0 ? 0.0 : 1.0;

                if (c + 1 < cols && r > 0) {
                    int idxB = (r * cols + c + 1) * 3;
                    solveDistancePade(idxA, idxB, restDxSq, invMassA, 1.0, STRUCTURAL_X_STIFFNESS);
                }
                if (r + 1 < rows) {
                    int idxB = ((r + 1) * cols + c) * 3;
                    solveDistancePade(idxA, idxB, restDySq, invMassA, 1.0, STRUCTURAL_Y_STIFFNESS);
                }
                if (c + 1 < cols && r + 1 < rows) {
                    int idxDiag1 = ((r + 1) * cols + c + 1) * 3;
                    solveDistancePade(idxA, idxDiag1, restDiagSq, invMassA, 1.0, SHEAR_STIFFNESS);

                    int idxTopRight = (r * cols + c + 1) * 3;
                    int idxBotLeft = ((r + 1) * cols + c) * 3;
                    solveDistancePade(idxTopRight, idxBotLeft, restDiagSq, invMassA, 1.0, SHEAR_STIFFNESS);
                }
            }
        }
    }

    private void solveBend() {
        double restBendXSq = restBendX * restBendX;
        double restBendYSq = restBendY * restBendY;

        for (int r = 0; r < rows; r++) {
            double invMassA = r == 0 ? 0.0 : 1.0;
            for (int c = 0; c < cols; c++) {
                int idxA = (r * cols + c) * 3;
                if (c + 2 < cols && r > 0) {
                    int idxB = (r * cols + c + 2) * 3;
                    solveDistancePade(idxA, idxB, restBendXSq, invMassA, 1.0, BEND_STIFFNESS);
                }
                if (r + 2 < rows) {
                    int idxB = ((r + 2) * cols + c) * 3;
                    solveDistancePade(idxA, idxB, restBendYSq, invMassA, 1.0, BEND_STIFFNESS);
                }
            }
        }
    }

    private void solveVerticalTether() {
        for (int r = 1; r < rows; r++) {
            double maxLen = r * restDy * TETHER_SLACK;
            double maxLenSq = maxLen * maxLen;
            for (int c = 0; c < cols; c++) {
                int idxTop = c * 3;
                int idxP = (r * cols + c) * 3;
                double dx = pos[idxP] - pos[idxTop];
                double dy = pos[idxP + 1] - pos[idxTop + 1];
                double dz = pos[idxP + 2] - pos[idxTop + 2];
                double distSq = dx * dx + dy * dy + dz * dz;
                if (distSq > maxLenSq) {
                    double denom = maxLenSq + 3.0 * distSq;
                    if (denom > 1e-12) {
                        double scale = 2.0 * (distSq - maxLenSq) / denom;
                        pos[idxP] -= dx * scale;
                        pos[idxP + 1] -= dy * scale;
                        pos[idxP + 2] -= dz * scale;
                    }
                }
            }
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

        for (int r = 1; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int idx = (r * cols + c) * 3;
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
    }

    private void applyBackPlane(
        double bpx,
        double bpy,
        double bpz,
        double bnx,
        double bny,
        double bnz,
        double minDist
    ) {
        for (int r = 1; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int idx = (r * cols + c) * 3;
                double dist = (pos[idx] - bpx) * bnx
                    + (pos[idx + 1] - bpy) * bny
                    + (pos[idx + 2] - bpz) * bnz;
                if (dist < minDist) {
                    double push = minDist - dist;
                    pos[idx] += bnx * push;
                    pos[idx + 1] += bny * push;
                    pos[idx + 2] += bnz * push;
                }
            }
        }
    }

    private void recoverNonFiniteParticles() {
        for (int r = 0; r < rows; r++) {
            for (int c = 0; c < cols; c++) {
                int idx = (r * cols + c) * 3;
                if (!Double.isFinite(pos[idx]) || !Double.isFinite(pos[idx + 1]) || !Double.isFinite(pos[idx + 2])
                    || !Double.isFinite(prev[idx]) || !Double.isFinite(prev[idx + 1]) || !Double.isFinite(prev[idx + 2])) {
                    int topIdx = c * 3;
                    double rx = Double.isFinite(pos[topIdx]) ? pos[topIdx] : stable[idx];
                    double ry = Double.isFinite(pos[topIdx + 1]) ? pos[topIdx + 1] - r * restDy : stable[idx + 1];
                    double rz = Double.isFinite(pos[topIdx + 2]) ? pos[topIdx + 2] : stable[idx + 2];
                    pos[idx] = rx;
                    pos[idx + 1] = ry;
                    pos[idx + 2] = rz;
                    prev[idx] = rx;
                    prev[idx + 1] = ry;
                    prev[idx + 2] = rz;
                }
            }
        }
    }

    public ClothConfig config() {
        return config;
    }

    public int cols() {
        return cols;
    }

    public int rows() {
        return rows;
    }

    public int particleCount() {
        return particleCount;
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

    public double particleX(int col, int row) {
        return pos[particleIndex(col, row)];
    }

    public double particleY(int col, int row) {
        return pos[particleIndex(col, row) + 1];
    }

    public double particleZ(int col, int row) {
        return pos[particleIndex(col, row) + 2];
    }

    public double stableX(int col, int row) {
        return stable[particleIndex(col, row)];
    }

    public double stableY(int col, int row) {
        return stable[particleIndex(col, row) + 1];
    }

    public double stableZ(int col, int row) {
        return stable[particleIndex(col, row) + 2];
    }

    public void reset() {
        java.util.Arrays.fill(pos, 0.0);
        java.util.Arrays.fill(prev, 0.0);
        java.util.Arrays.fill(stable, 0.0);
        this.initialized = false;
        this.stableChanged = false;
    }

    private int particleIndex(int col, int row) {
        if (col < 0 || col >= cols || row < 0 || row >= rows) {
            throw new IndexOutOfBoundsException("Particle (" + col + ", " + row + ") out of bounds");
        }
        return (row * cols + col) * 3;
    }
}
