package com.kuronami.cubic.compat.geckolib.v1;

import com.kuronami.cubic.api.motion.ClothConfig;
import com.kuronami.cubic.api.motion.ClothSim;
import com.kuronami.cubic.api.motion.MotionStep;
import com.kuronami.cubic.api.motion.PendulumConfig;
import com.kuronami.cubic.api.motion.PendulumSim;
import com.kuronami.cubic.api.motion.RopeConfig;
import com.kuronami.cubic.api.motion.RopeSim;
import com.kuronami.cubic.api.rig.PartCapsule;
import com.kuronami.cubic.api.rig.PartTransform;
import com.kuronami.cubic.api.rig.RigKinematics;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import java.util.Objects;
import java.util.Optional;

/**
 * Binds a Cloth, Rope, or Pendulum simulation to a single GeckoLib bone by solving Cubic
 * {@link RigKinematics} each frame and feeding the bone's world anchor and capsule into the sim.
 */
public final class GeoPhysicsAttachment {
    public enum Kind {
        ROPE,
        CLOTH,
        PENDULUM
    }

    private final Kind kind;
    private final String boneName;
    private final VoxelRigDef def;
    private final double capsulePadding;
    private final double ropeLength;
    private final RopeSim rope;
    private final ClothSim cloth;
    private final PendulumSim pendulum;
    private final MotionStep step = new MotionStep();
    private final double[] scratch = new double[3];
    private RigKinematics kinematics;
    private PartCapsule capsule;
    private double anchorX;
    private double anchorY;
    private double anchorZ;

    private GeoPhysicsAttachment(
            Kind kind,
            VoxelRigDef def,
            String boneName,
            double capsulePadding,
            double ropeLength,
            RopeSim rope,
            ClothSim cloth,
            PendulumSim pendulum) {
        this.kind = kind;
        this.def = def;
        this.boneName = boneName;
        this.capsulePadding = capsulePadding;
        this.ropeLength = ropeLength;
        this.rope = rope;
        this.cloth = cloth;
        this.pendulum = pendulum;
    }

    private static void validate(VoxelRigDef def, String boneName, double capsulePadding) {
        Objects.requireNonNull(def, "def");
        Objects.requireNonNull(boneName, "boneName");
        if (def.partIndex(boneName) < 0) {
            throw new IllegalArgumentException("Unknown bone: " + boneName);
        }
        if (!Double.isFinite(capsulePadding) || capsulePadding < 0.0) {
            throw new IllegalArgumentException("capsulePadding must be finite and >= 0");
        }
    }

    public static GeoPhysicsAttachment rope(VoxelRigDef def, String boneName, RopeConfig config) {
        return rope(def, boneName, config, 1.0, 0.0);
    }

    public static GeoPhysicsAttachment rope(
            VoxelRigDef def, String boneName, RopeConfig config, double capsulePadding) {
        return rope(def, boneName, config, 1.0, capsulePadding);
    }

    public static GeoPhysicsAttachment rope(
            VoxelRigDef def,
            String boneName,
            RopeConfig config,
            double ropeLength,
            double capsulePadding) {
        validate(def, boneName, capsulePadding);
        if (!Double.isFinite(ropeLength) || ropeLength < 0.0) {
            throw new IllegalArgumentException("ropeLength must be finite and >= 0");
        }
        return new GeoPhysicsAttachment(
                Kind.ROPE, def, boneName, capsulePadding, ropeLength,
                new RopeSim(config != null ? config : RopeConfig.DEFAULT), null, null);
    }

    public static GeoPhysicsAttachment cloth(
            VoxelRigDef def, String boneName, ClothConfig config, double capsulePadding) {
        validate(def, boneName, capsulePadding);
        return new GeoPhysicsAttachment(
                Kind.CLOTH, def, boneName, capsulePadding, 0.0,
                null, new ClothSim(config != null ? config : ClothConfig.DEFAULT), null);
    }

    public static GeoPhysicsAttachment cloth(VoxelRigDef def, String boneName, ClothConfig config) {
        return cloth(def, boneName, config, 0.0);
    }

    public static GeoPhysicsAttachment pendulum(
            VoxelRigDef def, String boneName, PendulumConfig config, double capsulePadding) {
        validate(def, boneName, capsulePadding);
        return new GeoPhysicsAttachment(
                Kind.PENDULUM, def, boneName, capsulePadding, 0.0,
                null, null, new PendulumSim(config != null ? config : PendulumConfig.DEFAULT));
    }

    public static GeoPhysicsAttachment pendulum(
            VoxelRigDef def, String boneName, PendulumConfig config) {
        return pendulum(def, boneName, config, 0.0);
    }

    public boolean update(RigPose pose, double timeSec, double dt) {
        return update(pose, 0.0f, 0.0f, 0.0f, timeSec, dt);
    }

    public boolean update(
            RigPose pose,
            float windX,
            float windY,
            float windZ,
            double timeSec,
            double dt) {
        RigKinematics solved = RigKinematics.solve(def, pose);
        this.kinematics = solved;
        PartTransform transform = solved.transform(boneName);
        if (transform == null || transform.isPruned() || transform.isSelfHidden()) {
            this.capsule = null;
            return false;
        }
        this.capsule = solved.partCapsule(boneName, capsulePadding).orElse(null);
        if (!solved.worldPoint(boneName, 0.0, 0.0, 0.0, scratch)) {
            return false;
        }
        this.anchorX = scratch[0];
        this.anchorY = scratch[1];
        this.anchorZ = scratch[2];
        return switch (kind) {
            case ROPE -> updateRope(windX, windY, windZ, timeSec, dt);
            case CLOTH -> updateCloth(windX, windY, windZ, timeSec, dt);
            case PENDULUM -> pendulum.step(windX, windY, windZ, timeSec, dt);
        };
    }

    private boolean updateRope(float windX, float windY, float windZ, double timeSec, double dt) {
        double ex = anchorX;
        double ey = anchorY;
        double ez = anchorZ;
        if (ropeLength > 0.0 && kinematics.worldPoint(boneName, 0.0, -ropeLength, 0.0, scratch)) {
            ex = scratch[0];
            ey = scratch[1];
            ez = scratch[2];
        }
        return rope.step(anchorX, anchorY, anchorZ, ex, ey, ez, windX, windY, windZ, timeSec, dt, 1.0);
    }

    private boolean updateCloth(float windX, float windY, float windZ, double timeSec, double dt) {
        double rightX = 1.0;
        double rightZ = 0.0;
        if (kinematics.worldDirection(boneName, 1.0, 0.0, 0.0, scratch)) {
            rightX = scratch[0];
            rightZ = scratch[2];
        }
        step.setWind(windX, windY, windZ);
        step.timeSec = timeSec;
        step.dt = dt;
        return cloth.stepMovingPinStrip(
                step, anchorX, anchorY, anchorZ, rightX, rightZ,
                0.0, 0.0, 0.0, 0.0,
                0.0, 0.0, 0.0);
    }

    public Kind kind() {
        return kind;
    }

    public String boneName() {
        return boneName;
    }

    public RigKinematics kinematics() {
        return kinematics;
    }

    public Optional<PartCapsule> capsule() {
        return Optional.ofNullable(capsule);
    }

    public double anchorX() {
        return anchorX;
    }

    public double anchorY() {
        return anchorY;
    }

    public double anchorZ() {
        return anchorZ;
    }

    public RopeSim rope() {
        return rope;
    }

    public ClothSim cloth() {
        return cloth;
    }

    public PendulumSim pendulum() {
        return pendulum;
    }

    public double[] positions() {
        if (rope != null) {
            return rope.positions().clone();
        }
        if (cloth != null) {
            return cloth.positions().clone();
        }
        return new double[] { pendulum.tiltX(), pendulum.tiltZ() };
    }
}
