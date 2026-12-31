package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.motion.ClothConfig;
import com.kuronami.cubic.api.motion.ClothSim;
import com.kuronami.cubic.api.motion.MotionStep;
import com.kuronami.cubic.api.motion.RopeConfig;
import com.kuronami.cubic.api.motion.RopeSim;
import com.kuronami.cubic.api.rig.BakedRigSnapshot;
import com.kuronami.cubic.api.rig.FrameCache;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import org.junit.jupiter.api.Test;

/**
 * Verifies v1.1 extended physics (H3 arbitrary-pin ClothSim + LRA tarp/curtain, H4 loaded RopeSim
 * stretch < 3% & capsule collision & tangent sampling) and H7 symmetric FrameCache.
 */
final class ExtendedPhysicsAndCacheTest {

    @Test
    void fourCornerTarpStaysStableFor500StepsWithLraAndRecoversFromNaN() {
        ClothConfig cfg = ClothConfig.builder()
                .cols(8)
                .rows(8)
                .width(3.0)
                .height(3.0)
                .pbdIterations(4)
                .gravity(9.8)
                .build();
        ClothSim tarp = new ClothSim(cfg);
        tarp.initFourCornerTarp(
                0.0, 3.0, 0.0,
                3.0, 3.0, 0.0,
                0.0, 3.0, 3.0,
                3.0, 3.0, 3.0);

        assertEquals(4, tarp.pinnedCount());
        assertTrue(tarp.isPinned(0, 0));
        assertTrue(tarp.isPinned(7, 0));
        assertTrue(tarp.isPinned(0, 7));
        assertTrue(tarp.isPinned(7, 7));
        assertFalse(tarp.isPinned(3, 3));

        MotionStep step = new MotionStep();
        step.dt = 0.025;
        for (int i = 0; i < 500; i++) {
            step.timeSec = i * 0.025;
            step.setWind((float) (2.5 * Math.sin(step.timeSec)), 0.0f, (float) (2.0 * Math.cos(step.timeSec * 0.7)));
            tarp.step(step);
        }

        // All 4 corners strictly immovable
        assertEquals(0.0, tarp.particleX(0, 0), 1e-12);
        assertEquals(3.0, tarp.particleY(0, 0), 1e-12);
        assertEquals(3.0, tarp.particleX(7, 7), 1e-12);
        assertEquals(3.0, tarp.particleZ(7, 7), 1e-12);

        // Center sags under gravity, yet LRA keeps the tarp well bounded (no explosion or runaway stretch)
        double centerY = tarp.particleY(4, 4);
        assertTrue(centerY < 2.95, "Tarp center should sag under gravity: y=" + centerY);
        assertTrue(centerY > 1.2, "LRA must prevent runaway sag: y=" + centerY);

        for (double v : tarp.positions()) {
            assertTrue(Double.isFinite(v), "Non-finite position in tarp");
        }

        // NaN recovery in arbitrary pin mode
        tarp.positions()[(3 * 8 + 3) * 3] = Double.NaN;
        tarp.step(step);
        for (double v : tarp.positions()) {
            assertTrue(Double.isFinite(v), "Non-finite position after tarp NaN recovery");
        }
    }

    @Test
    void slidingCurtainWithMovingIndividualPinsStaysStableFor500Steps() {
        ClothConfig cfg = ClothConfig.builder()
                .cols(8)
                .rows(10)
                .width(2.0)
                .height(2.5)
                .pbdIterations(4)
                .build();
        ClothSim curtain = new ClothSim(cfg);
        curtain.initSheet(0.0, 3.0, 0.0, 2.0, 0.0, 0.0, 0.0, -2.5, 0.0);
        // Pin 3 curtain rings along the top rod
        int[] ringCols = {0, 3, 7};
        for (int c : ringCols) {
            curtain.setPin(c, 0, true);
        }
        assertEquals(3, curtain.pinnedCount());

        MotionStep step = new MotionStep();
        step.dt = 0.02;
        step.setWind(0.5f, 0.0f, 1.5f);

        for (int i = 0; i < 500; i++) {
            double openFrac = 0.5 - 0.35 * Math.cos(i * 0.02); // slides rings open and closed
            curtain.movePin(0, 0, 0.0, 3.0, 0.0);
            curtain.movePin(3, 0, 0.85 * openFrac, 3.0, 0.0);
            curtain.movePin(7, 0, 2.0 * openFrac, 3.0, 0.0);
            step.timeSec = i * 0.02;
            curtain.step(step);
        }

        for (double v : curtain.positions()) {
            assertTrue(Double.isFinite(v));
        }
        double bottomY = curtain.particleY(4, 9);
        assertTrue(bottomY > -1.0 && bottomY < 3.0, "Curtain bottom out of physical bounds: " + bottomY);
    }

    @Test
    void loadedRopeWith10xMidMassStretchesLessThanThreePercentAndRespectsCapsuleCollider() {
        RopeConfig cfg = RopeConfig.builder()
                .nodeCount(17)
                .pbdIterations(4)
                .gravity(9.8)
                .build();
        RopeSim rope = new RopeSim(cfg);
        int mid = cfg.nodeCount() / 2;
        rope.setNodeMass(mid, 10.0);
        rope.setNodeExtraForce(mid, 0.0, -40.0, 0.0);

        double slack = 1.15;
        double chord = 6.0;
        double nominalLen = chord * slack;

        for (int i = 0; i < 200; i++) {
            rope.step(0.0, 5.0, 0.0, 6.0, 5.0, 0.0, 0.5f, 0.0f, 0.5f, i * 0.025, 0.025, slack);
        }

        double[] pos = rope.positions();
        double actualLen = 0.0;
        for (int i = 0; i < cfg.nodeCount() - 1; i++) {
            int a = i * 3;
            int b = a + 3;
            double dx = pos[b] - pos[a];
            double dy = pos[b + 1] - pos[a + 1];
            double dz = pos[b + 2] - pos[a + 2];
            actualLen += Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
        double stretchRatio = Math.abs(actualLen - nominalLen) / nominalLen;
        assertTrue(
                stretchRatio < 0.03,
                "Loaded rope stretch ratio must be < 3%, got " + (stretchRatio * 100.0) + "%");

        // Midpoint hangs clearly below endpoints
        assertTrue(pos[mid * 3 + 1] < 4.2, "Loaded midpoint should hang visibly: y=" + pos[mid * 3 + 1]);

        // samplePointAndTangent check
        double[] pt = new double[3];
        double[] tan = new double[3];
        rope.samplePointAndTangent(0.5, pt, tan);
        assertEquals(pos[mid * 3], pt[0], 1e-12);
        assertEquals(pos[mid * 3 + 1], pt[1], 1e-12);
        assertEquals(1.0, Math.sqrt(tan[0] * tan[0] + tan[1] * tan[1] + tan[2] * tan[2]), 1e-12);

        // Capsule collider pushout
        RopeSim capRope = new RopeSim(cfg);
        MotionStep step = new MotionStep();
        step.dt = 0.025;
        step.setWind(0.0f, 0.0f, 3.0f);
        step.addCapsuleCollider(3.0, 2.0, 6.0, 0.4, 0.6);
        for (int i = 0; i < 60; i++) {
            step.timeSec = i * 0.025;
            capRope.step(0.0, 5.0, 0.0, 6.0, 5.0, 0.0, step, 1.15);
        }
        double[] cp = capRope.positions();
        for (int i = 1; i < cfg.nodeCount() - 1; i++) {
            double px = cp[i * 3];
            double py = cp[i * 3 + 1];
            double pz = cp[i * 3 + 2];
            double cy = Math.max(2.0, Math.min(6.0, py));
            double d = Math.sqrt((px - 3.0) * (px - 3.0) + (py - cy) * (py - cy) + (pz - 0.4) * (pz - 0.4));
            assertTrue(d >= 0.6 - 1e-4, "Rope node " + i + " penetrated capsule: dist=" + d);
        }
    }

    @Test
    void symmetricFrameCacheFoldsThreeBladeSymmetryAndEnforcesLruLimit() {
        VoxelRigDef.Builder rb = VoxelRigDef.builder()
                .part("hub", 0, 0, 0)
                .addSolidBox("hub", -0.25, -0.25, -0.25, 0.5, 0.5, 0.5, 0x886644);
        for (int i = 0; i < 3; i++) {
            rb.child("hub", "b" + i, 0, 0, 0)
                    .addSolidBox("b" + i, -0.125, 0.25, -0.125, 0.25, 2.0, 0.25, 0xEEE8DD);
        }
        VoxelRigDef windmill = rb.build();

        FrameCache cache = FrameCache.builder(windmill, GridSpec.SUB_8, angle ->
                        RigPose.builder()
                                .rotateZ("hub", angle)
                                .rotateZ("b0", 0.0)
                                .rotateZ("b1", (2.0 * Math.PI) / 3.0)
                                .rotateZ("b2", (4.0 * Math.PI) / 3.0)
                                .build())
                .slotCount(24)
                .rotationalSymmetry(3)
                .maxCachedFrames(8)
                .buildShadow(false)
                .buildCollider(true)
                .build();

        GridBaker baker = new GridBaker();
        double baseAngle = 0.37;
        BakedRigSnapshot s0 = cache.getOrBake(baseAngle, baker);
        BakedRigSnapshot s1 = cache.getOrBake(baseAngle + (2.0 * Math.PI) / 3.0, baker);
        BakedRigSnapshot s2 = cache.getOrBake(baseAngle + (4.0 * Math.PI) / 3.0, baker);

        assertSame(s0, s1, "120-deg symmetric angle must hit identical cached snapshot");
        assertSame(s0, s2, "240-deg symmetric angle must hit identical cached snapshot");
        assertTrue(s0.hasCollider());
        assertEquals(1L, cache.missCount());
        assertEquals(2L, cache.hitCount());
        assertEquals(1, cache.cachedCount());
        assertTrue(cache.estimatedMemoryBytes() > 0L);

        // Fill beyond maxCachedFrames=8 -> LRU cap strictly enforced
        for (int slot = 0; slot < 24; slot++) {
            cache.getOrBake(cache.quantizedAngleForSlot(slot), baker);
        }
        assertEquals(8, cache.cachedCount());
        assertTrue(cache.estimatedMemoryBytes() > 0L);

        cache.clear();
        assertEquals(0, cache.cachedCount());
        assertEquals(0L, cache.estimatedMemoryBytes());
    }
}
