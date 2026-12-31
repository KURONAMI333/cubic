package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.model.BlockbenchAnimation;
import com.kuronami.cubic.api.model.BlockbenchAnimator;
import com.kuronami.cubic.api.model.BlockbenchGeometry;
import com.kuronami.cubic.api.model.BlockbenchLoader;
import com.kuronami.cubic.api.model.CollisionClipTable;
import com.kuronami.cubic.api.model.ModelPlacement;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * Cubic v1.2.0 Stage 1 benchmark measuring {@link CollisionClipTable} bake latency,
 * {@code geometryHash} deduplication ratio, O(1) zero-alloc {@code colliderAt} lookup latency,
 * and {@code RigRasterizer} rigid fast path vs general 3x3 affine path throughput.
 * Writes structured JSON when {@code -Dcubic.v12BenchOut=<path>} is set.
 */
final class V12BenchmarkTest {

    @Test
    void benchmarkClipTableAndRigidVsAffineRasterizer() throws IOException {
        ClassLoader cl = getClass().getClassLoader();
        BlockbenchGeometry hierGeo = BlockbenchLoader.loadGeometryFromClasspath(
                cl, "blockbench_golden/01_dual_axis_hierarchy.geo.json");
        BlockbenchAnimation hierAnim = BlockbenchLoader.loadAnimationsFromClasspath(
                cl, "blockbench_golden/01_dual_axis_hierarchy.animation.json").requireClip("wave");

        BlockbenchGeometry affineGeo = BlockbenchLoader.loadGeometryFromClasspath(
                cl, "blockbench_golden/02_affine_rotated_cubes.geo.json");
        BlockbenchAnimation affineAnim = BlockbenchLoader.loadAnimationsFromClasspath(
                cl, "blockbench_golden/02_affine_rotated_cubes.animation.json").requireClip("stretch_and_hide");

        GridBaker baker = new GridBaker();

        // Warmup
        for (int i = 0; i < 3; i++) {
            CollisionClipTable.bake(hierGeo, hierAnim, GridSpec.SUB_16, ModelPlacement.ENTITY_ORIGIN, 20, baker);
            CollisionClipTable.bake(affineGeo, affineAnim, GridSpec.SUB_16, ModelPlacement.ENTITY_ORIGIN, 20, baker);
        }

        // 1. CollisionClipTable bake (SUB_16, 20Hz)
        long t0 = System.nanoTime();
        CollisionClipTable hierTable = CollisionClipTable.bake(
                hierGeo, hierAnim, GridSpec.SUB_16, ModelPlacement.ENTITY_ORIGIN, 20, baker);
        double hierTableBakeMs = (System.nanoTime() - t0) / 1_000_000.0;

        long t1 = System.nanoTime();
        CollisionClipTable affineTable = CollisionClipTable.bake(
                affineGeo, affineAnim, GridSpec.SUB_16, ModelPlacement.ENTITY_ORIGIN, 20, baker);
        double affineTableBakeMs = (System.nanoTime() - t1) / 1_000_000.0;

        // 2. O(1) lookup latency across 200,000 queries
        int lookups = 200_000;
        long sumHash = 0L;
        long t2 = System.nanoTime();
        for (int i = 0; i < lookups; i++) {
            VoxelCollider c = hierTable.colliderAt((i & 255) * 0.01);
            sumHash ^= c.geometryHash();
        }
        double lookupNsPerOp = (double) (System.nanoTime() - t2) / lookups;
        assertTrue(sumHash != Long.MIN_VALUE || sumHash == Long.MIN_VALUE);

        // 3. Rigid fast path vs Affine general 3x3 path per-bake ms (SUB_16, 100 bakes)
        VoxelRigDef rigidRig = hierGeo.toCollisionRigDef();
        RigPose rigidPose = BlockbenchAnimator.evaluate(hierAnim, 0.37);
        RigPose affineMatchedPose = RigPose.builder()
                .addEulerXYZ("pivot_ctrl", rigidPose.erx("pivot_ctrl"), rigidPose.ery("pivot_ctrl"), rigidPose.erz("pivot_ctrl"))
                .addEulerXYZ("arm_lower", rigidPose.erx("arm_lower"), rigidPose.ery("arm_lower"), rigidPose.erz("arm_lower"))
                .translate("arm_lower", rigidPose.tx("arm_lower"), rigidPose.ty("arm_lower"), rigidPose.tz("arm_lower"))
                .addEulerXYZ("arm_upper", rigidPose.erx("arm_upper"), rigidPose.ery("arm_upper"), rigidPose.erz("arm_upper"))
                .scale("__force_affine__", 1.25, 1.0, 1.0)
                .build();

        for (int i = 0; i < 20; i++) {
            baker.bakeCollider(rigidRig, rigidPose, GridSpec.SUB_16, null);
            baker.bakeCollider(rigidRig, affineMatchedPose, GridSpec.SUB_16, null);
        }

        int iters = 100;
        long t3 = System.nanoTime();
        for (int i = 0; i < iters; i++) {
            VoxelCollider c = baker.bakeCollider(rigidRig, rigidPose, GridSpec.SUB_16, null);
            assertTrue(c.occupiedVoxelCount() > 0);
        }
        double rigidPathMs = ((System.nanoTime() - t3) / 1_000_000.0) / iters;

        long t4 = System.nanoTime();
        for (int i = 0; i < iters; i++) {
            VoxelCollider c = baker.bakeCollider(rigidRig, affineMatchedPose, GridSpec.SUB_16, null);
            assertTrue(c.occupiedVoxelCount() > 0);
        }
        double affinePathMs = ((System.nanoTime() - t4) / 1_000_000.0) / iters;

        assertTrue(hierTableBakeMs > 0.0);
        assertTrue(affineTableBakeMs > 0.0);
        assertTrue(lookupNsPerOp >= 0.0);
        assertTrue(rigidPathMs > 0.0);
        assertTrue(affinePathMs > 0.0);

        String outPath = System.getProperty("cubic.v12BenchOut");
        if (outPath != null && !outPath.isBlank()) {
            Path target = Path.of(outPath);
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            double hierDedupRatio = 1.0 - ((double) hierTable.uniqueColliderCount() / hierTable.sampleCount());
            double affineDedupRatio = 1.0 - ((double) affineTable.uniqueColliderCount() / affineTable.sampleCount());
            String json = String.format(
                    Locale.ROOT,
                    """
                    {
                      "schema": "cubic.v12.stage1.bench.v1",
                      "clipTables": [
                        {
                          "model": "01_dual_axis_hierarchy",
                          "clip": "wave",
                          "spec": "SUB_16",
                          "sampleHz": %d,
                          "sampleCount": %d,
                          "uniqueColliderCount": %d,
                          "dedupRatio": %.4f,
                          "sweptBlockCount": %d,
                          "bakeMs": %.4f,
                          "estimatedMemoryBytes": %d
                        },
                        {
                          "model": "02_affine_rotated_cubes",
                          "clip": "stretch_and_hide",
                          "spec": "SUB_16",
                          "sampleHz": %d,
                          "sampleCount": %d,
                          "uniqueColliderCount": %d,
                          "dedupRatio": %.4f,
                          "sweptBlockCount": %d,
                          "bakeMs": %.4f,
                          "estimatedMemoryBytes": %d
                        }
                      ],
                      "clipTableLookupNsPerOp": %.2f,
                      "rasterizer": {
                        "spec": "SUB_16",
                        "iterations": %d,
                        "rigidFastPathMs": %.4f,
                        "affineInversePathMs": %.4f,
                        "affineToRigidRatio": %.3f
                      }
                    }
                    """,
                    hierTable.sampleHz(),
                    hierTable.sampleCount(),
                    hierTable.uniqueColliderCount(),
                    hierDedupRatio,
                    hierTable.sweptBlocks().size(),
                    hierTableBakeMs,
                    hierTable.estimatedMemoryBytes(),
                    affineTable.sampleHz(),
                    affineTable.sampleCount(),
                    affineTable.uniqueColliderCount(),
                    affineDedupRatio,
                    affineTable.sweptBlocks().size(),
                    affineTableBakeMs,
                    affineTable.estimatedMemoryBytes(),
                    lookupNsPerOp,
                    iters,
                    rigidPathMs,
                    affinePathMs,
                    affinePathMs / rigidPathMs);
            Files.writeString(target, json, StandardCharsets.UTF_8);
        }
    }
}
