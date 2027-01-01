package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.collision.Box3d;
import com.kuronami.cubic.api.rig.PartCapsule;
import com.kuronami.cubic.api.rig.PartTransform;
import com.kuronami.cubic.api.rig.RigKinematics;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Verifies solved part kinematics: world/local round-trips, pruned safety, capsule derivation,
 * and owner-space bounds.
 */
final class RigKinematicsTest {

    private static VoxelRigDef hierarchyRig() {
        return VoxelRigDef.builder()
                .part("root", 0.0, 0.0, 0.0, 0.15, -0.2, 0.1)
                .child("root", "arm", 0.0, 0.5, 0.0, 0.1, 0.25, -0.15)
                .addSolidBox("arm", -0.25, 0.0, -0.25, 0.5, 1.0, 0.5, 0xCC8844)
                .child("arm", "hand", 0.0, 1.0, 0.0)
                .addSolidBox("hand", -0.125, 0.0, -0.125, 0.25, 0.25, 0.25, 0x4488CC)
                .rootPlacement(0.25, 0.5, -0.25, 1.25, 0.75, 0.1, -0.2, 0.05)
                .build();
    }

    @Test
    void worldAndLocalTransformsRoundTripAcrossRigidAffineNegativeAndRootPlacementPoses() {
        VoxelRigDef rig = hierarchyRig();
        RigPose[] poses = {
            RigPose.IDENTITY,
            RigPose.builder()
                    .translate("arm", 0.125, -0.25, 0.375)
                    .rotateAxis("root", 1.0, 2.0, -3.0, 0.7)
                    .rotateZ("arm", -0.4)
                    .build(),
            RigPose.builder()
                    .scale("arm", 2.0, 0.5, -1.5)
                    .rotateY("arm", 0.35)
                    .translate("hand", -0.125, 0.25, 0.0)
                    .build(),
            RigPose.builder()
                    .scale("root", -0.75, 1.25, 0.5)
                    .rotateX("hand", 0.5)
                    .build()
        };
        double[][] samples = {
            {0.0, 0.0, 0.0},
            {0.25, -0.5, 0.75},
            {-0.375, 0.125, 0.0625}
        };

        for (RigPose pose : poses) {
            RigKinematics kin = RigKinematics.solve(rig, pose);
            for (int i = 0; i < rig.partCount(); i++) {
                PartTransform t = kin.transform(i);
                assertNotNull(t);
                assertEquals(rig.partName(i), t.partName());
                assertEquals(rig.ownerPartIndex(i), t.ownerPartIndex());
                assertEquals(rig.ownerPartName(i), t.ownerPartName());
                assertFalse(t.isPruned());
                for (double[] sample : samples) {
                    double[] world = new double[3];
                    double[] back = new double[3];
                    assertTrue(t.toWorldPoint(sample[0], sample[1], sample[2], world));
                    assertTrue(t.toLocalPoint(world[0], world[1], world[2], back));
                    assertEquals(sample[0], back[0], 1e-9);
                    assertEquals(sample[1], back[1], 1e-9);
                    assertEquals(sample[2], back[2], 1e-9);

                    double[] viaKin = new double[3];
                    assertTrue(kin.worldPoint(i, sample[0], sample[1], sample[2], viaKin));
                    assertEquals(world[0], viaKin[0], 1e-12);
                    assertEquals(world[1], viaKin[1], 1e-12);
                    assertEquals(world[2], viaKin[2], 1e-12);
                }
                double[] dir = new double[3];
                assertTrue(t.toWorldDirection(0.25, -0.5, 0.75, dir));
            }
        }
    }

    @Test
    void zeroScalePrunesSubtreeAndPrunedTransformsAreSafeZeroIdentity() {
        VoxelRigDef rig = VoxelRigDef.builder()
                .part("root", 0.0, 0.0, 0.0)
                .addSolidBox("root", -0.25, 0.0, -0.25, 0.5, 0.5, 0.5, 0xAA4444)
                .child("root", "branch", 0.0, 0.5, 0.0)
                .addSolidBox("branch", -0.25, 0.0, -0.25, 0.5, 0.5, 0.5, 0x44AA44)
                .child("branch", "leaf", 0.0, 0.5, 0.0)
                .addSolidBox("leaf", -0.25, 0.0, -0.25, 0.5, 0.5, 0.5, 0x4444AA)
                .build();

        RigKinematics allPruned = RigKinematics.solve(
                rig, RigPose.builder().scale("root", 0.0, 1.0, 1.0).build());
        for (int i = 0; i < rig.partCount(); i++) {
            PartTransform t = allPruned.transform(i);
            assertTrue(t.isPruned());
            assertTrue(t.isSelfHidden());
            assertFalse(t.isVisible());
            double[] out = {9.0, 9.0, 9.0};
            assertFalse(t.toWorldPoint(1.0, 2.0, 3.0, out));
            assertEquals(0.0, out[0]);
            assertEquals(0.0, out[1]);
            assertEquals(0.0, out[2]);
            double[] local = {9.0, 9.0, 9.0};
            assertFalse(t.toLocalPoint(1.0, 2.0, 3.0, local));
            assertEquals(0.0, local[0]);
            double[] matrix = t.worldMatrix();
            double[] identity = {1, 0, 0, 0, 1, 0, 0, 0, 1};
            for (int m = 0; m < 9; m++) {
                assertEquals(identity[m], matrix[m]);
            }
        }

        RigKinematics branchPruned = RigKinematics.solve(
                rig, RigPose.builder().scale("branch", 0.0, 0.0, 0.0).build());
        assertFalse(branchPruned.transform("root").isPruned());
        assertTrue(branchPruned.transform("branch").isPruned());
        assertTrue(branchPruned.transform("leaf").isPruned());
        assertTrue(branchPruned.partCapsule("branch", 0.0).isEmpty());
        assertTrue(branchPruned.partWorldBounds("leaf").isEmpty());
    }

    @Test
    void capsuleDerivationUsesOwnerSpaceExtentsAndColumnNormScale() {
        VoxelRigDef rig = VoxelRigDef.builder()
                .part("arm", 0.0, 0.0, 0.0)
                .addSolidBox("arm", -0.25, 0.0, -0.25, 0.5, 1.0, 0.5, 0xCC8844)
                .build();
        RigPose pose = RigPose.builder()
                .translate("arm", 1.0, 2.0, 3.0)
                .scale("arm", 1.0, 2.0, 1.0)
                .build();
        RigKinematics kin = RigKinematics.solve(rig, pose);
        Optional<PartCapsule> capsule = kin.partCapsule("arm", 0.1);
        assertTrue(capsule.isPresent());
        PartCapsule c = capsule.get();
        assertEquals(1.0, c.ax(), 1e-9);
        assertEquals(2.0, c.ay(), 1e-9);
        assertEquals(3.0, c.az(), 1e-9);
        assertEquals(1.0, c.bx(), 1e-9);
        assertEquals(4.0, c.by(), 1e-9);
        assertEquals(3.0, c.bz(), 1e-9);
        assertEquals(0.7, c.radius(), 1e-9);

        assertTrue(kin.partCapsule("missing", 0.0).isEmpty());
        assertTrue(kin.partCapsule(-1, 0.0).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> kin.partCapsule("arm", -0.01));
        assertThrows(IllegalArgumentException.class, () -> kin.partCapsule("arm", Double.NaN));

        RigKinematics hidden = RigKinematics.solve(
                rig, RigPose.builder().hideSelf("arm").build());
        assertTrue(hidden.transform("arm").isSelfHidden());
        assertTrue(hidden.partCapsule("arm", 0.0).isEmpty());
    }

    @Test
    void partWorldBoundsMatchesKnownUntransformedAndTranslatedBoxes() {
        VoxelRigDef rig = VoxelRigDef.builder()
                .part("body", 0.0, 0.0, 0.0)
                .addSolidBox("body", -0.25, 0.0, -0.25, 0.5, 0.5, 0.5, 0xCC8844)
                .build();
        RigKinematics atRest = RigKinematics.solve(rig, RigPose.IDENTITY);
        assertEquals(
                Optional.of(Box3d.of(-0.25, 0.0, -0.25, 0.25, 0.5, 0.25)),
                atRest.partWorldBounds("body"));

        RigKinematics shifted = RigKinematics.solve(
                rig, RigPose.builder().translate("body", 1.0, 2.0, 3.0).build());
        assertEquals(
                Optional.of(Box3d.of(0.75, 2.0, 2.75, 1.25, 2.5, 3.25)),
                shifted.partWorldBounds("body"));
        assertTrue(shifted.partWorldBounds("missing").isEmpty());
    }
}
