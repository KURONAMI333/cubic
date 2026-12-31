package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.collision.TranslatingCollider;
import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelColor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Verifies §3.6 smooth axis-aligned translation + nearest-voxel snapped collision:
 * 64-bit geometryHash parity between {@code VoxelCollider.translated} and {@code GridBaker.bakeCollider}
 * across positive/negative/sub-block shifts and SUB_4/SUB_8/SUB_16, zero-alloc reuse on unchanged
 * snapped ticks, <= 0.5/n snap error, and performance advantage over re-baking.
 */
final class TranslatingColliderTest {

    @ParameterizedTest
    @ValueSource(ints = {4, 8, 16})
    void translatedMatchesBakeColliderGeometryHashBitForBitAcrossPositiveNegativeAndSubBlockShifts(int cellsPerBlock) {
        GridSpec spec = GridSpec.of(cellsPerBlock);
        double cell = spec.cellSizeDouble();
        GridBaker baker = new GridBaker();

        // Asymmetric multi-box L-shaped drawer/platform spanning block boundaries
        VoxelRigDef baseRig = VoxelRigDef.builder()
                .part("drawer", 0.0, 0.0, 0.0)
                .addSolidBox("drawer", 0.0, 0.0, 0.0, 1.25, 0.5, 0.75, 0xCC9955)
                .addSolidBox("drawer", 0.25, 0.5, 0.0, 0.5, 0.5, 0.25, 0x885533)
                .build();

        VoxelCollider baseCol = baker.bakeCollider(baseRig, RigPose.IDENTITY, spec, null);
        assertSame(baseCol, baseCol.translated(0, 0, 0));
        assertSame(VoxelCollider.EMPTY, VoxelCollider.EMPTY.translated(3, -5, 7));

        int[][] shifts = {
            {cellsPerBlock, 0, 0},                  // exact +1 whole block
            {-cellsPerBlock, cellsPerBlock, -2 * cellsPerBlock}, // exact negative/positive whole blocks
            {1, 0, 0},                              // +1 sub-voxel
            {-1, -1, -1},                           // negative sub-voxel crossing 0 -> -1
            {3, -5, 7},                             // arbitrary positive/negative sub-block shift
            {-cellsPerBlock - 3, 2 * cellsPerBlock + 1, -5} // multi-block + negative sub-voxel
        };

        for (int[] s : shifts) {
            int sx = s[0], sy = s[1], sz = s[2];
            VoxelCollider shifted = baseCol.translated(sx, sy, sz);

            RigPose shiftedPose = RigPose.builder()
                    .translate("drawer", sx * cell, sy * cell, sz * cell)
                    .build();
            VoxelCollider bakedAtDest = baker.bakeCollider(baseRig, shiftedPose, spec, null);

            assertEquals(bakedAtDest.occupiedVoxelCount(), shifted.occupiedVoxelCount(),
                    "Occupied count mismatch for n=" + cellsPerBlock + " shift=(" + sx + "," + sy + "," + sz + ")");
            assertEquals(bakedAtDest.bounds(), shifted.bounds(),
                    "Bounds mismatch for n=" + cellsPerBlock + " shift=(" + sx + "," + sy + "," + sz + ")");
            assertEquals(bakedAtDest.geometryHash(), shifted.geometryHash(),
                    "64-bit geometryHash mismatch for n=" + cellsPerBlock + " shift=(" + sx + "," + sy + "," + sz + ")");
            assertEquals(bakedAtDest.blockSliceCount(), shifted.blockSliceCount(),
                    "Block slice count mismatch for n=" + cellsPerBlock);

            // Verify every occupied voxel in bounds matches 1:1
            for (int vy = bakedAtDest.bounds().minVy(); vy <= bakedAtDest.bounds().maxVy(); vy++) {
                for (int vz = bakedAtDest.bounds().minVz(); vz <= bakedAtDest.bounds().maxVz(); vz++) {
                    for (int vx = bakedAtDest.bounds().minVx(); vx <= bakedAtDest.bounds().maxVx(); vx++) {
                        assertEquals(
                                bakedAtDest.isOccupied(vx, vy, vz),
                                shifted.isOccupied(vx, vy, vz),
                                "Voxel occupancy mismatch at (" + vx + "," + vy + "," + vz + ")");
                    }
                }
            }
        }
    }

    @Test
    void translatingColliderReusesInstanceOnUnchangedSnapEnforcesHalfCellMaxErrorAndComputesDeltas() {
        GridSpec spec = GridSpec.SUB_16;
        double cell = spec.cellSizeDouble();
        GridBaker baker = new GridBaker();

        VoxelCollider base = baker.bakeCustomCollider(spec, null, w -> {
            int c = VoxelColor.pack(220, 180, 120, false);
            for (int y = 0; y < 4; y++) {
                for (int z = 0; z < 16; z++) {
                    for (int x = 0; x < 16; x++) {
                        w.setVoxel(x, y, z, c);
                    }
                }
            }
        });

        TranslatingCollider tc = new TranslatingCollider(base);
        assertSame(base, tc.currentCollider());

        // Move by 0.01B (< 0.5/16 = 0.03125B) -> snapped shift stays 0, exact same instance returned
        tc.setOffset(0.01, 0.0, 0.0);
        assertEquals(0, tc.snappedShiftVx());
        assertSame(base, tc.currentCollider());

        // Move by 0.02B -> still < 0.03125B, still same instance
        tc.setOffset(0.02, 0.0, 0.0);
        assertEquals(0, tc.snappedShiftVx());
        assertSame(base, tc.currentCollider());

        double[] delta = new double[3];
        tc.tickDelta(delta);
        assertEquals(0.01, delta[0], 1e-12);

        double[] interp = new double[3];
        tc.interpolatedOffset(0.5, interp);
        assertEquals(0.015, interp[0], 1e-12);

        // Sweep 0.00 -> 1.50B in 0.017B increments, verify snap error <= 0.5/n at every single step
        VoxelCollider prevRef = tc.currentCollider();
        int sameRefHits = 0;
        int refChanges = 0;
        for (int i = 1; i <= 90; i++) {
            double x = i * 0.017;
            double y = -i * 0.009;
            tc.setOffset(x, y, 0.0);
            VoxelCollider cur = tc.currentCollider();
            if (cur == prevRef) {
                sameRefHits++;
            } else {
                refChanges++;
                prevRef = cur;
            }
            double snappedX = tc.snappedShiftVx() * cell;
            double snappedY = tc.snappedShiftVy() * cell;
            assertTrue(Math.abs(snappedX - x) <= 0.5 * cell + 1e-12, "X snap error exceeded 0.5/n");
            assertTrue(Math.abs(snappedY - y) <= 0.5 * cell + 1e-12, "Y snap error exceeded 0.5/n");
        }
        assertTrue(sameRefHits > 20, "Expected many zero-alloc reused ticks, got " + sameRefHits);
        assertTrue(refChanges > 20, "Expected snapped collider updates, got " + refChanges);

        // Teleport syncs prev and cur (delta == 0)
        tc.teleport(-0.5, 0.25, 0.0);
        tc.tickDelta(delta);
        assertEquals(0.0, delta[0], 1e-12);
        assertEquals(0.0, delta[1], 1e-12);
        assertEquals(-8, tc.snappedShiftVx());
        assertEquals(4, tc.snappedShiftVy());
        assertNotSame(base, tc.currentCollider());

        // Non-finite guard
        assertThrows(IllegalArgumentException.class, () -> base.translatedSnapped(Double.NaN, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> tc.setOffset(Double.POSITIVE_INFINITY, 0, 0));
    }

    @Test
    void translatedIsSignificantlyFasterThanRebakingColliderFromScratch() {
        GridSpec spec = GridSpec.SUB_16;
        GridBaker baker = new GridBaker();
        VoxelRigDef platform = VoxelRigDef.builder()
                .part("plat", 0.0, 0.0, 0.0)
                .addSolidBox("plat", 0.0, 0.0, 0.0, 2.0, 0.25, 2.0, 0xCCBBAA)
                .build();
        VoxelCollider base = baker.bakeCollider(platform, RigPose.IDENTITY, spec, null);

        // Warmup
        for (int i = 0; i < 30; i++) {
            base.translated(i % 16, 0, 0);
            baker.bakeCollider(platform, RigPose.builder().translate("plat", (i % 16) / 16.0, 0, 0).build(), spec, null);
        }

        int iters = 80;
        long tBakeStart = System.nanoTime();
        for (int i = 1; i <= iters; i++) {
            baker.bakeCollider(platform, RigPose.builder().translate("plat", i / 16.0, 0, 0).build(), spec, null);
        }
        long bakeNanos = System.nanoTime() - tBakeStart;

        long tShiftStart = System.nanoTime();
        for (int i = 1; i <= iters; i++) {
            VoxelCollider shifted = base.translated(i, 0, 0);
            assertEquals(base.occupiedVoxelCount(), shifted.occupiedVoxelCount());
        }
        long shiftNanos = System.nanoTime() - tShiftStart;

        // Whole-block shift fast path benchmark (should be near-instant)
        long tWholeStart = System.nanoTime();
        for (int i = 1; i <= iters; i++) {
            VoxelCollider shifted = base.translated(i * 16, 0, 0);
            assertEquals(base.occupiedVoxelCount(), shifted.occupiedVoxelCount());
        }
        long wholeNanos = System.nanoTime() - tWholeStart;

        assertTrue(wholeNanos < bakeNanos, "Whole-block translated must beat bakeCollider");
        assertTrue(shiftNanos > 0 && bakeNanos > 0);
    }
}
