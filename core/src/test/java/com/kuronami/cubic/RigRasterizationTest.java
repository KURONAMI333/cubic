package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.FillMode;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelBounds;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTile;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Verifies H1/H2 rig rasterization: volume stability across 720 rotation angles for >= 2-cell
 * blades, strict 6-connectivity for 1-cell thin blades on 3-blade and 4-blade windmills, smooth
 * half-degree tip motion, canonical occupancy hash frame reuse, 3-level parent-child kinematics,
 * and invalid rig validation.
 */
final class RigRasterizationTest {
    private static final GridSpec SPEC = GridSpec.of(16, FillMode.THIN_SAFE_CENTER);
    private static final float CELL = SPEC.cellSize();

    @ParameterizedTest
    @ValueSource(ints = {2, 4})
    void thickBladeVolumeRemainsWithinTenPercentAcross720Angles(int widthCells) {
        int lengthCells = 27;
        int thicknessCells = 2;
        double startRadiusCells = 2.0;
        double nominalVolume = (double) lengthCells * widthCells * thicknessCells;

        VoxelRigDef def = VoxelRigDef.builder()
                .part("blade", 0.0, 0.0, 0.0)
                .addSolidBox(
                        "blade",
                        -(widthCells * 0.5) * CELL,
                        startRadiusCells * CELL,
                        -(thicknessCells * 0.5) * CELL,
                        widthCells * CELL,
                        lengthCells * CELL,
                        thicknessCells * CELL,
                        0xFFE0C080)
                .build();

        GridBaker baker = new GridBaker();
        int prevMinVx = 0, prevMaxVx = 0, prevMinVy = 0, prevMaxVy = 0;

        for (int step = 0; step < 720; step++) {
            double rad = Math.toRadians(step * 0.5);
            RigPose pose = RigPose.builder().rotateZ("blade", rad).build();
            VoxelFrame frame = baker.bake(def, pose, SPEC, null, false);

            int voxels = frame.occupiedVoxelCount();
            double relErr = Math.abs(voxels - nominalVolume) / nominalVolume;
            assertTrue(
                    relErr <= 0.10,
                    "Angle " + (step * 0.5) + " deg width=" + widthCells
                            + " volume=" + voxels + " nominal=" + nominalVolume + " relErr=" + relErr);

            VoxelBounds b = frame.bounds();
            if (step > 0) {
                assertTrue(Math.abs(b.minVx() - prevMinVx) <= 1, "minVx jump > 1 at step " + step);
                assertTrue(Math.abs(b.maxVx() - prevMaxVx) <= 1, "maxVx jump > 1 at step " + step);
                assertTrue(Math.abs(b.minVy() - prevMinVy) <= 1, "minVy jump > 1 at step " + step);
                assertTrue(Math.abs(b.maxVy() - prevMaxVy) <= 1, "maxVy jump > 1 at step " + step);
            }
            prevMinVx = b.minVx();
            prevMaxVx = b.maxVx();
            prevMinVy = b.minVy();
            prevMaxVy = b.maxVy();
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {3, 4})
    void thinOneCellBladesAreStrictly6ConnectedAcrossAll720Angles(int bladeCount) {
        int bladeLengthCells = 22;
        VoxelRigDef.Builder rb = VoxelRigDef.builder()
                .part("hub", 0.0, 0.0, 0.0)
                .addSolidBox("hub", -2 * CELL, -2 * CELL, -CELL, 4 * CELL, 4 * CELL, 2 * CELL, 0xFF8B5A2B);

        for (int b = 0; b < bladeCount; b++) {
            String name = "blade" + b;
            rb.child("hub", name, 0.0, 0.0, 0.0)
                    .addSolidBox(
                            name,
                            -0.5 * CELL,
                            1.5 * CELL,
                            -0.5 * CELL,
                            1.0 * CELL,
                            bladeLengthCells * CELL,
                            1.0 * CELL,
                            0xFFF5EFE0);
        }
        VoxelRigDef def = rb.build();

        GridBaker baker = new GridBaker();
        for (int step = 0; step < 720; step++) {
            double hubAngle = Math.toRadians(step * 0.5);
            RigPose.Builder pb = RigPose.builder().rotateZ("hub", hubAngle);
            for (int b = 0; b < bladeCount; b++) {
                pb.rotateZ("blade" + b, (2.0 * Math.PI * b) / bladeCount);
            }
            VoxelFrame frame = baker.bake(def, pb.build(), SPEC, null, false);
            assertConnectedSingleComponent(frame, "blades=" + bladeCount + " angle=" + (step * 0.5));
        }
    }

    @Test
    void identicalPoseReusesFrameViaCanonicalHashAndChangedPoseProducesNewFrame() {
        VoxelRigDef def = VoxelRigDef.builder()
                .part("arm", 0.0, 0.0, 0.0)
                .addSolidBox("arm", -CELL, 0.0, -CELL, 2 * CELL, 24 * CELL, 2 * CELL, 0xFF6090C0)
                .build();

        GridBaker baker = new GridBaker();
        RigPose pose1 = RigPose.builder().rotateZ("arm", Math.toRadians(27.5)).build();
        VoxelFrame frame1 = baker.bake(def, pose1, SPEC, null, true);

        // Identical pose -> same occupancy hash -> exact same VoxelFrame reference returned
        RigPose pose2 = RigPose.builder().rotateZ("arm", Math.toRadians(27.5)).build();
        VoxelFrame frame2 = baker.bake(def, pose2, SPEC, frame1, true);
        assertSame(frame1, frame2);

        // Distinct rotation that alters voxel occupancy -> new VoxelFrame instance
        RigPose pose3 = RigPose.builder().rotateZ("arm", Math.toRadians(37.5)).build();
        VoxelFrame frame3 = baker.bake(def, pose3, SPEC, frame2, true);
        assertNotSame(frame2, frame3);
    }

    @Test
    void threeLevelParentChildKinematicsMatchesTheoreticalTransformMatrixWithinOneCell() {
        // root -> arm -> wrist, combining rotateAxis, rotateQuat, and translate
        double rootTx = 0.25, rootTy = 0.50, rootTz = -0.25;
        double armPivotX = 0.0, armPivotY = 1.0, armPivotZ = 0.0;
        double armTx = 0.125, armTy = 0.0, armTz = 0.0625;
        double wristPivotX = 0.0, wristPivotY = 0.75, wristPivotZ = 0.0;
        double wristTx = -0.0625, wristTy = 0.125, wristTz = 0.0;

        // Tip box center in wrist local space: a small 1x1x1-cell marker centered at (0.375, 0.25, -0.1875)
        double tipLocalX = 0.375, tipLocalY = 0.25, tipLocalZ = -0.1875;

        VoxelRigDef def = VoxelRigDef.builder()
                .part("root", 0.0, 0.0, 0.0)
                .addSolidBox("root", -CELL, -CELL, -CELL, 2 * CELL, 2 * CELL, 2 * CELL, 0xFFAA4444)
                .child("root", "arm", armPivotX, armPivotY, armPivotZ)
                .addSolidBox("arm", -CELL, -CELL, -CELL, 2 * CELL, 2 * CELL, 2 * CELL, 0xFF44AA44)
                .child("arm", "wrist", wristPivotX, wristPivotY, wristPivotZ)
                .addSolidBox(
                        "wrist",
                        tipLocalX - 0.5 * CELL,
                        tipLocalY - 0.5 * CELL,
                        tipLocalZ - 0.5 * CELL,
                        CELL,
                        CELL,
                        CELL,
                        0xFF4444FF)
                .build();

        // Build only the tip in a separate 3-level rig without parent boxes so bounds gives exact tip voxel
        VoxelRigDef tipOnlyDef = VoxelRigDef.builder()
                .part("root", 0.0, 0.0, 0.0)
                .child("root", "arm", armPivotX, armPivotY, armPivotZ)
                .child("arm", "wrist", wristPivotX, wristPivotY, wristPivotZ)
                .addSolidBox(
                        "wrist",
                        tipLocalX - 0.5 * CELL,
                        tipLocalY - 0.5 * CELL,
                        tipLocalZ - 0.5 * CELL,
                        CELL,
                        CELL,
                        CELL,
                        0xFF4444FF)
                .build();

        // Arbitrary axis + quaternion rotations
        double ax = 1.0, ay = 2.0, az = -1.0;
        double rootAngle = 0.65;
        double armAngle = -0.45;
        double wristAngle = 0.85;
        double wh = wristAngle * 0.5;
        double wNorm = Math.sqrt(3.0);
        double wqx = (1.0 / wNorm) * Math.sin(wh);
        double wqy = (-1.0 / wNorm) * Math.sin(wh);
        double wqz = (1.0 / wNorm) * Math.sin(wh);
        double wqw = Math.cos(wh);

        RigPose pose = RigPose.builder()
                .translate("root", rootTx, rootTy, rootTz)
                .rotateAxis("root", ax, ay, az, rootAngle)
                .translate("arm", armTx, armTy, armTz)
                .rotateAxis("arm", 0.0, 1.0, 1.0, armAngle)
                .translate("wrist", wristTx, wristTy, wristTz)
                .rotateQuat("wrist", wqx, wqy, wqz, wqw)
                .build();

        GridBaker baker = new GridBaker();
        VoxelFrame fullFrame = baker.bake(def, pose, SPEC, null, false);
        assertTrue(fullFrame.occupiedVoxelCount() >= 3);

        VoxelFrame tipFrame = baker.bake(tipOnlyDef, pose, SPEC, null, false);
        assertTrue(tipFrame.occupiedVoxelCount() >= 1);

        // Compute theoretical world position using exact 3x3 rotation matrices
        double[] rRoot = axisAngleMat3(ax, ay, az, rootAngle);
        double[] rArmLocal = axisAngleMat3(0.0, 1.0, 1.0, armAngle);
        double[] rWristLocal = quatMat3(wqx, wqy, wqz, wqw);

        double[] pRoot = {rootTx, rootTy, rootTz};
        double[] pArm = transformPoint(pRoot, rRoot, armPivotX + armTx, armPivotY + armTy, armPivotZ + armTz);
        double[] rArmWorld = mulMat3(rRoot, rArmLocal);
        double[] pWrist = transformPoint(pArm, rArmWorld, wristPivotX + wristTx, wristPivotY + wristTy, wristPivotZ + wristTz);
        double[] rWristWorld = mulMat3(rArmWorld, rWristLocal);
        double[] expectedTipWorld = transformPoint(pWrist, rWristWorld, tipLocalX, tipLocalY, tipLocalZ);

        VoxelBounds tb = tipFrame.bounds();
        double actualTipX = tb.centerX();
        double actualTipY = tb.centerY();
        double actualTipZ = tb.centerZ();

        assertTrue(
                Math.abs(actualTipX - expectedTipWorld[0]) <= CELL + 1e-6,
                "Tip X mismatch: actual=" + actualTipX + " expected=" + expectedTipWorld[0]);
        assertTrue(
                Math.abs(actualTipY - expectedTipWorld[1]) <= CELL + 1e-6,
                "Tip Y mismatch: actual=" + actualTipY + " expected=" + expectedTipWorld[1]);
        assertTrue(
                Math.abs(actualTipZ - expectedTipWorld[2]) <= CELL + 1e-6,
                "Tip Z mismatch: actual=" + actualTipZ + " expected=" + expectedTipWorld[2]);
    }

    @Test
    void invalidRigHierarchyThrowsIllegalArgumentException() {
        // Missing parent
        assertThrows(IllegalArgumentException.class, () ->
                VoxelRigDef.builder()
                        .child("nonexistent", "child", 0, 0, 0)
                        .build());

        // Duplicate part name
        assertThrows(IllegalArgumentException.class, () ->
                VoxelRigDef.builder()
                        .part("hub", 0, 0, 0)
                        .part("hub", 1, 0, 0));

        // Self-parenting
        assertThrows(IllegalArgumentException.class, () ->
                VoxelRigDef.builder()
                        .child("a", "a", 0, 0, 0));

        // Cycle of length 2 (a -> b -> a via child declarations before build)
        assertThrows(IllegalArgumentException.class, () ->
                VoxelRigDef.builder()
                        .child("b", "a", 0, 0, 0)
                        .child("a", "b", 0, 0, 0)
                        .build());
    }

    /**
     * Reconstructs exact occupied voxel grid from watertight VoxelTile quads via +X parity sweep
     * and checks that BFS from the first occupied voxel reaches every single occupied voxel.
     */
    private static void assertConnectedSingleComponent(VoxelFrame frame, String label) {
        VoxelBounds b = frame.bounds();
        int minX = b.minVx(), minY = b.minVy(), minZ = b.minVz();
        int sx = b.sizeVx(), sy = b.sizeVy(), sz = b.sizeVz();

        // Track +X (end) and -X (start) boundary crossings per (iy, iz) along X
        boolean[][][] negX = new boolean[sx + 1][sy][sz];
        boolean[][][] posX = new boolean[sx + 1][sy][sz];

        for (int t = 0; t < frame.tileCount(); t++) {
            VoxelTile tile = frame.tile(t);
            for (int q = 0; q < tile.quadCount(); q++) {
                int dir = tile.faceDir(q);
                if (dir != VoxelTile.FACE_POS_X && dir != VoxelTile.FACE_NEG_X) {
                    continue;
                }
                int idx = q * 12;
                int xPlane = Math.round(tile.pos(idx) / CELL) - minX;
                float minYf = Float.POSITIVE_INFINITY, maxYf = Float.NEGATIVE_INFINITY;
                float minZf = Float.POSITIVE_INFINITY, maxZf = Float.NEGATIVE_INFINITY;
                for (int k = 0; k < 4; k++) {
                    float yv = tile.pos(idx + k * 3 + 1);
                    float zv = tile.pos(idx + k * 3 + 2);
                    if (yv < minYf) minYf = yv;
                    if (yv > maxYf) maxYf = yv;
                    if (zv < minZf) minZf = zv;
                    if (zv > maxZf) maxZf = zv;
                }
                int y0 = Math.round(minYf / CELL) - minY;
                int y1 = Math.round(maxYf / CELL) - minY;
                int z0 = Math.round(minZf / CELL) - minZ;
                int z1 = Math.round(maxZf / CELL) - minZ;
                for (int y = y0; y < y1; y++) {
                    for (int z = z0; z < z1; z++) {
                        if (dir == VoxelTile.FACE_NEG_X) {
                            negX[xPlane][y][z] = true;
                        } else {
                            posX[xPlane][y][z] = true;
                        }
                    }
                }
            }
        }

        boolean[][][] occ = new boolean[sx][sy][sz];
        int total = 0;
        int startX = -1, startY = -1, startZ = -1;
        for (int y = 0; y < sy; y++) {
            for (int z = 0; z < sz; z++) {
                boolean inside = false;
                for (int x = 0; x < sx; x++) {
                    if (posX[x][y][z]) {
                        inside = false;
                    }
                    if (negX[x][y][z]) {
                        inside = true;
                    }
                    if (inside) {
                        occ[x][y][z] = true;
                        if (startX < 0) {
                            startX = x;
                            startY = y;
                            startZ = z;
                        }
                        total++;
                    }
                }
            }
        }

        assertEquals(frame.occupiedVoxelCount(), total, "Reconstructed voxel count mismatch for " + label);
        assertTrue(total > 0);

        boolean[][][] visited = new boolean[sx][sy][sz];
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        visited[startX][startY][startZ] = true;
        queue.add(new int[] {startX, startY, startZ});
        int visitedCount = 0;
        int[][] dirs = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        while (!queue.isEmpty()) {
            int[] cur = queue.poll();
            visitedCount++;
            for (int[] d : dirs) {
                int nx = cur[0] + d[0];
                int ny = cur[1] + d[1];
                int nz = cur[2] + d[2];
                if (nx >= 0 && nx < sx && ny >= 0 && ny < sy && nz >= 0 && nz < sz
                        && occ[nx][ny][nz] && !visited[nx][ny][nz]) {
                    visited[nx][ny][nz] = true;
                    queue.add(new int[] {nx, ny, nz});
                }
            }
        }
        assertEquals(total, visitedCount, "6-connected BFS disconnect for " + label);
    }

    private static double[] axisAngleMat3(double ax, double ay, double az, double rad) {
        double inv = 1.0 / Math.sqrt(ax * ax + ay * ay + az * az);
        double h = rad * 0.5;
        double s = Math.sin(h) * inv;
        return quatMat3(ax * s, ay * s, az * s, Math.cos(h));
    }

    private static double[] quatMat3(double x, double y, double z, double w) {
        double xx = x * x, yy = y * y, zz = z * z;
        double xy = x * y, xz = x * z, yz = y * z;
        double wx = w * x, wy = w * y, wz = w * z;
        return new double[] {
            1.0 - 2.0 * (yy + zz), 2.0 * (xy - wz), 2.0 * (xz + wy),
            2.0 * (xy + wz), 1.0 - 2.0 * (xx + zz), 2.0 * (yz - wx),
            2.0 * (xz - wy), 2.0 * (yz + wx), 1.0 - 2.0 * (xx + yy)
        };
    }

    private static double[] mulMat3(double[] a, double[] b) {
        double[] out = new double[9];
        for (int r = 0; r < 3; r++) {
            for (int c = 0; c < 3; c++) {
                out[r * 3 + c] = a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c];
            }
        }
        return out;
    }

    private static double[] transformPoint(double[] origin, double[] rot, double lx, double ly, double lz) {
        return new double[] {
            origin[0] + rot[0] * lx + rot[1] * ly + rot[2] * lz,
            origin[1] + rot[3] * lx + rot[4] * ly + rot[5] * lz,
            origin[2] + rot[6] * lx + rot[7] * ly + rot[8] * lz
        };
    }
}
