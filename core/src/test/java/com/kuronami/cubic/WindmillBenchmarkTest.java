package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * H3 benchmark: 11-block-diameter 3-blade windmill simulated and meshed continuously across
 * SUB_4, SUB_8, and SUB_16 at instance counts 1, 8, and 32. Writes structured JSON when
 * {@code -Dcubic.benchOut=<path>} is configured.
 */
final class WindmillBenchmarkTest {
    private static final int WINDMILL_BLOCKS = 11;
    private static final int WARMUP_STEPS = 4;
    private static final int MEASURE_STEPS = 12;

    private record BenchEntry(
            String specName,
            int cellsPerBlock,
            int instances,
            int steps,
            double totalRasterMs,
            double perInstanceRasterMs,
            double totalMeshMs,
            double perInstanceMeshMs,
            double avgTileCount,
            double avgColorQuads,
            double avgShadowQuads,
            long gridMemoryBytes,
            long estimatedFrameMemoryBytes) {
    }

    @Test
    void elevenBlockWindmillMultiResolutionBenchmark() throws IOException {
        VoxelRigDef windmill = buildElevenBlockWindmill();
        GridSpec[] specs = {GridSpec.SUB_4, GridSpec.SUB_8, GridSpec.SUB_16};
        int[] instanceCounts = {1, 8, 32};

        List<BenchEntry> entries = new ArrayList<>();
        for (GridSpec spec : specs) {
            for (int count : instanceCounts) {
                BenchEntry entry = runScenario(windmill, spec, count);
                assertTrue(entry.totalRasterMs() > 0.0);
                assertTrue(entry.totalMeshMs() > 0.0);
                assertTrue(entry.avgTileCount() >= 1.0);
                assertTrue(entry.avgColorQuads() > 0.0);
                assertTrue(entry.avgShadowQuads() > 0.0);
                assertTrue(entry.gridMemoryBytes() > 0L);
                assertTrue(entry.estimatedFrameMemoryBytes() > 0L);
                entries.add(entry);
            }
        }

        assertEquals(9, entries.size());

        String outPath = System.getProperty("cubic.benchOut");
        if (outPath != null && !outPath.isBlank()) {
            Path target = Path.of(outPath);
            Path parent = target.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(target, toJson(entries), StandardCharsets.UTF_8);
        }
    }

    private static VoxelRigDef buildElevenBlockWindmill() {
        // 1x1x1 hub centered at origin + 3 blades (length 5.0B, width 0.75B, thickness 0.25B).
        // Blades start at r=0.5B and reach r=5.5B -> total diameter = 11.0 blocks.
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

    private static BenchEntry runScenario(VoxelRigDef rig, GridSpec spec, int instances) {
        GridBaker[] bakers = new GridBaker[instances];
        for (int i = 0; i < instances; i++) {
            bakers[i] = new GridBaker();
        }
        double[] angles = new double[instances];
        for (int i = 0; i < instances; i++) {
            angles[i] = (i * 0.21) % (Math.PI * 2.0);
        }

        double angleStep = Math.toRadians(2.75);

        // Warmup
        for (int s = 0; s < WARMUP_STEPS; s++) {
            for (int i = 0; i < instances; i++) {
                angles[i] += angleStep;
                RigPose pose = poseForAngle(angles[i]);
                bakers[i].bake(rig, pose, spec, null, true);
            }
        }

        long sumRasterNanos = 0L;
        long sumMeshNanos = 0L;
        long sumTiles = 0L;
        long sumColorQuads = 0L;
        long sumShadowQuads = 0L;
        long sumGridMemBytes = 0L;
        long sumFrameMemBytes = 0L;

        for (int s = 0; s < MEASURE_STEPS; s++) {
            for (int i = 0; i < instances; i++) {
                angles[i] += angleStep;
                RigPose pose = poseForAngle(angles[i]);
                VoxelFrame frame = bakers[i].bake(rig, pose, spec, null, true);

                sumRasterNanos += bakers[i].lastRasterNanos();
                sumMeshNanos += bakers[i].lastMeshNanos();
                sumTiles += frame.tileCount();
                sumColorQuads += frame.totalQuadCount();
                sumShadowQuads += frame.totalShadowQuadCount();
                sumGridMemBytes += bakers[i].lastGridMemoryBytes();
                sumFrameMemBytes += estimateFrameMemoryBytes(frame);
            }
        }

        double totalBakes = (double) MEASURE_STEPS * instances;
        double totalRasterMsPerStep = (sumRasterNanos / 1_000_000.0) / MEASURE_STEPS;
        double totalMeshMsPerStep = (sumMeshNanos / 1_000_000.0) / MEASURE_STEPS;

        return new BenchEntry(
                specName(spec),
                spec.cellsPerBlock(),
                instances,
                MEASURE_STEPS,
                totalRasterMsPerStep,
                totalRasterMsPerStep / instances,
                totalMeshMsPerStep,
                totalMeshMsPerStep / instances,
                sumTiles / totalBakes,
                sumColorQuads / totalBakes,
                sumShadowQuads / totalBakes,
                Math.round(sumGridMemBytes / totalBakes),
                Math.round(sumFrameMemBytes / totalBakes));
    }

    private static RigPose poseForAngle(double hubRad) {
        return RigPose.builder()
                .rotateZ("hub", hubRad)
                .rotateZ("blade0", 0.0)
                .rotateZ("blade1", (2.0 * Math.PI) / 3.0)
                .rotateZ("blade2", (4.0 * Math.PI) / 3.0)
                .build();
    }

    private static long estimateFrameMemoryBytes(VoxelFrame frame) {
        long bytes = 128L;
        for (int i = 0; i < frame.tileCount(); i++) {
            bytes += estimateTileBytes(frame.tile(i));
        }
        for (int i = 0; i < frame.shadowTileCount(); i++) {
            bytes += estimateTileBytes(frame.shadowTile(i));
        }
        return bytes;
    }

    private static long estimateTileBytes(VoxelTile tile) {
        long q = tile.quadCount();
        return 64L + (q * 12L * 4L) + (q * 4L) + q;
    }

    private static String specName(GridSpec spec) {
        return "SUB_" + spec.cellsPerBlock();
    }

    private static String toJson(List<BenchEntry> entries) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"schema\": \"cubic.bench.v1\",\n");
        sb.append("  \"windmillBlocks\": ").append(WINDMILL_BLOCKS).append(",\n");
        sb.append("  \"bladeCount\": 3,\n");
        sb.append("  \"entries\": [\n");
        for (int i = 0; i < entries.size(); i++) {
            BenchEntry e = entries.get(i);
            sb.append("    {\n");
            sb.append("      \"spec\": \"").append(e.specName()).append("\",\n");
            sb.append("      \"cellsPerBlock\": ").append(e.cellsPerBlock()).append(",\n");
            sb.append("      \"instances\": ").append(e.instances()).append(",\n");
            sb.append("      \"steps\": ").append(e.steps()).append(",\n");
            sb.append(String.format(Locale.ROOT, "      \"rasterMs\": %.4f,\n", e.totalRasterMs()));
            sb.append(String.format(Locale.ROOT, "      \"perInstanceRasterMs\": %.4f,\n", e.perInstanceRasterMs()));
            sb.append(String.format(Locale.ROOT, "      \"meshMs\": %.4f,\n", e.totalMeshMs()));
            sb.append(String.format(Locale.ROOT, "      \"perInstanceMeshMs\": %.4f,\n", e.perInstanceMeshMs()));
            sb.append(String.format(Locale.ROOT, "      \"avgTileCount\": %.2f,\n", e.avgTileCount()));
            sb.append(String.format(Locale.ROOT, "      \"avgColorQuads\": %.2f,\n", e.avgColorQuads()));
            sb.append(String.format(Locale.ROOT, "      \"avgShadowQuads\": %.2f,\n", e.avgShadowQuads()));
            sb.append("      \"gridMemoryBytes\": ").append(e.gridMemoryBytes()).append(",\n");
            sb.append("      \"estimatedFrameMemoryBytes\": ").append(e.estimatedFrameMemoryBytes()).append("\n");
            sb.append("    }").append(i + 1 < entries.size() ? "," : "").append("\n");
        }
        sb.append("  ]\n");
        sb.append("}\n");
        return sb.toString();
    }
}
