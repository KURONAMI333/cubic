package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelColor;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTexture;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Verifies M1/M2 texture mapping: 1:1 16x16 texel correspondence without duplicates/omissions,
 * non-square 32x16 texture sampling, transparent pixel skipping, and emissive core detection.
 */
final class VoxelTextureMappingTest {
    @Test
    void sixteenBySixteenUnique256ColorTextureMapsOneToOneOnSub16Quad() {
        int w = 16;
        int h = 16;
        int[] argb = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int idx = y * w + x;
                int r = (x * 16) + 7;
                int g = (y * 16) + 5;
                int b = ((idx * 17) & 0xFF);
                argb[idx] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        VoxelTexture tex = VoxelTexture.of(w, h, argb);

        GridBaker baker = new GridBaker();
        Set<Integer> seenRgbs = new HashSet<>();

        VoxelFrame frame = baker.bakeCustom(GridSpec.SUB_16, null, false, writer -> {
            writer.drawQuad(
                    0.0, 0.0, 0.0,
                    1.0, 0.0, 0.0,
                    0.0, 1.0, 0.0,
                    1.0, 1.0, 0.0,
                    tex, 0.0, 0.0, 1.0, 1.0);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    assertTrue(writer.hasVoxel(x, y, 0), "Missing texel at (" + x + "," + y + ")");
                    int packed = writer.getVoxel(x, y, 0);
                    int expectedRgb = argb[y * w + x] & 0x00FFFFFF;
                    assertEquals(expectedRgb, VoxelColor.rgb(packed), "Mismatch at (" + x + "," + y + ")");
                    assertTrue(seenRgbs.add(expectedRgb), "Duplicate RGB at (" + x + "," + y + ")");
                }
            }
        });

        assertEquals(256, frame.occupiedVoxelCount());
        assertEquals(256, seenRgbs.size());
    }

    @Test
    void nonSquare32x16TextureSamplesEveryTexelAccurately() {
        int w = 32;
        int h = 16;
        int[] argb = new int[w * h];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int r = (x * 8) & 0xFF;
                int g = (y * 16) & 0xFF;
                int b = ((x ^ (y * 3)) * 7) & 0xFF;
                argb[y * w + x] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
        }
        VoxelTexture tex = VoxelTexture.of(w, h, argb);

        // Verify direct sampleArgb across all 32x16 texel centers
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                double u = (x + 0.5) / w;
                double v = (y + 0.5) / h;
                assertEquals(argb[y * w + x], tex.sampleArgb(u, v));
            }
        }

        // Verify rasterization onto a 2x1 block quad at SUB_16 (32x16 cells)
        GridBaker baker = new GridBaker();
        VoxelFrame frame = baker.bakeCustom(GridSpec.SUB_16, null, false, writer -> {
            writer.drawQuad(
                    0.0, 0.0, 0.0,
                    2.0, 0.0, 0.0,
                    0.0, 1.0, 0.0,
                    2.0, 1.0, 0.0,
                    tex, 0.0, 0.0, 1.0, 1.0);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int packed = writer.getVoxel(x, y, 0);
                    assertEquals(argb[y * w + x] & 0x00FFFFFF, VoxelColor.rgb(packed));
                }
            }
        });
        assertEquals(512, frame.occupiedVoxelCount());

        // Also ensure 1x1x1 box with non-square 32x16 texture rasterizes without error
        VoxelFrame boxFrame = baker.bakeCustom(GridSpec.SUB_16, null, false, writer ->
                writer.drawBox(0.5, 0.5, 0.5, null, 1.0, 1.0, 1.0, tex, tex, false));
        assertEquals(16 * 16 * 16, boxFrame.occupiedVoxelCount());
    }

    @Test
    void alphaZeroCheckerboardPixelsAreSkippedAsEmptyCells() {
        int w = 16;
        int h = 16;
        int[] argb = new int[w * h];
        int opaqueCount = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (((x + y) & 1) == 0) {
                    argb[y * w + x] = 0xFF33AA55;
                    opaqueCount++;
                } else {
                    argb[y * w + x] = 0x00000000; // alpha == 0
                }
            }
        }
        VoxelTexture checker = VoxelTexture.of(w, h, argb);

        GridBaker baker = new GridBaker();
        VoxelFrame frame = baker.bakeCustom(GridSpec.SUB_16, null, false, writer -> {
            writer.drawQuad(
                    0.0, 0.0, 0.0,
                    1.0, 0.0, 0.0,
                    0.0, 1.0, 0.0,
                    1.0, 1.0, 0.0,
                    checker, 0.0, 0.0, 1.0, 1.0);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    boolean expectedOccupied = ((x + y) & 1) == 0;
                    assertEquals(expectedOccupied, writer.hasVoxel(x, y, 0));
                }
            }
        });
        assertEquals(opaqueCount, frame.occupiedVoxelCount());

        // Fully transparent texture on a 3D box produces zero voxels
        int[] allZero = new int[16 * 16];
        VoxelTexture emptyTex = VoxelTexture.of(16, 16, allZero);
        VoxelFrame emptyBox = baker.bakeCustom(GridSpec.SUB_16, null, false, writer ->
                writer.drawBox(0.5, 0.5, 0.5, null, 1.0, 1.0, 1.0, emptyTex, emptyTex, false));
        assertEquals(0, emptyBox.occupiedVoxelCount());
        assertTrue(emptyBox.isEmpty());
    }

    @Test
    void solidEmissiveAndDetectEmissiveFlagWarmAndSoulCores() {
        VoxelTexture solidEmissive = VoxelTexture.solidEmissive(0x405060);
        VoxelTexture warmCore = VoxelTexture.of(1, 1, new int[] {0xFFFFA820});
        VoxelTexture soulCore = VoxelTexture.of(1, 1, new int[] {0xFF10D8FF});
        VoxelTexture dullStone = VoxelTexture.of(1, 1, new int[] {0xFF707070});

        GridBaker baker = new GridBaker();

        // solidEmissive always sets FLAG_EMISSIVE even with detectEmissive = false
        baker.bakeCustom(GridSpec.SUB_4, null, false, writer -> {
            writer.drawBox(0.5, 0.5, 0.5, null, 0.5, 0.5, 0.5, solidEmissive, solidEmissive, false);
            assertTrue(VoxelColor.isEmissive(writer.getVoxel(2, 2, 2)));
        });

        // Warm core with detectEmissive = true vs false
        baker.bakeCustom(GridSpec.SUB_4, null, false, writer -> {
            writer.drawBox(0.5, 0.5, 0.5, null, 0.5, 0.5, 0.5, warmCore, warmCore, true);
            assertTrue(VoxelColor.isEmissive(writer.getVoxel(2, 2, 2)));
        });
        baker.bakeCustom(GridSpec.SUB_4, null, false, writer -> {
            writer.drawBox(0.5, 0.5, 0.5, null, 0.5, 0.5, 0.5, warmCore, warmCore, false);
            assertFalse(VoxelColor.isEmissive(writer.getVoxel(2, 2, 2)));
        });

        // Soul cyan-blue core with detectEmissive = true
        baker.bakeCustom(GridSpec.SUB_4, null, false, writer -> {
            writer.drawBox(0.5, 0.5, 0.5, null, 0.5, 0.5, 0.5, soulCore, soulCore, true);
            assertTrue(VoxelColor.isEmissive(writer.getVoxel(2, 2, 2)));
        });

        // Non-emissive neutral gray remains non-emissive even with detectEmissive = true
        baker.bakeCustom(GridSpec.SUB_4, null, false, writer -> {
            writer.drawBox(0.5, 0.5, 0.5, null, 0.5, 0.5, 0.5, dullStone, dullStone, true);
            assertFalse(VoxelColor.isEmissive(writer.getVoxel(2, 2, 2)));
        });
    }
}
