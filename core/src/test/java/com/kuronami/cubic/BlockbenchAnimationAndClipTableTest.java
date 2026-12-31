package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.collision.TranslatingCollider;
import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.model.BlockbenchAnimation;
import com.kuronami.cubic.api.model.BlockbenchAnimationSet;
import com.kuronami.cubic.api.model.BlockbenchAnimator;
import com.kuronami.cubic.api.model.BlockbenchGeometry;
import com.kuronami.cubic.api.model.BlockbenchLoader;
import com.kuronami.cubic.api.model.CollisionClipTable;
import com.kuronami.cubic.api.model.LoopMode;
import com.kuronami.cubic.api.model.ModelPlacement;
import com.kuronami.cubic.api.model.MolangContext;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.internal.model.EasingFunctions;
import com.kuronami.cubic.internal.model.MolangParser;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Verifies GeckoLib 4.8.4 easing curves (including custom elastic/bounce/step + Catmull-Rom),
 * degree-mode StrictMath Molang parser & safety budget, unsorted/pre-post/length=0 animation clips,
 * multi-layer weighted blending, and CollisionClipTable deduplication, sweptBlocks, and
 * pure-translation TranslatingCollider bridging.
 */
final class BlockbenchAnimationAndClipTableTest {

    private static final double EPS = 1e-9;

    @Test
    void geckoLib484EasingFunctionsMatchExactFormulas() {
        // Endpoints for all standard curves
        for (EasingFunctions.Kind kind : EasingFunctions.Kind.values()) {
            if (kind == EasingFunctions.Kind.CATMULLROM || kind == EasingFunctions.Kind.STEP) {
                continue;
            }
            assertEquals(0.0, EasingFunctions.ease(kind, 0.0, null), 1e-3, kind + " at t=0");
            assertEquals(1.0, EasingFunctions.ease(kind, 1.0, null), 1e-3, kind + " at t=1");
        }

        // GeckoLib custom elastic(b): 1 - cos(t*pi/2)^3 * cos(t*b*pi)
        double t = 0.4;
        double b = 2.0;
        double expectedElastic = 1.0 - Math.pow(Math.cos(t * Math.PI * 0.5), 3.0) * Math.cos(t * b * Math.PI);
        assertEquals(expectedElastic, EasingFunctions.ease(EasingFunctions.Kind.EASE_IN_ELASTIC, t, b), EPS);

        // GeckoLib custom bounce(0.5): 4-parabola minimum
        double tB = 0.6;
        double expectedBounce = Math.min(
                Math.min((121.0 / 16.0) * tB * tB, (121.0 / 4.0) * 0.5 * Math.pow(tB - 6.0 / 11.0, 2) + 0.5),
                Math.min(121.0 * 0.25 * Math.pow(tB - 9.0 / 11.0, 2) + 0.75,
                        484.0 * 0.125 * Math.pow(tB - 10.5 / 11.0, 2) + 0.875));
        assertEquals(expectedBounce, EasingFunctions.ease(EasingFunctions.Kind.EASE_IN_BOUNCE, tB, 0.5), EPS);

        // GeckoLib STEP = easeIn(step(n))
        assertEquals(0.0, EasingFunctions.ease(EasingFunctions.Kind.STEP, 0.1, 4.0), EPS);
        assertEquals(0.25, EasingFunctions.ease(EasingFunctions.Kind.STEP, 0.3, 4.0), EPS);
        assertEquals(0.50, EasingFunctions.ease(EasingFunctions.Kind.STEP, 0.6, 4.0), EPS);
        assertEquals(0.75, EasingFunctions.ease(EasingFunctions.Kind.STEP, 0.99, 4.0), EPS);

        // Catmull-Rom passes strictly through p1 at t=0 and p2 at t=1
        assertEquals(10.0, EasingFunctions.catmullRom(0.0, 0.0, 10.0, 30.0, 20.0), EPS);
        assertEquals(30.0, EasingFunctions.catmullRom(1.0, 0.0, 10.0, 30.0, 20.0), EPS);

        // GeckoLib 4.8.4 bytecode parity at midpoint t=0.5: easeInQuint uses pow(4), out/inOut use pow(5)
        assertEquals(0.0625, EasingFunctions.ease(EasingFunctions.Kind.EASE_IN_QUINT, 0.5, null), EPS);
        assertEquals(1.0 - 0.03125, EasingFunctions.ease(EasingFunctions.Kind.EASE_OUT_QUINT, 0.5, null), EPS);
        assertEquals(0.5, EasingFunctions.ease(EasingFunctions.Kind.EASE_IN_OUT_QUINT, 0.5, null), EPS);
    }

    @Test
    void molangParserSupportsDegreeTrig24MathFuncsStatementsAndSafetyLimits() {
        MolangContext ctx = MolangContext.builder()
                .animTime(0.5)
                .var("v.speed", 4.0)
                .var("q.life_time", 2.0)
                .build();

        assertEquals(1.0, eval("math.sin(90)", ctx), EPS);
        assertEquals(-1.0, eval("math.cos(180)", ctx), EPS);
        assertEquals(1.0, eval("math.tan(45)", ctx), 1e-9);
        assertEquals(90.0, eval("math.asin(1)", ctx), EPS);
        assertEquals(0.0, eval("math.acos(1)", ctx), EPS);
        assertEquals(45.0, eval("math.atan(1)", ctx), EPS);
        assertEquals(45.0, eval("math.atan2(1, 1)", ctx), EPS);
        assertEquals(5.0, eval("math.abs(-5)", ctx), EPS);
        assertEquals(3.0, eval("math.ceil(2.1)", ctx), EPS);
        assertEquals(2.0, eval("math.floor(2.9)", ctx), EPS);
        assertEquals(2.0, eval("math.trunc(-2.9) * -1", ctx), EPS);
        assertEquals(4.0, eval("math.round(3.6)", ctx), EPS);
        assertEquals(5.0, eval("math.clamp(10, 0, 5)", ctx), EPS);
        assertEquals(8.0, eval("math.pow(2, 3)", ctx), EPS);
        assertEquals(3.0, eval("math.sqrt(9)", ctx), EPS);
        assertEquals(0.0, eval("math.sqrt(-9)", ctx), EPS); // NaN-safe
        assertEquals(0.0, eval("10 / 0", ctx), EPS); // Div-by-zero safe
        assertEquals(1.0, eval("math.mod(7, 3)", ctx), EPS);
        assertEquals(0.5, eval("math.hermite_blend(0.5)", ctx), EPS);
        assertEquals(15.0, eval("math.lerp(10, 20, 0.5)", ctx), EPS);
        assertEquals(360.0, eval("math.lerp_rotate(350, 10, 0.5)", ctx), EPS);
        assertEquals(-10.0, eval("math.min_angle(350)", ctx), EPS);
        assertEquals(Math.PI, eval("math.pi", ctx), EPS);
        assertEquals(Math.E, eval("math.exp(1)", ctx), 1e-12);
        assertEquals(1.0, eval("math.ln(math.exp(1))", ctx), 1e-12);

        // Multi-statement with temp variable + return + ternary + query/variable
        assertEquals(
                14.0,
                eval("t.a = q.anim_time * 4; t.b = v.speed > 2 ? 12 : 0; return t.a + t.b;", ctx),
                EPS);

        // Non-deterministic functions produce deterministic fallback + warning
        MolangParser.ParseResult rand = MolangParser.parse("math.random(2, 8)");
        assertFalse(rand.warnings().isEmpty());
        assertEquals(5.0, rand.expr().evaluate(ctx::resolve), EPS);
    }

    @Test
    void unsortedKeyframesPrePostDiscontinuityAndZeroLengthClipAreSafe() {
        String animJson = """
                {
                  "format_version": "1.8.0",
                  "animations": {
                    "unsorted_and_prepost": {
                      "loop": false,
                      "animation_length": 2.0,
                      "bones": {
                        "arm": {
                          "rotation": {
                            "2.0": [0, 0, 180],
                            "0.0": [0, 0, 0],
                            "1.0": { "pre": [0, 0, 90], "post": [0, 0, -90] }
                          }
                        }
                      }
                    },
                    "static_pose": {
                      "loop": true,
                      "bones": {
                        "arm": {
                          "rotation": [0, 45, 0]
                        }
                      }
                    }
                  }
                }
                """;
        BlockbenchAnimationSet set = BlockbenchLoader.parseAnimations(animJson);

        // Unsorted + pre/post discontinuity
        BlockbenchAnimation clip = set.requireClip("unsorted_and_prepost");
        RigPose beforeJump = BlockbenchAnimator.evaluate(clip, 0.999);
        RigPose atJump = BlockbenchAnimator.evaluate(clip, 1.0);
        assertEquals(Math.toRadians(90.0), beforeJump.erz("arm"), 1e-4);
        assertEquals(Math.toRadians(-90.0), atJump.erz("arm"), 1e-4);

        // Static pose (lengthSec == 0.0, loop == true): zero NaN on any timestamp!
        BlockbenchAnimation staticPose = set.requireClip("static_pose");
        assertEquals(0.0, staticPose.lengthSec(), EPS);
        assertEquals(LoopMode.LOOP, staticPose.loopMode());
        RigPose p0 = BlockbenchAnimator.evaluate(staticPose, 12.345);
        assertTrue(Double.isFinite(p0.ery("arm")));
        assertEquals(-Math.toRadians(45.0), p0.ery("arm"), EPS);

        // Multi-layer weighted blend
        RigPose blended = BlockbenchAnimator.evaluateWeighted(List.of(
                BlockbenchAnimator.Layer.of(staticPose, 0.0, 0.5),
                BlockbenchAnimator.Layer.of(clip, 2.0, 0.5)));
        assertEquals(-Math.toRadians(22.5), blended.ery("arm"), EPS);
        assertEquals(Math.toRadians(90.0), blended.erz("arm"), EPS);
    }

    @Test
    void collisionClipTableDeduplicatesSweepsBlocksAndBridgesPureTranslationWithPlacement() {
        // Sliding drawer moving 16px = 1.0 block along Bedrock -Z (so MC -Z when BLOCK_NORTH,
        // and MC +X when BLOCK_EAST!)
        String geoJson = """
                {
                  "format_version": "1.12.0",
                  "minecraft:geometry": [{
                    "description": { "identifier": "geometry.drawer", "texture_width": 32, "texture_height": 32 },
                    "bones": [{
                      "name": "drawer",
                      "cubes": [{ "origin": [-4, 0, -4], "size": [8, 8, 8], "uv": [0, 0] }]
                    }]
                  }]
                }
                """;
        String animJson = """
                {
                  "format_version": "1.8.0",
                  "animations": {
                    "slide_hold": {
                      "loop": "hold_on_last_frame",
                      "animation_length": 2.0,
                      "bones": {
                        "drawer": {
                          "position": {
                            "0.0": [0, 0, 0],
                            "1.0": [0, 0, -16],
                            "2.0": [0, 0, -16]
                          }
                        }
                      }
                    }
                  }
                }
                """;

        BlockbenchGeometry geo = BlockbenchLoader.parseGeometry(geoJson);
        BlockbenchAnimation clip = BlockbenchLoader.parseAnimations(animJson).requireClip("slide_hold");
        assertTrue(clip.isPureTranslation());

        GridBaker baker = new GridBaker();
        CollisionClipTable tableEast = CollisionClipTable.bake(
                geo, clip, GridSpec.SUB_16, ModelPlacement.BLOCK_EAST, 20, baker);

        // 2.0s at 20 Hz hold_on_last_frame -> 41 samples, but second half (t in [1..2]) is stationary!
        assertEquals(41, tableEast.sampleCount());
        assertTrue(
                tableEast.uniqueColliderCount() < tableEast.sampleCount() - 15,
                "Stationary hold frames must deduplicate: unique=" + tableEast.uniqueColliderCount());

        // Exact same reference returned on stationary hold frames (zero allocation O(1) lookup)
        assertSame(tableEast.colliderAt(1.0), tableEast.colliderAt(1.5));
        assertSame(tableEast.colliderAt(1.0), tableEast.colliderAt(2.0));
        assertNotSame(tableEast.colliderAt(0.0), tableEast.colliderAt(1.0));

        // BLOCK_EAST rotates Bedrock -Z (North) to World +X (East), so sweptBlocks includes (0,0,0) and (1,0,0)!
        assertTrue(tableEast.sweptBlocks().contains(new CollisionClipTable.BlockCoord(0, 0, 0)));
        assertTrue(tableEast.sweptBlocks().contains(new CollisionClipTable.BlockCoord(1, 0, 0)));

        // Pure-translation TranslatingCollider bridge matches full baked collider bit-for-bit!
        assertTrue(tableEast.isPureTranslation());
        TranslatingCollider tc = tableEast.createTranslatingCollider(baker);
        double[] offset = new double[3];
        tableEast.translationAt(1.0, offset);
        assertEquals(1.0, offset[0], 1e-9, "BLOCK_EAST must map -Z translation to +X");
        assertEquals(0.0, offset[1], 1e-9);
        assertEquals(0.0, offset[2], 1e-9);

        tableEast.updateTranslatingCollider(tc, 1.0);
        assertEquals(tableEast.colliderAt(1.0).geometryHash(), tc.currentCollider().geometryHash());
        assertEquals(tableEast.colliderAt(1.0).bounds(), tc.currentCollider().bounds());
    }

    @Test
    void nonPureTranslationClipRejectsCreateTranslatingCollider() {
        String geoJson = """
                {
                  "format_version": "1.12.0",
                  "minecraft:geometry": [{
                    "description": { "identifier": "geometry.rot", "texture_width": 16, "texture_height": 16 },
                    "bones": [{
                      "name": "arm",
                      "cubes": [{ "origin": [-2, 0, -2], "size": [4, 8, 4], "uv": [0, 0] }]
                    }]
                  }]
                }
                """;
        String animJson = """
                {
                  "format_version": "1.8.0",
                  "animations": {
                    "spin": {
                      "loop": true,
                      "animation_length": 1.0,
                      "bones": {
                        "arm": {
                          "rotation": { "0.0": [0, 0, 0], "1.0": [0, 90, 0] }
                        }
                      }
                    }
                  }
                }
                """;
        BlockbenchGeometry geo = BlockbenchLoader.parseGeometry(geoJson);
        BlockbenchAnimation clip = BlockbenchLoader.parseAnimations(animJson).requireClip("spin");
        assertFalse(clip.isPureTranslation());

        GridBaker baker = new GridBaker();
        CollisionClipTable table = CollisionClipTable.bake(
                geo, clip, GridSpec.SUB_8, ModelPlacement.BLOCK_NORTH, 10, baker);
        assertFalse(table.isPureTranslation());
        assertThrows(IllegalStateException.class, () -> table.createTranslatingCollider(baker));

        // Regression (R1): Catmull-Rom destination-only rule matches GeckoLib 4.8.4 (A=catmullrom -> B=linear stays linear)
        String lerpTestJson = """
                {
                  "format_version": "1.8.0",
                  "animations": {
                    "dest_only": {
                      "loop": false,
                      "animation_length": 2.0,
                      "bones": {
                        "arm": {
                          "position": {
                            "0.0": { "post": [0, 0, 0], "lerp_mode": "catmullrom" },
                            "1.0": [0, 16, 0],
                            "2.0": [0, 0, 0]
                          }
                        }
                      }
                    },
                    "extreme_len": {
                      "loop": false,
                      "animation_length": 1e18,
                      "bones": {
                        "arm": { "position": [0, 0, 0] }
                      }
                    }
                  }
                }
                """;
        BlockbenchAnimationSet r1Set = BlockbenchLoader.parseAnimations(lerpTestJson);
        BlockbenchAnimation destOnly = r1Set.requireClip("dest_only");
        // At t=0.5 between 0 and 16 with destination=LINEAR, exact midpoint is 8/16 = 0.5 (not Catmull-Rom overshoot 0.625)
        assertEquals(0.5, BlockbenchAnimator.evaluate(destOnly, 0.5).ty("arm"), EPS);

        // Regression (R1): Extreme animation_length rejects cleanly before long overflow
        BlockbenchAnimation extreme = r1Set.requireClip("extreme_len");
        assertThrows(IllegalArgumentException.class, () ->
                CollisionClipTable.bake(geo, extreme, GridSpec.SUB_8, ModelPlacement.BLOCK_NORTH, 20, baker));
    }

    private static double eval(String expr, MolangContext ctx) {
        return MolangParser.parse(expr).expr().evaluate(ctx::resolve);
    }
}
