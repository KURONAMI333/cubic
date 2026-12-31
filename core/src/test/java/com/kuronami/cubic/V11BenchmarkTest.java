package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.rig.BakedRigSnapshot;
import com.kuronami.cubic.api.rig.FrameCache;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * Cubic v1.1.0 benchmark separating visual {@code bake}, server-only {@code bakeCollider},
 * combined {@code bakeWithCollider}, and symmetric 3-blade {@code FrameCache} (2*PI/3 folding)
 * across SUB_4, SUB_8, and SUB_16 at 1, 8, and 32 instances. Writes structured JSON when
 * {@code -Dcubic.v11BenchOut=<path>} is set.
 */
final class V11BenchmarkTest {
    private static final int WARMUP_STEPS = 4;
    private static final int MEASURE_STEPS = 12;
    private static final int CACHE_SLOTS_PER_THIRD = 32; // equivalent to 96 slots over full 2*PI

    private record Entry(
            String spec,
            int cellsPerBlock,
            int instances,
            double bakeMs,
            double bakeColliderMs,
            double bakeWithColliderMs,
            double frameCacheWarmHitMs,
            int cacheSlots,
            long cacheMemoryBytes,
            double avgColliderBoxes,
            double avgBlockSlices) {
    }

    @Test
    void benchmarkBakeVsColliderVsSymmetricFrameCache() throws IOException {
        VoxelRigDef windmill = buildElevenBlockWindmill();
        GridSpec[] specs = {GridSpec.SUB_4, GridSpec.SUB_8, GridSpec.SUB_16};
        int[] counts = {1, 8, 32};

        List<Entry> entries = new ArrayList<>();
        for (GridSpec spec : specs) {
            for (int count : counts) {
                Entry e = measure(windmill, spec, count);
                assertTrue(e.bakeMs() > 0.0);
                assertTrue(e.bakeColliderMs() > 0.0);
                assertTrue(e.bakeWithColliderMs() > 0.0);
                assertTrue(e.frameCacheWarmHitMs() >= 0.0);
                assertTrue(e.cacheMemoryBytes() > 0L);
                assertTrue(e.avgColliderBoxes() >= 1.0);
                assertTrue(e.avgBlockSlices() >= 1.0);
                entries.add(e);
            }
        }
        assertEquals(9, entries.size());

        String outPath = System.getProperty("cubic.v11BenchOut");
        if (outPath != null && !outPath.isBlank()) {
            Path target = Path.of(outPath);
            Path parent = target.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(target, toJson(entries), StandardCharsets.UTF_8);
        }
    }

    private static Entry measure(VoxelRigDef rig, GridSpec spec, int instances) {
        GridBaker baker = new GridBaker();
        double[] angles = new double[instances];
        for (int i = 0; i < instances; i++) {
            angles[i] = (i * 0.21) % (Math.PI * 2.0);
        }
        double angleStep = Math.toRadians(2.75);

        // Warmup
        for (int s = 0; s < WARMUP_STEPS; s++) {
            for (int i = 0; i < instances; i++) {
                RigPose pose = poseForAngle(angles[i] + s * angleStep);
                baker.bake(rig, pose, spec, null, true);
                baker.bakeCollider(rig, pose, spec, null);
                baker.bakeWithCollider(rig, pose, spec, null, true);
            }
        }

        // 1. Visual bake
        long t0 = System.nanoTime();
        for (int s = 0; s < MEASURE_STEPS; s++) {
            for (int i = 0; i < instances; i++) {
                VoxelFrame f = baker.bake(rig, poseForAngle(angles[i] + s * angleStep), spec, null, true);
                assertTrue(f.occupiedVoxelCount() > 0);
            }
        }
        double bakeMs = ((System.nanoTime() - t0) / 1_000_000.0) / MEASURE_STEPS;

        // 2. Server-only bakeCollider (zero meshing)
        long sumBoxes = 0L;
        long sumSlices = 0L;
        long t1 = System.nanoTime();
        for (int s = 0; s < MEASURE_STEPS; s++) {
            for (int i = 0; i < instances; i++) {
                VoxelCollider c = baker.bakeCollider(rig, poseForAngle(angles[i] + s * angleStep), spec, null);
                sumBoxes += c.boxCount();
                sumSlices += c.blockSliceCount();
            }
        }
        double bakeColliderMs = ((System.nanoTime() - t1) / 1_000_000.0) / MEASURE_STEPS;

        // 3. Combined 1-pass bakeWithCollider
        long t2 = System.nanoTime();
        for (int s = 0; s < MEASURE_STEPS; s++) {
            for (int i = 0; i < instances; i++) {
                BakedRigSnapshot snap = baker.bakeWithCollider(
                        rig, poseForAngle(angles[i] + s * angleStep), spec, null, true);
                assertTrue(snap.hasCollider());
            }
        }
        double bakeWithColliderMs = ((System.nanoTime() - t2) / 1_000_000.0) / MEASURE_STEPS;

        // 4. Symmetric 3-blade FrameCache (2*PI/3 folding), pre-warmed across all 32 slots
        FrameCache cache = FrameCache.builder(rig, spec, V11BenchmarkTest::poseForAngle)
                .slotCount(CACHE_SLOTS_PER_THIRD)
                .rotationalSymmetry(3)
                .maxCachedFrames(CACHE_SLOTS_PER_THIRD)
                .buildShadow(true)
                .buildCollider(true)
                .build();
        for (int slot = 0; slot < CACHE_SLOTS_PER_THIRD; slot++) {
            cache.getOrBake(cache.quantizedAngleForSlot(slot), baker);
        }
        long hitsBefore = cache.hitCount();
        long t3 = System.nanoTime();
        for (int s = 0; s < MEASURE_STEPS; s++) {
            for (int i = 0; i < instances; i++) {
                BakedRigSnapshot hit = cache.getOrBake(angles[i] + s * angleStep, baker);
                assertTrue(hit.hasCollider());
            }
        }
        double cacheHitMs = ((System.nanoTime() - t3) / 1_000_000.0) / MEASURE_STEPS;
        assertEquals(hitsBefore + (long) MEASURE_STEPS * instances, cache.hitCount());

        double totalOps = (double) MEASURE_STEPS * instances;
        return new Entry(
                "SUB_" + spec.cellsPerBlock(),
                spec.cellsPerBlock(),
                instances,
                bakeMs,
                bakeColliderMs,
                bakeWithColliderMs,
                cacheHitMs,
                cache.cachedCount(),
                cache.estimatedMemoryBytes(),
                sumBoxes / totalOps,
                sumSlices / totalOps);
    }

    private static VoxelRigDef buildElevenBlockWindmill() {
        VoxelRigDef.Builder b = VoxelRigDef.builder()
                .part("hub", 0.0, 0.0, 0.0)
                .addSolidBox("hub", -0.5, -0.5, -0.5, 1.0, 1.0, 1.0, 0xFF7A5230);
        for (int i = 0; i < 3; i++) {
            String bladeName = "blade" + i;
            b.child("hub", bladeName, 0.0, 0.0, 0.0)
                    .addSolidBox(bladeName, -0.375, 0.5, -0.125, 0.75, 5.0, 0.25, 0xFFEAE2CF);
        }
        return b.build();
    }

    private static RigPose poseForAngle(double hubRad) {
        return RigPose.builder()
                .rotateZ("hub", hubRad)
                .rotateZ("blade0", 0.0)
                .rotateZ("blade1", (2.0 * Math.PI) / 3.0)
                .rotateZ("blade2", (4.0 * Math.PI) / 3.0)
                .build();
    }

    private static String toJson(List<Entry> entries) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"schema\": \"cubic.v11.bench.v1\",\n");
        sb.append("  \"windmillBlocks\": 11,\n");
        sb.append("  \"bladeCount\": 3,\n");
        sb.append("  \"symmetryFold\": 3,\n");
        sb.append("  \"notes\": \"FrameCache eliminates CPU re-bake on hit; renderer vertex emit still scales with visible quad count.\",\n");
        sb.append("  \"entries\": [\n");
        for (int i = 0; i < entries.size(); i++) {
            Entry e = entries.get(i);
            sb.append("    {\n");
            sb.append("      \"spec\": \"").append(e.spec()).append("\",\n");
            sb.append("      \"cellsPerBlock\": ").append(e.cellsPerBlock()).append(",\n");
            sb.append("      \"instances\": ").append(e.instances()).append(",\n");
            sb.append(String.format(Locale.ROOT, "      \"bakeMs\": %.4f,\n", e.bakeMs()));
            sb.append(String.format(Locale.ROOT, "      \"bakeColliderMs\": %.4f,\n", e.bakeColliderMs()));
            sb.append(String.format(Locale.ROOT, "      \"bakeWithColliderMs\": %.4f,\n", e.bakeWithColliderMs()));
            sb.append(String.format(Locale.ROOT, "      \"frameCacheWarmHitMs\": %.6f,\n", e.frameCacheWarmHitMs()));
            sb.append("      \"cacheSlots\": ").append(e.cacheSlots()).append(",\n");
            sb.append("      \"cacheMemoryBytes\": ").append(e.cacheMemoryBytes()).append(",\n");
            sb.append(String.format(Locale.ROOT, "      \"avgColliderBoxes\": %.2f,\n", e.avgColliderBoxes()));
            sb.append(String.format(Locale.ROOT, "      \"avgBlockSlices\": %.2f\n", e.avgBlockSlices()));
            sb.append("    }").append(i + 1 < entries.size() ? "," : "").append("\n");
        }
        sb.append("  ]\n");
        sb.append("}\n");
        return sb.toString();
    }
}
