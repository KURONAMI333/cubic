package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.motion.ClothConfig;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelColor;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTexture;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/**
 * Regression tests covering extreme/non-finite coordinate safety in RigPose, RigRasterizer, and
 * GridVoxelWriter, raw 0x000000 line color handling, GridBaker reentrancy & pool trimming, and
 * ClothConfig dimension bounds.
 */
final class RasterizerSafetyAndBakerTest {

    private static final Duration SAFETY_TIMEOUT = Duration.ofMillis(500);

    @Test
    void rigPoseTranslateRejectsNonFiniteAndExtremeOffsets() {
        assertThrows(IllegalArgumentException.class, () -> RigPose.builder().translate("a", 1e12, 0.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> RigPose.builder().translate("a", 0.0, -1e12, 0.0));
        assertThrows(IllegalArgumentException.class, () -> RigPose.builder().translate("a", 0.0, 0.0, 1_000_000.1));
        assertThrows(IllegalArgumentException.class, () -> RigPose.builder().translate("a", Double.NaN, 0.0, 0.0));
        assertThrows(IllegalArgumentException.class, () -> RigPose.builder().translate("a", Double.POSITIVE_INFINITY, 0.0, 0.0));

        // Cumulative translation exceeding +/-1,000,000 is also rejected
        RigPose.Builder b = RigPose.builder().translate("a", 600_000.0, 0.0, 0.0);
        assertThrows(IllegalArgumentException.class, () -> b.translate("a", 600_000.0, 0.0, 0.0));
    }

    @Test
    void extremeAndNonFiniteRasterizerInputsCompleteWithin500msWithoutOomOrGarbage() {
        GridBaker baker = new GridBaker();
        VoxelTexture tex = VoxelTexture.solid(0xFFAA55);
        double[] nanRot = {
            Double.NaN, 0, 0,
            0, 1, 0,
            0, 0, 1
        };

        assertTimeoutPreemptively(SAFETY_TIMEOUT, () -> {
            VoxelFrame f1 = baker.bakeCustom(GridSpec.SUB_16, null, false, w ->
                    w.drawBox(1e12, 0.0, 0.0, null, 1.0, 1.0, 1.0, tex, tex, false));
            assertTrue(f1.isEmpty());

            VoxelFrame f2 = baker.bakeCustom(GridSpec.SUB_16, null, false, w ->
                    w.drawBox(Double.NaN, 0.0, 0.0, null, 1.0, 1.0, 1.0, tex, tex, false));
            assertTrue(f2.isEmpty());

            VoxelFrame f3 = baker.bakeCustom(GridSpec.SUB_16, null, false, w ->
                    w.drawBox(0.0, 0.0, 0.0, nanRot, 1.0, 1.0, 1.0, tex, tex, false));
            assertTrue(f3.isEmpty());

            VoxelFrame f4 = baker.bakeCustom(GridSpec.SUB_16, null, false, w ->
                    w.drawBox(0.0, 0.0, 0.0, Double.NaN, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, tex, tex, false));
            assertTrue(f4.isEmpty());

            VoxelFrame f5 = baker.bakeCustom(GridSpec.SUB_16, null, false, w ->
                    w.drawBox(0.0, 0.0, 0.0, null, 1e4, 1.0, 1.0, tex, tex, false));
            assertTrue(f5.isEmpty());

            VoxelFrame f6 = baker.bakeCustom(GridSpec.SUB_16, null, false, w ->
                    w.drawQuad(
                            0.0, 0.0, 0.0,
                            Double.POSITIVE_INFINITY, 0.0, 0.0,
                            0.0, 1.0, 0.0,
                            1.0, 1.0, 0.0,
                            tex, 0.0, 0.0, 1.0, 1.0));
            assertTrue(f6.isEmpty());

            VoxelFrame f7 = baker.bakeCustom(GridSpec.SUB_16, null, false, w ->
                    w.drawQuad(
                            0.0, 0.0, 0.0,
                            1e9, 0.0, 0.0,
                            0.0, 1.0, 0.0,
                            1e9, 1.0, 0.0,
                            tex, 0.0, 0.0, 1.0, 1.0));
            assertTrue(f7.isEmpty());

            VoxelFrame f8 = baker.bakeCustom(GridSpec.SUB_16, null, false, w ->
                    w.drawLine(0.0, 0.0, 0.0, 1e8, 0.0, 0.0, VoxelColor.pack(255, 255, 255, false)));
            assertTrue(f8.isEmpty());

            VoxelFrame f9 = baker.bakeCustom(GridSpec.SUB_16, null, false, w ->
                    w.drawLine(Double.NaN, 0.0, 0.0, 1.0, 0.0, 0.0, VoxelColor.pack(255, 255, 255, false)));
            assertTrue(f9.isEmpty());

            VoxelFrame f10 = baker.bakeCustom(GridSpec.SUB_16, null, false, w ->
                    w.drawPolyline(
                            new double[] {0.0, 0.0, 0.0, Double.POSITIVE_INFINITY, 0.0, 0.0, 1e8, 0.0, 0.0},
                            3,
                            new int[] {0xFFFFFF},
                            1));
            assertTrue(f10.isEmpty());

            VoxelFrame f11 = baker.bakeCustom(GridSpec.SUB_16, null, false, w ->
                    w.drawClothGrid(
                            new double[] {
                                0.0, 0.0, 0.0, Double.NaN, 0.0, 0.0,
                                0.0, 1.0, 0.0, 1.0, 1.0, 0.0
                            },
                            2, 2, tex));
            assertTrue(f11.isEmpty());

            VoxelFrame f12 = baker.bakeCustom(GridSpec.SUB_16, null, false, w ->
                    w.drawClothGrid(
                            new double[] {
                                0.0, 0.0, 0.0, 1e8, 0.0, 0.0,
                                0.0, 1.0, 0.0, 1e8, 1.0, 0.0
                            },
                            2, 2, tex));
            assertTrue(f12.isEmpty());
        });

        // Cloth grid dimension upper bound (> 256) throws IllegalArgumentException
        assertThrows(IllegalArgumentException.class, () ->
                baker.bakeCustom(GridSpec.SUB_4, null, false, w ->
                        w.drawClothGrid(new double[12], 257, 2, tex)));
    }

    @Test
    void drawLineAndPolylineWithRawZeroRgbPlacesOccupiedBlackVoxels() {
        GridBaker baker = new GridBaker();
        VoxelFrame lineFrame = baker.bakeCustom(GridSpec.SUB_8, null, false, w -> {
            w.drawLine(0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0x000000);
            assertTrue(w.hasVoxel(0, 0, 0));
            assertTrue(w.hasVoxel(4, 0, 0));
            int packed = w.getVoxel(0, 0, 0);
            assertTrue(VoxelColor.isOccupied(packed));
            assertEquals(0x000000, VoxelColor.rgb(packed));
        });
        assertFalse(lineFrame.isEmpty());
        assertTrue(lineFrame.occupiedVoxelCount() >= 8);

        VoxelFrame polyFrame = baker.bakeCustom(GridSpec.SUB_8, null, false, w -> {
            w.drawPolyline(new double[] {0.0, 0.0, 0.0}, 1, new int[] {0x000000}, 1);
            assertTrue(w.hasVoxel(0, 0, 0));
            assertTrue(VoxelColor.isOccupied(w.getVoxel(0, 0, 0)));
            assertEquals(0x000000, VoxelColor.rgb(w.getVoxel(0, 0, 0)));
        });
        assertEquals(1, polyFrame.occupiedVoxelCount());
    }

    @Test
    void gridBakerRejectsReentrantInvocationAndRecoversCleanly() {
        GridBaker baker = new GridBaker();
        VoxelRigDef rig = VoxelRigDef.builder()
                .part("root", 0.0, 0.0, 0.0)
                .addSolidBox("root", -0.25, -0.25, -0.25, 0.5, 0.5, 0.5, 0x8090A0)
                .build();

        VoxelFrame frame = baker.bakeCustom(GridSpec.SUB_8, null, false, w -> {
            w.setVoxel(0, 0, 0, VoxelColor.pack(100, 150, 200, false));
            assertThrows(IllegalStateException.class, () ->
                    baker.bake(rig, RigPose.IDENTITY, GridSpec.SUB_8, null, false));
            assertThrows(IllegalStateException.class, () ->
                    baker.bakeCustom(GridSpec.SUB_8, null, false, inner -> inner.setVoxel(1, 1, 1, 0xFF112233)));
            assertThrows(IllegalStateException.class, baker::trimPool);
            assertThrows(IllegalStateException.class, () -> baker.trimPool(0));
        });
        assertEquals(1, frame.occupiedVoxelCount());

        // Baker remains usable after rejected reentrant attempts
        VoxelFrame followUp = baker.bake(rig, RigPose.IDENTITY, GridSpec.SUB_8, null, false);
        assertFalse(followUp.isEmpty());
    }

    @Test
    void gridBakerPoolCapsAtDefault32AndTrimsCorrectly() {
        GridBaker baker = new GridBaker();
        // Touch 40 distinct tiles (spaced 32 voxels apart along X)
        VoxelFrame frame = baker.bakeCustom(GridSpec.SUB_16, null, false, w -> {
            int color = VoxelColor.pack(200, 180, 160, false);
            for (int t = 0; t < 40; t++) {
                w.setVoxel(t * 32, 0, 0, color);
            }
        });
        assertEquals(40, frame.tileCount());
        assertEquals(32, baker.pooledTileCount());

        baker.trimPool(8);
        assertEquals(8, baker.pooledTileCount());

        baker.trimPool();
        assertEquals(0, baker.pooledTileCount());

        assertThrows(IllegalArgumentException.class, () -> baker.trimPool(-1));

        // Still bakes normally after full trim
        VoxelFrame afterTrim = baker.bakeCustom(GridSpec.SUB_16, null, false, w ->
                w.setVoxel(0, 0, 0, VoxelColor.pack(50, 60, 70, false)));
        assertEquals(1, afterTrim.occupiedVoxelCount());
        assertEquals(1, baker.pooledTileCount());
    }

    @Test
    void clothConfigEnforcesColsAndRowsUpperBound128() {
        ClothConfig minCfg = ClothConfig.builder().cols(2).rows(2).build();
        assertEquals(2, minCfg.cols());
        assertEquals(2, minCfg.rows());

        ClothConfig maxCfg = ClothConfig.builder().cols(128).rows(128).build();
        assertEquals(128, maxCfg.cols());
        assertEquals(128, maxCfg.rows());

        assertThrows(IllegalArgumentException.class, () -> ClothConfig.builder().cols(1));
        assertThrows(IllegalArgumentException.class, () -> ClothConfig.builder().rows(1));
        assertThrows(IllegalArgumentException.class, () -> ClothConfig.builder().cols(129));
        assertThrows(IllegalArgumentException.class, () -> ClothConfig.builder().rows(129));
    }
}
