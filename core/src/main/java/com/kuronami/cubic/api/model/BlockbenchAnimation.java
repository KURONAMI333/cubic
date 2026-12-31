package com.kuronami.cubic.api.model;

import com.kuronami.cubic.internal.model.EasingFunctions;
import com.kuronami.cubic.internal.model.MolangExpr;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Immutable single Bedrock animation clip containing sorted per-bone rotation, position, and scale
 * keyframe tracks, loop mode, duration, dynamic Molang metadata, and pure-translation classification.
 */
public final class BlockbenchAnimation {
    static final class Keyframe3 {
        final double timeSec;
        final MolangExpr x;
        final MolangExpr y;
        final MolangExpr z;
        final EasingFunctions.Kind easing;
        final Double easingArg;
        final boolean outgoingCatmullRom;

        Keyframe3(
                double timeSec,
                MolangExpr x,
                MolangExpr y,
                MolangExpr z,
                EasingFunctions.Kind easing,
                Double easingArg,
                boolean outgoingCatmullRom) {
            this.timeSec = timeSec;
            this.x = x;
            this.y = y;
            this.z = z;
            this.easing = easing;
            this.easingArg = easingArg;
            this.outgoingCatmullRom = outgoingCatmullRom;
        }
    }

    static final class BoneTrack {
        final String boneName;
        final List<Keyframe3> rotation;
        final List<Keyframe3> position;
        final List<Keyframe3> scale;

        BoneTrack(
                String boneName,
                List<Keyframe3> rotation,
                List<Keyframe3> position,
                List<Keyframe3> scale) {
            this.boneName = boneName;
            this.rotation = rotation;
            this.position = position;
            this.scale = scale;
        }
    }

    private final String name;
    private final double lengthSec;
    private final LoopMode loopMode;
    private final Map<String, BoneTrack> tracks;
    private final Set<String> boneNames;
    private final boolean hasDynamicMolang;
    private final boolean pureTranslation;
    private final String pureTranslationBone;

    BlockbenchAnimation(
            String name,
            double lengthSec,
            LoopMode loopMode,
            Map<String, BoneTrack> tracks,
            boolean hasDynamicMolang) {
        this.name = name;
        this.lengthSec = lengthSec > 0.0 && Double.isFinite(lengthSec) ? lengthSec : 0.0;
        this.loopMode = loopMode;
        this.tracks = Collections.unmodifiableMap(tracks);
        this.boneNames = Collections.unmodifiableSet(new LinkedHashSet<>(tracks.keySet()));
        this.hasDynamicMolang = hasDynamicMolang;

        String translatingBone = null;
        boolean pure = true;
        int posBones = 0;
        for (BoneTrack track : tracks.values()) {
            if (!isTrackConstantIdentity(track.rotation, 0.0)) {
                pure = false;
                break;
            }
            if (!isTrackConstantIdentity(track.scale, 1.0)) {
                pure = false;
                break;
            }
            if (!isTrackConstantIdentity(track.position, 0.0)) {
                posBones++;
                if (posBones > 1) {
                    pure = false;
                    break;
                }
                translatingBone = track.boneName;
            }
        }
        this.pureTranslation = pure;
        this.pureTranslationBone = pure ? translatingBone : null;
    }

    public String name() {
        return name;
    }

    /**
     * Clip duration in seconds ({@code >= 0.0}). Static single-pose clips with omitted
     * {@code animation_length} report {@code 0.0}.
     */
    public double lengthSec() {
        return lengthSec;
    }

    public LoopMode loopMode() {
        return loopMode;
    }

    public Set<String> boneNames() {
        return boneNames;
    }

    /**
     * Returns {@code true} if any keyframe channel references a dynamic Molang variable or query.
     */
    public boolean hasDynamicMolang() {
        return hasDynamicMolang;
    }

    /**
     * Returns {@code true} if this clip has zero non-zero rotation tracks, zero non-unit scale
     * tracks, and at most one translating bone, allowing direct bridging to
     * {@link com.kuronami.cubic.api.collision.TranslatingCollider}.
     */
    public boolean isPureTranslation() {
        return pureTranslation;
    }

    /**
     * Maps an unbounded playback timestamp (seconds) into {@code [0, lengthSec]} according to
     * {@link #loopMode()}, safely avoiding modulo-by-zero {@code NaN} when {@code lengthSec == 0}.
     */
    public double effectiveTimeSec(double timeSec) {
        if (!Double.isFinite(timeSec) || lengthSec <= 0.0) {
            return 0.0;
        }
        return switch (loopMode) {
            case LOOP -> {
                double m = timeSec % lengthSec;
                yield m < 0.0 ? m + lengthSec : m;
            }
            case HOLD_ON_LAST_FRAME, PLAY_ONCE -> Math.max(0.0, Math.min(lengthSec, timeSec));
        };
    }

    Map<String, BoneTrack> tracks() {
        return tracks;
    }

    String pureTranslationBone() {
        return pureTranslationBone;
    }

    private static boolean isTrackConstantIdentity(List<Keyframe3> frames, double identityVal) {
        for (Keyframe3 kf : frames) {
            if (!kf.x.isConstant() || !kf.y.isConstant() || !kf.z.isConstant()) {
                return false;
            }
            if (kf.x.constantValue() != identityVal
                    || kf.y.constantValue() != identityVal
                    || kf.z.constantValue() != identityVal) {
                return false;
            }
        }
        return true;
    }

    @Override
    public String toString() {
        return "BlockbenchAnimation[name=" + name
                + ", lengthSec=" + lengthSec
                + ", loop=" + loopMode
                + ", bones=" + tracks.size() + "]";
    }
}
