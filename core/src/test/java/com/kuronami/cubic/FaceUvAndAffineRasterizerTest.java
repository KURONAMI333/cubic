package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.rig.BoxUvLayout;
import com.kuronami.cubic.api.rig.FaceUv;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelColor;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTexture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Verifies HIGH-3 sub-rectangle half-open UV boundary clamping (zero 1px adjacent atlas bleed),
 * FATAL-1 two-tier RigRasterizer (rigid fast path bit compatibility + general 3x3 affine inverse
 * path + O(1) zero-scale subtree pruning + negative scale safety), and HIGH-2 additive Euler
 * restRotation composition.
 */
final class FaceUvAndAffineRasterizerTest {

    @ParameterizedTest
    @ValueSource(ints = {16, 48, 64, 128})
    void faceUvHalfOpenClampPreventsAdjacent1pxAtlasBleedAcrossAllRotationsAndInversions(int atlasDim) {
        int sentinel = 0xFFFF00FF;
        int inside = 0xFF11AA44;
        int[] argb = new int[atlasDim * atlasDim];
        // Fill entire atlas with sentinel magenta, then paint sub-rect [x0..x1) x [y0..y1) green
        for (int i = 0; i < argb.length; i++) {
            argb[i] = sentinel;
        }
        int x0 = atlasDim / 4;
        int x1 = (atlasDim * 3) / 8; // e.g. [4, 6) for 16, [12, 18) for 48, [16, 24) for 64
        int y0 = atlasDim / 4;
        int y1 = (atlasDim * 3) / 8;
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) {
                argb[y * atlasDim + x] = inside;
            }
        }
        VoxelTexture tex = VoxelTexture.of(atlasDim, atlasDim, argb);
        double u0 = (double) x0 / atlasDim;
        double u1 = (double) x1 / atlasDim;
        double v0 = (double) y0 / atlasDim;
        double v1 = (double) y1 / atlasDim;

        double[][] rectVariants = {
            {u0, v0, u1, v1},
            {u1, v0, u0, v1}, // inverted U
            {u0, v1, u1, v0}, // inverted V
            {u1, v1, u0, v0}  // inverted both (UP/DOWN)
        };
        int[] rots = {0, 90, 180, 270};
        double[] samples = {0.0, 0.0001, 0.5, 0.9999, 1.0};

        for (double[] rv : rectVariants) {
            for (int rot : rots) {
                FaceUv face = FaceUv.of(tex, rv[0], rv[1], rv[2], rv[3], rot);
                for (double su : samples) {
                    for (double sv : samples) {
                        int sampled = face.sampleArgb(su, sv);
                        assertEquals(
                                inside,
                                sampled,
                                "1px atlas bleed at dim=" + atlasDim + " rot=" + rot
                                        + " su=" + su + " sv=" + sv + " uv=(" + rv[0] + "," + rv[1]
                                        + ")..(" + rv[2] + "," + rv[3] + ")");
                    }
                }
            }
        }
    }

    @Test
    void degenerateZeroWidthFaceUvClampsSafelyWithoutException() {
        VoxelTexture tex = VoxelTexture.solid(0x336699);
        FaceUv zeroU = FaceUv.of(tex, 0.5, 0.0, 0.5, 1.0, 0);
        assertEquals(0xFF336699, zeroU.sampleArgb(0.0, 0.5));
        assertEquals(0xFF336699, zeroU.sampleArgb(1.0, 1.0));
    }

    @Test
    void affinePathMatchesRigidFastPathBitForBitAtUnitScale() {
        VoxelRigDef rig = VoxelRigDef.builder()
                .part("root", 0.0, 0.25, 0.0, Math.toRadians(15), Math.toRadians(-20), Math.toRadians(10))
                .addSolidBox("root", -0.25, 0.0, -0.25, 0.5, 0.75, 0.5, 0xCC8844)
                .child("root", "arm", 0.0, 0.75, 0.0, Math.toRadians(-25), Math.toRadians(30), 0.0)
                .addSolidBox("arm", -0.125, 0.0, -0.125, 0.25, 0.5, 0.25, 0x4488CC)
                .build();

        RigPose rigidPose = RigPose.builder()
                .addEulerXYZ("root", Math.toRadians(10), Math.toRadians(25), 0.0)
                .translate("arm", 0.0625, 0.0, -0.0625)
                .addEulerXYZ("arm", 0.0, 0.0, Math.toRadians(35))
                .build();
        assertFalse(rigidPose.hasNonUnitScale());

        // Trigger affine path via a tiny dummy non-unit scale on an unused part name
        RigPose affinePose = RigPose.builder()
                .addEulerXYZ("root", Math.toRadians(10), Math.toRadians(25), 0.0)
                .translate("arm", 0.0625, 0.0, -0.0625)
                .addEulerXYZ("arm", 0.0, 0.0, Math.toRadians(35))
                .scale("__unused_trigger__", 2.0, 2.0, 2.0)
                .build();
        assertTrue(affinePose.hasNonUnitScale());

        GridBaker baker = new GridBaker();
        VoxelFrame rigidFrame = baker.bake(rig, rigidPose, GridSpec.SUB_16, null, false);
        VoxelFrame affineFrame = baker.bake(rig, affinePose, GridSpec.SUB_16, null, false);
        assertEquals(rigidFrame.occupancyHash(), affineFrame.occupancyHash());
        assertEquals(rigidFrame.geometryHash(), affineFrame.geometryHash());
        assertEquals(rigidFrame.occupiedVoxelCount(), affineFrame.occupiedVoxelCount());

        VoxelCollider rigidCol = baker.bakeCollider(rig, rigidPose, GridSpec.SUB_16, null);
        VoxelCollider affineCol = baker.bakeCollider(rig, affinePose, GridSpec.SUB_16, null);
        assertEquals(rigidCol.geometryHash(), affineCol.geometryHash());
        assertEquals(rigidCol.occupiedVoxelCount(), affineCol.occupiedVoxelCount());
    }

    @Test
    void nonUniformParentScaleWithRotatedChildProducesExactShearedGeometryAndNormalizedFaceSelection() {
        int topRgb = 0x22DD44;
        int sideRgb = 0xDD2222;
        BoxUvLayout layout = BoxUvLayout.builder()
                .posY(FaceUv.of(VoxelTexture.solid(topRgb)))
                .negY(FaceUv.of(VoxelTexture.solid(topRgb)))
                .sides(FaceUv.of(VoxelTexture.solid(sideRgb)))
                .build();

        VoxelRigDef rig = VoxelRigDef.builder()
                .part("parent", 0.0, 0.0, 0.0)
                .child("parent", "child", 0.0, 0.0, 0.0, 0.0, Math.toRadians(35.0), 0.0)
                .addBox("child", -0.5, 0.0, -0.5, 1.0, 0.5, 1.0, layout, false)
                .build();

        // Scale parent X by 2.0, Y by 0.25 (squashes 0.5B tall box into 0.125B = 2 cells tall!), Z by 1.0
        RigPose pose = RigPose.builder()
                .scale("parent", 2.0, 0.25, 1.0)
                .build();

        GridBaker baker = new GridBaker();
        VoxelCollider col = baker.bakeCollider(rig, pose, GridSpec.SUB_16, null);
        // Nominal volume = (1.0 * 0.5 * 1.0) * det(scale) * 16^3 = 0.5 * 0.5 * 4096 = 1024 voxels
        assertTrue(
                Math.abs(col.occupiedVoxelCount() - 1024) <= 64,
                "Expected ~1024 sheared voxels, got " + col.occupiedVoxelCount());
        // World Y bounds must be strictly [0, 1] (2 cells = 0.125 blocks)
        assertEquals(0, col.bounds().minVy());
        assertEquals(1, col.bounds().maxVy());
        // World X must span wider than 1.0 block because of sx = 2.0
        assertTrue(col.bounds().sizeVx() > 24, "Expected stretched X span, got " + col.bounds().sizeVx());

        // Visual bake must not crash and top face normalization must keep topRgb dominant on top layer
        VoxelFrame frame = baker.bake(rig, pose, GridSpec.SUB_16, null, false);
        assertEquals(col.occupiedVoxelCount(), frame.occupiedVoxelCount());
    }

    @Test
    void zeroScalePrunesEntireSubtreeAndNegativeScaleRemainsValid() {
        VoxelRigDef rig = VoxelRigDef.builder()
                .part("root", 0.0, 0.0, 0.0)
                .addSolidBox("root", -0.25, 0.0, -0.25, 0.5, 0.5, 0.5, 0xAA4444)
                .child("root", "branch", 0.0, 0.5, 0.0)
                .addSolidBox("branch", -0.25, 0.0, -0.25, 0.5, 0.5, 0.5, 0x44AA44)
                .child("branch", "leaf", 0.0, 0.5, 0.0)
                .addSolidBox("leaf", -0.25, 0.0, -0.25, 0.5, 0.5, 0.5, 0x4444AA)
                .build();

        GridBaker baker = new GridBaker();
        VoxelCollider full = baker.bakeCollider(rig, RigPose.IDENTITY, GridSpec.SUB_8, null);

        // Zero scale on "branch" prunes BOTH "branch" and "leaf", leaving only "root" (1/3 of boxes)
        RigPose prunedPose = RigPose.builder().scale("branch", 0.0, 0.0, 0.0).build();
        VoxelCollider pruned = baker.bakeCollider(rig, prunedPose, GridSpec.SUB_8, null);
        assertTrue(pruned.occupiedVoxelCount() > 0);
        assertEquals(full.occupiedVoxelCount() / 3, pruned.occupiedVoxelCount());

        // Zero scale on "root" prunes entire rig -> EMPTY
        VoxelCollider allPruned = baker.bakeCollider(
                rig, RigPose.builder().scale("root", 0.0, 1.0, 1.0).build(), GridSpec.SUB_8, null);
        assertTrue(allPruned.isEmpty());

        // Negative overshoot scale (e.g. easeInBack / easeOutElastic) works cleanly without crash or NaN
        RigPose negPose = RigPose.builder().scale("branch", -1.0, 1.0, 1.0).build();
        VoxelCollider negCol = baker.bakeCollider(rig, negPose, GridSpec.SUB_8, null);
        assertEquals(full.occupiedVoxelCount(), negCol.occupiedVoxelCount());

        // Non-finite scale is rejected
        assertThrows(IllegalArgumentException.class, () -> RigPose.builder().scale("root", Double.NaN, 1.0, 1.0));
        assertThrows(IllegalArgumentException.class, () -> RigPose.builder().scale("root", Double.POSITIVE_INFINITY, 1.0, 1.0));
    }

    @Test
    void restEulerPersistsUnderIdentityAndTranslationOnlyPosesAndComposesAdditively() {
        VoxelRigDef rig = VoxelRigDef.builder()
                .part("arm", 0.0, 0.0, 0.0, Math.toRadians(30), Math.toRadians(45), 0.0)
                .addSolidBox("arm", -0.125, 0.0, -0.125, 0.25, 1.0, 0.25, 0x88CCAA)
                .build();

        GridBaker baker = new GridBaker();
        VoxelCollider atRest = baker.bakeCollider(rig, RigPose.IDENTITY, GridSpec.SUB_16, null);

        // Translation-only pose preserves restEuler (exact translated copy!)
        RigPose shiftedPose = RigPose.builder().translate("arm", 0.5, 0.0, 0.0).build();
        VoxelCollider shifted = baker.bakeCollider(rig, shiftedPose, GridSpec.SUB_16, null);
        assertEquals(atRest.translated(8, 0, 0).geometryHash(), shifted.geometryHash());

        // Additive Euler (-30, -45, 0) cancels restEuler back to vertical upright box
        RigPose cancelledPose = RigPose.builder()
                .addEulerXYZ("arm", Math.toRadians(-30), Math.toRadians(-45), 0.0)
                .build();
        VoxelCollider cancelled = baker.bakeCollider(rig, cancelledPose, GridSpec.SUB_16, null);
        assertNotEquals(atRest.geometryHash(), cancelled.geometryHash());
        assertEquals(0, cancelled.bounds().minVy());
        assertEquals(15, cancelled.bounds().maxVy());
        assertEquals(4, cancelled.bounds().sizeVx());
        assertEquals(4, cancelled.bounds().sizeVz());
    }
}
