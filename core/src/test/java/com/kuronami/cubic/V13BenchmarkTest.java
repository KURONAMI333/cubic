package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.collision.PartRaycastHit;
import com.kuronami.cubic.api.collision.PartTaggedCollider;
import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.model.BlockbenchAnimation;
import com.kuronami.cubic.api.model.BlockbenchAnimator;
import com.kuronami.cubic.api.model.BlockbenchGeometry;
import com.kuronami.cubic.api.model.BlockbenchLoader;
import com.kuronami.cubic.api.model.MolangContext;
import com.kuronami.cubic.api.model.RigAnimLayer;
import com.kuronami.cubic.api.model.RigAnimPlayer;
import com.kuronami.cubic.api.rig.CollisionSource;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.PartMask;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Cubic v1.3.0 Stage 1 benchmark measuring rigid vs part-masked collider bake cost,
 * {@link PartTaggedCollider} bake and raycast latency, and multi-layer crossfade
 * {@link RigAnimPlayer#evaluate(double, MolangContext)} throughput. Writes structured JSON when
 * {@code -Dcubic.v13BenchOut=<path>} is set.
 */
final class V13BenchmarkTest {

    @Test
    void benchmarkPartMaskedBakeTaggedRaycastAndAnimPlayerCrossfade() throws IOException {
        ClassLoader cl = getClass().getClassLoader();
        BlockbenchGeometry hierGeo = BlockbenchLoader.loadGeometryFromClasspath(
                cl, "blockbench_golden/01_dual_axis_hierarchy.geo.json");
        BlockbenchAnimation wave = BlockbenchLoader.loadAnimationsFromClasspath(
                cl, "blockbench_golden/01_dual_axis_hierarchy.animation.json")
                .requireClip("wave");

        VoxelRigDef rig = hierGeo.toCollisionRigDef();
        RigPose pose = BlockbenchAnimator.evaluate(wave, 0.37);
        GridBaker baker = new GridBaker();

        // 1. Existing rigid orthogonal fast path (PartMask.ALL) vs active PartMask evaluation.
        PartMask allPartsAsMask = PartMask.only("pivot_ctrl", "arm_lower", "arm_upper");
        for (int i = 0; i < 20; i++) {
            baker.bakeCollider(rig, pose, GridSpec.SUB_16, null);
            baker.bakeCollider(rig, pose, GridSpec.SUB_16, null, CollisionSource.GEOMETRY_ONLY, allPartsAsMask);
        }
        int bakeIters = 100;
        long t0 = System.nanoTime();
        VoxelCollider rigidResult = null;
        for (int i = 0; i < bakeIters; i++) {
            rigidResult = baker.bakeCollider(rig, pose, GridSpec.SUB_16, null);
            assertFalse(rigidResult.isEmpty());
        }
        double rigidPathMs = ((System.nanoTime() - t0) / 1_000_000.0) / bakeIters;

        long t1 = System.nanoTime();
        VoxelCollider maskedResult = null;
        for (int i = 0; i < bakeIters; i++) {
            maskedResult = baker.bakeCollider(
                    rig,
                    pose,
                    GridSpec.SUB_16,
                    null,
                    CollisionSource.GEOMETRY_ONLY,
                    allPartsAsMask);
            assertFalse(maskedResult.isEmpty());
        }
        double maskedPathMs = ((System.nanoTime() - t1) / 1_000_000.0) / bakeIters;

        assertTrue(rigidPathMs > 0.0);
        assertTrue(maskedPathMs > 0.0);
        assertEquals(rigidResult.geometryHash(), maskedResult.geometryHash());
        assertEquals(rigidResult.occupiedVoxelCount(), maskedResult.occupiedVoxelCount());
        assertTrue(
                maskedPathMs <= rigidPathMs * 20.0 + 50.0,
                "PartMask path degraded abnormally: masked=" + maskedPathMs + "ms rigid=" + rigidPathMs + "ms");

        // 2. PartTaggedCollider bake and 1000 owner-tagged raycasts.
        List<String> priority = List.of("arm_upper", "arm_lower", "pivot_ctrl");
        for (int i = 0; i < 3; i++) {
            baker.bakePartCollider(
                    rig, pose, GridSpec.SUB_16, PartMask.ALL, priority, null, CollisionSource.GEOMETRY_ONLY);
        }
        int taggedIters = 20;
        long t2 = System.nanoTime();
        PartTaggedCollider tagged = null;
        for (int i = 0; i < taggedIters; i++) {
            tagged = baker.bakePartCollider(
                    rig, pose, GridSpec.SUB_16, PartMask.ALL, priority, null, CollisionSource.GEOMETRY_ONLY);
        }
        double taggedBakeMs = ((System.nanoTime() - t2) / 1_000_000.0) / taggedIters;
        assertTrue(taggedBakeMs > 0.0);
        assertEquals(rigidResult.geometryHash(), tagged.combined().geometryHash());
        assertFalse(tagged.isEmpty());

        int rayIters = 1000;
        Optional<PartRaycastHit> probe = tagged.raycast(-3.0, 0.75, 0.0, 1.0, 0.0, 0.0, 10.0);
        assertTrue(probe.isPresent(), "tagged raycast probe must hit hierarchy geometry");
        assertTrue(probe.get().partIndex() >= 0);
        long t3 = System.nanoTime();
        long raySum = 0L;
        for (int i = 0; i < rayIters; i++) {
            double oy = 0.75 + (i & 7) * 0.02;
            Optional<PartRaycastHit> hit = tagged.raycast(-3.0, oy, 0.0, 1.0, 0.0, 0.0, 10.0);
            if (hit.isPresent()) {
                raySum += hit.get().partIndex() + 1;
            }
        }
        double raycastNsPerOp = (double) (System.nanoTime() - t3) / rayIters;
        assertTrue(raySum > 0L);
        assertTrue(raycastNsPerOp >= 0.0);

        // 3. RigAnimPlayer multi-layer crossfade evaluation throughput.
        RigAnimPlayer player = new RigAnimPlayer(rig);
        player.addLayer("base", RigAnimLayer.BlendMode.OVERRIDE, PartMask.ALL);
        player.addLayer("upper", RigAnimLayer.BlendMode.OVERRIDE, PartMask.only("arm_upper"));
        player.addLayer("add", RigAnimLayer.BlendMode.ADDITIVE, PartMask.ALL);
        player.play("base", wave, 0.0);
        player.advanceTicks(10);
        player.play("upper", wave, 0.5);
        player.play("add", wave, 0.5);
        player.advanceTicks(5); // both upper and additive are mid-crossfade (0.25 s / 0.5 s)

        int playerWarmup = 2000;
        for (int i = 0; i < playerWarmup; i++) {
            RigPose warm = player.evaluate((i & 15) / 16.0, MolangContext.ZERO);
            raySum ^= Double.doubleToLongBits(warm.erz("arm_upper"));
        }

        int playerIters = 20_000;
        long t4 = System.nanoTime();
        long poseBits = 0L;
        for (int i = 0; i < playerIters; i++) {
            double partial = (i % 20) / 20.0;
            RigPose evaluated = player.evaluate(partial, MolangContext.ZERO);
            poseBits ^= Double.doubleToLongBits(evaluated.erz("arm_upper"));
            poseBits ^= Double.doubleToLongBits(evaluated.erz("arm_lower"));
        }
        double playerEvalNsPerOp = (double) (System.nanoTime() - t4) / playerIters;
        assertTrue(playerEvalNsPerOp > 0.0);
        RigPose sample = player.evaluate(0.5, MolangContext.ZERO);
        assertTrue(sample.hasTransform("arm_upper") || sample.hasTransform("arm_lower"));
        assertTrue(
                playerEvalNsPerOp < 100_000_000.0,
                "RigAnimPlayer evaluate latency abnormally high: " + playerEvalNsPerOp + "ns/op");

        System.out.printf(
                Locale.ROOT,
                "V13_BENCH rigidBakeMs=%.4f maskedBakeMs=%.4f taggedBakeMs=%.4f raycastNs=%.2f animEvalNs=%.2f%n",
                rigidPathMs,
                maskedPathMs,
                taggedBakeMs,
                raycastNsPerOp,
                playerEvalNsPerOp);

        String outPath = System.getProperty("cubic.v13BenchOut");
        if (outPath != null && !outPath.isBlank()) {
            Path target = Path.of(outPath);
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            String json = String.format(
                    Locale.ROOT,
                    """
                    {
                      "schema": "cubic.v13.stage1.bench.v1",
                      "collider": {
                        "spec": "SUB_16",
                        "bakeIterations": %d,
                        "rigidAllMsPerBake": %.4f,
                        "partMaskedMsPerBake": %.4f,
                        "maskedToRigidRatio": %.3f
                      },
                      "partTagged": {
                        "bakeIterations": %d,
                        "bakeMs": %.4f,
                        "raycastIterations": %d,
                        "raycastNsPerOp": %.2f,
                        "parts": %d
                      },
                      "animPlayer": {
                        "layers": 3,
                        "warumpIterations": %d,
                        "iterations": %d,
                        "evaluateNsPerOp": %.2f
                      }
                    }
                    """,
                    bakeIters,
                    rigidPathMs,
                    maskedPathMs,
                    maskedPathMs / rigidPathMs,
                    taggedIters,
                    taggedBakeMs,
                    rayIters,
                    raycastNsPerOp,
                    tagged.presentParts().size(),
                    playerWarmup,
                    playerIters,
                    playerEvalNsPerOp);
            Files.writeString(target, json, StandardCharsets.UTF_8);
        }
    }
}
