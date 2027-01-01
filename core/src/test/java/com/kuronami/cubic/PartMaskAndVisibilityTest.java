package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.model.BlockbenchGeometry;
import com.kuronami.cubic.api.model.BlockbenchLoader;
import com.kuronami.cubic.api.rig.BakedRigSnapshot;
import com.kuronami.cubic.api.rig.CollisionSource;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.PartMask;
import com.kuronami.cubic.api.rig.RigKinematics;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import org.junit.jupiter.api.Test;

/**
 * Verifies owner-based masks, self vs subtree hiding, and synthetic-cube ownership.
 */
final class PartMaskAndVisibilityTest {

    private static VoxelRigDef chainRig() {
        return VoxelRigDef.builder()
                .part("torso", 0.0, 0.0, 0.0)
                .addSolidBox("torso", 0.0, 0.0, 0.0, 0.25, 0.25, 0.25, 0xAA4444)
                .child("torso", "arm", 0.5, 0.0, 0.0)
                .addSolidBox("arm", 0.0, 0.0, 0.0, 0.25, 0.25, 0.25, 0x44AA44)
                .child("arm", "hand", 0.0, 0.5, 0.0)
                .addSolidBox("hand", 0.0, 0.0, 0.0, 0.25, 0.25, 0.25, 0x4444AA)
                .build();
    }

    @Test
    void ownerMaskSelectionMatchesPartAndSubtreeSemantics() {
        VoxelRigDef rig = chainRig();
        int torso = rig.partIndex("torso");
        int arm = rig.partIndex("arm");
        int hand = rig.partIndex("hand");

        assertTrue(PartMask.ALL.isAll());
        assertTrue(PartMask.ALL.matches(rig, torso));
        assertTrue(PartMask.only().isAll() == false);
        assertFalse(PartMask.only("missing").matches(rig, arm));
        assertTrue(PartMask.only("arm").matches(rig, arm));
        assertFalse(PartMask.only("arm").matches(rig, hand));

        PartMask armSubtree = PartMask.subtree(rig, "arm");
        assertTrue(armSubtree.matches(rig, arm));
        assertTrue(armSubtree.matches(rig, hand));
        assertFalse(armSubtree.matches(rig, torso));

        assertTrue(PartMask.excluding("torso").matches(rig, arm));
        assertFalse(PartMask.excluding("torso").matches(rig, torso));

        PartMask withoutArmSubtree = PartMask.excludingSubtree(rig, "arm");
        assertTrue(withoutArmSubtree.matches(rig, torso));
        assertFalse(withoutArmSubtree.matches(rig, arm));
        assertFalse(withoutArmSubtree.matches(rig, hand));
    }

    @Test
    void hideSelfRemovesOnlyOwnBoxesWhileHideSubtreeRemovesTransformAndDescendants() {
        VoxelRigDef rig = chainRig();
        RigPose hideTorsoSelf = RigPose.builder().hideSelf("torso").build();
        assertTrue(hideTorsoSelf.hasHiddenParts());
        assertTrue(hideTorsoSelf.isSelfHidden("torso"));
        assertFalse(hideTorsoSelf.isSubtreeHidden("torso"));

        RigKinematics selfHidden = RigKinematics.solve(rig, hideTorsoSelf);
        assertTrue(selfHidden.transform("torso").isSelfHidden());
        assertFalse(selfHidden.transform("torso").isPruned());
        assertFalse(selfHidden.transform("arm").isSelfHidden());
        assertFalse(selfHidden.transform("hand").isSelfHidden());
        assertTrue(selfHidden.partCapsule("torso", 0.0).isEmpty());
        assertTrue(selfHidden.partCapsule("arm", 0.0).isPresent());

        RigPose hideTorsoSubtree = RigPose.builder().hideSubtree("torso").build();
        assertTrue(hideTorsoSubtree.isSubtreeHidden("torso"));
        RigKinematics allPruned = RigKinematics.solve(rig, hideTorsoSubtree);
        for (int i = 0; i < rig.partCount(); i++) {
            assertTrue(allPruned.transform(i).isPruned());
        }

        RigPose hideArmSubtree = RigPose.builder().hideSubtree("arm").build();
        RigKinematics armPruned = RigKinematics.solve(rig, hideArmSubtree);
        assertFalse(armPruned.transform("torso").isPruned());
        assertTrue(armPruned.transform("arm").isPruned());
        assertTrue(armPruned.transform("hand").isPruned());
        assertTrue(armPruned.partWorldBounds("arm").isEmpty());
    }


    @Test
    void bakerVisibilityMatchesMaskEquivalentsOnRigidAndAffinePathsIncludingMaskOverloads() {
        VoxelRigDef rig = chainRig();
        GridSpec spec = GridSpec.SUB_8;
        GridBaker baker = new GridBaker();
        VoxelCollider full = baker.bakeCollider(rig, RigPose.IDENTITY, spec, null);
        assertFalse(full.isEmpty());

        VoxelCollider hideSelf = baker.bakeCollider(
                rig, RigPose.builder().hideSelf("torso").build(), spec, null);
        VoxelCollider excludingTorso = baker.bakeCollider(
                rig,
                RigPose.IDENTITY,
                spec,
                null,
                CollisionSource.GEOMETRY_ONLY,
                PartMask.excluding("torso"));
        assertFalse(hideSelf.isEmpty());
        assertEquals(excludingTorso.geometryHash(), hideSelf.geometryHash());

        VoxelCollider hideArmSubtree = baker.bakeCollider(
                rig, RigPose.builder().hideSubtree("arm").build(), spec, null);
        VoxelCollider excludingArmSubtree = baker.bakeCollider(
                rig,
                RigPose.IDENTITY,
                spec,
                null,
                CollisionSource.GEOMETRY_ONLY,
                PartMask.excludingSubtree(rig, "arm"));
        assertEquals(excludingArmSubtree.geometryHash(), hideArmSubtree.geometryHash());

        VoxelCollider hideAll = baker.bakeCollider(
                rig, RigPose.builder().hideSubtree("torso").build(), spec, null);
        assertTrue(hideAll.isEmpty());

        RigPose affineHide = RigPose.builder()
                .scale("torso", 1.5, 0.75, 1.0)
                .hideSelf("arm")
                .build();
        VoxelCollider affineHideSelf = baker.bakeCollider(rig, affineHide, spec, null);
        VoxelCollider affineMasked = baker.bakeCollider(
                rig,
                RigPose.builder().scale("torso", 1.5, 0.75, 1.0).build(),
                spec,
                null,
                CollisionSource.GEOMETRY_ONLY,
                PartMask.excluding("arm"));
        assertEquals(affineMasked.geometryHash(), affineHideSelf.geometryHash());

        PartMask onlyArm = PartMask.only("arm");
        VoxelFrame maskedFrame = baker.bake(rig, RigPose.IDENTITY, spec, null, false, onlyArm);
        VoxelCollider maskedCollider = baker.bakeCollider(
                rig, RigPose.IDENTITY, spec, null, CollisionSource.GEOMETRY_ONLY, onlyArm);
        assertEquals(maskedCollider.occupiedVoxelCount(), maskedFrame.occupiedVoxelCount());
        BakedRigSnapshot maskedSnapshot = baker.bakeWithCollider(
                rig,
                RigPose.IDENTITY,
                spec,
                null,
                false,
                CollisionSource.GEOMETRY_ONLY,
                onlyArm);
        assertEquals(maskedCollider.geometryHash(), maskedSnapshot.collider().geometryHash());
        assertEquals(maskedFrame.occupiedVoxelCount(), maskedSnapshot.frame().occupiedVoxelCount());
    }

    @Test
    void ownedChildRetainsOwnerAttributionForMasksAndColliders() {
        VoxelRigDef rig = VoxelRigDef.builder()
                .part("body", 0.0, 0.0, 0.0)
                .ownedChild("body", "body$cube$0", "body", 0.0, 0.5, 0.0, 0.0, 0.0, 0.0)
                .addSolidBox("body$cube$0", -0.125, 0.0, -0.125, 0.25, 0.25, 0.25, 0xCC8844)
                .build();
        int body = rig.partIndex("body");
        int synth = rig.partIndex("body$cube$0");
        assertEquals(body, rig.ownerPartIndex(synth));
        assertEquals("body", rig.ownerPartName(synth));
        assertEquals(body, rig.ownerPartIndex(body));

        assertTrue(PartMask.only("body").matches(rig, synth));
        assertFalse(PartMask.only("body$cube$0").matches(rig, synth));
        assertTrue(PartMask.subtree(rig, "body").matches(rig, synth));
    }

    @Test
    void syntheticRotatedBlockbenchCubesAttachToTheirSourceBoneOwner() {
        String geoJson = """
                {
                  "format_version": "1.12.0",
                  "minecraft:geometry": [{
                    "description": { "identifier": "geometry.owner_test", "texture_width": 16, "texture_height": 16 },
                    "bones": [{
                      "name": "arm",
                      "pivot": [0, 0, 0],
                      "cubes": [{
                        "origin": [-2, 0, -2],
                        "size": [4, 4, 4],
                        "pivot": [0, 0, 0],
                        "rotation": [0, 45, 0],
                        "uv": [0, 0]
                      }]
                    }]
                  }]
                }
                """;
        BlockbenchGeometry geometry = BlockbenchLoader.parseGeometry(geoJson);
        VoxelRigDef rig = geometry.toCollisionRigDef();
        int arm = rig.partIndex("arm");
        assertTrue(arm >= 0);
        int synth = -1;
        for (int i = 0; i < rig.partCount(); i++) {
            if (i != arm && rig.ownerPartIndex(i) == arm) {
                synth = i;
                break;
            }
        }
        assertTrue(synth > 0, "Expected synthetic rotated cube owned by arm");
        assertEquals("arm", rig.ownerPartName(synth));
        assertTrue(PartMask.only("arm").matches(rig, synth));
    }
}
