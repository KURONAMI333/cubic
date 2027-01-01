package com.kuronami.cubic.api.model;

import com.kuronami.cubic.api.rig.PartMask;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Deterministic multi-layer animation player with crossfade transitions, interruptible
 * playback, ordered {@code OVERRIDE}/{@code ADDITIVE} layer composition, and single final-stage
 * {@link PoseModifier} hooks.
 *
 * <p>Time advances only through {@link #advanceTicks(int)} and {@link #advanceSeconds(double)}
 * using integer microsecond accumulation, while {@link #evaluate(double, MolangContext)} is a
 * pure function of the stored state and its arguments.
 */
public final class RigAnimPlayer {
    private static final long MICROS_PER_TICK = 50_000L;
    private static final double SECONDS_PER_TICK = 0.05;

    private final VoxelRigDef rigDef;
    private final LinkedHashMap<String, RigAnimLayer> layers = new LinkedHashMap<>();
    private final List<PoseModifier> modifiers = new ArrayList<>();
    private long totalMicros;

    public RigAnimPlayer() {
        this(null);
    }

    public RigAnimPlayer(VoxelRigDef rigDef) {
        this.rigDef = rigDef;
    }

    public RigAnimLayer addLayer(String name) {
        return addLayer(name, RigAnimLayer.BlendMode.OVERRIDE, PartMask.ALL);
    }

    public RigAnimLayer addLayer(
            String name, RigAnimLayer.BlendMode blendMode, PartMask mask) {
        Objects.requireNonNull(name, "name");
        if (layers.containsKey(name)) {
            throw new IllegalArgumentException("Layer already exists: " + name);
        }
        RigAnimLayer layer = new RigAnimLayer(name, blendMode, mask, null);
        layers.put(name, layer);
        return layer;
    }

    public boolean hasLayer(String name) {
        return name != null && layers.containsKey(name);
    }

    public List<String> layerNames() {
        return List.copyOf(layers.keySet());
    }

    public void play(String layerName, BlockbenchAnimation clip, double transitionSec) {
        RigAnimLayer layer = requireLayer(layerName);
        playInternal(layer, clip, transitionSec);
    }

    public void play(
            String layerName,
            BlockbenchAnimation clip,
            double transitionSec,
            RigAnimLayer.TransitionCurve curve,
            boolean shortestAngle) {
        RigAnimLayer layer = requireLayer(layerName);
        Objects.requireNonNull(curve, "curve");
        layer.setTransitionCurve(curve);
        layer.setShortestAngleTransition(shortestAngle);
        playInternal(layer, clip, transitionSec);
    }

    public void stop(String layerName, double transitionSec) {
        RigAnimLayer layer = requireLayer(layerName);
        validateTransitionSec(transitionSec);
        if (transitionSec <= 0.0) {
            layer.setClip(null);
            layer.setElapsedMicros(0L);
            layer.clearTransition();
            return;
        }
        if (layer.clip() == null && !isTransitionActive(layer)) {
            layer.clearTransition();
            layer.setElapsedMicros(0L);
            return;
        }
        RigPose from = snapshotLayerPose(layer);
        long durationMicros = transitionMicros(transitionSec);
        layer.setClip(null);
        layer.setElapsedMicros(0L);
        if (durationMicros <= 0L) {
            layer.clearTransition();
        } else {
            layer.setTransition(from, durationMicros);
        }
    }

    public void setWeight(String layerName, double weight) {
        requireLayer(layerName).setWeight(weight);
    }

    public void setSpeed(String layerName, double speed) {
        requireLayer(layerName).setSpeed(speed);
    }

    public void setPaused(String layerName, boolean paused) {
        requireLayer(layerName).setPaused(paused);
    }

    public void setMask(String layerName, PartMask mask) {
        requireLayer(layerName).setMask(mask);
    }

    public void addModifier(PoseModifier modifier) {
        modifiers.add(Objects.requireNonNull(modifier, "modifier"));
    }

    public void clearModifiers() {
        modifiers.clear();
    }

    public void advanceTicks(int ticks) {
        if (ticks < 0) {
            throw new IllegalArgumentException("ticks must be >= 0: " + ticks);
        }
        advanceMicros((long) ticks * MICROS_PER_TICK);
    }

    public void advanceSeconds(double dtSec) {
        if (!Double.isFinite(dtSec) || dtSec < 0.0) {
            throw new IllegalArgumentException("dtSec must be finite and >= 0: " + dtSec);
        }
        double raw = dtSec * 1_000_000.0;
        if (raw > Long.MAX_VALUE) {
            throw new IllegalArgumentException("dtSec is too large: " + dtSec);
        }
        if (dtSec == 0.0) {
            return;
        }
        long delta = (long) StrictMath.floor(raw + 0.5);
        advanceMicros(delta);
    }

    public double totalElapsedSeconds() {
        return totalMicros / 1_000_000.0;
    }

    public RigPose evaluate(double partialTick, MolangContext baseContext) {
        if (!Double.isFinite(partialTick)) {
            throw new IllegalArgumentException("partialTick must be finite: " + partialTick);
        }
        MolangContext context = baseContext != null ? baseContext : MolangContext.ZERO;
        double partialSec = partialTick * SECONDS_PER_TICK;

        LinkedHashMap<String, PartAccum> out = new LinkedHashMap<>();
        LinkedHashSet<String> hiddenSelf = new LinkedHashSet<>();
        LinkedHashSet<String> hiddenSubtree = new LinkedHashSet<>();

        for (RigAnimLayer layer : layers.values()) {
            BlockbenchAnimation clip = layer.clip();
            RigPose fromPose = layer.fromPose();
            long durationMicros = layer.transitionDurationMicros();
            boolean hasTransition = fromPose != null && durationMicros > 0L;
            double activePartialSec = layer.isPaused() ? 0.0 : partialSec;

            double transElapsedSec = hasTransition
                    ? layer.transitionElapsedMicros() / 1_000_000.0 + activePartialSec
                    : 0.0;
            double durationSec = durationMicros / 1_000_000.0;
            boolean transInProgress = hasTransition && transElapsedSec < durationSec;
            if (clip == null && !transInProgress) {
                continue;
            }

            RigPose target;
            if (clip != null) {
                double clipTimeSec = layer.elapsedMicros() / 1_000_000.0
                        + (layer.isPaused() ? 0.0 : partialSec * layer.speed());
                double eff = clip.effectiveTimeSec(clipTimeSec);
                MolangContext clipCtx = context.withAnimTime(eff);
                target = BlockbenchAnimator.evaluate(clip, clipTimeSec, clipCtx);
            } else {
                target = RigPose.IDENTITY;
            }

            RigPose pose;
            if (hasTransition) {
                double alpha = transInProgress
                        ? layer.transitionCurve().apply(transElapsedSec / durationSec)
                        : 1.0;
                if (alpha <= 0.0) {
                    pose = fromPose;
                } else if (alpha >= 1.0) {
                    pose = target;
                } else {
                    pose = blendPoses(
                            fromPose, target, alpha, layer.shortestAngleTransition());
                }
            } else {
                pose = target;
            }

            double weight = layer.weight();
            if (weight <= 0.0) {
                continue;
            }

            hiddenSelf.addAll(pose.hiddenSelfParts());
            hiddenSubtree.addAll(pose.hiddenSubtreeParts());

            if (layer.blendMode() == RigAnimLayer.BlendMode.OVERRIDE) {
                LinkedHashSet<String> names = new LinkedHashSet<>(out.keySet());
                names.addAll(pose.partNames());
                for (String name : names) {
                    if (!maskMatches(layer, name)) {
                        continue;
                    }
                    PartAccum acc = ensurePart(out, name);
                    acc.overrideFrom(pose, name, weight);
                }
            } else {
                for (String name : pose.partNames()) {
                    if (!maskMatches(layer, name)) {
                        continue;
                    }
                    PartAccum acc = ensurePart(out, name);
                    acc.addFrom(pose, name, weight);
                }
            }
        }

        RigPose.Builder builder = RigPose.builder();
        for (Map.Entry<String, PartAccum> entry : out.entrySet()) {
            String name = entry.getKey();
            PartAccum acc = entry.getValue();
            if (acc.qx != 0.0 || acc.qy != 0.0 || acc.qz != 0.0 || acc.qw != 1.0) {
                builder.rotateQuat(name, acc.qx, acc.qy, acc.qz, acc.qw);
            }
            if (acc.erx != 0.0 || acc.ery != 0.0 || acc.erz != 0.0) {
                builder.addEulerXYZ(name, acc.erx, acc.ery, acc.erz);
            }
            if (acc.tx != 0.0 || acc.ty != 0.0 || acc.tz != 0.0) {
                builder.translate(name, acc.tx, acc.ty, acc.tz);
            }
            if (acc.sx != 1.0 || acc.sy != 1.0 || acc.sz != 1.0) {
                builder.scale(name, acc.sx, acc.sy, acc.sz);
            }
        }
        for (String name : hiddenSelf) {
            builder.hideSelf(name);
        }
        for (String name : hiddenSubtree) {
            builder.hideSubtree(name);
        }

        double elapsedSec = totalMicros / 1_000_000.0 + partialSec;
        for (PoseModifier modifier : modifiers) {
            modifier.apply(builder, context, elapsedSec);
        }
        return builder.build();
    }

    public StateSnapshot snapshotState() {
        List<RigAnimLayer.LayerSnapshot> layerSnapshots = new ArrayList<>(layers.size());
        for (RigAnimLayer layer : layers.values()) {
            layerSnapshots.add(layer.snapshot());
        }
        return new StateSnapshot(totalMicros, layerSnapshots);
    }

    public void restoreState(StateSnapshot snapshot, BlockbenchAnimationSet animations) {
        Objects.requireNonNull(snapshot, "snapshot");
        Objects.requireNonNull(animations, "animations");
        LinkedHashMap<String, RigAnimLayer> restored = new LinkedHashMap<>();
        for (RigAnimLayer.LayerSnapshot ls : snapshot.layers()) {
            if (restored.containsKey(ls.name())) {
                throw new IllegalArgumentException("Duplicate layer in snapshot: " + ls.name());
            }
            RigAnimLayer layer = new RigAnimLayer(
                    ls.name(), ls.blendMode(), ls.mask(), ls.rigDef());
            layer.setWeight(ls.weight());
            layer.setSpeed(ls.speed());
            layer.setPaused(ls.paused());
            layer.setShortestAngleTransition(ls.shortestAngleTransition());
            layer.setTransitionCurve(ls.transitionCurve());
            BlockbenchAnimation clip = ls.clipName() != null
                    ? animations.requireClip(ls.clipName())
                    : null;
            layer.restorePlayback(
                    clip,
                    ls.elapsedMicros(),
                    ls.fromPose(),
                    ls.transitionDurationMicros(),
                    ls.transitionElapsedMicros());
            restored.put(layer.name(), layer);
        }
        layers.clear();
        layers.putAll(restored);
        totalMicros = snapshot.totalMicros();
    }

    private void playInternal(
            RigAnimLayer layer, BlockbenchAnimation clip, double transitionSec) {
        Objects.requireNonNull(clip, "clip");
        validateTransitionSec(transitionSec);
        if (transitionSec <= 0.0) {
            layer.setClip(clip);
            layer.setElapsedMicros(0L);
            layer.clearTransition();
            return;
        }
        boolean active = layer.clip() != null || isTransitionActive(layer);
        RigPose from = active ? snapshotLayerPose(layer) : RigPose.IDENTITY;
        long durationMicros = transitionMicros(transitionSec);
        layer.setClip(clip);
        layer.setElapsedMicros(0L);
        if (durationMicros <= 0L) {
            layer.clearTransition();
        } else {
            layer.setTransition(from, durationMicros);
        }
    }

    private RigPose snapshotLayerPose(RigAnimLayer layer) {
        BlockbenchAnimation clip = layer.clip();
        boolean transitionActive = isTransitionActive(layer);
        if (clip == null && !transitionActive) {
            return RigPose.IDENTITY;
        }
        RigPose target;
        if (clip != null) {
            double timeSec = layer.elapsedMicros() / 1_000_000.0;
            double eff = clip.effectiveTimeSec(timeSec);
            target = BlockbenchAnimator.evaluate(
                    clip, timeSec, MolangContext.ZERO.withAnimTime(eff));
        } else {
            target = RigPose.IDENTITY;
        }
        if (!transitionActive) {
            return target;
        }
        double durationSec = layer.transitionDurationMicros() / 1_000_000.0;
        double elapsedSec = layer.transitionElapsedMicros() / 1_000_000.0;
        double alpha = layer.transitionCurve().apply(elapsedSec / durationSec);
        if (alpha <= 0.0) {
            return layer.fromPose();
        }
        if (alpha >= 1.0) {
            return target;
        }
        return blendPoses(
                layer.fromPose(), target, alpha, layer.shortestAngleTransition());
    }

    private void advanceMicros(long deltaMicros) {
        totalMicros += deltaMicros;
        for (RigAnimLayer layer : layers.values()) {
            if (layer.isPaused()) {
                continue;
            }
            if (layer.fromPose() != null && layer.transitionDurationMicros() > 0L) {
                long elapsed = layer.transitionElapsedMicros() + deltaMicros;
                if (elapsed >= layer.transitionDurationMicros()) {
                    layer.clearTransition();
                } else {
                    layer.setTransitionElapsedMicros(elapsed);
                }
            }
            if (layer.clip() != null) {
                long clipDelta = roundMicros(deltaMicros * layer.speed());
                layer.setElapsedMicros(layer.elapsedMicros() + clipDelta);
            }
        }
    }

    private static boolean isTransitionActive(RigAnimLayer layer) {
        return layer.fromPose() != null
                && layer.transitionDurationMicros() > 0L
                && layer.transitionElapsedMicros() < layer.transitionDurationMicros();
    }

    private RigAnimLayer requireLayer(String name) {
        RigAnimLayer layer = name != null ? layers.get(name) : null;
        if (layer == null) {
            throw new IllegalArgumentException(
                    "Unknown animation layer '" + name + "'; available: " + layers.keySet());
        }
        return layer;
    }

    private boolean maskMatches(RigAnimLayer layer, String partName) {
        PartMask mask = layer.mask();
        if (mask.isAll()) {
            return true;
        }
        VoxelRigDef def = layer.rigDef() != null ? layer.rigDef() : rigDef;
        if (def != null) {
            int index = def.partIndex(partName);
            if (index >= 0) {
                return mask.matches(def, index);
            }
        }
        return mask.matches(partName);
    }

    private static void validateTransitionSec(double transitionSec) {
        if (!Double.isFinite(transitionSec)) {
            throw new IllegalArgumentException(
                    "transitionSec must be finite: " + transitionSec);
        }
    }

    private static long transitionMicros(double transitionSec) {
        if (transitionSec <= 0.0) {
            return 0L;
        }
        double raw = transitionSec * 1_000_000.0;
        if (raw >= Long.MAX_VALUE) {
            throw new IllegalArgumentException("transitionSec is too large: " + transitionSec);
        }
        return (long) StrictMath.floor(raw + 0.5);
    }

    private static long roundMicros(double value) {
        if (value >= 0.0) {
            return (long) StrictMath.floor(value + 0.5);
        }
        return -(long) StrictMath.floor(-value + 0.5);
    }

    private static double wrapRad(double angle) {
        if (!Double.isFinite(angle)) {
            return angle;
        }
        double twoPi = 2.0 * StrictMath.PI;
        double a = angle % twoPi;
        if (a <= -StrictMath.PI) {
            a += twoPi;
        } else if (a > StrictMath.PI) {
            a -= twoPi;
        }
        return a;
    }

    private static PartAccum ensurePart(Map<String, PartAccum> out, String name) {
        PartAccum acc = out.get(name);
        if (acc == null) {
            acc = new PartAccum();
            out.put(name, acc);
        }
        return acc;
    }

    private static RigPose blendPoses(
            RigPose from, RigPose to, double alpha, boolean shortestAngle) {
        if (alpha <= 0.0) {
            return from;
        }
        if (alpha >= 1.0) {
            return to;
        }
        LinkedHashSet<String> names = new LinkedHashSet<>();
        names.addAll(from.partNames());
        names.addAll(to.partNames());
        RigPose.Builder builder = RigPose.builder();
        for (String name : names) {
            double ferx = from.erx(name);
            double fery = from.ery(name);
            double ferz = from.erz(name);
            double terx = to.erx(name);
            double tery = to.ery(name);
            double terz = to.erz(name);
            double erx;
            double ery;
            double erz;
            if (shortestAngle) {
                erx = ferx + wrapRad(terx - ferx) * alpha;
                ery = fery + wrapRad(tery - fery) * alpha;
                erz = ferz + wrapRad(terz - ferz) * alpha;
            } else {
                erx = ferx + (terx - ferx) * alpha;
                ery = fery + (tery - fery) * alpha;
                erz = ferz + (terz - ferz) * alpha;
            }
            if (erx != 0.0 || ery != 0.0 || erz != 0.0) {
                builder.addEulerXYZ(name, erx, ery, erz);
            }

            double tx = from.tx(name) + (to.tx(name) - from.tx(name)) * alpha;
            double ty = from.ty(name) + (to.ty(name) - from.ty(name)) * alpha;
            double tz = from.tz(name) + (to.tz(name) - from.tz(name)) * alpha;
            if (tx != 0.0 || ty != 0.0 || tz != 0.0) {
                builder.translate(name, tx, ty, tz);
            }

            double sx = from.sx(name) + (to.sx(name) - from.sx(name)) * alpha;
            double sy = from.sy(name) + (to.sy(name) - from.sy(name)) * alpha;
            double sz = from.sz(name) + (to.sz(name) - from.sz(name)) * alpha;
            if (sx != 1.0 || sy != 1.0 || sz != 1.0) {
                builder.scale(name, sx, sy, sz);
            }

            double fqx = from.qx(name);
            double fqy = from.qy(name);
            double fqz = from.qz(name);
            double fqw = from.qw(name);
            double tqx = to.qx(name);
            double tqy = to.qy(name);
            double tqz = to.qz(name);
            double tqw = to.qw(name);
            double dot = fqx * tqx + fqy * tqy + fqz * tqz + fqw * tqw;
            if (dot < 0.0) {
                tqx = -tqx;
                tqy = -tqy;
                tqz = -tqz;
                tqw = -tqw;
            }
            double qx = fqx + (tqx - fqx) * alpha;
            double qy = fqy + (tqy - fqy) * alpha;
            double qz = fqz + (tqz - fqz) * alpha;
            double qw = fqw + (tqw - fqw) * alpha;
            double lenSq = qx * qx + qy * qy + qz * qz + qw * qw;
            if (lenSq <= 1e-24) {
                qx = 0.0;
                qy = 0.0;
                qz = 0.0;
                qw = 1.0;
            } else {
                double invLen = 1.0 / StrictMath.sqrt(lenSq);
                qx *= invLen;
                qy *= invLen;
                qz *= invLen;
                qw *= invLen;
            }
            if (qx != 0.0 || qy != 0.0 || qz != 0.0 || qw != 1.0) {
                builder.rotateQuat(name, qx, qy, qz, qw);
            }
        }

        LinkedHashSet<String> hiddenSelf = new LinkedHashSet<>();
        hiddenSelf.addAll(from.hiddenSelfParts());
        hiddenSelf.addAll(to.hiddenSelfParts());
        for (String name : hiddenSelf) {
            builder.hideSelf(name);
        }
        LinkedHashSet<String> hiddenSubtree = new LinkedHashSet<>();
        hiddenSubtree.addAll(from.hiddenSubtreeParts());
        hiddenSubtree.addAll(to.hiddenSubtreeParts());
        for (String name : hiddenSubtree) {
            builder.hideSubtree(name);
        }
        return builder.build();
    }

    private static final class PartAccum {
        double qx = 0.0;
        double qy = 0.0;
        double qz = 0.0;
        double qw = 1.0;
        double erx = 0.0;
        double ery = 0.0;
        double erz = 0.0;
        double tx = 0.0;
        double ty = 0.0;
        double tz = 0.0;
        double sx = 1.0;
        double sy = 1.0;
        double sz = 1.0;

        void overrideFrom(RigPose pose, String name, double weight) {
            if (weight >= 1.0) {
                setFrom(pose, name);
                return;
            }
            double tqx = pose.qx(name);
            double tqy = pose.qy(name);
            double tqz = pose.qz(name);
            double tqw = pose.qw(name);
            double dot = qx * tqx + qy * tqy + qz * tqz + qw * tqw;
            if (dot < 0.0) {
                tqx = -tqx;
                tqy = -tqy;
                tqz = -tqz;
                tqw = -tqw;
            }
            double nqx = qx + (tqx - qx) * weight;
            double nqy = qy + (tqy - qy) * weight;
            double nqz = qz + (tqz - qz) * weight;
            double nqw = qw + (tqw - qw) * weight;
            double lenSq = nqx * nqx + nqy * nqy + nqz * nqz + nqw * nqw;
            if (lenSq <= 1e-24) {
                qx = 0.0;
                qy = 0.0;
                qz = 0.0;
                qw = 1.0;
            } else {
                double invLen = 1.0 / StrictMath.sqrt(lenSq);
                qx = nqx * invLen;
                qy = nqy * invLen;
                qz = nqz * invLen;
                qw = nqw * invLen;
            }
            erx += (pose.erx(name) - erx) * weight;
            ery += (pose.ery(name) - ery) * weight;
            erz += (pose.erz(name) - erz) * weight;
            tx += (pose.tx(name) - tx) * weight;
            ty += (pose.ty(name) - ty) * weight;
            tz += (pose.tz(name) - tz) * weight;
            sx += (pose.sx(name) - sx) * weight;
            sy += (pose.sy(name) - sy) * weight;
            sz += (pose.sz(name) - sz) * weight;
        }

        void setFrom(RigPose pose, String name) {
            qx = pose.qx(name);
            qy = pose.qy(name);
            qz = pose.qz(name);
            qw = pose.qw(name);
            erx = pose.erx(name);
            ery = pose.ery(name);
            erz = pose.erz(name);
            tx = pose.tx(name);
            ty = pose.ty(name);
            tz = pose.tz(name);
            sx = pose.sx(name);
            sy = pose.sy(name);
            sz = pose.sz(name);
        }

        void addFrom(RigPose pose, String name, double weight) {
            erx += weight * pose.erx(name);
            ery += weight * pose.ery(name);
            erz += weight * pose.erz(name);
            tx += weight * pose.tx(name);
            ty += weight * pose.ty(name);
            tz += weight * pose.tz(name);
            sx *= 1.0 + weight * (pose.sx(name) - 1.0);
            sy *= 1.0 + weight * (pose.sy(name) - 1.0);
            sz *= 1.0 + weight * (pose.sz(name) - 1.0);
        }
    }

    /**
     * Immutable snapshot of full player state, suitable for cross-thread or server/client
     * replication of deterministic animation playback.
     */
    public static final class StateSnapshot {
        private final long totalMicros;
        private final List<RigAnimLayer.LayerSnapshot> layers;

        public StateSnapshot(
                long totalMicros, List<RigAnimLayer.LayerSnapshot> layers) {
            this.totalMicros = totalMicros;
            List<RigAnimLayer.LayerSnapshot> copy = new ArrayList<>();
            if (layers != null) {
                for (RigAnimLayer.LayerSnapshot layer : layers) {
                    copy.add(Objects.requireNonNull(layer, "layer"));
                }
            }
            this.layers = Collections.unmodifiableList(copy);
        }

        public long totalMicros() {
            return totalMicros;
        }

        public double totalElapsedSeconds() {
            return totalMicros / 1_000_000.0;
        }

        public List<RigAnimLayer.LayerSnapshot> layers() {
            return layers;
        }
    }
}
