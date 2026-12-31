package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.collision.BlockSliceCollider;
import com.kuronami.cubic.api.collision.Box3d;
import com.kuronami.cubic.api.collision.CatenaryCurve;
import com.kuronami.cubic.api.collision.EntityCollisionHelper;
import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.collision.VoxelRaycastHit;
import com.kuronami.cubic.api.rig.BakedRigSnapshot;
import com.kuronami.cubic.api.rig.CollisionSource;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelColor;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTexture;
import com.kuronami.cubic.api.voxel.VoxelTile;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Verifies F1 geometryHash purity, CollisionSource.GEOMETRY_ONLY client/server parity,
 * 3D greedy box merging, BlockSliceCollider bitsets, 3D-DDA raycasting, CatenaryCurve,
 * and EntityCollisionHelper.
 */
final class CollisionAndGeometryHashTest {

    @Test
    void geometryHashIgnoresColorEmissiveAndInsertionOrderAndReusesCollider() {
        VoxelRigDef redRig = VoxelRigDef.builder()
                .part("root", 0, 0, 0)
                .addSolidBox("root", 0, 0, 0, 1.0, 0.5, 1.0, 0xCC2222, false)
                .build();
        VoxelRigDef blueGlowRig = VoxelRigDef.builder()
                .part("root", 0, 0, 0)
                .addSolidBox("root", 0, 0, 0, 1.0, 0.5, 1.0, 0x2266FF, true)
                .build();

        GridBaker baker = new GridBaker();
        BakedRigSnapshot snapRed = baker.bakeWithCollider(redRig, RigPose.IDENTITY, GridSpec.SUB_8, null, false);
        BakedRigSnapshot snapBlue = baker.bakeWithCollider(blueGlowRig, RigPose.IDENTITY, GridSpec.SUB_8, snapRed, false);

        // Color & emissive changed -> occupancyHash changed, VoxelFrame regenerated
        assertNotEquals(snapRed.frame().occupancyHash(), snapBlue.frame().occupancyHash());
        assertNotSame(snapRed.frame(), snapBlue.frame());

        // Geometry is identical -> geometryHash identical & VoxelCollider instance reused!
        assertEquals(snapRed.frame().geometryHash(), snapBlue.frame().geometryHash());
        assertEquals(snapRed.collider().geometryHash(), snapBlue.collider().geometryHash());
        assertEquals(snapRed.frame().geometryHash(), snapRed.collider().geometryHash());
        assertSame(snapRed.collider(), snapBlue.collider());

        // Insertion order independence for custom voxel painting
        VoxelFrame orderA = baker.bakeCustom(GridSpec.SUB_8, null, false, w -> {
            w.setVoxel(1, 2, 3, VoxelColor.pack(255, 0, 0, false));
            w.setVoxel(5, 6, 7, VoxelColor.pack(0, 255, 0, true));
        });
        VoxelFrame orderB = baker.bakeCustom(GridSpec.SUB_8, null, false, w -> {
            w.setVoxel(5, 6, 7, VoxelColor.pack(10, 20, 30, false));
            w.setVoxel(1, 2, 3, VoxelColor.pack(40, 50, 60, true));
        });
        assertEquals(orderA.geometryHash(), orderB.geometryHash());
        assertNotEquals(orderA.occupancyHash(), orderB.occupancyHash());
    }

    @Test
    void geometryOnlyColliderIsIndependentOfTextureTransparency() {
        // 8x8 checkerboard with 50% alpha=0 holes matching SUB_8 texel centers 1:1
        int[] checker = new int[8 * 8];
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                checker[y * 8 + x] = ((x + y) & 1) == 0 ? 0xFF88AA44 : 0x00000000;
            }
        }
        VoxelTexture alphaTex = VoxelTexture.of(8, 8, checker);
        VoxelTexture opaqueTex = VoxelTexture.solid(0x88AA44);

        VoxelRigDef alphaRig = VoxelRigDef.builder()
                .part("root", 0, 0, 0)
                .addBox("root", 0, 0, 0, 1.0, 1.0, 1.0, alphaTex, alphaTex, false)
                .build();
        VoxelRigDef opaqueRig = VoxelRigDef.builder()
                .part("root", 0, 0, 0)
                .addBox("root", 0, 0, 0, 1.0, 1.0, 1.0, opaqueTex, opaqueTex, false)
                .build();

        GridBaker baker = new GridBaker();
        VoxelCollider serverCol = baker.bakeCollider(alphaRig, RigPose.IDENTITY, GridSpec.SUB_8, null);
        BakedRigSnapshot clientSnap = baker.bakeWithCollider(alphaRig, RigPose.IDENTITY, GridSpec.SUB_8, null, false);
        VoxelCollider opaqueCol = baker.bakeCollider(opaqueRig, RigPose.IDENTITY, GridSpec.SUB_8, null);

        // Visual frame has holes (< 512 voxels), while GEOMETRY_ONLY collider is full 8x8x8 = 512
        assertTrue(clientSnap.frame().occupiedVoxelCount() < 512);
        assertEquals(512, serverCol.occupiedVoxelCount());
        assertEquals(512, clientSnap.collider().occupiedVoxelCount());
        assertEquals(serverCol.geometryHash(), clientSnap.collider().geometryHash());
        assertEquals(opaqueCol.geometryHash(), serverCol.geometryHash());

        // OCCUPIED_VOXELS respects transparency mask explicitly when requested
        VoxelCollider maskedCol = baker.bakeCollider(
                alphaRig, RigPose.IDENTITY, GridSpec.SUB_8, null, CollisionSource.OCCUPIED_VOXELS);
        assertEquals(clientSnap.frame().occupiedVoxelCount(), maskedCol.occupiedVoxelCount());
        assertEquals(clientSnap.frame().geometryHash(), maskedCol.geometryHash());
    }

    @Test
    void greedyBoxMergePreservesVolumeMergesAcrossBlocksAndPopulatesBlockSlices() {
        GridBaker baker = new GridBaker();
        // 2x1x1 solid beam spanning blocks (0,0,0) and (1,0,0) at SUB_16 -> should merge to 1 world Box3d
        VoxelCollider beam = baker.bakeCustomCollider(GridSpec.SUB_16, null, w -> {
            int c = VoxelColor.pack(200, 200, 200, false);
            for (int y = 0; y < 16; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 32; x++) {
                        w.setVoxel(x, y, z, c);
                    }
                }
            }
        });
        assertEquals(32 * 16 * 16, beam.occupiedVoxelCount());
        assertEquals(2, beam.blockSliceCount());
        assertEquals(1, beam.boxCount(), "Cross-block solid beam should merge into 1 Box3d");
        Box3d b0 = beam.box(0);
        assertEquals(0.0, b0.minX(), 1e-12);
        assertEquals(2.0, b0.maxX(), 1e-12);
        assertEquals(1.0, b0.maxY(), 1e-12);
        assertEquals(1.0, b0.maxZ(), 1e-12);

        BlockSliceCollider s0 = beam.blockSlice(0, 0, 0);
        BlockSliceCollider s1 = beam.blockSlice(1, 0, 0);
        assertNotNull(s0);
        assertNotNull(s1);
        assertTrue(s0.isFullBlock());
        assertTrue(s1.isFullBlock());
        assertEquals(1, s0.boxCount());

        // Sculpted block with a 4x4 tunnel punched through center -> exact volume conservation, zero overlap
        VoxelCollider sculpted = baker.bakeCustomCollider(GridSpec.SUB_8, null, w -> {
            int c = VoxelColor.pack(150, 150, 150, false);
            for (int y = 0; y < 8; y++) {
                for (int z = 0; z < 8; z++) {
                    for (int x = 0; x < 8; x++) {
                        if (x >= 2 && x <= 5 && y >= 2 && y <= 5) {
                            continue; // tunnel along Z
                        }
                        w.setVoxel(x, y, z, c);
                    }
                }
            }
        });
        int expectedVol = 512 - (4 * 4 * 8);
        assertEquals(expectedVol, sculpted.occupiedVoxelCount());
        int sumBoxVol = 0;
        for (int i = 0; i < sculpted.boxCount(); i++) {
            Box3d box = sculpted.box(i);
            sumBoxVol += box.sizeVx() * box.sizeVy() * box.sizeVz();
            for (int j = i + 1; j < sculpted.boxCount(); j++) {
                assertFalse(box.intersects(sculpted.box(j)), "Greedy boxes must not overlap");
            }
        }
        assertEquals(expectedVol, sumBoxVol);
        assertTrue(sculpted.boxCount() <= 4, "Hollow ring should merge into <= 4 boxes, got " + sculpted.boxCount());

        // Ray passes cleanly through the Z tunnel
        Optional<VoxelRaycastHit> throughHole = sculpted.raycast(0.5, 0.5, -1.0, 0.0, 0.0, 1.0, 5.0);
        assertTrue(throughHole.isEmpty(), "Ray through punched hole must miss");

        // Ray hits the solid rim at x=1/16, y=1/16 from -Z -> enters FACE_NEG_Z at vz=0
        Optional<VoxelRaycastHit> rimHit = sculpted.raycast(0.0625, 0.0625, -1.0, 0.0, 0.0, 1.0, 5.0);
        assertTrue(rimHit.isPresent());
        assertEquals(0, rimHit.get().vx());
        assertEquals(0, rimHit.get().vy());
        assertEquals(0, rimHit.get().vz());
        assertEquals(VoxelTile.FACE_NEG_Z, rimHit.get().faceDir());
        assertEquals(1.0, rimHit.get().distance(), 1e-9);

        // Ray starting inside an occupied voxel returns FACE_INSIDE at distance 0
        Optional<VoxelRaycastHit> insideHit = sculpted.raycast(0.0625, 0.0625, 0.5, 1.0, 0.0, 0.0, 5.0);
        assertTrue(insideHit.isPresent());
        assertEquals(VoxelRaycastHit.FACE_INSIDE, insideHit.get().faceDir());
        assertEquals(0.0, insideHit.get().distance(), 1e-12);
    }

    @Test
    void catenaryCurveIsDeterministicAndRespondsToConcentratedLoad() {
        CatenaryCurve unloaded = CatenaryCurve.of(0.0, 5.0, 0.0, 8.0, 5.0, 0.0, 1.0);
        CatenaryCurve loaded = CatenaryCurve.ofLoaded(0.0, 5.0, 0.0, 8.0, 5.0, 0.0, 1.0, 0.3, 0.75);

        double[] p0 = new double[3];
        double[] p1 = new double[3];
        double[] pMid = new double[3];
        double[] tan = new double[3];

        unloaded.samplePointAndTangent(0.0, p0, tan);
        assertEquals(0.0, p0[0], 1e-12);
        assertEquals(5.0, p0[1], 1e-12);
        assertEquals(1.0, StrictMath.sqrt(tan[0] * tan[0] + tan[1] * tan[1] + tan[2] * tan[2]), 1e-12);

        unloaded.samplePointAndTangent(1.0, p1, null);
        assertEquals(8.0, p1[0], 1e-12);
        assertEquals(5.0, p1[1], 1e-12);

        unloaded.samplePointAndTangent(0.5, pMid, tan);
        assertEquals(4.0, pMid[0], 1e-12);
        assertEquals(4.0, pMid[1], 1e-12); // y=5 - sag(1.0) = 4.0
        assertEquals(0.0, tan[1], 1e-12); // horizontal at midpoint

        double[] unloadedAtLoad = new double[3];
        double[] loadedAtLoad = new double[3];
        unloaded.samplePointAndTangent(0.3, unloadedAtLoad, null);
        loaded.samplePointAndTangent(0.3, loadedAtLoad, null);
        assertEquals(unloadedAtLoad[1] - 0.75, loadedAtLoad[1], 1e-12);

        GridBaker bakerA = new GridBaker();
        GridBaker bakerB = new GridBaker();
        VoxelCollider c1 = loaded.bakeCollider(bakerA, GridSpec.SUB_8, 0.5, 0.125);
        VoxelCollider c2 = loaded.bakeCollider(bakerB, GridSpec.SUB_8, 0.5, 0.125);
        assertFalse(c1.isEmpty());
        assertEquals(c1.geometryHash(), c2.geometryHash());
        assertEquals(c1.occupiedVoxelCount(), c2.occupiedVoxelCount());
    }

    @Test
    void entityCollisionHelperComputesMinimumPushOutStandingAndRotationalCarry() {
        VoxelRigDef slab = VoxelRigDef.builder()
                .part("root", 0, 0, 0)
                .addSolidBox("root", 0.0, 0.0, 0.0, 2.0, 0.5, 2.0, 0xAAAAAA)
                .build();
        VoxelCollider collider = new GridBaker().bakeCollider(slab, RigPose.IDENTITY, GridSpec.SUB_8, null);

        // Entity slightly penetrating top surface at y=0.4..2.2
        double[] push = new double[3];
        boolean hit = EntityCollisionHelper.computePushOut(
                0.5, 0.4, 0.5, 1.1, 2.2, 1.1,
                collider, 0.0, 0.0, 0.0, push);
        assertTrue(hit);
        assertEquals(0.0, push[0], 1e-9);
        assertEquals(0.1, push[1], 1e-9);
        assertEquals(0.0, push[2], 1e-9);

        // After applying pushout, entity is standing on top and no longer penetrating
        assertTrue(EntityCollisionHelper.isStandingOn(
                0.5 + push[0], 0.4 + push[1], 0.5 + push[2],
                1.1 + push[0], 2.2 + push[1], 1.1 + push[2],
                collider, 0.0, 0.0, 0.0, 0.05));
        double[] push2 = new double[3];
        assertFalse(EntityCollisionHelper.computePushOut(
                0.5 + push[0], 0.4 + push[1], 0.5 + push[2],
                1.1 + push[0], 2.2 + push[1], 1.1 + push[2],
                collider, 0.0, 0.0, 0.0, push2));

        // Rotational carry: rotating (2, 0, 0) by +90 deg around Y at origin moves it to (0, 0, -2)
        double[] carry = new double[3];
        EntityCollisionHelper.computeRotationalCarryDelta(
                2.0, 0.0, 0.0,
                0.0, 0.0, 0.0,
                0.0, 1.0, 0.0,
                Math.PI * 0.5, carry);
        assertEquals(-2.0, carry[0], 1e-12);
        assertEquals(0.0, carry[1], 1e-12);
        assertEquals(-2.0, carry[2], 1e-12);
    }
}
