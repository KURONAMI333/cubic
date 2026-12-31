package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.model.BlockbenchAnimation;
import com.kuronami.cubic.api.model.BlockbenchAnimationSet;
import com.kuronami.cubic.api.model.BlockbenchAnimator;
import com.kuronami.cubic.api.model.BlockbenchGeometry;
import com.kuronami.cubic.api.model.BlockbenchLoader;
import com.kuronami.cubic.api.model.ModelPlacement;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.FillMode;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelBounds;
import com.kuronami.cubic.internal.model.MinimalJsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Verifies deterministic cross-version and cross-engine golden hashes (16-char lowercase hex
 * {@code geometryHash}, occupied voxel count, 3D greedy box count, and integer bounds) across
 * all 5 original MIT Blockbench models under {@code blockbench_golden/}.
 */
final class BlockbenchGoldenTest {

    private record CaseSpec(
            String id,
            String geoResource,
            String animResource,
            String clipName,
            String placementName,
            ModelPlacement placement,
            double[] timesSec,
            int[] resolutions,
            FillMode[] fillModes) {
    }

    private record SampleResult(
            String modelId,
            String geoResource,
            String animResource,
            String clipName,
            String placementName,
            double timeSec,
            int cellsPerBlock,
            String fillMode,
            String geometryHashHex,
            int occupiedVoxelCount,
            int boxCount,
            int blockSliceCount,
            int[] bounds) {
    }

    private static final List<CaseSpec> CASES = List.of(
            new CaseSpec(
                    "01_dual_axis_hierarchy",
                    "blockbench_golden/01_dual_axis_hierarchy.geo.json",
                    "blockbench_golden/01_dual_axis_hierarchy.animation.json",
                    "wave",
                    "ENTITY_ORIGIN",
                    ModelPlacement.ENTITY_ORIGIN,
                    new double[] {0.0, 0.37, 1.0},
                    new int[] {8, 16},
                    new FillMode[] {FillMode.THIN_SAFE_CENTER, FillMode.CENTER_SAMPLE}),
            new CaseSpec(
                    "02_affine_rotated_cubes",
                    "blockbench_golden/02_affine_rotated_cubes.geo.json",
                    "blockbench_golden/02_affine_rotated_cubes.animation.json",
                    "stretch_and_hide",
                    "ENTITY_ORIGIN",
                    ModelPlacement.ENTITY_ORIGIN,
                    new double[] {0.0, 0.53, 1.0, 1.63},
                    new int[] {8, 16},
                    new FillMode[] {FillMode.THIN_SAFE_CENTER}),
            new CaseSpec(
                    "03_uv_plates_inflate",
                    "blockbench_golden/03_uv_plates_inflate.geo.json",
                    "blockbench_golden/03_uv_plates_inflate.animation.json",
                    "idle_pose",
                    "BLOCK_NORTH",
                    ModelPlacement.BLOCK_NORTH,
                    new double[] {0.0},
                    new int[] {8, 16},
                    new FillMode[] {FillMode.THIN_SAFE_CENTER, FillMode.CENTER_SAMPLE}),
            new CaseSpec(
                    "04_easings_molang",
                    "blockbench_golden/04_easings_molang.geo.json",
                    "blockbench_golden/04_easings_molang.animation.json",
                    "mixed_curves",
                    "ENTITY_ORIGIN",
                    ModelPlacement.ENTITY_ORIGIN,
                    new double[] {0.0, 0.45, 1.5, 2.5, 3.6},
                    new int[] {8, 16},
                    new FillMode[] {FillMode.THIN_SAFE_CENTER}),
            new CaseSpec(
                    "05_sliding_drawer",
                    "blockbench_golden/05_sliding_drawer.geo.json",
                    "blockbench_golden/05_sliding_drawer.animation.json",
                    "slide_open",
                    "BLOCK_EAST",
                    ModelPlacement.BLOCK_EAST,
                    new double[] {0.0, 0.5, 1.0},
                    new int[] {8, 16},
                    new FillMode[] {FillMode.THIN_SAFE_CENTER}));

    @Test
    void allFiveMitGoldenModelsMatchExpectedGeometryHashesAndCounts() throws IOException {
        ClassLoader cl = getClass().getClassLoader();
        GridBaker baker = new GridBaker();
        List<SampleResult> computed = new ArrayList<>();

        for (CaseSpec cs : CASES) {
            BlockbenchGeometry geo = BlockbenchLoader.loadGeometryFromClasspath(cl, cs.geoResource());
            BlockbenchAnimationSet animSet = BlockbenchLoader.loadAnimationsFromClasspath(cl, cs.animResource());
            BlockbenchAnimation clip = animSet.requireClip(cs.clipName());
            VoxelRigDef rig = geo.toCollisionRigDef(cs.placement(), false);

            for (double t : cs.timesSec()) {
                RigPose pose = BlockbenchAnimator.evaluate(clip, t);
                for (int res : cs.resolutions()) {
                    for (FillMode fm : cs.fillModes()) {
                        GridSpec spec = GridSpec.of(res, fm);
                        VoxelCollider col = baker.bakeCollider(rig, pose, spec, null);
                        assertFalse(col.isEmpty(), "Golden sample unexpectedly empty: " + cs.id() + " t=" + t);
                        String hex = String.format(Locale.ROOT, "%016x", col.geometryHash());
                        assertEquals(16, hex.length());
                        VoxelBounds b = col.bounds();
                        int[] boundsArr = b.isEmpty()
                                ? new int[] {0, 0, 0, 0, 0, 0}
                                : new int[] {b.minVx(), b.minVy(), b.minVz(), b.maxVx(), b.maxVy(), b.maxVz()};
                        computed.add(new SampleResult(
                                cs.id(),
                                cs.geoResource(),
                                cs.animResource(),
                                cs.clipName(),
                                cs.placementName(),
                                t,
                                res,
                                fm.name(),
                                hex,
                                col.occupiedVoxelCount(),
                                col.boxCount(),
                                col.blockSliceCount(),
                                boundsArr));
                    }
                }
            }
        }

        Path goldenPath = resolveGoldenFile();
        if ("true".equalsIgnoreCase(System.getProperty("cubic.writeBlockbenchGolden"))) {
            Files.createDirectories(goldenPath.getParent());
            Files.writeString(goldenPath, toJson(computed), StandardCharsets.UTF_8);
        }

        assertTrue(Files.isRegularFile(goldenPath), "Missing golden_expectations.json at " + goldenPath);
        Map<String, Object> expectedRoot = MinimalJsonParser.parseObject(
                Files.readString(goldenPath, StandardCharsets.UTF_8));
        List<Object> expectedSamples = MinimalJsonParser.asArray(expectedRoot.get("samples"));
        assertNotNull(expectedSamples);
        assertEquals(computed.size(), expectedSamples.size(), "Golden sample count mismatch");

        for (int i = 0; i < computed.size(); i++) {
            SampleResult actual = computed.get(i);
            Map<String, Object> exp = MinimalJsonParser.asObject(expectedSamples.get(i));
            assertNotNull(exp);
            String label = actual.modelId() + " t=" + actual.timeSec()
                    + " sub=" + actual.cellsPerBlock() + " " + actual.fillMode();
            assertEquals(MinimalJsonParser.asString(exp.get("modelId")), actual.modelId(), label);
            String expHash = MinimalJsonParser.asString(exp.get("geometryHash"));
            assertNotNull(expHash, label);
            assertEquals(16, expHash.length(), "geometryHash must be 16-char hex string: " + label);
            assertEquals(expHash, actual.geometryHashHex(), "geometryHash mismatch for " + label);
            assertEquals(MinimalJsonParser.asDouble(exp.get("occupiedVoxelCount")).intValue(),
                    actual.occupiedVoxelCount(), "occupiedVoxelCount mismatch for " + label);
            assertEquals(MinimalJsonParser.asDouble(exp.get("boxCount")).intValue(),
                    actual.boxCount(), "boxCount mismatch for " + label);
            assertEquals(MinimalJsonParser.asDouble(exp.get("blockSliceCount")).intValue(),
                    actual.blockSliceCount(), "blockSliceCount mismatch for " + label);
            List<Object> expBounds = MinimalJsonParser.asArray(exp.get("bounds"));
            assertEquals(6, expBounds.size());
            for (int k = 0; k < 6; k++) {
                assertEquals(MinimalJsonParser.asDouble(expBounds.get(k)).intValue(),
                        actual.bounds()[k], "bounds[" + k + "] mismatch for " + label);
            }
        }
    }

    private static Path resolveGoldenFile() {
        String prop = System.getProperty("cubic.coreDir");
        if (prop != null && !prop.isBlank()) {
            return Path.of(prop).resolve("src/test/resources/blockbench_golden/golden_expectations.json");
        }
        Path direct = Path.of("src/test/resources/blockbench_golden/golden_expectations.json");
        if (Files.exists(direct.getParent())) {
            return direct;
        }
        return Path.of("core/src/test/resources/blockbench_golden/golden_expectations.json");
    }

    private static String toJson(List<SampleResult> samples) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"schema\": \"cubic.blockbench.golden.v1\",\n");
        sb.append("  \"samples\": [\n");
        for (int i = 0; i < samples.size(); i++) {
            SampleResult s = samples.get(i);
            sb.append("    {\n");
            sb.append("      \"modelId\": \"").append(s.modelId()).append("\",\n");
            sb.append("      \"geoResource\": \"").append(s.geoResource()).append("\",\n");
            sb.append("      \"animResource\": \"").append(s.animResource()).append("\",\n");
            sb.append("      \"clipName\": \"").append(s.clipName()).append("\",\n");
            sb.append("      \"placement\": \"").append(s.placementName()).append("\",\n");
            sb.append(String.format(Locale.ROOT, "      \"timeSec\": %.4f,\n", s.timeSec()));
            sb.append("      \"cellsPerBlock\": ").append(s.cellsPerBlock()).append(",\n");
            sb.append("      \"fillMode\": \"").append(s.fillMode()).append("\",\n");
            sb.append("      \"geometryHash\": \"").append(s.geometryHashHex()).append("\",\n");
            sb.append("      \"occupiedVoxelCount\": ").append(s.occupiedVoxelCount()).append(",\n");
            sb.append("      \"boxCount\": ").append(s.boxCount()).append(",\n");
            sb.append("      \"blockSliceCount\": ").append(s.blockSliceCount()).append(",\n");
            sb.append("      \"bounds\": [")
                    .append(s.bounds()[0]).append(", ")
                    .append(s.bounds()[1]).append(", ")
                    .append(s.bounds()[2]).append(", ")
                    .append(s.bounds()[3]).append(", ")
                    .append(s.bounds()[4]).append(", ")
                    .append(s.bounds()[5]).append("]\n");
            sb.append("    }").append(i + 1 < samples.size() ? "," : "").append("\n");
        }
        sb.append("  ]\n");
        sb.append("}\n");
        return sb.toString();
    }
}
