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
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class GeoPhysicsAttachment {
    public enum Kind {
        ROPE,
        CLOTH,
        PENDULUM
    }

    public static final int DEFAULT_COLOR_RGB = 0xB0895B;

    private static final int MAX_INSTANCES = 256;
    private static final int PATTERN_REPEAT_VOXELS = 16;

    private final Kind kind;
    private final String boneName;
    private final VoxelRigDef def;
    private final double capsulePadding;
    private final double ropeLength;
    private final RopeConfig ropeConfig;
    private final ClothConfig clothConfig;
    private final PendulumConfig pendulumConfig;
    private final GridBaker ownedBaker = new GridBaker();
    private final Map<Long, InstanceState> states = Collections.synchronizedMap(
            new LinkedHashMap<Long, InstanceState>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, InstanceState> eldest) {
                    return size() > MAX_INSTANCES;
                }
            });

    private int colorRgb = DEFAULT_COLOR_RGB;
    private GridSpec gridSpec = GridSpec.SUB_16;
    private boolean buildShadow = true;

    private final class InstanceState {
        final RopeSim rope;
        final ClothSim cloth;
        final PendulumSim pendulum;
        final MotionStep step = new MotionStep();
        final double[] scratch = new double[3];
        final double[] tip = new double[3];
        final double[] line = new double[6];
        RigKinematics kinematics;
        PartCapsule capsule;
        double anchorX;
        double anchorY;
        double anchorZ;
        double lastTimeSeconds;
        boolean initialized;
        VoxelFrame lastFrame = VoxelFrame.EMPTY;

        InstanceState() {
            this.rope = kind == Kind.ROPE ? new RopeSim(ropeConfig) : null;
            this.cloth = kind == Kind.CLOTH ? new ClothSim(clothConfig) : null;
            this.pendulum = kind == Kind.PENDULUM ? new PendulumSim(pendulumConfig) : null;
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
        this.ropeConfig = ropeConfig != null ? ropeConfig : RopeConfig.DEFAULT;
        this.clothConfig = clothConfig != null ? clothConfig : ClothConfig.DEFAULT;
        this.pendulumConfig = pendulumConfig != null ? pendulumConfig : PendulumConfig.DEFAULT;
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
                config, null, null);
    }

    public static GeoPhysicsAttachment cloth(
            VoxelRigDef def, String boneName, ClothConfig config, double capsulePadding) {
        validate(def, boneName, capsulePadding);
        return new GeoPhysicsAttachment(
                Kind.CLOTH, def, boneName, capsulePadding, 0.0,
                null, config, null);
    }

    public static GeoPhysicsAttachment cloth(VoxelRigDef def, String boneName, ClothConfig config) {
        return cloth(def, boneName, config, 0.0);
    }

    public static GeoPhysicsAttachment pendulum(
            VoxelRigDef def, String boneName, PendulumConfig config, double capsulePadding) {
        validate(def, boneName, capsulePadding);
        return new GeoPhysicsAttachment(
                Kind.PENDULUM, def, boneName, capsulePadding, 0.0,
                null, null, config);
    }

    public static GeoPhysicsAttachment pendulum(
            VoxelRigDef def, String boneName, PendulumConfig config) {
        return pendulum(def, boneName, config, 0.0);
    }

    /**
     * Sets the RGB tint used for the baked attachment geometry.
     */
    public GeoPhysicsAttachment withColor(int rgb) {
        this.colorRgb = rgb & VoxelColor.RGB_MASK;
        return this;
    }

    public GeoPhysicsAttachment withColor(int r, int g, int b) {
        return withColor(((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF));
    }

    public GeoPhysicsAttachment withGridSpec(GridSpec spec) {
        this.gridSpec = Objects.requireNonNull(spec, "spec");
        return this;
    }

    public GeoPhysicsAttachment withShadow(boolean buildShadow) {
        this.buildShadow = buildShadow;
        return this;
    }

    public int colorRgb() {
        return colorRgb;
    }

    public GridSpec gridSpec() {
        return gridSpec;
    }

    public boolean buildShadow() {
        return buildShadow;
    }

    private InstanceState stateFor(long instanceId) {
        synchronized (states) {
            InstanceState state = states.get(instanceId);
            if (state == null) {
                state = new InstanceState();
                states.put(instanceId, state);
            }
            return state;
        }
    }

    private InstanceState peekState(long instanceId) {
        synchronized (states) {
            return states.get(instanceId);
        }
    }

    public boolean update(RigPose pose, double timeSec, double dt) {
        return update(pose, 0.0f, 0.0f, 0.0f, timeSec, dt);
    }

    /**
     * Legacy instance 0 update with an explicit simulation timestep. New renderers should use
     * {@link #stepAndBake(long, RigPose, float, float, float, double, boolean, GridBaker)} so each
     * rendered entity or block entity keeps independent physics state.
     */
    public boolean update(
            RigPose pose,
            float windX,
            float windY,
            float windZ,
            double timeSec,
            double dt) {
        InstanceState st = stateFor(0L);
        RigPose effectivePose = pose != null ? pose : RigPose.IDENTITY;
        RigKinematics solved = RigKinematics.solve(def, effectivePose);
        st.kinematics = solved;
        PartTransform transform = solved.transform(boneName);
        if (transform == null || transform.isPruned() || transform.isSelfHidden()) {
            st.capsule = null;
            return false;
        }
        st.capsule = solved.partCapsule(boneName, capsulePadding).orElse(null);
        if (!solved.worldPoint(boneName, 0.0, 0.0, 0.0, st.scratch)) {
            return false;
        }
        st.anchorX = st.scratch[0];
        st.anchorY = st.scratch[1];
        st.anchorZ = st.scratch[2];
        return switch (kind) {
            case ROPE -> updateRopeLegacy(st, windX, windY, windZ, timeSec, dt);
            case CLOTH -> updateClothLegacy(st, windX, windY, windZ, timeSec, dt);
            case PENDULUM -> st.pendulum.step(windX, windY, windZ, timeSec, dt);
        };
    }

    private boolean updateRopeLegacy(
            InstanceState st, float windX, float windY, float windZ, double timeSec, double dt) {
        double ex = st.anchorX;
        double ey = st.anchorY;
        double ez = st.anchorZ;
        if (ropeLength > 0.0
                && st.kinematics.worldPoint(boneName, 0.0, -ropeLength, 0.0, st.scratch)) {
            ex = st.scratch[0];
            ey = st.scratch[1];
            ez = st.scratch[2];
        }
        return st.rope.step(
                st.anchorX, st.anchorY, st.anchorZ, ex, ey, ez,
                windX, windY, windZ, timeSec, dt, 1.0);
    }

    private boolean updateClothLegacy(
            InstanceState st, float windX, float windY, float windZ, double timeSec, double dt) {
        double rightX = 1.0;
        double rightZ = 0.0;
        if (st.kinematics.worldDirection(boneName, 1.0, 0.0, 0.0, st.scratch)) {
            rightX = st.scratch[0];
            rightZ = st.scratch[2];
        }
        st.step.setWind(windX, windY, windZ);
        st.step.timeSec = timeSec;
        st.step.dt = dt;
        return st.cloth.stepMovingPinStrip(
                st.step, st.anchorX, st.anchorY, st.anchorZ, rightX, rightZ,
                0.0, 0.0, 0.0, 0.0,
                0.0, 0.0, 0.0);
    }

    /**
     * Advances this attachment's per-instance physics state using wall-clock time and returns an
     * immutable {@link VoxelFrame} in the rig-local coordinate space used by the attachment's
     * {@link VoxelRigDef}. The first call initializes placement and bakes immediately. Shadow-pass
     * calls reuse the last baked frame without stepping the simulation.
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
        InstanceState st = stateFor(instanceId);
        RigPose effectivePose = pose != null ? pose : RigPose.IDENTITY;
        RigKinematics solved = RigKinematics.solve(def, effectivePose);
        st.kinematics = solved;
        PartTransform transform = solved.transform(boneName);
        if (transform == null || transform.isPruned() || transform.isSelfHidden()) {
            st.capsule = null;
            st.lastFrame = VoxelFrame.EMPTY;
            return VoxelFrame.EMPTY;
        }
        st.capsule = solved.partCapsule(boneName, capsulePadding).orElse(null);
        if (!solved.worldPoint(boneName, 0.0, 0.0, 0.0, st.scratch)) {
            st.lastFrame = VoxelFrame.EMPTY;
            return VoxelFrame.EMPTY;
        }
        st.anchorX = st.scratch[0];
        st.anchorY = st.scratch[1];
        st.anchorZ = st.scratch[2];

        double now = Double.isFinite(nowTimeSeconds) ? nowTimeSeconds : 0.0;
        if (!st.initialized) {
            bakeState(st, windX, windY, windZ, now, 0.0, baker);
            st.lastTimeSeconds = now;
            st.initialized = true;
            return st.lastFrame;
        }
        if (shadowPass) {
            return st.lastFrame;
        }
        double rawDt = now - st.lastTimeSeconds;
        if (rawDt <= 1e-6) {
            return st.lastFrame;
        }
        double dt = Math.min(rawDt, 0.1);
        bakeState(st, windX, windY, windZ, now, dt, baker);
        st.lastTimeSeconds = now;
        return st.lastFrame;
    }

    private void bakeState(
            InstanceState st,
            float windX,
            float windY,
            float windZ,
            double timeSec,
            double dt,
            GridBaker baker) {
        GridBaker effectiveBaker = baker != null ? baker : ownedBaker;
        VoxelFrame previous = st.lastFrame == VoxelFrame.EMPTY ? null : st.lastFrame;
        VoxelFrame baked = switch (kind) {
            case ROPE -> bakeRope(st, windX, windY, windZ, timeSec, dt, effectiveBaker, previous);
            case CLOTH -> bakeCloth(st, windX, windY, windZ, timeSec, dt, effectiveBaker, previous);
            case PENDULUM -> bakePendulum(st, windX, windY, windZ, timeSec, dt, effectiveBaker, previous);
        };
        st.lastFrame = baked != null ? baked : VoxelFrame.EMPTY;
    }

    private VoxelFrame bakeRope(
            InstanceState st,
            float windX,
            float windY,
            float windZ,
            double timeSec,
            double dt,
            GridBaker baker,
            VoxelFrame previous) {
        double ex = st.anchorX;
        double ey = st.anchorY;
        double ez = st.anchorZ;
        if (ropeLength > 0.0
                && st.kinematics.worldPoint(boneName, 0.0, -ropeLength, 0.0, st.scratch)) {
            ex = st.scratch[0];
            ey = st.scratch[1];
            ez = st.scratch[2];
        }
        st.rope.step(
                st.anchorX, st.anchorY, st.anchorZ, ex, ey, ez,
                windX, windY, windZ, timeSec, dt, 1.0);
        double[] positions = st.rope.stablePositions();
        int[] pattern = { colorRgb };
        return baker.bakeCustom(
                gridSpec,
                previous,
                buildShadow,
                writer -> writer.drawPolyline(positions, st.rope.nodeCount(), pattern, PATTERN_REPEAT_VOXELS));
    }

    private VoxelFrame bakeCloth(
            InstanceState st,
            float windX,
            float windY,
            float windZ,
            double timeSec,
            double dt,
            GridBaker baker,
            VoxelFrame previous) {
        double rightX = 1.0;
        double rightZ = 0.0;
        if (st.kinematics.worldDirection(boneName, 1.0, 0.0, 0.0, st.scratch)) {
            rightX = st.scratch[0];
            rightZ = st.scratch[2];
        }
        if (Math.hypot(rightX, rightZ) <= 1e-6) {
            rightX = 1.0;
            rightZ = 0.0;
        }
        st.step.setWind(windX, windY, windZ);
        st.step.timeSec = timeSec;
        st.step.dt = dt;
        st.cloth.stepMovingPinStrip(
                st.step, st.anchorX, st.anchorY, st.anchorZ, rightX, rightZ,
                0.0, 0.0, 0.0, 0.0,
                0.0, 0.0, 0.0);
        double[] positions = st.cloth.stablePositions();
        VoxelTexture texture = VoxelTexture.solid(colorRgb);
        return baker.bakeCustom(
                gridSpec,
                previous,
                buildShadow,
                writer -> writer.drawClothGrid(positions, st.cloth.cols(), st.cloth.rows(), texture));
    }

    private VoxelFrame bakePendulum(
            InstanceState st,
            float windX,
            float windY,
            float windZ,
            double timeSec,
            double dt,
            GridBaker baker,
            VoxelFrame previous) {
        st.pendulum.step(windX, windY, windZ, timeSec, dt);
        st.pendulum.stablePointAt(st.pendulum.config().length(), st.tip);
        st.line[0] = st.anchorX;
        st.line[1] = st.anchorY;
        st.line[2] = st.anchorZ;
        st.line[3] = st.anchorX + st.tip[0];
        st.line[4] = st.anchorY + st.tip[1];
        st.line[5] = st.anchorZ + st.tip[2];
        int[] pattern = { colorRgb };
        return baker.bakeCustom(
                gridSpec,
                previous,
                buildShadow,
                writer -> writer.drawPolyline(st.line, 2, pattern, PATTERN_REPEAT_VOXELS));
    }

    public Kind kind() {
        return kind;
    }

    public String boneName() {
        return boneName;
    }

    public RigKinematics kinematics() {
        InstanceState st = peekState(0L);
        return st != null ? st.kinematics : null;
    }

    public RigKinematics kinematics(long instanceId) {
        InstanceState st = peekState(instanceId);
        return st != null ? st.kinematics : null;
    }

    public Optional<PartCapsule> capsule() {
        return capsule(0L);
    }

    public Optional<PartCapsule> capsule(long instanceId) {
        InstanceState st = peekState(instanceId);
        return Optional.ofNullable(st != null ? st.capsule : null);
    }

    public double anchorX() {
        InstanceState st = peekState(0L);
        return st != null ? st.anchorX : 0.0;
    }

    public double anchorY() {
        InstanceState st = peekState(0L);
        return st != null ? st.anchorY : 0.0;
    }

    public double anchorZ() {
        InstanceState st = peekState(0L);
        return st != null ? st.anchorZ : 0.0;
    }

    public RopeSim rope() {
        return stateFor(0L).rope;
    }

    public ClothSim cloth() {
        return stateFor(0L).cloth;
    }

    public PendulumSim pendulum() {
        return stateFor(0L).pendulum;
    }

    public VoxelFrame currentFrame(long instanceId) {
        InstanceState st = peekState(instanceId);
        return st != null ? st.lastFrame : VoxelFrame.EMPTY;
    }

    public void clearInstance(long instanceId) {
        synchronized (states) {
            states.remove(instanceId);
        }
    }

    public void clearAllInstances() {
        synchronized (states) {
            states.clear();
        }
    }

    public double[] positions() {
        stateFor(0L);
        return positions(0L);
    }

    public double[] positions(long instanceId) {
        InstanceState st = peekState(instanceId);
        if (st == null) {
            return new double[0];
        }
        if (st.rope != null) {
            return st.rope.positions().clone();
        }
        if (st.cloth != null) {
            return st.cloth.positions().clone();
        }
        if (st.pendulum != null) {
            return new double[] { st.pendulum.tiltX(), st.pendulum.tiltZ() };
        }
        return new double[0];
    }
}
