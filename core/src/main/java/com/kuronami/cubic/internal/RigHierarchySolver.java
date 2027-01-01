package com.kuronami.cubic.internal;

import com.kuronami.cubic.api.rig.PartMask;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;

/**
 * Shared deterministic hierarchy solver for rigid and affine rig transforms. Both
 * {@link RigRasterizer} and the public kinematics API use this solver so transforms stay
 * bit-identical between rasterization and queries.
 */
public final class RigHierarchySolver {
    static final double SCALE_PRUNE_EPS = 1e-4;
    static final double DET_PRUNE_EPS = 1e-12;

    private double[] posX = new double[16];
    private double[] posY = new double[16];
    private double[] posZ = new double[16];
    private double[][] matrices = new double[16][9];
    private double[][] inverseMatrices = new double[16][9];
    private boolean[] pruned = new boolean[16];
    private boolean[] selfHidden = new boolean[16];

    private final double[] localRotScratch = new double[9];
    private final double[] eulerScratch = new double[9];
    private final double[] quatScratch = new double[9];
    private final double[] rootMatScratch = new double[9];

    private int partCount;
    private boolean affine;
    private boolean allPruned;
    private boolean flagsActive;

    public void solve(VoxelRigDef def, RigPose pose, PartMask mask) {
        int count = def.partCount();
        this.partCount = count;
        if (count == 0) {
            affine = false;
            allPruned = true;
            flagsActive = false;
            return;
        }
        RigPose effectivePose = pose != null ? pose : RigPose.IDENTITY;
        PartMask effectiveMask = mask != null ? mask : PartMask.ALL;
        ensureCapacity(count);

        for (int i = 0; i < count; i++) {
            pruned[i] = false;
            selfHidden[i] = false;
        }

        boolean useAffine = def.hasNonUnitRootScale() || effectivePose.hasNonUnitScale();
        this.affine = useAffine;
        this.flagsActive = effectivePose.hasHiddenParts() || !effectiveMask.isAll();

        boolean hasRoot = def.hasRootPlacement();
        double rtx = 0.0;
        double rty = 0.0;
        double rtz = 0.0;
        if (hasRoot) {
            if (useAffine
                    && (Math.abs(def.rootScaleW()) <= SCALE_PRUNE_EPS
                            || Math.abs(def.rootScaleH()) <= SCALE_PRUNE_EPS)) {
                for (int i = 0; i < count; i++) {
                    setPruned(i);
                }
                allPruned = true;
                return;
            }
            rtx = def.rootTx();
            rty = def.rootTy();
            rtz = def.rootTz();
            RigRasterizer.eulerZYXToMat3(
                    def.rootRotX(), def.rootRotY(), def.rootRotZ(), rootMatScratch);
            if (useAffine) {
                double sw = def.rootScaleW();
                double sh = def.rootScaleH();
                rootMatScratch[0] *= sw;
                rootMatScratch[1] *= sw;
                rootMatScratch[2] *= sw;
                rootMatScratch[3] *= sh;
                rootMatScratch[4] *= sh;
                rootMatScratch[5] *= sh;
                rootMatScratch[6] *= sw;
                rootMatScratch[7] *= sw;
                rootMatScratch[8] *= sw;
            }
        }

        boolean anyNotPruned = false;
        for (int i = 0; i < count; i++) {
            int parent = def.parentIndex(i);
            String name = def.partName(i);
            int owner = def.ownerPartIndex(i);

            if (parent >= 0 && pruned[parent]) {
                setPruned(i);
                continue;
            }
            if (flagsActive) {
                boolean subtreeHidden = effectivePose.isSubtreeHidden(name);
                if (!subtreeHidden && owner != i) {
                    subtreeHidden = effectivePose.isSubtreeHidden(def.partName(owner));
                }
                if (subtreeHidden) {
                    setPruned(i);
                    continue;
                }
            }

            double lx = def.pivotX(i) + effectivePose.tx(name);
            double ly = def.pivotY(i) + effectivePose.ty(name);
            double lz = def.pivotZ(i) + effectivePose.tz(name);
            computeLocalRotation(def, effectivePose, i, name, localRotScratch);

            double[] dstMat = matrices[i];
            if (useAffine) {
                double sx = effectivePose.sx(name);
                double sy = effectivePose.sy(name);
                double sz = effectivePose.sz(name);
                if (!Double.isFinite(sx) || !Double.isFinite(sy) || !Double.isFinite(sz)
                        || Math.abs(sx) <= SCALE_PRUNE_EPS
                        || Math.abs(sy) <= SCALE_PRUNE_EPS
                        || Math.abs(sz) <= SCALE_PRUNE_EPS) {
                    setPruned(i);
                    continue;
                }
                localRotScratch[0] *= sx;
                localRotScratch[3] *= sx;
                localRotScratch[6] *= sx;
                localRotScratch[1] *= sy;
                localRotScratch[4] *= sy;
                localRotScratch[7] *= sy;
                localRotScratch[2] *= sz;
                localRotScratch[5] *= sz;
                localRotScratch[8] *= sz;

                if (parent < 0) {
                    if (!hasRoot) {
                        posX[i] = lx;
                        posY[i] = ly;
                        posZ[i] = lz;
                        System.arraycopy(localRotScratch, 0, dstMat, 0, 9);
                    } else {
                        posX[i] = rtx + rootMatScratch[0] * lx + rootMatScratch[1] * ly + rootMatScratch[2] * lz;
                        posY[i] = rty + rootMatScratch[3] * lx + rootMatScratch[4] * ly + rootMatScratch[5] * lz;
                        posZ[i] = rtz + rootMatScratch[6] * lx + rootMatScratch[7] * ly + rootMatScratch[8] * lz;
                        RigRasterizer.mulMat3(rootMatScratch, localRotScratch, dstMat);
                    }
                } else {
                    double[] pMat = matrices[parent];
                    posX[i] = posX[parent] + pMat[0] * lx + pMat[1] * ly + pMat[2] * lz;
                    posY[i] = posY[parent] + pMat[3] * lx + pMat[4] * ly + pMat[5] * lz;
                    posZ[i] = posZ[parent] + pMat[6] * lx + pMat[7] * ly + pMat[8] * lz;
                    RigRasterizer.mulMat3(pMat, localRotScratch, dstMat);
                }

                if (!RigRasterizer.invertMat3(dstMat, inverseMatrices[i])) {
                    setPruned(i);
                    continue;
                }
            } else {
                if (parent < 0) {
                    if (!hasRoot) {
                        posX[i] = lx;
                        posY[i] = ly;
                        posZ[i] = lz;
                        System.arraycopy(localRotScratch, 0, dstMat, 0, 9);
                    } else {
                        posX[i] = rtx + rootMatScratch[0] * lx + rootMatScratch[1] * ly + rootMatScratch[2] * lz;
                        posY[i] = rty + rootMatScratch[3] * lx + rootMatScratch[4] * ly + rootMatScratch[5] * lz;
                        posZ[i] = rtz + rootMatScratch[6] * lx + rootMatScratch[7] * ly + rootMatScratch[8] * lz;
                        RigRasterizer.mulMat3(rootMatScratch, localRotScratch, dstMat);
                    }
                } else {
                    double[] pRot = matrices[parent];
                    posX[i] = posX[parent] + pRot[0] * lx + pRot[1] * ly + pRot[2] * lz;
                    posY[i] = posY[parent] + pRot[3] * lx + pRot[4] * ly + pRot[5] * lz;
                    posZ[i] = posZ[parent] + pRot[6] * lx + pRot[7] * ly + pRot[8] * lz;
                    RigRasterizer.mulMat3(pRot, localRotScratch, dstMat);
                }
                double[] inv = inverseMatrices[i];
                inv[0] = dstMat[0];
                inv[1] = dstMat[3];
                inv[2] = dstMat[6];
                inv[3] = dstMat[1];
                inv[4] = dstMat[4];
                inv[5] = dstMat[7];
                inv[6] = dstMat[2];
                inv[7] = dstMat[5];
                inv[8] = dstMat[8];
            }

            pruned[i] = false;
            boolean hidden = false;
            if (flagsActive) {
                hidden = effectivePose.isSelfHidden(name)
                        || (owner != i && effectivePose.isSelfHidden(def.partName(owner)))
                        || !effectiveMask.matches(def, i);
            }
            selfHidden[i] = hidden;
            anyNotPruned = true;
        }
        allPruned = !anyNotPruned;
    }

    private void setPruned(int i) {
        posX[i] = 0.0;
        posY[i] = 0.0;
        posZ[i] = 0.0;
        double[] m = matrices[i];
        m[0] = 1.0;
        m[1] = 0.0;
        m[2] = 0.0;
        m[3] = 0.0;
        m[4] = 1.0;
        m[5] = 0.0;
        m[6] = 0.0;
        m[7] = 0.0;
        m[8] = 1.0;
        double[] inv = inverseMatrices[i];
        inv[0] = 1.0;
        inv[1] = 0.0;
        inv[2] = 0.0;
        inv[3] = 0.0;
        inv[4] = 1.0;
        inv[5] = 0.0;
        inv[6] = 0.0;
        inv[7] = 0.0;
        inv[8] = 1.0;
        pruned[i] = true;
        selfHidden[i] = true;
    }

    private void computeLocalRotation(
            VoxelRigDef def, RigPose pose, int partIdx, String name, double[] out) {
        double rx = def.restEulerX(partIdx) + pose.erx(name);
        double ry = def.restEulerY(partIdx) + pose.ery(name);
        double rz = def.restEulerZ(partIdx) + pose.erz(name);
        double qx = pose.qx(name);
        double qy = pose.qy(name);
        double qz = pose.qz(name);
        double qw = pose.qw(name);
        if (rx == 0.0 && ry == 0.0 && rz == 0.0) {
            RigRasterizer.quatToMat3(qx, qy, qz, qw, out);
            return;
        }
        RigRasterizer.eulerZYXToMat3(rx, ry, rz, eulerScratch);
        if (qx == 0.0 && qy == 0.0 && qz == 0.0 && qw == 1.0) {
            System.arraycopy(eulerScratch, 0, out, 0, 9);
            return;
        }
        RigRasterizer.quatToMat3(qx, qy, qz, qw, quatScratch);
        RigRasterizer.mulMat3(eulerScratch, quatScratch, out);
    }

    public int partCount() {
        return partCount;
    }

    public double posX(int i) {
        return posX[i];
    }

    public double posY(int i) {
        return posY[i];
    }

    public double posZ(int i) {
        return posZ[i];
    }

    public double[] matrix(int i) {
        return matrices[i];
    }

    public double[] inverseMatrix(int i) {
        return inverseMatrices[i];
    }

    public boolean isPruned(int i) {
        return pruned[i];
    }

    public boolean isSelfHidden(int i) {
        return selfHidden[i];
    }

    public boolean isAffine() {
        return affine;
    }

    public boolean isAllPruned() {
        return allPruned;
    }

    public boolean hasFlags() {
        return flagsActive;
    }

    private void ensureCapacity(int count) {
        if (posX.length < count) {
            int cap = Math.max(count, posX.length << 1);
            posX = new double[cap];
            posY = new double[cap];
            posZ = new double[cap];
            matrices = new double[cap][9];
            inverseMatrices = new double[cap][9];
            pruned = new boolean[cap];
            selfHidden = new boolean[cap];
        }
    }
}
