package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.collision.PartRaycastHit;
import com.kuronami.cubic.api.collision.PartTaggedCollider;
import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.rig.CollisionSource;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.PartMask;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Verifies owner-tagged collider baking, deterministic priority, part raycast/local-hit
 * conversion, mask filtering, and previous-result reuse.
 */
final class PartTaggedColliderTest {

    private static VoxelRigDef baseAndArmRig() {
        return VoxelRigDef.builder()
                .part("base", 0.0, 0.0, 0.0)
                .addSolidBox("base", -0.25, 0.0, -0.25, 0.5, 0.5, 0.5, 0xCC8844)
                .child("base", "arm", 0.0, 0.5, 0.0)
                .addSolidBox("arm", -0.125, 0.0, -0.125, 0.25, 0.5, 0.25, 0x4488CC)
                .build();
    }

    @Test
    void taggedBakeMatchesCombinedColliderAndProducesPerOwnerColliders() {
        VoxelRigDef rig = baseAndArmRig();
        GridSpec spec = GridSpec.SUB_16;
        GridBaker baker = new GridBaker();
        PartTaggedCollider tagged = baker.bakePartCollider(
                rig,
                RigPose.IDENTITY,
                spec,
                PartMask.ALL,
                null,
                null,
                CollisionSource.GEOMETRY_ONLY);
        VoxelCollider plain = baker.bakeCollider(
                rig, RigPose.IDENTITY, spec, null, CollisionSource.GEOMETRY_ONLY);

        assertEquals(plain.geometryHash(), tagged.combined().geometryHash());
        assertEquals(plain.occupiedVoxelCount(), tagged.combined().occupiedVoxelCount());
        assertEquals(Set.of("base", "arm"), tagged.presentParts());
        assertEquals(Set.of(rig.partIndex("base"), rig.partIndex("arm")), tagged.presentPartIndices());
        assertFalse(tagged.colliderForPart("base").isEmpty());
        assertFalse(tagged.colliderForPart("arm").isEmpty());
        assertSame(tagged.colliderForPart("arm"), tagged.colliderForPart(rig.partIndex("arm")));
        assertTrue(tagged.colliderForPart("missing").isEmpty());
        assertTrue(tagged.colliderForPart(-1).isEmpty());
        assertTrue(tagged.estimatedMemoryBytes() > tagged.combined().estimatedMemoryBytes());
        assertNotNull(tagged.toString());
    }

    @Test
    void voxelAndPointAttributionReturnsOwnersAndHandlesOutOfRange() {
        VoxelRigDef rig = baseAndArmRig();
        PartTaggedCollider tagged = new GridBaker().bakePartCollider(
                rig,
                RigPose.IDENTITY,
                GridSpec.SUB_16,
                PartMask.ALL,
                null,
                null,
                CollisionSource.GEOMETRY_ONLY);

        int base = rig.partIndex("base");
        int arm = rig.partIndex("arm");
        assertEquals(base, tagged.partIndexAt(0, 0, 0));
        assertEquals("base", tagged.partNameAt(0, 0, 0));
        assertEquals(arm, tagged.partIndexAt(0, 9, 0));
        assertEquals("arm", tagged.partNameAt(0, 9, 0));
        assertEquals(-1, tagged.partIndexAt(100, 100, 100));
        assertEquals("base", tagged.partNameAtPoint(0.03, 0.03, 0.03));
        assertEquals("arm", tagged.partNameAtPoint(0.0, 0.75, 0.0));
        assertEquals(null, tagged.partNameAtPoint(5.0, 0.0, 0.0));
        assertEquals(null, tagged.partNameAtPoint(Double.NaN, 0.0, 0.0));
    }


    @Test
    void syntheticOwnedPartsAreRolledIntoSourceBoneCollider() {
        VoxelRigDef rig = VoxelRigDef.builder()
                .part("body", 0.0, 0.0, 0.0)
                .ownedChild("body", "body$cube$0", "body", 0.0, 0.5, 0.0, 0.0, 0.0, 0.0)
                .addSolidBox("body$cube$0", -0.125, 0.0, -0.125, 0.25, 0.25, 0.25, 0xCC8844)
                .build();
        PartTaggedCollider tagged = new GridBaker().bakePartCollider(
                rig,
                RigPose.IDENTITY,
                GridSpec.SUB_16,
                PartMask.ALL,
                null,
                null,
                CollisionSource.GEOMETRY_ONLY);
        assertEquals(Set.of("body"), tagged.presentParts());
        assertFalse(tagged.colliderForPart("body").isEmpty());
        assertSame(tagged.colliderForPart("body"), tagged.colliderForPart("body$cube$0"));
        assertEquals("body", tagged.partNameAtPoint(0.0, 0.55, 0.0));
    }

    @Test
    void overlapPriorityUsesExplicitListThenHighestOwnerIndex() {
        VoxelRigDef overlap = VoxelRigDef.builder()
                .part("back", 0.0, 0.0, 0.0)
                .addSolidBox("back", -0.25, 0.0, -0.25, 0.5, 0.5, 0.5, 0xAA4444)
                .part("front", 0.0, 0.0, 0.0)
                .addSolidBox("front", -0.25, 0.0, -0.25, 0.5, 0.5, 0.5, 0x44AA44)
                .build();
        GridSpec spec = GridSpec.SUB_16;
        GridBaker baker = new GridBaker();

        PartTaggedCollider defaultPriority = baker.bakePartCollider(
                overlap,
                RigPose.IDENTITY,
                spec,
                PartMask.ALL,
                null,
                null,
                CollisionSource.GEOMETRY_ONLY);
        assertEquals("front", defaultPriority.partNameAt(0, 0, 0));

        PartTaggedCollider explicit = baker.bakePartCollider(
                overlap,
                RigPose.IDENTITY,
                spec,
                PartMask.ALL,
                List.of("back", "front"),
                null,
                CollisionSource.GEOMETRY_ONLY);
        assertEquals("back", explicit.partNameAt(0, 0, 0));
        assertEquals(List.of("back", "front"), explicit.priorityOrder());

        PartTaggedCollider partialExplicit = baker.bakePartCollider(
                overlap,
                RigPose.IDENTITY,
                spec,
                PartMask.ALL,
                List.of("missing"),
                null,
                CollisionSource.GEOMETRY_ONLY);
        assertEquals("front", partialExplicit.partNameAt(0, 0, 0));
    }

    @Test
    void raycastReturnsOwnerPartAndLocalHitRoundTripsToWorldHit() {
        VoxelRigDef rig = baseAndArmRig();
        GridSpec spec = GridSpec.SUB_16;
        GridBaker baker = new GridBaker();
        PartTaggedCollider tagged = baker.bakePartCollider(
                rig,
                RigPose.IDENTITY,
                spec,
                PartMask.ALL,
                null,
                null,
                CollisionSource.GEOMETRY_ONLY);

        Optional<PartRaycastHit> hitOpt = tagged.raycast(-1.0, 0.75, 0.0, 1.0, 0.0, 0.0, 5.0);
        assertTrue(hitOpt.isPresent());
        PartRaycastHit hit = hitOpt.get();
        assertEquals("arm", hit.partName());
        assertEquals(rig.partIndex("arm"), hit.partIndex());
        assertTrue(hit.hasLocalHit());
        assertEquals(-0.125, hit.voxelHit().hitX(), 1e-9);
        assertEquals(hit.voxelHit().hitX(), hit.localHitX(), 1e-9);
        assertEquals(hit.voxelHit().hitY() - 0.5, hit.localHitY(), 1e-9);
        assertEquals(hit.voxelHit().hitZ(), hit.localHitZ(), 1e-9);

        RigPose translatedPose = RigPose.builder().translate("arm", 0.5, 0.0, 0.0).build();
        PartTaggedCollider translated = baker.bakePartCollider(
                rig,
                translatedPose,
                spec,
                PartMask.ALL,
                null,
                null,
                CollisionSource.GEOMETRY_ONLY);
        Optional<PartRaycastHit> translatedHit = translated.raycast(
                -1.0, 0.75, 0.0, 1.0, 0.0, 0.0, 5.0);
        assertTrue(translatedHit.isPresent());
        assertEquals("arm", translatedHit.get().partName());
        assertEquals(0.375, translatedHit.get().voxelHit().hitX(), 1e-9);
        assertEquals(-0.125, translatedHit.get().localHitX(), 1e-9);
        assertEquals(0.25, translatedHit.get().localHitY(), 1e-9);
        assertTrue(tagged.raycast(10.0, 10.0, 10.0, 1.0, 0.0, 0.0, 1.0).isEmpty());
    }

    @Test
    void maskFilteringMatchesBakeColliderMaskAndReusesPreviousWhenUnchanged() {
        VoxelRigDef rig = baseAndArmRig();
        GridSpec spec = GridSpec.SUB_16;
        GridBaker baker = new GridBaker();
        PartMask onlyArm = PartMask.only("arm");
        PartTaggedCollider masked = baker.bakePartCollider(
                rig,
                RigPose.IDENTITY,
                spec,
                onlyArm,
                null,
                null,
                CollisionSource.GEOMETRY_ONLY);
        assertEquals(Set.of("arm"), masked.presentParts());
        assertTrue(masked.colliderForPart("base").isEmpty());
        assertFalse(masked.colliderForPart("arm").isEmpty());
        VoxelCollider expected = new GridBaker().bakeCollider(
                rig, RigPose.IDENTITY, spec, null, CollisionSource.GEOMETRY_ONLY, onlyArm);
        assertEquals(expected.geometryHash(), masked.combined().geometryHash());

        GridBaker reuseBaker = new GridBaker();
        List<String> priority = List.of("arm", "base");
        PartTaggedCollider first = reuseBaker.bakePartCollider(
                rig, RigPose.IDENTITY, spec, PartMask.ALL, priority, null, CollisionSource.GEOMETRY_ONLY);
        PartTaggedCollider second = reuseBaker.bakePartCollider(
                rig, RigPose.IDENTITY, spec, PartMask.ALL, priority, first, CollisionSource.GEOMETRY_ONLY);
        assertSame(first, second);

        RigPose movedPose = RigPose.builder().translate("arm", 0.5, 0.0, 0.0).build();
        PartTaggedCollider moved = reuseBaker.bakePartCollider(
                rig, movedPose, spec, PartMask.ALL, priority, first, CollisionSource.GEOMETRY_ONLY);
        assertFalse(first == moved);
        assertEquals("arm", moved.partNameAt(6, 9, 0));
    }
}
