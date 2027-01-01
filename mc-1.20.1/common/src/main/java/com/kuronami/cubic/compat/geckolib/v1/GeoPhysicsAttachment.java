package com.kuronami.cubic.compat.geckolib.v1;

import com.kuronami.cubic.api.motion.ClothConfig;
import com.kuronami.cubic.api.motion.ClothSim;
import com.kuronami.cubic.api.motion.MotionStep;
import com.kuronami.cubic.api.motion.PendulumConfig;
import com.kuronami.cubic.api.motion.PendulumSim;
import com.kuronami.cubic.api.motion.RopeConfig;
import com.kuronami.cubic.api.motion.RopeSim;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.PartCapsule;
import com.kuronami.cubic.api.rig.PartTransform;
import com.kuronami.cubic.api.rig.RigKinematics;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelColor;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTexture;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Binds a Cloth, Rope, or Pendulum simulation to a single GeckoLib bone by solving Cubic
 * {@link RigKinematics} each frame and feeding the bone's world anchor and capsule into the sim.
 * Each rendered instance owns isolated physics state, keyed by the renderer instance id, so a
 * shared renderer or layer never mixes simulations between entities or block entities.
 */
public final class GeoPhysicsAttachment {
    public enum Kind {
        ROPE,
        CLOTH,
        PENDULUM
    }

    private static final int MAX_INSTANCES = 256;
    private static final double MAX_STEP_SECONDS = 0.1;
    private static final double MIN_STEP_SECONDS = 1e-6;
    private static final int DEFAULT_PACKED_COLOR = VoxelColor.pack(200, 160, 100, false);

    private final Kind kind;
    private final String boneName;
    private final VoxelRigDef def;
    private final double capsulePadding;
    private final double ropeLength;
    private final RopeConfig ropeConfig;
    private final ClothConfig clothConfig;
    private final PendulumConfig pendulumConfig;

    private GridSpec gridSpec = GridSpec.SUB_16;
    private int[] colorPattern = new int[] { DEFAULT_PACKED_COLOR };
    private int patternRepeatVoxels = 1;
    private VoxelTexture clothTexture = VoxelTexture.solid(VoxelColor.rgb(DEFAULT_PACKED_COLOR));
    private boolean customTexture;

    private final Map<Long, InstanceState> instances = Collections.synchronizedMap(
            new LinkedHashMap<Long, InstanceState>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, InstanceState> eldest) {
                    return size() > MAX_INSTANCES;
                }
            }
    );

    private final class InstanceState {
        final RopeSim rope;
        final ClothSim cloth;
        final PendulumSim pendulum;
        final MotionStep step = new MotionStep();
        final double[] scratch = new double[3];
        RigKinematics kinematics;
        PartCapsule capsule;
        double anchorX;
        double anchorY;
        double anchorZ;
        double lastTimeSeconds = Double.NaN;
        VoxelFrame lastFrame = VoxelFrame.EMPTY;

        InstanceState() {
            this.rope = ropeConfig != null ? new RopeSim(ropeConfig) : null;
            this.cloth = clothConfig != null ? new ClothSim(clothConfig) : null;
            this.pendulum = pendulumConfig != null ? new PendulumSim(pendulumConfig) : null;
        }
    }

    private GeoPhysicsAttachment(
            Kind kind,
            VoxelRigDef def,
            String boneName,
            double capsulePadding,
            double ropeLength,
            RopeConfig ropeConfig,
            ClothConfig clothConfig,
            PendulumConfig pendulumConfig) {
        this.kind = kind;
        this.def = def;
        this.boneName = boneName;
        this.capsulePadding = capsulePadding;
        this.ropeLength = ropeLength;
        this.ropeConfig = ropeConfig;
        this.clothConfig = clothConfig;
        this.pendulumConfig = pendulumConfig;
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
                config != null ? config : RopeConfig.DEFAULT, null, null);
    }

    public static GeoPhysicsAttachment cloth(
            VoxelRigDef def, String boneName, ClothConfig config, double capsulePadding) {
        validate(def, boneName, capsulePadding);
        return new GeoPhysicsAttachment(
                Kind.CLOTH, def, boneName, capsulePadding, 0.0,
                null, config != null ? config : ClothConfig.DEFAULT, null);
    }

    public static GeoPhysicsAttachment cloth(VoxelRigDef def, String boneName, ClothConfig config) {
        return cloth(def, boneName, config, 0.0);
    }

    public static GeoPhysicsAttachment pendulum(
            VoxelRigDef def, String boneName, PendulumConfig config, double capsulePadding) {
        validate(def, boneName, capsulePadding);
        return new GeoPhysicsAttachment(
                Kind.PENDULUM, def, boneName, capsulePadding, 0.0,
                null, null, config != null ? config : PendulumConfig.DEFAULT);
    }

    public static GeoPhysicsAttachment pendulum(
            VoxelRigDef def, String boneName, PendulumConfig config) {
        return pendulum(def, boneName, config, 0.0);
    }

    public GeoPhysicsAttachment withGridSpec(GridSpec spec) {
        this.gridSpec = Objects.requireNonNull(spec, "spec");
        return this;
    }

    public GeoPhysicsAttachment withColor(int packedColor) {
        return withColorPattern(new int[] { packedColor }, 1);
    }

    public GeoPhysicsAttachment withColorPattern(int[] pattern, int repeatVoxels) {
        Objects.requireNonNull(pattern, "pattern");
        if (pattern.length == 0) {
            throw new IllegalArgumentException("pattern must not be empty");
        }
        this.colorPattern = Arrays.copyOf(pattern, pattern.length);
        this.patternRepeatVoxels = Math.max(1, repeatVoxels);
        if (!customTexture) {
            this.clothTexture = VoxelTexture.solid(VoxelColor.rgb(this.colorPattern[0]));
        }
        return this;
    }

    public GeoPhysicsAttachment withTexture(VoxelTexture texture) {
        if (texture != null) {
            this.clothTexture = texture;
            this.customTexture = true;
        }
        return this;
    }

    public GridSpec gridSpec() {
        return gridSpec;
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
        return updateState(state(0L), pose, windX, windY, windZ, timeSec, dt);
    }

    /**
     * Advances the simulation for {@code instanceId} by the real elapsed time since that
     * instance's previous non-shadow render, and returns the immutable {@link VoxelFrame} baked at
     * the layer's configured grid. Shadow passes and sub-microsecond re-invocations return the
     * previously baked frame without stepping physics.
     */
    public VoxelFrame stepAndBake(
            long instanceId,
            RigPose pose,
            float windX,
            float windY,
            float windZ,
            double nowTimeSeconds,
            boolean shadowPass,
            GridBaker baker) {
        Objects.requireNonNull(baker, "baker");
        InstanceState state = state(instanceId);
        if (!updateAnchor(state, pose)) {
            state.lastFrame = VoxelFrame.EMPTY;
            return state.lastFrame;
        }
        if (shadowPass) {
            return state.lastFrame;
        }
        double now = Double.isFinite(nowTimeSeconds) ? nowTimeSeconds : state.lastTimeSeconds;
        double rawDt = now - state.lastTimeSeconds;
        boolean first = !Double.isFinite(rawDt);
        if (!first && rawDt <= MIN_STEP_SECONDS) {
            return state.lastFrame;
        }
        double dt = first ? 0.0 : Math.min(rawDt, MAX_STEP_SECONDS);
        state.lastTimeSeconds = now;
        boolean changed = stepState(state, windX, windY, windZ, now, dt);
        if (first || changed || state.lastFrame == VoxelFrame.EMPTY) {
            state.lastFrame = bakeFrame(state, baker);
        }
        return state.lastFrame;
    }

    private boolean updateState(
            InstanceState state,
            RigPose pose,
            float windX,
            float windY,
            float windZ,
            double timeSec,
            double dt) {
        if (!updateAnchor(state, pose)) {
            return false;
        }
        return stepState(state, windX, windY, windZ, timeSec, dt);
    }

    private boolean updateAnchor(InstanceState state, RigPose pose) {
        RigKinematics solved = RigKinematics.solve(def, pose);
        state.kinematics = solved;
        PartTransform transform = solved.transform(boneName);
        if (transform == null || transform.isPruned() || transform.isSelfHidden()) {
            state.capsule = null;
            return false;
        }
        state.capsule = solved.partCapsule(boneName, capsulePadding).orElse(null);
        if (!solved.worldPoint(boneName, 0.0, 0.0, 0.0, state.scratch)) {
            return false;
        }
        state.anchorX = state.scratch[0];
        state.anchorY = state.scratch[1];
        state.anchorZ = state.scratch[2];
        return true;
    }

    private boolean stepState(
            InstanceState state,
            float windX,
            float windY,
            float windZ,
            double timeSec,
            double dt) {
        return switch (kind) {
            case ROPE -> stepRope(state, windX, windY, windZ, timeSec, dt);
            case CLOTH -> stepCloth(state, windX, windY, windZ, timeSec, dt);
            case PENDULUM -> state.pendulum.step(windX, windY, windZ, timeSec, dt);
        };
    }

    private boolean stepRope(
            InstanceState state, float windX, float windY, float windZ, double timeSec, double dt) {
        double ex = state.anchorX;
        double ey = state.anchorY;
        double ez = state.anchorZ;
        if (ropeLength > 0.0
                && state.kinematics.worldPoint(boneName, 0.0, -ropeLength, 0.0, state.scratch)) {
            ex = state.scratch[0];
            ey = state.scratch[1];
            ez = state.scratch[2];
        }
        return state.rope.step(
                state.anchorX, state.anchorY, state.anchorZ,
                ex, ey, ez,
                windX, windY, windZ, timeSec, dt, 1.0);
    }

    private boolean stepCloth(
            InstanceState state, float windX, float windY, float windZ, double timeSec, double dt) {
        double rightX = 1.0;
        double rightZ = 0.0;
        if (state.kinematics.worldDirection(boneName, 1.0, 0.0, 0.0, state.scratch)) {
            rightX = state.scratch[0];
            rightZ = state.scratch[2];
        }
        state.step.setWind(windX, windY, windZ);
        state.step.timeSec = timeSec;
        state.step.dt = dt;
        return state.cloth.stepMovingPinStrip(
                state.step,
                state.anchorX, state.anchorY, state.anchorZ,
                rightX, rightZ,
                0.0, 0.0, 0.0, 0.0,
                0.0, 0.0, 0.0);
    }

    private VoxelFrame bakeFrame(InstanceState state, GridBaker baker) {
        VoxelFrame previous = state.lastFrame == VoxelFrame.EMPTY ? null : state.lastFrame;
        return switch (kind) {
            case ROPE -> {
                double[] points = state.rope.stablePositions();
                int pointCount = state.rope.nodeCount();
                int[] pattern = colorPattern;
                int repeat = patternRepeatVoxels;
                yield baker.bakeCustom(
                        gridSpec,
                        previous,
                        true,
                        writer -> writer.drawPolyline(points, pointCount, pattern, repeat));
            }
            case CLOTH -> {
                double[] points = state.cloth.stablePositions();
                int cols = state.cloth.cols();
                int rows = state.cloth.rows();
                VoxelTexture texture = clothTexture;
                yield baker.bakeCustom(
                        gridSpec,
                        previous,
                        true,
                        writer -> writer.drawClothGrid(points, cols, rows, texture));
            }
            case PENDULUM -> {
                double[] tip = new double[3];
                state.pendulum.stablePointAt(state.pendulum.config().length(), tip);
                double[] line = new double[] {
                        state.anchorX,
                        state.anchorY,
                        state.anchorZ,
                        state.anchorX + tip[0],
                        state.anchorY + tip[1],
                        state.anchorZ + tip[2]
                };
                int[] pattern = colorPattern;
                int repeat = patternRepeatVoxels;
                yield baker.bakeCustom(
                        gridSpec,
                        previous,
                        true,
                        writer -> writer.drawPolyline(line, 2, pattern, repeat));
            }
        };
    }

    private InstanceState state(long instanceId) {
        synchronized (instances) {
            InstanceState state = instances.get(instanceId);
            if (state == null) {
                state = new InstanceState();
                instances.put(instanceId, state);
            }
            return state;
        }
    }

    private InstanceState stateIfPresent(long instanceId) {
        synchronized (instances) {
            return instances.get(instanceId);
        }
    }

    public void clearInstance(long instanceId) {
        synchronized (instances) {
            instances.remove(instanceId);
        }
    }

    public void clearAllInstances() {
        synchronized (instances) {
            instances.clear();
        }
    }

    public VoxelFrame currentFrame(long instanceId) {
        InstanceState state = stateIfPresent(instanceId);
        return state != null ? state.lastFrame : VoxelFrame.EMPTY;
    }

    public Kind kind() {
        return kind;
    }

    public String boneName() {
        return boneName;
    }

    public RigKinematics kinematics() {
        return state(0L).kinematics;
    }

    public Optional<PartCapsule> capsule() {
        return capsule(0L);
    }

    public Optional<PartCapsule> capsule(long instanceId) {
        InstanceState state = stateIfPresent(instanceId);
        return state != null ? Optional.ofNullable(state.capsule) : Optional.empty();
    }

    public double anchorX() {
        return state(0L).anchorX;
    }

    public double anchorY() {
        return state(0L).anchorY;
    }

    public double anchorZ() {
        return state(0L).anchorZ;
    }

    public RopeSim rope() {
        return state(0L).rope;
    }

    public ClothSim cloth() {
        return state(0L).cloth;
    }

    public PendulumSim pendulum() {
        return state(0L).pendulum;
    }

    public double[] positions() {
        return positions(0L);
    }

    public double[] positions(long instanceId) {
        InstanceState state = stateIfPresent(instanceId);
        if (state == null) {
            return new double[0];
        }
        if (state.rope != null) {
            return state.rope.positions().clone();
        }
        if (state.cloth != null) {
            return state.cloth.positions().clone();
        }
        return new double[] { state.pendulum.tiltX(), state.pendulum.tiltZ() };
    }
}
