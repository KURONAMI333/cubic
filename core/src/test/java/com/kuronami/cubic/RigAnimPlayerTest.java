package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.model.BlockbenchAnimation;
import com.kuronami.cubic.api.model.BlockbenchAnimationSet;
import com.kuronami.cubic.api.model.BlockbenchAnimator;
import com.kuronami.cubic.api.model.BlockbenchLoader;
import com.kuronami.cubic.api.model.MolangContext;
import com.kuronami.cubic.api.model.PoseModifier;
import com.kuronami.cubic.api.model.RigAnimLayer;
import com.kuronami.cubic.api.model.RigAnimPlayer;
import com.kuronami.cubic.api.rig.PartMask;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Verifies deterministic multi-layer animation playback, crossfade transitions, interrupt
 * continuity, shortest-angle wrapping, OVERRIDE/ADDITIVE composition, single final-stage
 * PoseModifier application, pure evaluation, and bit-identical both-side snapshots.
 */
final class RigAnimPlayerTest {
    private static final double EPS = 1e-9;

    private static final String CLIPS_JSON = """
            {
              "format_version": "1.8.0",
              "animations": {
                "poseA": {
                  "loop": true,
                  "bones": {
                    "arm": { "rotation": [0, 0, 10] }
                  }
                },
                "poseB": {
                  "loop": true,
                  "bones": {
                    "arm": { "rotation": [0, 0, 90] }
                  }
                },
                "poseC": {
                  "loop": true,
                  "bones": {
                    "arm": { "rotation": [0, 0, 45] }
                  }
                },
                "deg170": {
                  "loop": true,
                  "bones": {
                    "arm": { "rotation": [0, 0, 170] }
                  }
                },
                "degNeg170": {
                  "loop": true,
                  "bones": {
                    "arm": { "rotation": [0, 0, -170] }
                  }
                },
                "basePose": {
                  "loop": true,
                  "bones": {
                    "leg": { "rotation": [0, 0, 90] },
                    "arm": {
                      "rotation": [0, 0, 10],
                      "position": [16, 0, 0],
                      "scale": [1.5, 1, 1]
                    }
                  }
                },
                "upperPose": {
                  "loop": true,
                  "bones": {
                    "arm": { "rotation": [0, 0, 50], "scale": [2, 1, 1] }
                  }
                },
                "addPose": {
                  "loop": true,
                  "bones": {
                    "arm": {
                      "rotation": [0, 0, 20],
                      "position": [16, 0, 0],
                      "scale": [2, 1, 1]
                    }
                  }
                },
                "moveClip": {
                  "loop": true,
                  "animation_length": 1.0,
                  "bones": {
                    "arm": {
                      "rotation": { "0": [0, 0, 0], "1": [0, 0, 60] },
                      "position": { "0": [0, 0, 0], "1": [16, 8, -8] },
                      "scale": { "0": [1, 1, 1], "1": [1.5, 0.5, 2] }
                    }
                  }
                },
                "molangPose": {
                  "loop": true,
                  "animation_length": 2.0,
                  "bones": {
                    "arm": { "rotation": "v.gain * 10" }
                  }
                },
                "dynamicTimePose": {
                  "loop": true,
                  "animation_length": 2.0,
                  "bones": {
                    "arm": { "rotation": [0, "q.anim_time * 30", 0] }
                  }
                }
              }
            }
            """;

    private static BlockbenchAnimationSet clips() {
        return BlockbenchLoader.parseAnimations(CLIPS_JSON);
    }

    private static BlockbenchAnimation clip(String name) {
        return clips().requireClip(name);
    }

    private static RigAnimPlayer singleLayerPlayer() {
        RigAnimPlayer player = new RigAnimPlayer();
        player.addLayer("base");
        return player;
    }

    @Test
    void singleClipMatchesBlockbenchAnimatorExactly() {
        BlockbenchAnimation move = clip("moveClip");
        RigAnimPlayer player = singleLayerPlayer();
        player.play("base", move, 0.0);
        player.advanceTicks(10); // 0.5 s

        for (double partial : new double[] {0.0, 0.25, 0.5, 1.0}) {
            double timeSec = 0.5 + partial * 0.05;
            RigPose expected = BlockbenchAnimator.evaluate(move, timeSec);
            RigPose actual = player.evaluate(partial, MolangContext.ZERO);
            assertPoseBitIdentical("single clip partial=" + partial, expected, actual);
        }

        BlockbenchAnimation dynTime = clip("dynamicTimePose");
        RigAnimPlayer timePlayer = singleLayerPlayer();
        timePlayer.play("base", dynTime, 0.0);
        timePlayer.advanceSeconds(0.75);
        MolangContext baseCtx = MolangContext.builder()
                .animTime(123.0)
                .var("v.other", 7.0)
                .build();
        double timeSec = 0.75 + 0.5 * 0.05;
        double eff = dynTime.effectiveTimeSec(timeSec);
        RigPose expectedDyn = BlockbenchAnimator.evaluate(
                dynTime, timeSec, baseCtx.withAnimTime(eff));
        RigPose actualDyn = timePlayer.evaluate(0.5, baseCtx);
        assertPoseBitIdentical("anim_time bound to clip effective time", expectedDyn, actualDyn);

        BlockbenchAnimation molang = clip("molangPose");
        RigAnimPlayer varPlayer = singleLayerPlayer();
        varPlayer.play("base", molang, 0.0);
        varPlayer.advanceTicks(4);
        MolangContext withGain = MolangContext.builder().var("v.gain", 2.0).build();
        RigPose varPose = varPlayer.evaluate(0.0, withGain);
        assertEquals(-StrictMath.toRadians(20.0), varPose.erx("arm"), EPS);
    }

    @Test
    void crossfadeInterpolatesLinearAndSmoothstepCurves() {
        BlockbenchAnimation a = clip("poseA");
        BlockbenchAnimation b = clip("poseB");
        double from = StrictMath.toRadians(10.0);
        double to = StrictMath.toRadians(90.0);
        double delta = to - from;

        for (RigAnimLayer.TransitionCurve curve
                : new RigAnimLayer.TransitionCurve[] {
                    RigAnimLayer.TransitionCurve.LINEAR,
                    RigAnimLayer.TransitionCurve.SMOOTHSTEP
                }) {
            RigAnimPlayer player = singleLayerPlayer();
            player.play("base", a, 0.0);
            player.play("base", b, 1.0, curve, true);

            RigPose start = player.evaluate(0.0, MolangContext.ZERO);
            assertEquals(from + delta * curve.apply(0.0), start.erz("arm"), EPS, curve + " t=0");

            player.advanceTicks(5); // 0.25 s
            RigPose quarter = player.evaluate(0.0, MolangContext.ZERO);
            assertEquals(
                    from + delta * curve.apply(0.25),
                    quarter.erz("arm"),
                    EPS,
                    curve + " t=0.25");

            player.advanceTicks(5); // 0.5 s
            RigPose half = player.evaluate(0.0, MolangContext.ZERO);
            assertEquals(
                    from + delta * curve.apply(0.5),
                    half.erz("arm"),
                    EPS,
                    curve + " t=0.5");

            player.advanceTicks(10); // 1.0 s
            RigPose end = player.evaluate(0.0, MolangContext.ZERO);
            assertEquals(to, end.erz("arm"), EPS, curve + " t=1.0");
            assertEquals(to, player.evaluate(0.5, MolangContext.ZERO).erz("arm"), EPS);
        }

        RigAnimPlayer linear = singleLayerPlayer();
        linear.play("base", a, 0.0);
        linear.play("base", b, 1.0);
        linear.advanceTicks(5);
        double expectedPartial = from + delta * (0.25 + 0.5 * 0.05);
        assertEquals(expectedPartial, linear.evaluate(0.5, MolangContext.ZERO).erz("arm"), EPS);
    }

    @Test
    void stopFadesOutToIdentity() {
        BlockbenchAnimation a = clip("poseA");
        RigAnimPlayer player = singleLayerPlayer();
        player.play("base", a, 0.0);
        player.stop("base", 1.0);

        RigPose start = player.evaluate(0.0, MolangContext.ZERO);
        assertEquals(StrictMath.toRadians(10.0), start.erz("arm"), EPS);
        player.advanceTicks(10);
        RigPose half = player.evaluate(0.0, MolangContext.ZERO);
        assertEquals(StrictMath.toRadians(5.0), half.erz("arm"), EPS);
        player.advanceTicks(10);
        RigPose end = player.evaluate(0.0, MolangContext.ZERO);
        assertEquals(0.0, end.erz("arm"), EPS);
        assertFalse(end.hasTransform("arm"));
    }

    @Test
    void interruptDuringTransitionDoesNotDiscontinuouslyJump() {
        BlockbenchAnimation a = clip("poseA");
        BlockbenchAnimation b = clip("poseB");
        BlockbenchAnimation c = clip("poseC");
        RigAnimPlayer player = singleLayerPlayer();
        player.play("base", a, 0.0);
        player.play("base", b, 1.0);
        player.advanceTicks(6); // 0.3 s into transition

        RigPose before = player.evaluate(0.0, MolangContext.ZERO);
        double beforeErz = before.erz("arm");
        assertEquals(StrictMath.toRadians(10.0 + 80.0 * 0.3), beforeErz, EPS);

        player.play("base", c, 1.0);
        RigPose after = player.evaluate(0.0, MolangContext.ZERO);
        double afterErz = after.erz("arm");
        assertEquals(beforeErz, afterErz, 1e-9);
        assertTrue(StrictMath.abs(beforeErz - afterErz) < 1e-9);

        player.advanceTicks(10); // 0.5 s into new transition
        RigPose mid = player.evaluate(0.0, MolangContext.ZERO);
        double target = StrictMath.toRadians(45.0);
        assertEquals(beforeErz + (target - beforeErz) * 0.5, mid.erz("arm"), EPS);
    }

    @Test
    void shortestAngleCrossesPiWhileLinearTakesLongPath() {
        BlockbenchAnimation plus170 = clip("deg170");
        BlockbenchAnimation minus170 = clip("degNeg170");

        RigAnimPlayer shortest = singleLayerPlayer();
        shortest.play("base", plus170, 0.0);
        shortest.play("base", minus170, 1.0, RigAnimLayer.TransitionCurve.LINEAR, true);
        shortest.advanceTicks(10); // alpha 0.5
        RigPose shortestMid = shortest.evaluate(0.0, MolangContext.ZERO);
        assertEquals(StrictMath.PI, shortestMid.erz("arm"), 1e-9);
        shortest.advanceTicks(10);
        assertEquals(StrictMath.toRadians(-170.0), shortest.evaluate(0.0, MolangContext.ZERO).erz("arm"), EPS);

        RigAnimPlayer linear = singleLayerPlayer();
        linear.play("base", plus170, 0.0);
        linear.play("base", minus170, 1.0, RigAnimLayer.TransitionCurve.LINEAR, false);
        linear.advanceTicks(10);
        RigPose longMid = linear.evaluate(0.0, MolangContext.ZERO);
        assertEquals(0.0, longMid.erz("arm"), EPS);
        linear.advanceTicks(10);
        assertEquals(StrictMath.toRadians(-170.0), linear.evaluate(0.0, MolangContext.ZERO).erz("arm"), EPS);
    }

    @Test
    void overrideAndAdditiveLayersComposeInRegistrationOrder() {
        RigAnimPlayer player = new RigAnimPlayer();
        player.addLayer("base", RigAnimLayer.BlendMode.OVERRIDE, PartMask.ALL);
        player.addLayer("upper", RigAnimLayer.BlendMode.OVERRIDE, PartMask.only("arm"));
        player.addLayer("add", RigAnimLayer.BlendMode.ADDITIVE, PartMask.only("arm"));

        player.play("base", clip("basePose"), 0.0);
        player.play("upper", clip("upperPose"), 0.0);
        player.play("add", clip("addPose"), 0.0);
        player.setWeight("add", 0.5);

        RigPose pose = player.evaluate(0.0, MolangContext.ZERO);
        assertEquals(StrictMath.toRadians(90.0), pose.erz("leg"), EPS);
        assertEquals(0.0, pose.tx("leg"), EPS);

        assertEquals(
                StrictMath.toRadians(50.0) + 0.5 * StrictMath.toRadians(20.0),
                pose.erz("arm"),
                EPS);
        assertEquals(-0.5, pose.tx("arm"), EPS);
        assertEquals(3.0, pose.sx("arm"), EPS);
        assertEquals(1.0, pose.sy("arm"), EPS);

        player.setWeight("add", 0.0);
        RigPose noAdd = player.evaluate(0.0, MolangContext.ZERO);
        assertEquals(StrictMath.toRadians(50.0), noAdd.erz("arm"), EPS);
        assertEquals(0.0, noAdd.tx("arm"), EPS);
        assertEquals(2.0, noAdd.sx("arm"), EPS);
    }

    @Test
    void rigidDefMaskResolvesSubtreeOwners() {
        VoxelRigDef rig = VoxelRigDef.builder()
                .part("body", 0.0, 0.0, 0.0)
                .child("body", "arm", 0.0, 0.5, 0.0)
                .ownedChild("arm", "arm$cube$0", "arm", 0.0, 0.5, 0.0, 0.0, 0.0, 0.0)
                .build();
        RigAnimPlayer player = new RigAnimPlayer(rig);
        player.addLayer("base", RigAnimLayer.BlendMode.OVERRIDE, PartMask.ALL);
        player.addLayer(
                "armOnly",
                RigAnimLayer.BlendMode.OVERRIDE,
                PartMask.subtree(rig, "arm"));
        player.play("base", clip("basePose"), 0.0);
        player.play("armOnly", clip("upperPose"), 0.0);
        RigPose pose = player.evaluate(0.0, MolangContext.ZERO);
        assertEquals(StrictMath.toRadians(90.0), pose.erz("leg"), EPS);
        assertEquals(StrictMath.toRadians(50.0), pose.erz("arm"), EPS);
    }

    @Test
    void poseModifierAppliesOnceAtFinalStageEvenDuringTransition() {
        RigAnimPlayer player = singleLayerPlayer();
        player.play("base", clip("poseA"), 0.0);
        player.play("base", clip("poseB"), 1.0);
        player.advanceTicks(10); // alpha 0.5

        AtomicInteger calls = new AtomicInteger();
        PoseModifier modifier = (builder, context, elapsedSec) -> {
            calls.incrementAndGet();
            builder.addEulerXYZ("arm", 0.25, 0.0, 0.0);
        };
        player.addModifier(modifier);

        RigPose pose = player.evaluate(0.0, MolangContext.ZERO);
        assertEquals(1, calls.get());
        assertEquals(StrictMath.toRadians(50.0), pose.erz("arm"), EPS);
        assertEquals(0.25, pose.erx("arm"), EPS);

        player.evaluate(0.5, MolangContext.ZERO);
        assertEquals(2, calls.get());

        player.clearModifiers();
        RigPose unmodified = player.evaluate(0.0, MolangContext.ZERO);
        assertEquals(0.0, unmodified.erx("arm"), EPS);
    }

    @Test
    void evaluateIsPureAndDoesNotAdvanceInternalTime() {
        BlockbenchAnimation move = clip("moveClip");
        RigAnimPlayer player = singleLayerPlayer();
        player.play("base", move, 0.0);
        player.advanceTicks(7);
        player.play("base", clip("poseB"), 0.5);
        player.advanceTicks(3);

        double totalBefore = player.totalElapsedSeconds();
        RigAnimPlayer.StateSnapshot snapBefore = player.snapshotState();

        RigPose p0 = player.evaluate(0.0, MolangContext.ZERO);
        RigPose p1 = player.evaluate(0.5, MolangContext.ZERO);
        RigPose p2 = player.evaluate(0.0, MolangContext.ZERO);

        assertEquals(totalBefore, player.totalElapsedSeconds(), 0.0);
        assertPoseBitIdentical("repeated evaluate(0)", p0, p2);
        assertNotNull(p1);

        RigAnimPlayer.StateSnapshot snapAfter = player.snapshotState();
        assertEquals(snapBefore.totalMicros(), snapAfter.totalMicros());
        assertEquals(snapBefore.layers().size(), snapAfter.layers().size());
        for (int i = 0; i < snapBefore.layers().size(); i++) {
            RigAnimLayer.LayerSnapshot b = snapBefore.layers().get(i);
            RigAnimLayer.LayerSnapshot a = snapAfter.layers().get(i);
            assertEquals(b.name(), a.name());
            assertEquals(b.clipName(), a.clipName());
            assertEquals(b.elapsedMicros(), a.elapsedMicros());
            assertEquals(b.weight(), a.weight(), 0.0);
            assertEquals(b.speed(), a.speed(), 0.0);
            assertEquals(b.paused(), a.paused());
            assertEquals(b.transitionDurationMicros(), a.transitionDurationMicros());
            assertEquals(b.transitionElapsedMicros(), a.transitionElapsedMicros());
            assertEquals(b.fromPose(), a.fromPose());
        }

        player.advanceTicks(1);
        assertTrue(player.totalElapsedSeconds() > totalBefore);
        assertEquals(0.05, player.totalElapsedSeconds() - totalBefore, 1e-12);
    }

    @Test
    void twoPlayersAndSnapshotRestoreProduceBitIdenticalPoses() {
        BlockbenchAnimationSet set = clips();
        RigAnimPlayer server = new RigAnimPlayer();
        RigAnimPlayer client = new RigAnimPlayer();
        for (RigAnimPlayer p : new RigAnimPlayer[] {server, client}) {
            p.addLayer("base", RigAnimLayer.BlendMode.OVERRIDE, PartMask.ALL);
            p.addLayer("upper", RigAnimLayer.BlendMode.OVERRIDE, PartMask.only("arm"));
        }
        BlockbenchAnimation move = set.requireClip("moveClip");
        BlockbenchAnimation poseB = set.requireClip("poseB");

        for (RigAnimPlayer p : new RigAnimPlayer[] {server, client}) {
            p.play("base", move, 0.0);
            p.setSpeed("base", 1.25);
            p.advanceTicks(3);
            p.play("upper", poseB, 0.3);
            p.setWeight("upper", 0.6);
            p.advanceTicks(2); // 0.1 s: mid-transition at snapshot time
            p.advanceSeconds(0.033);
        }

        RigPose serverPose = server.evaluate(0.4, MolangContext.ZERO);
        RigPose clientPose = client.evaluate(0.4, MolangContext.ZERO);
        assertPoseBitIdentical("independent players", serverPose, clientPose);

        RigAnimPlayer.StateSnapshot snapshot = server.snapshotState();
        RigAnimLayer.LayerSnapshot upperSnapshot = snapshot.layers().get(1);
        assertNotNull(upperSnapshot.fromPose(), "snapshot must capture an active transition");
        assertTrue(upperSnapshot.transitionElapsedMicros() < upperSnapshot.transitionDurationMicros());
        RigAnimPlayer restored = new RigAnimPlayer();
        restored.restoreState(snapshot, set);
        RigPose restoredPose = restored.evaluate(0.4, MolangContext.ZERO);
        assertPoseBitIdentical("snapshot restore", serverPose, restoredPose);

        server.advanceTicks(5);
        restored.advanceTicks(5);
        assertPoseBitIdentical(
                "post-restore advance",
                server.evaluate(0.75, MolangContext.ZERO),
                restored.evaluate(0.75, MolangContext.ZERO));
        assertEquals(server.totalElapsedSeconds(), restored.totalElapsedSeconds(), 0.0);
        assertTrue(restored.hasLayer("base"));
        assertTrue(restored.hasLayer("upper"));
        assertEquals(2, restored.layerNames().size());
    }

    private static void assertPoseBitIdentical(
            String context, RigPose expected, RigPose actual) {
        assertEquals(expected.partNames(), actual.partNames(), context + " partNames");
        assertEquals(
                expected.hiddenSelfParts(), actual.hiddenSelfParts(), context + " hiddenSelf");
        assertEquals(
                expected.hiddenSubtreeParts(),
                actual.hiddenSubtreeParts(),
                context + " hiddenSubtree");
        Set<String> names = new HashSet<>(expected.partNames());
        names.addAll(actual.partNames());
        for (String name : names) {
            assertBits(context + " " + name + " qx", expected.qx(name), actual.qx(name));
            assertBits(context + " " + name + " qy", expected.qy(name), actual.qy(name));
            assertBits(context + " " + name + " qz", expected.qz(name), actual.qz(name));
            assertBits(context + " " + name + " qw", expected.qw(name), actual.qw(name));
            assertBits(context + " " + name + " erx", expected.erx(name), actual.erx(name));
            assertBits(context + " " + name + " ery", expected.ery(name), actual.ery(name));
            assertBits(context + " " + name + " erz", expected.erz(name), actual.erz(name));
            assertBits(context + " " + name + " tx", expected.tx(name), actual.tx(name));
            assertBits(context + " " + name + " ty", expected.ty(name), actual.ty(name));
            assertBits(context + " " + name + " tz", expected.tz(name), actual.tz(name));
            assertBits(context + " " + name + " sx", expected.sx(name), actual.sx(name));
            assertBits(context + " " + name + " sy", expected.sy(name), actual.sy(name));
            assertBits(context + " " + name + " sz", expected.sz(name), actual.sz(name));
        }
    }

    private static void assertBits(String message, double expected, double actual) {
        assertEquals(
                Double.doubleToLongBits(expected),
                Double.doubleToLongBits(actual),
                message);
    }
}
