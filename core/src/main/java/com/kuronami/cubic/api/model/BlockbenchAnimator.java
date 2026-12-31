package com.kuronami.cubic.api.model;

import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.internal.RigRasterizer;
import com.kuronami.cubic.internal.model.EasingFunctions;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.ToDoubleFunction;

/**
 * Deterministic evaluator converting {@link BlockbenchAnimation} clips and {@link MolangContext}
 * state into {@link RigPose} instances (additive Euler deltas, translations, and local scales).
 *
 * <p>Rotation channels are interpolated in degree space first (linear, easing, or Catmull-Rom)
 * before converting in a single step to {@code (-toRadians(rx), -toRadians(ry), +toRadians(rz))}
 * for {@link RigPose.Builder#addEulerXYZ}.
 */
public final class BlockbenchAnimator {
    private static final double INV_16 = 1.0 / 16.0;

    /**
     * Weighted playback layer for multi-clip pose blending.
     */
    public record Layer(
            BlockbenchAnimation clip,
            double timeSec,
            double weight,
            MolangContext context) {
        public Layer {
            Objects.requireNonNull(clip, "clip");
            if (!Double.isFinite(timeSec)) {
                throw new IllegalArgumentException("timeSec must be finite: " + timeSec);
            }
            if (!Double.isFinite(weight)) {
                throw new IllegalArgumentException("weight must be finite: " + weight);
            }
        }

        public static Layer of(BlockbenchAnimation clip, double timeSec, double weight) {
            return new Layer(clip, timeSec, weight, null);
        }

        public static Layer of(
                BlockbenchAnimation clip, double timeSec, double weight, MolangContext context) {
            return new Layer(clip, timeSec, weight, context);
        }
    }

    private BlockbenchAnimator() {
    }

    /**
     * Returns the neutral rest pose ({@link RigPose#IDENTITY}).
     */
    public static RigPose restPose() {
        return RigPose.IDENTITY;
    }

    /**
     * Evaluates a single clip at {@code timeSec} using a default {@link MolangContext} bound to
     * the clip's effective playback time.
     */
    public static RigPose evaluate(BlockbenchAnimation clip, double timeSec) {
        Objects.requireNonNull(clip, "clip");
        double eff = clip.effectiveTimeSec(timeSec);
        return evaluate(clip, timeSec, MolangContext.ofAnimTime(eff));
    }

    /**
     * Evaluates a single clip at {@code timeSec} with an explicit {@link MolangContext}.
     */
    public static RigPose evaluate(BlockbenchAnimation clip, double timeSec, MolangContext context) {
        Objects.requireNonNull(clip, "clip");
        double eff = clip.effectiveTimeSec(timeSec);
        MolangContext ctx = context != null ? context : MolangContext.ofAnimTime(eff);
        ToDoubleFunction<String> resolver = ctx::resolve;

        Map<String, BlockbenchAnimation.BoneTrack> tracks = clip.tracks();
        if (tracks.isEmpty()) {
            return RigPose.IDENTITY;
        }

        RigPose.Builder pb = RigPose.builder();
        double[] tmp = new double[3];
        boolean anyApplied = false;

        for (BlockbenchAnimation.BoneTrack track : tracks.values()) {
            String bone = track.boneName;
            if (!track.rotation.isEmpty()) {
                sampleChannel(track.rotation, eff, resolver, 0.0, tmp);
                double erx = -StrictMath.toRadians(tmp[0]);
                double ery = -StrictMath.toRadians(tmp[1]);
                double erz = StrictMath.toRadians(tmp[2]);
                if (erx != 0.0 || ery != 0.0 || erz != 0.0) {
                    pb.addEulerXYZ(bone, erx, ery, erz);
                    anyApplied = true;
                }
            }
            if (!track.position.isEmpty()) {
                sampleChannel(track.position, eff, resolver, 0.0, tmp);
                double tx = -tmp[0] * INV_16;
                double ty = tmp[1] * INV_16;
                double tz = tmp[2] * INV_16;
                if (tx != 0.0 || ty != 0.0 || tz != 0.0) {
                    pb.translate(bone, tx, ty, tz);
                    anyApplied = true;
                }
            }
            if (!track.scale.isEmpty()) {
                sampleChannel(track.scale, eff, resolver, 1.0, tmp);
                if (tmp[0] != 1.0 || tmp[1] != 1.0 || tmp[2] != 1.0) {
                    pb.scale(bone, tmp[0], tmp[1], tmp[2]);
                    anyApplied = true;
                }
            }
        }
        return anyApplied ? pb.build() : RigPose.IDENTITY;
    }

    /**
     * Evaluates and blends multiple animation layers linearly by weight:
     * Euler deltas and translations sum linearly ({@code sum(w * delta)}), while scales blend
     * around {@code 1.0} ({@code 1.0 + sum(w * (s - 1.0))}).
     */
    public static RigPose evaluateWeighted(List<Layer> layers) {
        Objects.requireNonNull(layers, "layers");
        if (layers.isEmpty()) {
            return RigPose.IDENTITY;
        }

        final class Accum {
            double erx, ery, erz;
            double tx, ty, tz;
            double dsx, dsy, dsz;
            boolean hasRot, hasPos, hasScale;
        }

        Map<String, Accum> blended = new LinkedHashMap<>();
        double[] tmp = new double[3];

        for (Layer layer : layers) {
            Objects.requireNonNull(layer, "layer");
            double w = layer.weight();
            if (w == 0.0) {
                continue;
            }
            BlockbenchAnimation clip = layer.clip();
            double eff = clip.effectiveTimeSec(layer.timeSec());
            MolangContext ctx = layer.context() != null ? layer.context() : MolangContext.ofAnimTime(eff);
            ToDoubleFunction<String> resolver = ctx::resolve;

            for (BlockbenchAnimation.BoneTrack track : clip.tracks().values()) {
                Accum acc = blended.computeIfAbsent(track.boneName, k -> new Accum());
                if (!track.rotation.isEmpty()) {
                    sampleChannel(track.rotation, eff, resolver, 0.0, tmp);
                    acc.erx += w * (-StrictMath.toRadians(tmp[0]));
                    acc.ery += w * (-StrictMath.toRadians(tmp[1]));
                    acc.erz += w * StrictMath.toRadians(tmp[2]);
                    acc.hasRot = true;
                }
                if (!track.position.isEmpty()) {
                    sampleChannel(track.position, eff, resolver, 0.0, tmp);
                    acc.tx += w * (-tmp[0] * INV_16);
                    acc.ty += w * (tmp[1] * INV_16);
                    acc.tz += w * (tmp[2] * INV_16);
                    acc.hasPos = true;
                }
                if (!track.scale.isEmpty()) {
                    sampleChannel(track.scale, eff, resolver, 1.0, tmp);
                    acc.dsx += w * (tmp[0] - 1.0);
                    acc.dsy += w * (tmp[1] - 1.0);
                    acc.dsz += w * (tmp[2] - 1.0);
                    acc.hasScale = true;
                }
            }
        }

        if (blended.isEmpty()) {
            return RigPose.IDENTITY;
        }

        RigPose.Builder pb = RigPose.builder();
        boolean any = false;
        for (Map.Entry<String, Accum> e : blended.entrySet()) {
            String bone = e.getKey();
            Accum acc = e.getValue();
            if (acc.hasRot && (acc.erx != 0.0 || acc.ery != 0.0 || acc.erz != 0.0)) {
                pb.addEulerXYZ(bone, acc.erx, acc.ery, acc.erz);
                any = true;
            }
            if (acc.hasPos && (acc.tx != 0.0 || acc.ty != 0.0 || acc.tz != 0.0)) {
                pb.translate(bone, acc.tx, acc.ty, acc.tz);
                any = true;
            }
            if (acc.hasScale) {
                double sx = 1.0 + acc.dsx;
                double sy = 1.0 + acc.dsy;
                double sz = 1.0 + acc.dsz;
                if (sx != 1.0 || sy != 1.0 || sz != 1.0) {
                    pb.scale(bone, sx, sy, sz);
                    any = true;
                }
            }
        }
        return any ? pb.build() : RigPose.IDENTITY;
    }

    /**
     * Extracts the pure block-unit translation delta {@code (dx, dy, dz)} of a pure-translation
     * clip at {@code timeSec} in unrotated model space ({@link ModelPlacement#ENTITY_ORIGIN}).
     */
    public static double[] extractTranslation(
            BlockbenchAnimation clip, double timeSec, MolangContext context) {
        return extractTranslation(clip, timeSec, context, ModelPlacement.ENTITY_ORIGIN);
    }

    /**
     * Extracts the pure block-unit translation delta {@code (dx, dy, dz)} of a pure-translation
     * clip at {@code timeSec}, transformed into world space by {@code placement}'s linear matrix
     * ({@code S * R}).
     */
    public static double[] extractTranslation(
            BlockbenchAnimation clip,
            double timeSec,
            MolangContext context,
            ModelPlacement placement) {
        Objects.requireNonNull(clip, "clip");
        Objects.requireNonNull(placement, "placement");
        if (!clip.isPureTranslation()) {
            throw new IllegalArgumentException(
                    "Animation clip '" + clip.name() + "' is not a pure-translation clip");
        }
        double[] out = new double[3];
        extractPureTranslationLocal(clip, timeSec, context, out);
        if (!placement.isIdentity()) {
            double[] rot = new double[9];
            RigRasterizer.eulerZYXToMat3(placement.rotX(), placement.rotY(), placement.rotZ(), rot);
            double lx = out[0], ly = out[1], lz = out[2];
            out[0] = placement.scaleW() * (rot[0] * lx + rot[1] * ly + rot[2] * lz);
            out[1] = placement.scaleH() * (rot[3] * lx + rot[4] * ly + rot[5] * lz);
            out[2] = placement.scaleW() * (rot[6] * lx + rot[7] * ly + rot[8] * lz);
        }
        return out;
    }

    static void extractPureTranslationLocal(
            BlockbenchAnimation clip, double timeSec, MolangContext context, double[] out3) {
        String bone = clip.pureTranslationBone();
        if (bone == null) {
            out3[0] = 0.0;
            out3[1] = 0.0;
            out3[2] = 0.0;
            return;
        }
        BlockbenchAnimation.BoneTrack track = clip.tracks().get(bone);
        if (track == null || track.position.isEmpty()) {
            out3[0] = 0.0;
            out3[1] = 0.0;
            out3[2] = 0.0;
            return;
        }
        double eff = clip.effectiveTimeSec(timeSec);
        MolangContext ctx = context != null ? context : MolangContext.ofAnimTime(eff);
        sampleChannel(track.position, eff, ctx::resolve, 0.0, out3);
        out3[0] = -out3[0] * INV_16;
        out3[1] = out3[1] * INV_16;
        out3[2] = out3[2] * INV_16;
    }

    private static void sampleChannel(
            List<BlockbenchAnimation.Keyframe3> frames,
            double t,
            ToDoubleFunction<String> resolver,
            double defaultVal,
            double[] out3) {
        int n = frames.size();
        if (n == 0) {
            out3[0] = defaultVal;
            out3[1] = defaultVal;
            out3[2] = defaultVal;
            return;
        }
        BlockbenchAnimation.Keyframe3 first = frames.get(0);
        if (n == 1 || t <= first.timeSec) {
            out3[0] = first.x.evaluate(resolver);
            out3[1] = first.y.evaluate(resolver);
            out3[2] = first.z.evaluate(resolver);
            return;
        }
        BlockbenchAnimation.Keyframe3 last = frames.get(n - 1);
        if (t >= last.timeSec) {
            out3[0] = last.x.evaluate(resolver);
            out3[1] = last.y.evaluate(resolver);
            out3[2] = last.z.evaluate(resolver);
            return;
        }

        // Binary search for segment [k, k+1] where frames[k].timeSec <= t < frames[k+1].timeSec
        int lo = 0;
        int hi = n - 1;
        while (lo + 1 < hi) {
            int mid = (lo + hi) >>> 1;
            if (frames.get(mid).timeSec <= t) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        int k = lo;
        BlockbenchAnimation.Keyframe3 k1 = frames.get(k);
        BlockbenchAnimation.Keyframe3 k2 = frames.get(k + 1);
        double dt = k2.timeSec - k1.timeSec;
        if (dt <= 0.0) {
            out3[0] = k2.x.evaluate(resolver);
            out3[1] = k2.y.evaluate(resolver);
            out3[2] = k2.z.evaluate(resolver);
            return;
        }
        double alpha = (t - k1.timeSec) / dt;
        double p1x = k1.x.evaluate(resolver);
        double p1y = k1.y.evaluate(resolver);
        double p1z = k1.z.evaluate(resolver);
        double p2x = k2.x.evaluate(resolver);
        double p2y = k2.y.evaluate(resolver);
        double p2z = k2.z.evaluate(resolver);

        boolean useCatmull = k2.easing == EasingFunctions.Kind.CATMULLROM
                || (k2.easing == EasingFunctions.Kind.LINEAR && k1.outgoingCatmullRom);
        if (useCatmull) {
            BlockbenchAnimation.Keyframe3 k0 = k > 0 ? frames.get(k - 1) : k1;
            BlockbenchAnimation.Keyframe3 k3 = (k + 2 < n) ? frames.get(k + 2) : k2;
            out3[0] = EasingFunctions.catmullRom(alpha, k0.x.evaluate(resolver), p1x, p2x, k3.x.evaluate(resolver));
            out3[1] = EasingFunctions.catmullRom(alpha, k0.y.evaluate(resolver), p1y, p2y, k3.y.evaluate(resolver));
            out3[2] = EasingFunctions.catmullRom(alpha, k0.z.evaluate(resolver), p1z, p2z, k3.z.evaluate(resolver));
            return;
        }

        double eased = EasingFunctions.ease(k2.easing, alpha, k2.easingArg);
        out3[0] = p1x + (p2x - p1x) * eased;
        out3[1] = p1y + (p2y - p1y) * eased;
        out3[2] = p1z + (p2z - p1z) * eased;
    }
}
