package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.model.BlockbenchGeometry;
import com.kuronami.cubic.api.model.BlockbenchLoader;
import com.kuronami.cubic.api.model.LoadReport;
import com.kuronami.cubic.api.model.ModelPlacement;
import com.kuronami.cubic.api.model.UvCompatibilityMode;
import com.kuronami.cubic.api.rig.BoxUvLayout;
import com.kuronami.cubic.api.rig.FaceUv;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelBox;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelBounds;
import com.kuronami.cubic.api.voxel.VoxelColor;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTexture;
import com.kuronami.cubic.internal.model.MinimalJsonParser;
import java.io.IOException;
import org.junit.jupiter.api.Test;

/**
 * Verifies all 84 Bedrock UV conversion patterns (12 Box UV + 72 Per-Face UV), HD resource-pack
 * logical texture_width/texture_height normalization, ModelPlacement 6 block orientations vs
 * center-rotated UP/DOWN and entityYaw, zero-thickness decorative plate double-siding & default
 * collision exclusion, negative inflate 3-way classification, neverRender 0-box bone retention,
 * rotated cube unique synthetic child parts, and strict JSON parser bounds.
 */
final class BlockbenchGeometryAndUvTest {

    private static final double EPS = 1e-9;

    @Test
    void all84UvConversionPatternsMatchLockedGeckoLibAndBedrockTable() {
        VoxelTexture tex = VoxelTexture.solid(0xFFFFFF);
        int patternCount = 0;

        // 1) Box UV: 6 faces x 2 mirror states = 12 patterns
        // Cube size [4, 6, 8], box uv [10, 20], texture 64x64 -> fx=4, fy=6, fz=8
        double inv = 1.0 / 64.0;
        for (boolean mirror : new boolean[] {false, true}) {
            String geoJson = """
                    {
                      "format_version": "1.12.0",
                      "minecraft:geometry": [{
                        "description": { "identifier": "geometry.box_uv", "texture_width": 64, "texture_height": 64 },
                        "bones": [{
                          "name": "root",
                          "pivot": [0, 0, 0],
                          "cubes": [{
                            "origin": [-2, 0, -4],
                            "size": [4, 6, 8],
                            "mirror": %s,
                            "uv": [10, 20]
                          }]
                        }]
                      }]
                    }
                    """.formatted(mirror);
            BlockbenchGeometry geo = BlockbenchLoader.parseGeometry(geoJson);
            VoxelRigDef rig = geo.toVoxelRigDef(tex, ModelPlacement.ENTITY_ORIGIN, UvCompatibilityMode.GECKOLIB_4);
            BoxUvLayout layout = rig.box(0, 0).uvLayout();

            // W: [10+8+4, 20+8]..[+8, +6] = [22,28]..[30,34]
            // E: [10, 28]..[18, 34]
            // N: [18, 28]..[22, 34]
            // S: [30, 28]..[34, 34]
            // UP: [18, 20]..[22, 28]
            // DOWN: [22, 20]..[26, 28]
            if (!mirror) {
                assertFaceUv(layout.negX(), 22 * inv, 28 * inv, 30 * inv, 34 * inv, 0);
                assertFaceUv(layout.posX(), 10 * inv, 28 * inv, 18 * inv, 34 * inv, 0);
                assertFaceUv(layout.negZ(), 18 * inv, 28 * inv, 22 * inv, 34 * inv, 0);
                assertFaceUv(layout.posZ(), 30 * inv, 28 * inv, 34 * inv, 34 * inv, 0);
                assertFaceUv(layout.posY(), 22 * inv, 28 * inv, 18 * inv, 20 * inv, 0);
                assertFaceUv(layout.negY(), 26 * inv, 20 * inv, 22 * inv, 28 * inv, 0);
            } else {
                assertFaceUv(layout.posX(), 30 * inv, 28 * inv, 22 * inv, 34 * inv, 0);
                assertFaceUv(layout.negX(), 18 * inv, 28 * inv, 10 * inv, 34 * inv, 0);
                assertFaceUv(layout.negZ(), 22 * inv, 28 * inv, 18 * inv, 34 * inv, 0);
                assertFaceUv(layout.posZ(), 34 * inv, 28 * inv, 30 * inv, 34 * inv, 0);
                assertFaceUv(layout.posY(), 18 * inv, 28 * inv, 22 * inv, 20 * inv, 0);
                assertFaceUv(layout.negY(), 22 * inv, 20 * inv, 26 * inv, 28 * inv, 0);
            }
            patternCount += 6;
        }

        // 2) Per-Face UV: 6 faces x 4 rotations x 3 modes (mirror=false, mirror=true GECKOLIB_4, mirror=true BEDROCK_STRICT) = 72 patterns
        int[] rots = {0, 90, 180, 270};
        for (int r : rots) {
            for (int variant = 0; variant < 3; variant++) {
                boolean mirror = variant > 0;
                UvCompatibilityMode mode = variant == 2
                        ? UvCompatibilityMode.BEDROCK_STRICT
                        : UvCompatibilityMode.GECKOLIB_4;
                String geoJson = """
                        {
                          "format_version": "1.12.0",
                          "minecraft:geometry": [{
                            "description": { "identifier": "geometry.pf_uv", "texture_width": 64, "texture_height": 64 },
                            "bones": [{
                              "name": "root",
                              "pivot": [0, 0, 0],
                              "cubes": [{
                                "origin": [-4, 0, -4],
                                "size": [8, 8, 8],
                                "mirror": %s,
                                "uv": {
                                  "west":  { "uv": [0, 0],   "uv_size": [8, 8], "uv_rotation": %d },
                                  "east":  { "uv": [8, 0],   "uv_size": [8, 8], "uv_rotation": %d },
                                  "north": { "uv": [16, 0],  "uv_size": [8, 8], "uv_rotation": %d },
                                  "south": { "uv": [24, 0],  "uv_size": [8, 8], "uv_rotation": %d },
                                  "up":    { "uv": [32, 0],  "uv_size": [8, 8], "uv_rotation": %d },
                                  "down":  { "uv": [40, 0],  "uv_size": [8, 8], "uv_rotation": %d }
                                }
                              }]
                            }]
                          }]
                        }
                        """.formatted(mirror, r, r, r, r, r, r);
                BlockbenchGeometry geo = BlockbenchLoader.parseGeometry(geoJson);
                VoxelRigDef rig = geo.toVoxelRigDef(tex, ModelPlacement.ENTITY_ORIGIN, mode);
                BoxUvLayout layout = rig.box(0, 0).uvLayout();

                if (!mirror || mode == UvCompatibilityMode.BEDROCK_STRICT) {
                    assertFaceUv(layout.negX(), 0 * inv, 0, 8 * inv, 8 * inv, r);
                    assertFaceUv(layout.posX(), 8 * inv, 0, 16 * inv, 8 * inv, r);
                    assertFaceUv(layout.negZ(), 16 * inv, 0, 24 * inv, 8 * inv, r);
                    assertFaceUv(layout.posZ(), 24 * inv, 0, 32 * inv, 8 * inv, r);
                    assertFaceUv(layout.posY(), 40 * inv, 8 * inv, 32 * inv, 0, r);
                    assertFaceUv(layout.negY(), 48 * inv, 8 * inv, 40 * inv, 0, r);
                } else {
                    // Per-Face + mirror=true + GECKOLIB_4: W<->E swapped, UP<->DOWN swapped!
                    assertFaceUv(layout.posX(), 8 * inv, 0, 0 * inv, 8 * inv, r);
                    assertFaceUv(layout.negX(), 16 * inv, 0, 8 * inv, 8 * inv, r);
                    assertFaceUv(layout.negZ(), 24 * inv, 0, 16 * inv, 8 * inv, r);
                    assertFaceUv(layout.posZ(), 32 * inv, 0, 24 * inv, 8 * inv, r);
                    assertFaceUv(layout.negY(), 32 * inv, 8 * inv, 40 * inv, 0, r);
                    assertFaceUv(layout.posY(), 40 * inv, 8 * inv, 48 * inv, 0, r);
                }
                patternCount += 6;
            }
        }
        assertEquals(84, patternCount);
    }

    @Test
    void hdResourcePackTextureUsesLogicalGeoTextureDimensionsNotPhysicalPngPixels() {
        // Logical geo texture is 16x16, but physical HD resource pack is 32x32 (2x).
        // Paint the right half of the 32x32 PNG (x in [16..31]) bright cyan; left half dark red.
        int[] hdPixels = new int[32 * 32];
        for (int y = 0; y < 32; y++) {
            for (int x = 0; x < 32; x++) {
                hdPixels[y * 32 + x] = x >= 16 ? 0xFF00EEFF : 0xFFAA1111;
            }
        }
        VoxelTexture hdTex = VoxelTexture.of(32, 32, hdPixels);

        String geoJson = """
                {
                  "format_version": "1.12.0",
                  "minecraft:geometry": [{
                    "description": { "identifier": "geometry.hd_test", "texture_width": 16, "texture_height": 16 },
                    "bones": [{
                      "name": "root",
                      "cubes": [{
                        "origin": [-8, 0, -8],
                        "size": [16, 16, 16],
                        "uv": {
                          "north": { "uv": [8, 0], "uv_size": [8, 16] },
                          "south": { "uv": [8, 0], "uv_size": [8, 16] },
                          "east":  { "uv": [8, 0], "uv_size": [8, 16] },
                          "west":  { "uv": [8, 0], "uv_size": [8, 16] },
                          "up":    { "uv": [8, 0], "uv_size": [8, 16] },
                          "down":  { "uv": [8, 0], "uv_size": [8, 16] }
                        }
                      }]
                    }]
                  }]
                }
                """;
        BlockbenchGeometry geo = BlockbenchLoader.parseGeometry(geoJson);
        VoxelRigDef rig = geo.toVoxelRigDef(hdTex, ModelPlacement.BLOCK_NORTH);
        // Normalized U must be [0.5, 1.0] -> samples right cyan half of 32x32 HD texture, NOT [0.25, 0.5]!
        FaceUv northFace = rig.box(0, 0).uvLayout().negZ();
        assertEquals(0.5, northFace.u0(), EPS);
        assertEquals(1.0, northFace.u1(), EPS);
        assertEquals(0xFF00EEFF, northFace.sampleArgb(0.5, 0.5));
    }

    @Test
    void modelPlacementsMatchGeoBlockRendererSixFacingsAndCenterRotationAndEntityYaw() {
        // Asymmetric L-block on North-Top-East corner of a 1x1x1 block:
        // Bedrock x in [-8, 0] -> MC x in [0, +0.5]; y in [0, 16] -> [0, 1]; z in [-8, -4] -> [-0.5, -0.25] (North!)
        String geoJson = """
                {
                  "format_version": "1.12.0",
                  "minecraft:geometry": [{
                    "description": { "identifier": "geometry.orient", "texture_width": 16, "texture_height": 16 },
                    "bones": [{
                      "name": "root",
                      "cubes": [{
                        "origin": [-8, 0, -8],
                        "size": [16, 16, 16],
                        "uv": [0, 0]
                      }]
                    }]
                  }]
                }
                """;
        BlockbenchGeometry geo = BlockbenchLoader.parseGeometry(geoJson);
        GridBaker baker = new GridBaker();

        // Horizontal 4 facings stay strictly in [0..15]^3
        for (ModelPlacement p : new ModelPlacement[] {
                ModelPlacement.BLOCK_NORTH, ModelPlacement.BLOCK_SOUTH,
                ModelPlacement.BLOCK_EAST, ModelPlacement.BLOCK_WEST}) {
            VoxelCollider col = baker.bakeCollider(geo.toCollisionRigDef(p), RigPose.IDENTITY, GridSpec.SUB_16, null);
            VoxelBounds b = col.bounds();
            assertEquals(0, b.minVx(), "placement=" + p);
            assertEquals(15, b.maxVx(), "placement=" + p);
            assertEquals(0, b.minVy(), "placement=" + p);
            assertEquals(15, b.maxVy(), "placement=" + p);
            assertEquals(0, b.minVz(), "placement=" + p);
            assertEquals(15, b.maxVz(), "placement=" + p);
        }

        // Unmodified GeoBlockRenderer UP: pivot (0.5, 0.0, 0.5) with XP(90°) -> y in [-0.5, 0.5], z in [0.5, 1.5]
        VoxelCollider geckoUp = baker.bakeCollider(
                geo.toCollisionRigDef(ModelPlacement.GECKOLIB_BLOCK_UP), RigPose.IDENTITY, GridSpec.SUB_16, null);
        assertEquals(-8, geckoUp.bounds().minVy());
        assertEquals(7, geckoUp.bounds().maxVy());
        assertEquals(8, geckoUp.bounds().minVz());
        assertEquals(23, geckoUp.bounds().maxVz());

        // Unmodified GeoBlockRenderer DOWN: pivot (0.5, 0.0, 0.5) with XN(90°) -> y in [-0.5, 0.5], z in [-0.5, 0.5]
        VoxelCollider geckoDown = baker.bakeCollider(
                geo.toCollisionRigDef(ModelPlacement.GECKOLIB_BLOCK_DOWN), RigPose.IDENTITY, GridSpec.SUB_16, null);
        assertEquals(-8, geckoDown.bounds().minVy());
        assertEquals(7, geckoDown.bounds().maxVy());
        assertEquals(-8, geckoDown.bounds().minVz());
        assertEquals(7, geckoDown.bounds().maxVz());

        // Center-pivoted UP / DOWN stay strictly inside [0..15]^3
        for (ModelPlacement p : new ModelPlacement[] {
                ModelPlacement.BLOCK_CENTER_UP, ModelPlacement.BLOCK_CENTER_DOWN}) {
            VoxelCollider col = baker.bakeCollider(geo.toCollisionRigDef(p), RigPose.IDENTITY, GridSpec.SUB_16, null);
            assertEquals(0, col.bounds().minVx());
            assertEquals(15, col.bounds().maxVx());
            assertEquals(0, col.bounds().minVy());
            assertEquals(15, col.bounds().maxVy());
            assertEquals(0, col.bounds().minVz());
            assertEquals(15, col.bounds().maxVz());
        }

        // Center-pivoted UP with scale (0.5, 0.5) stays centered at [4..11]^3!
        VoxelCollider scaledCenterUp = baker.bakeCollider(
                geo.toCollisionRigDef(ModelPlacement.BLOCK_CENTER_UP.withScale(0.5, 0.5)),
                RigPose.IDENTITY, GridSpec.SUB_16, null);
        assertEquals(4, scaledCenterUp.bounds().minVx());
        assertEquals(11, scaledCenterUp.bounds().maxVx());
        assertEquals(4, scaledCenterUp.bounds().minVy());
        assertEquals(11, scaledCenterUp.bounds().maxVy());
        assertEquals(4, scaledCenterUp.bounds().minVz());
        assertEquals(11, scaledCenterUp.bounds().maxVz());

        // entityYaw(180) -> YP(0) == ENTITY_ORIGIN; entityYaw(0) -> YP(180)
        assertEquals(0.0, ModelPlacement.entityYaw(180.0).rotY(), EPS);
        assertEquals(Math.PI, ModelPlacement.entityYaw(0.0).rotY(), EPS);
    }

    @Test
    void zeroThicknessPlateDoubleSidedVisuallyAndExcludedFromDefaultCollision() {
        String geoJson = """
                {
                  "format_version": "1.12.0",
                  "minecraft:geometry": [{
                    "description": { "identifier": "geometry.whisker", "texture_width": 16, "texture_height": 16 },
                    "bones": [{
                      "name": "head",
                      "cubes": [{
                        "origin": [-4, 4, 0],
                        "size": [8, 4, 0],
                        "pivot": [0, 6, 0],
                        "rotation": [0, 36, 0],
                        "uv": {
                          "north": { "uv": [0, 0], "uv_size": [8, 4] }
                        }
                      }]
                    }]
                  }]
                }
                """;
        BlockbenchGeometry geo = BlockbenchLoader.parseGeometry(geoJson);
        assertTrue(geo.report().infos().stream().anyMatch(e -> e.code().equals("ZERO_THICKNESS_PLATE")));

        // Visual rig: expanded by VISUAL_THIN_EPS and auto double-sided (+Z mirrors -Z)
        VoxelRigDef visualRig = geo.toVoxelRigDef(VoxelTexture.solid(0xFFCC88));
        VoxelBox plateBox = visualRig.box(1, 0); // synthetic rotated cube child part
        assertTrue(plateBox.uvLayout().negZ().visible());
        assertTrue(plateBox.uvLayout().posZ().visible(), "Opposing face of single-sided plate must be auto double-sided");

        GridBaker baker = new GridBaker();
        VoxelFrame visualFrame = baker.bake(visualRig, RigPose.IDENTITY, GridSpec.SUB_16, null, false);
        assertTrue(visualFrame.occupiedVoxelCount() >= 24, "Double-sided rotated plate must not lose half its voxels");

        // Collision rig: default excludes decorative plates -> empty!
        VoxelCollider defaultCol = baker.bakeCollider(geo.toCollisionRigDef(), RigPose.IDENTITY, GridSpec.SUB_16, null);
        assertTrue(defaultCol.isEmpty(), "Decorative plate must be excluded from default collision");

        // Opt-in includeZeroThicknessPlates = true includes it
        VoxelCollider optInCol = baker.bakeCollider(
                geo.toCollisionRigDef(ModelPlacement.ENTITY_ORIGIN, true), RigPose.IDENTITY, GridSpec.SUB_16, null);
        assertEquals(visualFrame.occupiedVoxelCount(), optInCol.occupiedVoxelCount());

        // Verify THIN_PLATE_Y with uv_rotation=90 flips V on opposing face so top/bottom match at identical (x, z)
        int[] quadPixels = new int[4 * 4];
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                int rgb = (y < 2) ? (x < 2 ? 0xFF0000 : 0x00FF00) : (x < 2 ? 0x0000FF : 0xFFFF00);
                quadPixels[y * 4 + x] = 0xFF000000 | rgb;
            }
        }
        VoxelTexture quadTex = VoxelTexture.of(4, 4, quadPixels);
        String yPlateJson = """
                {
                  "format_version": "1.12.0",
                  "minecraft:geometry": [{
                    "description": { "identifier": "geometry.y_plate", "texture_width": 4, "texture_height": 4 },
                    "bones": [{
                      "name": "sheet",
                      "cubes": [{
                        "origin": [-4, 4, -4],
                        "size": [8, 0, 8],
                        "uv": {
                          "up": { "uv": [0, 0], "uv_size": [4, 4], "uv_rotation": 90 }
                        }
                      }]
                    }]
                  }]
                }
                """;
        BlockbenchGeometry yPlateGeo = BlockbenchLoader.parseGeometry(yPlateJson);
        VoxelRigDef yPlateRig = yPlateGeo.toVoxelRigDef(quadTex);
        BoxUvLayout yLayout = yPlateRig.box(0, 0).uvLayout();
        assertTrue(yLayout.posY().visible());
        assertTrue(yLayout.negY().visible());
        // At identical world (x, z): posY samples (u, v) while negY samples (u, 1 - v); both must return same texel!
        for (double u : new double[] {0.15, 0.85}) {
            for (double v : new double[] {0.15, 0.85}) {
                assertEquals(
                        yLayout.posY().sampleArgb(u, v),
                        yLayout.negY().sampleArgb(u, 1.0 - v),
                        "THIN_PLATE_Y uv_rotation=90 opposing face mismatch at u=" + u + " v=" + v);
            }
        }
    }

    @Test
    void negativeInflateClassificationAndNeverRenderTransformPreservationAndUniqueSynthNames() {
        String geoJson = """
                {
                  "format_version": "1.12.0",
                  "minecraft:geometry": [{
                    "description": { "identifier": "geometry.edge_cases", "texture_width": 32, "texture_height": 32 },
                    "bones": [
                      {
                        "name": "ctrl",
                        "pivot": [0, 8, 0],
                        "rotation": [0, 90, 0],
                        "neverRender": true,
                        "cubes": [
                          { "origin": [-16, 0, -16], "size": [32, 32, 32], "uv": [0, 0] }
                        ]
                      },
                      {
                        "name": "arm",
                        "parent": "ctrl",
                        "pivot": [0, 8, 0],
                        "cubes": [
                          { "origin": [0, 8, 0], "size": [4, 4, 4], "inflate": -1.0, "uv": [0, 0] },
                          { "origin": [0, 8, 0], "size": [2, 4, 4], "inflate": -1.0, "uv": [0, 0] },
                          { "origin": [0, 8, 0], "size": [2, 2, 2], "inflate": -2.0, "uv": [0, 0] },
                          { "origin": [4, 8, 0], "size": [2, 2, 2], "pivot": [4, 8, 0], "rotation": [0, 0, 45], "uv": [0, 0] }
                        ]
                      },
                      {
                        "name": "arm$cube$3",
                        "parent": "arm",
                        "pivot": [0, 8, 0]
                      }
                    ]
                  }]
                }
                """;
        BlockbenchGeometry geo = BlockbenchLoader.parseGeometry(geoJson);
        // Two degenerate cubes: size [2,4,4] inf -1 (effX == 0 from origSize > 0) and size [2,2,2] inf -2 (eff < 0)
        long degenWarns = geo.report().warnings().stream().filter(e -> e.code().equals("DEGENERATE_CUBE")).count();
        assertEquals(2, degenWarns);

        VoxelRigDef rig = geo.toCollisionRigDef();
        // ctrl is preserved with 0 boxes!
        int ctrlIdx = rig.partIndex("ctrl");
        assertTrue(ctrlIdx >= 0, "neverRender bone must stay in rig hierarchy");
        assertEquals(0, rig.boxCount(ctrlIdx), "neverRender bone must have 0 boxes");

        // arm has 1 surviving non-rotated box (size 4 + 2*(-1) = 2/16 = 0.125)
        int armIdx = rig.partIndex("arm");
        assertEquals(1, rig.boxCount(armIdx));
        assertEquals(2.0 / 16.0, rig.box(armIdx, 0).sx(), EPS);

        // Collision with existing bone named "arm$cube$3" must allocate a distinct unique name without throwing!
        assertTrue(rig.partCount() == 4);
        assertTrue(rig.hasPart("arm$cube$3$1"));

        // Verify ctrl's 90-degree Y rotation actually affected arm's box position (z moves into negative half-space)
        GridBaker baker = new GridBaker();
        VoxelCollider col = baker.bakeCollider(rig, RigPose.IDENTITY, GridSpec.SUB_16, null);
        assertFalse(col.isEmpty());
        assertTrue(col.bounds().minVz() <= -4, "Expected ctrl 90-deg Y rotation to rotate arm into -Z, bounds=" + col.bounds());
        BlockbenchGeometry unrotatedGeo = BlockbenchLoader.parseGeometry(geoJson.replace("\"rotation\": [0, 90, 0]", "\"rotation\": [0, 0, 0]"));
        VoxelCollider unrotatedCol = baker.bakeCollider(unrotatedGeo.toCollisionRigDef(), RigPose.IDENTITY, GridSpec.SUB_16, null);
        assertNotEquals(unrotatedCol.geometryHash(), col.geometryHash());
    }

    @Test
    void classpathLoaderStripsLeadingSlashAndJsonParserEnforcesStrictRules() throws IOException {
        BlockbenchGeometry geo1 = BlockbenchLoader.loadGeometryFromClasspath(
                getClass().getClassLoader(), "/blockbench_golden/01_dual_axis_hierarchy.geo.json");
        BlockbenchGeometry geo2 = BlockbenchLoader.loadGeometryFromClasspath(
                getClass().getClassLoader(), "blockbench_golden/01_dual_axis_hierarchy.geo.json");
        assertEquals(geo1.identifier(), geo2.identifier());
        assertEquals(geo1.boneCount(), geo2.boneCount());

        // Strict JSON parser checks
        assertThrows(IllegalArgumentException.class, () -> MinimalJsonParser.parse("{bad}"));
        assertThrows(IllegalArgumentException.class, () -> MinimalJsonParser.parse("[01]"));
        assertThrows(IllegalArgumentException.class, () -> MinimalJsonParser.parse("[1,]"));
        String deep = "[".repeat(70) + "]".repeat(70);
        assertThrows(IllegalArgumentException.class, () -> MinimalJsonParser.parse(deep));
    }

    private static void assertFaceUv(FaceUv f, double u0, double v0, double u1, double v1, int rot) {
        assertTrue(f.visible(), "Expected visible face");
        assertEquals(u0, f.u0(), EPS, "u0");
        assertEquals(v0, f.v0(), EPS, "v0");
        assertEquals(u1, f.u1(), EPS, "u1");
        assertEquals(v1, f.v1(), EPS, "v1");
        assertEquals(rot, f.rotationDeg(), "rot");
    }
}
