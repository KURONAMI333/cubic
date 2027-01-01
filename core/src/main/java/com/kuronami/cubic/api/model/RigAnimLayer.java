package com.kuronami.cubic.api.model;

import com.kuronami.cubic.api.rig.PartMask;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import java.util.Objects;

/**
 * Stateful playback layer owned by a {@link RigAnimPlayer}: blend mode, part mask, weight,
 * speed, pause state, current clip timing, and crossfade transition snapshot.
 */
public final class RigAnimLayer {
    public enum BlendMode {
        OVERRIDE,
        ADDITIVE
    }

    public enum TransitionCurve {
        LINEAR,
        SMOOTHSTEP;

        public double apply(double alpha) {
            double a = alpha <= 0.0 ? 0.0 : (alpha >= 1.0 ? 1.0 : alpha);
            if (this == SMOOTHSTEP) {
                return a * a * (3.0 - 2.0 * a);
            }
            return a;
        }
    }

    private final String name;
    private BlendMode blendMode;
    private PartMask mask;
    private VoxelRigDef rigDef;
    private double weight = 1.0;
    private double speed = 1.0;
    private boolean paused = false;
    private boolean shortestAngleTransition = true;
    private TransitionCurve transitionCurve = TransitionCurve.LINEAR;

    private BlockbenchAnimation clip;
    private long elapsedMicros;
    private RigPose fromPose;
    private long transitionDurationMicros;
    private long transitionElapsedMicros;

    public RigAnimLayer(String name) {
        this(name, BlendMode.OVERRIDE, PartMask.ALL, null);
    }

    public RigAnimLayer(String name, BlendMode blendMode, PartMask mask) {
        this(name, blendMode, mask, null);
    }

    public RigAnimLayer(String name, BlendMode blendMode, PartMask mask, VoxelRigDef rigDef) {
        this.name = Objects.requireNonNull(name, "name");
        this.blendMode = blendMode != null ? blendMode : BlendMode.OVERRIDE;
        this.mask = mask != null ? mask : PartMask.ALL;
        this.rigDef = rigDef;
    }

    public String name() {
        return name;
    }

    public BlendMode blendMode() {
        return blendMode;
    }

    public PartMask mask() {
        return mask;
    }

    public VoxelRigDef rigDef() {
        return rigDef;
    }

    public double weight() {
        return weight;
    }

    public double speed() {
        return speed;
    }

    public boolean paused() {
        return paused;
    }

    public boolean shortestAngleTransition() {
        return shortestAngleTransition;
    }

    public TransitionCurve transitionCurve() {
        return transitionCurve;
    }

    public BlockbenchAnimation clip() {
        return clip;
    }

    public long elapsedMicros() {
        return elapsedMicros;
    }

    public RigPose fromPose() {
        return fromPose;
    }

    public long transitionDurationMicros() {
        return transitionDurationMicros;
    }

    public long transitionElapsedMicros() {
        return transitionElapsedMicros;
    }

    public boolean isTransitioning() {
        return fromPose != null
                && transitionDurationMicros > 0
                && transitionElapsedMicros < transitionDurationMicros;
    }

    public boolean isPaused() {
        return paused;
    }

    public void setWeight(double weight) {
        if (!Double.isFinite(weight)) {
            throw new IllegalArgumentException("weight must be finite: " + weight);
        }
        this.weight = weight <= 0.0 ? 0.0 : (weight >= 1.0 ? 1.0 : weight);
    }

    public void setSpeed(double speed) {
        if (!Double.isFinite(speed)) {
            throw new IllegalArgumentException("speed must be finite: " + speed);
        }
        this.speed = speed;
    }

    public void setPaused(boolean paused) {
        this.paused = paused;
    }

    void setMask(PartMask mask) {
        this.mask = Objects.requireNonNull(mask, "mask");
    }

    void setBlendMode(BlendMode blendMode) {
        this.blendMode = Objects.requireNonNull(blendMode, "blendMode");
    }

    void setShortestAngleTransition(boolean shortestAngleTransition) {
        this.shortestAngleTransition = shortestAngleTransition;
    }

    void setTransitionCurve(TransitionCurve transitionCurve) {
        this.transitionCurve = Objects.requireNonNull(transitionCurve, "transitionCurve");
    }

    void setClip(BlockbenchAnimation clip) {
        this.clip = clip;
    }

    void setElapsedMicros(long elapsedMicros) {
        this.elapsedMicros = elapsedMicros;
    }

    void setTransition(RigPose fromPose, long durationMicros) {
        this.fromPose = fromPose;
        this.transitionDurationMicros = durationMicros;
        this.transitionElapsedMicros = 0L;
    }

    void setTransitionElapsedMicros(long transitionElapsedMicros) {
        this.transitionElapsedMicros = transitionElapsedMicros;
    }

    void clearTransition() {
        this.fromPose = null;
        this.transitionDurationMicros = 0L;
        this.transitionElapsedMicros = 0L;
    }

    void restorePlayback(
            BlockbenchAnimation clip,
            long elapsedMicros,
            RigPose fromPose,
            long transitionDurationMicros,
            long transitionElapsedMicros) {
        this.clip = clip;
        this.elapsedMicros = elapsedMicros;
        this.fromPose = fromPose;
        this.transitionDurationMicros = transitionDurationMicros;
        this.transitionElapsedMicros = transitionElapsedMicros;
    }

    public LayerSnapshot snapshot() {
        return new LayerSnapshot(
                name,
                blendMode,
                mask,
                rigDef,
                weight,
                speed,
                paused,
                shortestAngleTransition,
                transitionCurve,
                clip != null ? clip.name() : null,
                elapsedMicros,
                fromPose,
                transitionDurationMicros,
                transitionElapsedMicros);
    }

    /**
     * Immutable snapshot of a layer's configuration and playback state.
     */
    public static final class LayerSnapshot {
        private final String name;
        private final BlendMode blendMode;
        private final PartMask mask;
        private final VoxelRigDef rigDef;
        private final double weight;
        private final double speed;
        private final boolean paused;
        private final boolean shortestAngleTransition;
        private final TransitionCurve transitionCurve;
        private final String clipName;
        private final long elapsedMicros;
        private final RigPose fromPose;
        private final long transitionDurationMicros;
        private final long transitionElapsedMicros;

        public LayerSnapshot(
                String name,
                BlendMode blendMode,
                PartMask mask,
                VoxelRigDef rigDef,
                double weight,
                double speed,
                boolean paused,
                boolean shortestAngleTransition,
                TransitionCurve transitionCurve,
                String clipName,
                long elapsedMicros,
                RigPose fromPose,
                long transitionDurationMicros,
                long transitionElapsedMicros) {
            this.name = Objects.requireNonNull(name, "name");
            this.blendMode = blendMode != null ? blendMode : BlendMode.OVERRIDE;
            this.mask = mask != null ? mask : PartMask.ALL;
            this.rigDef = rigDef;
            this.weight = weight;
            this.speed = speed;
            this.paused = paused;
            this.shortestAngleTransition = shortestAngleTransition;
            this.transitionCurve = transitionCurve != null ? transitionCurve : TransitionCurve.LINEAR;
            this.clipName = clipName;
            this.elapsedMicros = elapsedMicros;
            this.fromPose = fromPose;
            this.transitionDurationMicros = transitionDurationMicros;
            this.transitionElapsedMicros = transitionElapsedMicros;
        }

        public String name() {
            return name;
        }

        public BlendMode blendMode() {
            return blendMode;
        }

        public PartMask mask() {
            return mask;
        }

        public VoxelRigDef rigDef() {
            return rigDef;
        }

        public double weight() {
            return weight;
        }

        public double speed() {
            return speed;
        }

        public boolean paused() {
            return paused;
        }

        public boolean shortestAngleTransition() {
            return shortestAngleTransition;
        }

        public TransitionCurve transitionCurve() {
            return transitionCurve;
        }

        public String clipName() {
            return clipName;
        }

        public long elapsedMicros() {
            return elapsedMicros;
        }

        public RigPose fromPose() {
            return fromPose;
        }

        public long transitionDurationMicros() {
            return transitionDurationMicros;
        }

        public long transitionElapsedMicros() {
            return transitionElapsedMicros;
        }
    }
}
