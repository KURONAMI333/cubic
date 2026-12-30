package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.motion.AngleHysteresis;
import com.kuronami.cubic.api.motion.ClothConfig;
import com.kuronami.cubic.api.motion.ClothSim;
import com.kuronami.cubic.api.motion.MotionStep;
import com.kuronami.cubic.api.motion.PendulumConfig;
import com.kuronami.cubic.api.motion.PendulumSim;
import com.kuronami.cubic.api.motion.RopeConfig;
import com.kuronami.cubic.api.motion.RopeSim;
import org.junit.jupiter.api.Test;

/**
 * Verifies ClothSim, RopeSim, PendulumSim, and AngleHysteresis physical constraints,
 * collision pushout, NaN recovery, hysteresis filtering, and non-finite input resilience.
 */
final class MotionPhysicsTest {
    @Test
    void clothSimMaintainsPinnedRowEnforcesCollidersRecoversFromNaNAndAppliesHysteresis() {
        ClothConfig cfg = ClothConfig.builder()
                .cols(6)
                .rows(10)
                .width(1.0)
                .height(1.5)
                .hysteresisCells(0.5)
                .cellSize(1.0 / 16.0)
                .pbdIterations(6)
                .build();
        ClothSim cloth = new ClothSim(cfg);
        cloth.initPinnedStrip(0.0, 2.0, 0.0, 1.0, 0.0);

        double[] pinnedInitial = new double[cfg.cols() * 3];
        for (int c = 0; c < cfg.cols(); c++) {
            pinnedInitial[c * 3] = cloth.particleX(c, 0);
            pinnedInitial[c * 3 + 1] = cloth.particleY(c, 0);
            pinnedInitial[c * 3 + 2] = cloth.particleZ(c, 0);
        }

        // Fixed anchor + sphere + capsule + plane + cylinder constraints
        MotionStep step = new MotionStep();
        step.dt = 0.025;
        step.setWind(3.5f, 0.0f, 4.0f);
        step.setSphereCollider(0.0, 1.25, 0.15, 0.45);
        step.addCapsuleCollider(-0.25, 0.6, 1.6, 0.1, 0.25);
        step.setPlaneConstraint(0.0, 0.0, -0.05, 0.0, 0.0, 1.0, 0.0);
        step.setCylinderExclusion(0.25, 0.15, 0.5, 2.0, 0.22);

        for (int i = 0; i < 40; i++) {
            step.timeSec = i * step.dt;
            cloth.step(step);
        }

        // Row 0 remains strictly pinned
        for (int c = 0; c < cfg.cols(); c++) {
            assertEquals(pinnedInitial[c * 3], cloth.particleX(c, 0), 1e-12);
            assertEquals(pinnedInitial[c * 3 + 1], cloth.particleY(c, 0), 1e-12);
            assertEquals(pinnedInitial[c * 3 + 2], cloth.particleZ(c, 0), 1e-12);
        }

        // Colliders are respected by all non-pinned particles
        for (int r = 1; r < cfg.rows(); r++) {
            for (int c = 0; c < cfg.cols(); c++) {
                double px = cloth.particleX(c, r);
                double py = cloth.particleY(c, r);
                double pz = cloth.particleZ(c, r);
                assertTrue(Double.isFinite(px) && Double.isFinite(py) && Double.isFinite(pz));

                // Plane constraint z >= -0.05 (last applied constraint in loop)
                assertTrue(pz >= -0.05 - 1e-5, "Plane constraint violated: pz=" + pz);
            }
        }

        // Sphere constraint alone keeps particles outside radius
        ClothSim sphereCloth = new ClothSim(cfg);
        sphereCloth.initPinnedStrip(0.0, 2.0, 0.0, 1.0, 0.0);
        MotionStep sphereStep = new MotionStep();
        sphereStep.dt = 0.025;
        sphereStep.setWind(0.0f, 0.0f, 3.0f);
        sphereStep.setSphereCollider(0.0, 1.2, 0.2, 0.5);
        for (int i = 0; i < 25; i++) {
            sphereStep.timeSec = i * 0.025;
            sphereCloth.step(sphereStep);
        }
        for (int r = 1; r < cfg.rows(); r++) {
            for (int c = 0; c < cfg.cols(); c++) {
                double dx = sphereCloth.particleX(c, r) - 0.0;
                double dy = sphereCloth.particleY(c, r) - 1.2;
                double dz = sphereCloth.particleZ(c, r) - 0.2;
                assertTrue(Math.sqrt(dx * dx + dy * dy + dz * dz) >= 0.5 - 1e-5);
            }
        }

        // Capsule + cylinder constraints alone
        ClothSim capCloth = new ClothSim(cfg);
        capCloth.initPinnedStrip(0.0, 2.0, 0.0, 1.0, 0.0);
        MotionStep capStep = new MotionStep();
        capStep.dt = 0.025;
        capStep.setWind(0.0f, 0.0f, 2.5f);
        capStep.addCapsuleCollider(0.0, 0.5, 1.8, 0.2, 0.3);
        for (int i = 0; i < 20; i++) {
            capCloth.step(capStep);
        }
        for (int r = 1; r < cfg.rows(); r++) {
            for (int c = 0; c < cfg.cols(); c++) {
                double px = capCloth.particleX(c, r);
                double py = capCloth.particleY(c, r);
                double pz = capCloth.particleZ(c, r);
                double cy = Math.max(0.5, Math.min(1.8, py));
                assertTrue(Math.hypot(px, Math.hypot(py - cy, pz - 0.2)) >= 0.3 - 1e-5);
            }
        }

        ClothSim cylCloth = new ClothSim(cfg);
        cylCloth.initPinnedStrip(0.0, 2.0, 0.0, 1.0, 0.0);
        MotionStep cylStep = new MotionStep();
        cylStep.dt = 0.025;
        cylStep.setWind(0.0f, 0.0f, 2.5f);
        cylStep.setCylinderExclusion(0.0, 0.2, 0.0, 2.0, 0.35);
        for (int i = 0; i < 20; i++) {
            cylCloth.step(cylStep);
        }
        for (int r = 1; r < cfg.rows(); r++) {
            for (int c = 0; c < cfg.cols(); c++) {
                double py = cylCloth.particleY(c, r);
                if (py >= 0.0 && py <= 2.0) {
                    assertTrue(Math.hypot(cylCloth.particleX(c, r), cylCloth.particleZ(c, r) - 0.2) >= 0.35 - 1e-5);
                }
            }
        }

        // Moving pin strip + back-plane + large teleport reset
        MotionStep moveStep = new MotionStep();
        moveStep.dt = 0.02;
        cloth.stepMovingPinStrip(moveStep, 1.0, 2.0, 1.0, 1.0, 0.0, 0.0, 0.0, 1.0, 0.05, 0.5, 0.0, 0.0);
        assertEquals(2.0, cloth.particleY(0, 0), 1e-12);
        // Large jump resets strip to new anchor at (50, 10, 50)
        cloth.stepMovingPinStrip(moveStep, 50.0, 10.0, 50.0, 0.0, 1.0, 1.0, 0.0, 0.0, 0.02, 0.0, 0.0, 0.0);
        assertEquals(10.0, cloth.particleY(0, 0), 1e-12);
        assertTrue(Math.abs(cloth.particleX(cfg.cols() / 2, 0) - 50.0) < 0.5);

        // NaN recovery + non-finite input resilience
        cloth.positions()[3 * cfg.cols() + 1] = Double.NaN;
        cloth.positions()[3 * cfg.cols() + 4] = Double.POSITIVE_INFINITY;
        moveStep.setWind(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY);
        moveStep.dt = 0.02;
        cloth.step(moveStep);
        for (double v : cloth.positions()) {
            assertTrue(Double.isFinite(v), "Non-finite position after NaN recovery");
        }
        assertFalse(cloth.step(null));
        moveStep.dt = Double.NaN;
        assertFalse(cloth.step(moveStep));
        moveStep.dt = -0.01;
        assertFalse(cloth.step(moveStep));

        // Hysteresis check: large hysteresis suppresses micro-changes
        ClothConfig tightHyst = ClothConfig.builder()
                .cols(4)
                .rows(4)
                .hysteresisCells(4.0)
                .cellSize(0.1)
                .gravity(0.05)
                .build();
        ClothSim hystCloth = new ClothSim(tightHyst);
        hystCloth.initPinnedStrip(0, 2, 0, 1, 0);
        MotionStep tiny = new MotionStep();
        tiny.dt = 0.005;
        boolean changed = hystCloth.step(tiny);
        assertFalse(changed);
        assertFalse(hystCloth.wasStableChanged());
    }

    @Test
    void ropeSimPinsEndpointsFormsCatenaryRelocatesOnJumpAndRecoversFromNaN() {
        RopeConfig cfg = RopeConfig.builder()
                .nodeCount(16)
                .cellSize(1.0 / 16.0)
                .hysteresisCells(0.5)
                .pbdIterations(6)
                .build();
        RopeSim rope = new RopeSim(cfg);

        // Initial step places catenary with sag when slackFactor > 1.0
        assertTrue(rope.step(0.0, 5.0, 0.0, 4.0, 5.0, 0.0, 0.0f, 0.0f, 0.0f, 0.0, 0.02, 1.25));
        double[] pos = rope.positions();
        assertEquals(0.0, pos[0], 1e-12);
        assertEquals(5.0, pos[1], 1e-12);
        assertEquals(0.0, pos[2], 1e-12);
        int last = (cfg.nodeCount() - 1) * 3;
        assertEquals(4.0, pos[last], 1e-12);
        assertEquals(5.0, pos[last + 1], 1e-12);
        assertEquals(0.0, pos[last + 2], 1e-12);
        double midYSlack = pos[(cfg.nodeCount() / 2) * 3 + 1];
        assertTrue(midYSlack < 5.0, "Slack catenary midpoint should sag below y=5.0");

        // Compare tight slack vs deep slack
        RopeSim tightRope = new RopeSim(cfg);
        tightRope.step(0.0, 5.0, 0.0, 4.0, 5.0, 0.0, 0.0f, 0.0f, 0.0f, 0.0, 0.02, 1.02);
        double midYTight = tightRope.positions()[(cfg.nodeCount() / 2) * 3 + 1];
        assertTrue(midYSlack < midYTight, "Larger slackFactor must produce deeper sag");

        // Step with wind and verify endpoints remain strictly pinned
        for (int i = 1; i <= 30; i++) {
            rope.step(0.0, 5.0, 0.0, 4.0, 5.0, 0.0, 2.0f, 0.0f, 3.0f, i * 0.02, 0.02, 1.25);
            assertEquals(0.0, pos[0], 1e-12);
            assertEquals(5.0, pos[1], 1e-12);
            assertEquals(0.0, pos[2], 1e-12);
            assertEquals(4.0, pos[last], 1e-12);
            assertEquals(5.0, pos[last + 1], 1e-12);
            assertEquals(0.0, pos[last + 2], 1e-12);
        }

        // Large endpoint jump relocates via catenary
        assertTrue(rope.step(100.0, 12.0, 100.0, 104.0, 12.0, 100.0, 0.0f, 0.0f, 0.0f, 1.0, 0.02, 1.2));
        assertEquals(100.0, pos[0], 1e-12);
        assertEquals(104.0, pos[last], 1e-12);
        assertTrue(pos[(cfg.nodeCount() / 2) * 3] > 100.0 && pos[(cfg.nodeCount() / 2) * 3] < 104.0);

        // NaN recovery & non-finite endpoint rejection
        pos[6] = Double.NaN;
        pos[7] = Double.NEGATIVE_INFINITY;
        assertTrue(rope.step(100.0, 12.0, 100.0, 104.0, 12.0, 100.0, Float.NaN, 0f, 0f, 1.1, 0.02, 1.2));
        for (double v : pos) {
            assertTrue(Double.isFinite(v));
        }
        assertFalse(rope.step(Double.NaN, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0.02, 1.1));
    }

    @Test
    void pendulumSimClampsMaxAngleDampsInZeroWindRespondsToImpulseAndMatchesPointAt() {
        double maxAngle = Math.toRadians(25.0);
        PendulumConfig cfg = PendulumConfig.builder()
                .length(1.2)
                .maxAngleRad(maxAngle)
                .dampingRatio(0.45)
                .windGain(0.5)
                .hysteresisCells(0.5)
                .build();
        PendulumSim sim = new PendulumSim(cfg);

        // Huge wind saturates and stays clamped within maxAngleRad
        for (int i = 0; i < 60; i++) {
            sim.step(100.0f, 0.0f, 60.0f, i * 0.02, 0.02);
            double angle = Math.hypot(sim.tiltX(), sim.tiltZ());
            assertTrue(angle <= maxAngle + 1e-12, "Angle exceeded maxAngleRad: " + angle);
        }

        // Zero-wind damping converges toward 0
        double initialAngle = Math.hypot(sim.tiltX(), sim.tiltZ());
        assertTrue(initialAngle > 0.1);
        for (int i = 0; i < 200; i++) {
            sim.step(0.0f, 0.0f, 0.0f, i * 0.02, 0.02);
        }
        double decayedAngle = Math.hypot(sim.tiltX(), sim.tiltZ());
        assertTrue(decayedAngle < initialAngle * 0.05, "Expected damped decay, got " + decayedAngle);

        // Impulse response + NaN resilience
        sim.reset();
        sim.applyImpulse(Double.NaN, Double.POSITIVE_INFINITY);
        assertEquals(0.0, sim.tiltX(), 1e-12);
        sim.applyImpulse(2.0, -1.0);
        sim.step(Float.NaN, Float.NaN, Float.NaN, 0.0, 0.03);
        assertTrue(sim.tiltX() > 0.0);
        assertTrue(sim.tiltZ() < 0.0);
        assertTrue(Double.isFinite(sim.tiltX()) && Double.isFinite(sim.tiltZ()));

        // direction / pointAt geometric consistency
        double[] dir = new double[3];
        double[] pt = new double[3];
        sim.direction(dir);
        double dist = 2.75;
        sim.pointAt(dist, pt);
        double dirLen = Math.sqrt(dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2]);
        assertEquals(1.0, dirLen, 1e-12);
        assertEquals(dir[0] * dist, pt[0], 1e-12);
        assertEquals(dir[1] * dist, pt[1], 1e-12);
        assertEquals(dir[2] * dist, pt[2], 1e-12);
        double angle = Math.hypot(sim.tiltX(), sim.tiltZ());
        assertEquals(-Math.cos(angle), dir[1], 1e-12);
    }

    @Test
    void angleHysteresisSuppressesBelowThresholdUpdatesAboveThresholdAndResets() {
        AngleHysteresis h = new AngleHysteresis(0.05);
        assertTrue(h.update(0.20));
        assertTrue(h.changed());
        assertEquals(0.20, h.stableAngle(), 1e-12);

        // Within threshold (delta = 0.03 <= 0.05) -> no change
        assertFalse(h.update(0.23));
        assertFalse(h.changed());
        assertEquals(0.20, h.stableAngle(), 1e-12);

        // Non-finite ignored
        assertFalse(h.update(Double.NaN));
        assertFalse(h.changed());
        assertEquals(0.20, h.stableAngle(), 1e-12);

        // Exceeds threshold (delta = 0.06 > 0.05) -> updates
        assertTrue(h.update(0.26));
        assertTrue(h.changed());
        assertEquals(0.26, h.stableAngle(), 1e-12);

        // Reset sets angle directly with changed = false
        h.reset(1.0);
        assertFalse(h.changed());
        assertEquals(1.0, h.stableAngle(), 1e-12);
        assertFalse(h.update(1.02));

        // Reset with NaN uninitializes so next finite update triggers changed = true
        h.reset(Double.NaN);
        assertEquals(0.0, h.stableAngle(), 1e-12);
        assertTrue(h.update(0.01));
    }
}
