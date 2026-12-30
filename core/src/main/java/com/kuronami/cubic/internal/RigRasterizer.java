package com.kuronami.cubic.internal;

import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelBox;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.FillMode;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelColor;
import com.kuronami.cubic.api.voxel.VoxelTexture;

/**
 * Hierarchical rigid-body rig rasterizer supporting {@link FillMode#THIN_SAFE_CENTER},
 * {@link FillMode#CENTER_SAMPLE}, and {@link FillMode#CONSERVATIVE}.
 */
public final class RigRasterizer {
    private static final double[] IDENTITY_MAT3 = {
        1.0, 0.0, 0.0,
        0.0, 1.0, 0.0,
        0.0, 0.0, 1.0
    };
    private static final double MAX_VOXEL_COORD = 1_000_000.0;
    private static final long MAX_BOX_AXIS_CELLS = 4096L;

    private double[] worldPosX = new double[16];
    private double[] worldPosY = new double[16];
    private double[] worldPosZ = new double[16];
    private double[][] worldRots = new double[16][9];
    private final double[] localRotScratch = new double[9];

    public void rasterize(VoxelRigDef def, RigPose pose, GridSpec spec, SparseTiledGrid grid) {
        int partCount = def.partCount();
        if (partCount == 0) {
            return;
        }
        ensureScratchCapacity(partCount);

        for (int i = 0; i < partCount; i++) {
            String name = def.partName(i);
            double lx = def.pivotX(i) + pose.tx(name);
            double ly = def.pivotY(i) + pose.ty(name);
            double lz = def.pivotZ(i) + pose.tz(name);

            quatToMat3(pose.qx(name), pose.qy(name), pose.qz(name), pose.qw(name), localRotScratch);

            int parent = def.parentIndex(i);
            double[] dstRot = worldRots[i];
            if (parent < 0) {
                worldPosX[i] = lx;
                worldPosY[i] = ly;
                worldPosZ[i] = lz;
                System.arraycopy(localRotScratch, 0, dstRot, 0, 9);
            } else {
                double[] pRot = worldRots[parent];
                worldPosX[i] = worldPosX[parent] + pRot[0] * lx + pRot[1] * ly + pRot[2] * lz;
                worldPosY[i] = worldPosY[parent] + pRot[3] * lx + pRot[4] * ly + pRot[5] * lz;
                worldPosZ[i] = worldPosZ[parent] + pRot[6] * lx + pRot[7] * ly + pRot[8] * lz;
                mulMat3(pRot, localRotScratch, dstRot);
            }

            int boxCount = def.boxCount(i);
            double wpx = worldPosX[i];
            double wpy = worldPosY[i];
            double wpz = worldPosZ[i];
            for (int b = 0; b < boxCount; b++) {
                VoxelBox box = def.box(i, b);
                double bcx = box.centerX();
                double bcy = box.centerY();
                double bcz = box.centerZ();
                double cx = wpx + dstRot[0] * bcx + dstRot[1] * bcy + dstRot[2] * bcz;
                double cy = wpy + dstRot[3] * bcx + dstRot[4] * bcy + dstRot[5] * bcz;
                double cz = wpz + dstRot[6] * bcx + dstRot[7] * bcy + dstRot[8] * bcz;
                rasterizeBox(
                        cx, cy, cz, dstRot,
                        box.sx(), box.sy(), box.sz(),
                        box.sideTex(), box.topTex(), box.detectEmissive(),
                        spec, grid);
            }
        }
    }

    public static void rasterizeBox(
            double cx,
            double cy,
            double cz,
            double[] rotMat3x3,
            double sizeX,
            double sizeY,
            double sizeZ,
            VoxelTexture sideTex,
            VoxelTexture topTex,
            boolean detectEmissive,
            GridSpec spec,
            SparseTiledGrid grid) {
        double[] r = rotMat3x3 != null ? rotMat3x3 : IDENTITY_MAT3;
        if (r.length < 9
                || !Double.isFinite(cx) || !Double.isFinite(cy) || !Double.isFinite(cz)
                || !Double.isFinite(sizeX) || !Double.isFinite(sizeY) || !Double.isFinite(sizeZ)
                || sizeX <= 0.0 || sizeY <= 0.0 || sizeZ <= 0.0) {
            return;
        }
        double r00 = r[0], r01 = r[1], r02 = r[2];
        double r10 = r[3], r11 = r[4], r12 = r[5];
        double r20 = r[6], r21 = r[7], r22 = r[8];
        if (!Double.isFinite(r00) || !Double.isFinite(r01) || !Double.isFinite(r02)
                || !Double.isFinite(r10) || !Double.isFinite(r11) || !Double.isFinite(r12)
                || !Double.isFinite(r20) || !Double.isFinite(r21) || !Double.isFinite(r22)) {
            return;
        }

        int n = spec.cellsPerBlock();
        double vxSize = sizeX * n;
        double vySize = sizeY * n;
        double vzSize = sizeZ * n;
        if (!Double.isFinite(vxSize) || !Double.isFinite(vySize) || !Double.isFinite(vzSize)
                || vxSize > MAX_BOX_AXIS_CELLS || vySize > MAX_BOX_AXIS_CELLS || vzSize > MAX_BOX_AXIS_CELLS) {
            return;
        }
        double hx = vxSize * 0.5;
        double hy = vySize * 0.5;
        double hz = vzSize * 0.5;

        double invHx = 1.0 / hx;
        double invHy = 1.0 / hy;
        double invHz = 1.0 / hz;
        if (!Double.isFinite(invHx) || !Double.isFinite(invHy) || !Double.isFinite(invHz)) {
            return;
        }

        double colNorm0 = Math.abs(r00) + Math.abs(r10) + Math.abs(r20);
        double colNorm1 = Math.abs(r01) + Math.abs(r11) + Math.abs(r21);
        double colNorm2 = Math.abs(r02) + Math.abs(r12) + Math.abs(r22);

        FillMode mode = spec.fillMode();
        double limX = computeAxisLimit(mode, vxSize, hx, colNorm0);
        double limY = computeAxisLimit(mode, vySize, hy, colNorm1);
        double limZ = computeAxisLimit(mode, vzSize, hz, colNorm2);

        double vcx = cx * n;
        double vcy = cy * n;
        double vcz = cz * n;
        if (!Double.isFinite(vcx) || !Double.isFinite(vcy) || !Double.isFinite(vcz)
                || Math.abs(vcx) > MAX_VOXEL_COORD
                || Math.abs(vcy) > MAX_VOXEL_COORD
                || Math.abs(vcz) > MAX_VOXEL_COORD) {
            return;
        }

        double extX = Math.abs(r00) * limX + Math.abs(r01) * limY + Math.abs(r02) * limZ;
        double extY = Math.abs(r10) * limX + Math.abs(r11) * limY + Math.abs(r12) * limZ;
        double extZ = Math.abs(r20) * limX + Math.abs(r21) * limY + Math.abs(r22) * limZ;
        if (!Double.isFinite(extX) || !Double.isFinite(extY) || !Double.isFinite(extZ)
                || extX > MAX_BOX_AXIS_CELLS || extY > MAX_BOX_AXIS_CELLS || extZ > MAX_BOX_AXIS_CELLS) {
            return;
        }

        long minVx = (long) Math.floor(vcx - extX - 0.5);
        long maxVx = (long) Math.ceil(vcx + extX - 0.5);
        long minVy = (long) Math.floor(vcy - extY - 0.5);
        long maxVy = (long) Math.ceil(vcy + extY - 0.5);
        long minVz = (long) Math.floor(vcz - extZ - 0.5);
        long maxVz = (long) Math.ceil(vcz + extZ - 0.5);
        if ((maxVx - minVx) > MAX_BOX_AXIS_CELLS
                || (maxVy - minVy) > MAX_BOX_AXIS_CELLS
                || (maxVz - minVz) > MAX_BOX_AXIS_CELLS) {
            return;
        }

        for (long vy = minVy; vy <= maxVy; vy++) {
            double dy = (vy + 0.5) - vcy;
            double lxY = r10 * dy;
            double lyY = r11 * dy;
            double lzY = r12 * dy;

            for (long vz = minVz; vz <= maxVz; vz++) {
                double dz = (vz + 0.5) - vcz;
                double lxYZ = lxY + r20 * dz;
                double lyYZ = lyY + r21 * dz;
                double lzYZ = lzY + r22 * dz;

                for (long vx = minVx; vx <= maxVx; vx++) {
                    double dx = (vx + 0.5) - vcx;
                    double lx = r00 * dx + lxYZ;
                    if (Math.abs(lx) > limX) {
                        continue;
                    }
                    double ly = r01 * dx + lyYZ;
                    if (Math.abs(ly) > limY) {
                        continue;
                    }
                    double lz = r02 * dx + lzYZ;
                    if (Math.abs(lz) > limZ) {
                        continue;
                    }

                    double nx = lx * invHx;
                    double ny = ly * invHy;
                    double nz = lz * invHz;
                    double ax = Math.abs(nx);
                    double ay = Math.abs(ny);
                    double az = Math.abs(nz);

                    VoxelTexture tex;
                    double u;
                    double v;
                    if (ay >= ax && ay >= az) {
                        tex = topTex;
                        u = (nx + 1.0) * 0.5;
                        v = (nz + 1.0) * 0.5;
                    } else if (ax >= az) {
                        tex = sideTex;
                        u = (nz + 1.0) * 0.5;
                        v = (-ny + 1.0) * 0.5;
                    } else {
                        tex = sideTex;
                        u = (nx + 1.0) * 0.5;
                        v = (-ny + 1.0) * 0.5;
                    }

                    int argb = tex.sampleArgb(u, v);
                    if (VoxelTexture.isTransparent(argb)) {
                        continue;
                    }
                    boolean emissive = tex.isSolidEmissive()
                            || (detectEmissive && VoxelColor.isEmissiveCorePixel(argb));
                    grid.setVoxel((int) vx, (int) vy, (int) vz, VoxelColor.packRgb(argb, emissive));
                }
            }
        }
    }

    private static double computeAxisLimit(FillMode mode, double sizeInCells, double half, double colL1Norm) {
        return switch (mode) {
            case CENTER_SAMPLE -> half;
            case CONSERVATIVE -> half + 0.5 * colL1Norm - 1e-6;
            case THIN_SAFE_CENTER -> {
                if (sizeInCells >= 2.0 - 1e-6) {
                    yield half;
                }
                yield Math.max(half, 0.5 * colL1Norm + 1e-4);
            }
        };
    }

    public static void quatToMat3(double qx, double qy, double qz, double qw, double[] out) {
        double lenSq = qx * qx + qy * qy + qz * qz + qw * qw;
        if (!(lenSq > 1e-24) || !Double.isFinite(lenSq)) {
            System.arraycopy(IDENTITY_MAT3, 0, out, 0, 9);
            return;
        }
        double invLen = 1.0 / Math.sqrt(lenSq);
        double x = qx * invLen;
        double y = qy * invLen;
        double z = qz * invLen;
        double w = qw * invLen;

        double xx = x * x;
        double yy = y * y;
        double zz = z * z;
        double xy = x * y;
        double xz = x * z;
        double yz = y * z;
        double wx = w * x;
        double wy = w * y;
        double wz = w * z;

        out[0] = 1.0 - 2.0 * (yy + zz);
        out[1] = 2.0 * (xy - wz);
        out[2] = 2.0 * (xz + wy);

        out[3] = 2.0 * (xy + wz);
        out[4] = 1.0 - 2.0 * (xx + zz);
        out[5] = 2.0 * (yz - wx);

        out[6] = 2.0 * (xz - wy);
        out[7] = 2.0 * (yz + wx);
        out[8] = 1.0 - 2.0 * (xx + yy);
    }

    private static void mulMat3(double[] a, double[] b, double[] out) {
        double a00 = a[0], a01 = a[1], a02 = a[2];
        double a10 = a[3], a11 = a[4], a12 = a[5];
        double a20 = a[6], a21 = a[7], a22 = a[8];

        double b00 = b[0], b01 = b[1], b02 = b[2];
        double b10 = b[3], b11 = b[4], b12 = b[5];
        double b20 = b[6], b21 = b[7], b22 = b[8];

        out[0] = a00 * b00 + a01 * b10 + a02 * b20;
        out[1] = a00 * b01 + a01 * b11 + a02 * b21;
        out[2] = a00 * b02 + a01 * b12 + a02 * b22;

        out[3] = a10 * b00 + a11 * b10 + a12 * b20;
        out[4] = a10 * b01 + a11 * b11 + a12 * b21;
        out[5] = a10 * b02 + a11 * b12 + a12 * b22;

        out[6] = a20 * b00 + a21 * b10 + a22 * b20;
        out[7] = a20 * b01 + a21 * b11 + a22 * b21;
        out[8] = a20 * b02 + a21 * b12 + a22 * b22;
    }

    private void ensureScratchCapacity(int count) {
        if (worldPosX.length < count) {
            int cap = Math.max(count, worldPosX.length << 1);
            worldPosX = new double[cap];
            worldPosY = new double[cap];
            worldPosZ = new double[cap];
            worldRots = new double[cap][9];
        }
    }
}
