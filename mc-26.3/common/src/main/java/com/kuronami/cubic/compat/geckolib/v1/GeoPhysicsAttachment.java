package com.kuronami.cubic.compat.geckolib.v1;

import com.kuronami.cubic.api.motion.ClothConfig;
import com.kuronami.cubic.api.motion.ClothSim;
import com.kuronami.cubic.api.motion.MotionStep;
import com.kuronami.cubic.api.motion.PendulumConfig;
import com.kuronami.cubic.api.motion.PendulumSim;
import com.kuronami.cubic.api.motion.RopeConfig;
import com.kuronami.cubic.api.motion.RopeSim;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigKinematics;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelColor;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTexture;
import com.kuronami.cubic.api.wind.WindSample;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * One-line attachment binding {@link ClothSim}, {@link RopeSim}, or {@link PendulumSim} to named
 * GeckoLib bones with automatic bone-anchor tracking, bone-capsule collision pushout, and
 * immutable {@link VoxelFrame} generation for deferred-submission safety (MC 26.3).
 */
public final class GeoPhysicsAttachment {

    /**
     * Supported physics attachment types.
     */
    public enum Kind {
        CLOTH,
        ROPE,
        PENDULUM
    }

    private final Kind kind;
    private final GridSpec spec;
    private final String anchorBone;
    private final String endBone;
    private final double anchorLocalX;
    private final double anchorLocalY;
    private final double anchorLocalZ;
    private final double endLocalX;
    private final double endLocalY;
    private final double endLocalZ;
    private final double rightLocalX;
    private final double rightLocalZ;
    private final double backNormalX;
    private final double backNormalY;
    private final double backNormalZ;
    private final double backPlaneOffset;
    private final double slackFactor;
    private final double capsulePadding;
    private final String[] colliderBones;
    private final VoxelTexture texture;
    private final int[] colorPattern;
    private final int patternRepeatVoxels;

    private final ClothConfig clothConfig;
    private final RopeConfig ropeConfig;
    private final PendulumConfig pendulumConfig;
    private final GridBaker ownedBaker = new GridBaker();
    private final Map<Long, InstanceState> instanceStates =
            GeoCompatSupport.newLruMap(GeoCompatSupport.MAX_INSTANCE_CACHE_ENTRIES);

    private static final class InstanceState {
        final ClothSim clothSim;
        final RopeSim ropeSim;
        final PendulumSim pendulumSim;
        final MotionStep stepScratch = new MotionStep();

        VoxelFrame lastFrame = VoxelFrame.EMPTY;
        double lastAnchorX = Double.NaN;
        double lastAnchorY = Double.NaN;
        double lastAnchorZ = Double.NaN;
        double lastFrameOriginX = Double.NaN;
        double lastFrameOriginY = Double.NaN;
        double lastFrameOriginZ = Double.NaN;
        double lastTimeSeconds = Double.NaN;

        InstanceState(
                Kind kind,
                ClothConfig clothConfig,
                RopeConfig ropeConfig,
                PendulumConfig pendulumConfig) {
            this.clothSim = kind == Kind.CLOTH ? new ClothSim(clothConfig) : null;
            this.ropeSim = kind == Kind.ROPE ? new RopeSim(ropeConfig) : null;
            this.pendulumSim = kind == Kind.PENDULUM ? new PendulumSim(pendulumConfig) : null;
        }
    }

    private GeoPhysicsAttachment(
            Kind kind,
            GridSpec spec,
            String anchorBone,
            String endBone,
            double anchorLocalX,
            double anchorLocalY,
            double anchorLocalZ,
            double endLocalX,
            double endLocalY,
            double endLocalZ,
            double rightLocalX,
            double rightLocalZ,
            double backNormalX,
            double backNormalY,
            double backNormalZ,
            double backPlaneOffset,
            double slackFactor,
            double capsulePadding,
            String[] colliderBones,
            VoxelTexture texture,
            int[] colorPattern,
            int patternRepeatVoxels,
            ClothConfig clothConfig,
            RopeConfig ropeConfig,
            PendulumConfig pendulumConfig) {
        this.kind = kind;
        this.spec = spec;
        this.anchorBone = anchorBone;
        this.endBone = endBone;
        this.anchorLocalX = anchorLocalX;
        this.anchorLocalY = anchorLocalY;
        this.anchorLocalZ = anchorLocalZ;
        this.endLocalX = endLocalX;
        this.endLocalY = endLocalY;
        this.endLocalZ = endLocalZ;
        this.rightLocalX = rightLocalX;
        this.rightLocalZ = rightLocalZ;
        this.backNormalX = backNormalX;
        this.backNormalY = backNormalY;
        this.backNormalZ = backNormalZ;
        this.backPlaneOffset = backPlaneOffset;
        this.slackFactor = slackFactor;
        this.capsulePadding = capsulePadding;
        this.colliderBones = colliderBones;
        this.texture = texture;
        this.colorPattern = colorPattern;
        this.patternRepeatVoxels = patternRepeatVoxels;
        this.clothConfig = clothConfig;
        this.ropeConfig = ropeConfig;
        this.pendulumConfig = pendulumConfig;
    }

    /**
     * Attaches a moving-pin cloth strip (e.g. cape, banner, scarf) to {@code anchorBone}.
     */
    public static GeoPhysicsAttachment cloth(
            String anchorBone,
            ClothConfig config,
            VoxelTexture texture,
            GridSpec spec,
            String... colliderBones) {
        return clothBuilder(anchorBone, texture, spec)
                .clothConfig(config)
                .colliderBones(colliderBones)
                .build();
    }

    /**
     * Attaches a pinned-ends rope/chain between {@code startBone} and {@code endBone}.
     */
    public static GeoPhysicsAttachment rope(
            String startBone,
            String endBone,
            RopeConfig config,
            int packedColor,
            GridSpec spec,
            String... colliderBones) {
        return ropeBuilder(startBone, endBone, spec)
                .ropeConfig(config)
                .solidColor(packedColor)
                .colliderBones(colliderBones)
                .build();
    }

    /**
     * Attaches a damped 2-axis pendulum (e.g. hanging lantern, charm, tassel) to {@code anchorBone}.
     */
    public static GeoPhysicsAttachment pendulum(
            String anchorBone,
            PendulumConfig config,
            int packedColor,
            GridSpec spec,
            String... colliderBones) {
        return pendulumBuilder(anchorBone, spec)
                .pendulumConfig(config)
                .solidColor(packedColor)
                .colliderBones(colliderBones)
                .build();
    }

    public static ClothBuilder clothBuilder(String anchorBone, VoxelTexture texture, GridSpec spec) {
        return new ClothBuilder(anchorBone, texture, spec);
    }

    public static RopeBuilder ropeBuilder(String startBone, String endBone, GridSpec spec) {
        return new RopeBuilder(startBone, endBone, spec);
    }

    public static PendulumBuilder pendulumBuilder(String anchorBone, GridSpec spec) {
        return new PendulumBuilder(anchorBone, spec);
    }

    /**
     * Steps the physics simulation for a specific {@code instanceId} using wall/game time
     * {@code nowTimeSeconds}, returning the cached immutable {@link VoxelFrame} unchanged when
     * {@code shadowPass} is {@code true} or elapsed {@code rawDt <= 1e-6}.
     */
    public VoxelFrame stepAndBake(
            long instanceId,
            RigKinematics kinematics,
            BlockPos worldOrigin,
            WindSample wind,
            double nowTimeSeconds,
            boolean shadowPass,
            GridBaker baker) {
        Objects.requireNonNull(worldOrigin, "worldOrigin");
        double ox = worldOrigin.getX();
        double oy = worldOrigin.getY();
        double oz = worldOrigin.getZ();
        return stepAndBake(
                instanceId, kinematics,
                ox, oy, oz, ox, oy, oz,
                wind, nowTimeSeconds, shadowPass, baker, true);
    }

    /**
     * Steps the physics simulation for a specific {@code instanceId} against {@code kinematics},
     * separating per-instance simulation state and {@code dt} tracking via a 256-entry LRU cache.
     *
     * <p>On the first call for {@code instanceId}, performs initial placement and initial bake
     * without advancing time. When {@code shadowPass} is {@code true} or
     * {@code nowTimeSeconds - lastTimeSeconds <= 1e-6}, returns the cached immutable
     * {@link VoxelFrame} without stepping physics.
     */
    public VoxelFrame stepAndBake(
            long instanceId,
            RigKinematics kinematics,
            double rigOriginX,
            double rigOriginY,
            double rigOriginZ,
            double frameOriginX,
            double frameOriginY,
            double frameOriginZ,
            WindSample wind,
            double nowTimeSeconds,
            boolean shadowPass,
            GridBaker baker,
            boolean buildShadow) {
        Objects.requireNonNull(kinematics, "kinematics");
        Objects.requireNonNull(baker, "baker");

        InstanceState state = getOrCreateState(instanceId);
        synchronized (state) {
            if (shadowPass) {
                return state.lastFrame;
            }
            double effectiveTime = Double.isFinite(nowTimeSeconds) ? nowTimeSeconds : 0.0;
            double dt;
            if (Double.isNaN(state.lastTimeSeconds)) {
                dt = 0.0;
                state.lastTimeSeconds = effectiveTime;
            } else {
                if (!Double.isFinite(nowTimeSeconds)) {
                    return state.lastFrame;
                }
                double rawDt = nowTimeSeconds - state.lastTimeSeconds;
                if (rawDt <= 1e-6) {
                    return state.lastFrame;
                }
                dt = Math.min(rawDt, 0.1);
                state.lastTimeSeconds = nowTimeSeconds;
            }
            return stepAndBakeState(
                    state, kinematics,
                    rigOriginX, rigOriginY, rigOriginZ,
                    frameOriginX, frameOriginY, frameOriginZ,
                    wind, effectiveTime, dt, baker, buildShadow);
        }
    }

    /**
     * Steps the physics simulation against {@code kinematics} (default {@code instanceId = 0L}) and
     * returns an immutable {@link VoxelFrame} positioned relative to
     * {@code (frameOriginX, frameOriginY, frameOriginZ)}.
     */
    public VoxelFrame stepAndBake(
            RigKinematics kinematics,
            double rigOriginX,
            double rigOriginY,
            double rigOriginZ,
            double frameOriginX,
            double frameOriginY,
            double frameOriginZ,
            WindSample wind,
            double timeSec,
            double dt) {
        return stepAndBake(
                kinematics,
                rigOriginX, rigOriginY, rigOriginZ,
                frameOriginX, frameOriginY, frameOriginZ,
                wind, timeSec, dt, ownedBaker, true);
    }

    /**
     * Steps the physics simulation against {@code kinematics} (default {@code instanceId = 0L})
     * using the caller's {@link GridBaker} and returns an immutable {@link VoxelFrame} ready for
     * {@code CubicRenderer.draw}.
     */
    public VoxelFrame stepAndBake(
            RigKinematics kinematics,
            double rigOriginX,
            double rigOriginY,
            double rigOriginZ,
            double frameOriginX,
            double frameOriginY,
            double frameOriginZ,
            WindSample wind,
            double timeSec,
            double dt,
            GridBaker baker,
            boolean buildShadow) {
        Objects.requireNonNull(kinematics, "kinematics");
        Objects.requireNonNull(baker, "baker");

        InstanceState state = getOrCreateState(0L);
        synchronized (state) {
            return stepAndBakeState(
                    state, kinematics,
                    rigOriginX, rigOriginY, rigOriginZ,
                    frameOriginX, frameOriginY, frameOriginZ,
                    wind, timeSec, dt, baker, buildShadow);
        }
    }

    private InstanceState getOrCreateState(long instanceId) {
        synchronized (instanceStates) {
            InstanceState existing = instanceStates.get(instanceId);
            if (existing != null) {
                return existing;
            }
            InstanceState created = new InstanceState(kind, clothConfig, ropeConfig, pendulumConfig);
            instanceStates.put(instanceId, created);
            return created;
        }
    }

    private VoxelFrame stepAndBakeState(
            InstanceState state,
            RigKinematics kinematics,
            double rigOriginX,
            double rigOriginY,
            double rigOriginZ,
            double frameOriginX,
            double frameOriginY,
            double frameOriginZ,
            WindSample wind,
            double timeSec,
            double dt,
            GridBaker baker,
            boolean buildShadow) {
        Optional<Vec3> anchorOpt = GeoPoseBridge.extractBoneWorldPoint(
                kinematics, anchorBone,
                anchorLocalX, anchorLocalY, anchorLocalZ,
                rigOriginX, rigOriginY, rigOriginZ);
        if (anchorOpt.isEmpty()) {
            state.lastFrame = VoxelFrame.EMPTY;
            return VoxelFrame.EMPTY;
        }
        Vec3 anchor = anchorOpt.get();

        WindSample effectiveWind = wind != null ? wind : WindSample.ZERO;
        state.stepScratch.clearAllConstraints();
        state.stepScratch.setWind(effectiveWind.x(), effectiveWind.y(), effectiveWind.z());
        state.stepScratch.timeSec = Double.isFinite(timeSec) ? timeSec : 0.0;
        state.stepScratch.dt = Double.isFinite(dt) && dt > 0.0 ? dt : 0.0;

        if (colliderBones != null && colliderBones.length > 0) {
            GeoPoseBridge.applyBoneCapsules(
                    kinematics, state.stepScratch,
                    rigOriginX, rigOriginY, rigOriginZ,
                    capsulePadding, colliderBones);
        }

        boolean originMoved = Double.compare(state.lastFrameOriginX, frameOriginX) != 0
                || Double.compare(state.lastFrameOriginY, frameOriginY) != 0
                || Double.compare(state.lastFrameOriginZ, frameOriginZ) != 0;

        VoxelFrame baked = switch (kind) {
            case CLOTH -> stepAndBakeCloth(
                    state, kinematics, anchor, frameOriginX, frameOriginY, frameOriginZ,
                    state.stepScratch.dt, originMoved, baker, buildShadow);
            case ROPE -> stepAndBakeRope(
                    state, kinematics, anchor, rigOriginX, rigOriginY, rigOriginZ,
                    frameOriginX, frameOriginY, frameOriginZ,
                    originMoved, baker, buildShadow);
            case PENDULUM -> stepAndBakePendulum(
                    state, anchor, frameOriginX, frameOriginY, frameOriginZ,
                    originMoved, baker, buildShadow);
        };

        state.lastAnchorX = anchor.x;
        state.lastAnchorY = anchor.y;
        state.lastAnchorZ = anchor.z;
        state.lastFrameOriginX = frameOriginX;
        state.lastFrameOriginY = frameOriginY;
        state.lastFrameOriginZ = frameOriginZ;
        state.lastFrame = baked;
        return baked;
    }

    private VoxelFrame stepAndBakeCloth(
            InstanceState state,
            RigKinematics kinematics,
            Vec3 anchor,
            double frameOriginX,
            double frameOriginY,
            double frameOriginZ,
            double dt,
            boolean originMoved,
            GridBaker baker,
            boolean buildShadow) {
        double velX = 0.0;
        double velY = 0.0;
        double velZ = 0.0;
        if (Double.isFinite(state.lastAnchorX) && dt > 1e-6) {
            velX = (anchor.x - state.lastAnchorX) / dt;
            velY = (anchor.y - state.lastAnchorY) / dt;
            velZ = (anchor.z - state.lastAnchorZ) / dt;
        }

        Optional<Vec3> rightOpt = GeoPoseBridge.extractBoneDirection(
                kinematics, anchorBone, rightLocalX, 0.0, rightLocalZ);
        double rx = rightOpt.map(v -> v.x).orElse(rightLocalX);
        double rz = rightOpt.map(v -> v.z).orElse(rightLocalZ);
        if (Math.hypot(rx, rz) <= 1e-6) {
            rx = 1.0;
            rz = 0.0;
        }

        double bnx = 0.0;
        double bny = 0.0;
        double bnz = 0.0;
        if (backNormalX != 0.0 || backNormalY != 0.0 || backNormalZ != 0.0) {
            Optional<Vec3> backOpt = GeoPoseBridge.extractBoneDirection(
                    kinematics, anchorBone, backNormalX, backNormalY, backNormalZ);
            if (backOpt.isPresent()) {
                bnx = backOpt.get().x;
                bny = backOpt.get().y;
                bnz = backOpt.get().z;
            }
        }

        ClothSim sim = state.clothSim;
        boolean changed = sim.stepMovingPinStrip(
                state.stepScratch,
                anchor.x, anchor.y, anchor.z,
                rx, rz,
                bnx, bny, bnz, backPlaneOffset,
                velX, velY, velZ);
        if (!changed && !originMoved && state.lastFrame != VoxelFrame.EMPTY) {
            return state.lastFrame;
        }

        double[] worldStable = sim.stablePositions();
        double[] local = new double[worldStable.length];
        for (int i = 0; i < worldStable.length; i += 3) {
            local[i] = worldStable[i] - frameOriginX;
            local[i + 1] = worldStable[i + 1] - frameOriginY;
            local[i + 2] = worldStable[i + 2] - frameOriginZ;
        }
        return baker.bakeCustom(
                spec,
                state.lastFrame == VoxelFrame.EMPTY ? null : state.lastFrame,
                buildShadow,
                writer -> writer.drawClothGrid(local, sim.cols(), sim.rows(), texture));
    }

    private VoxelFrame stepAndBakeRope(
            InstanceState state,
            RigKinematics kinematics,
            Vec3 start,
            double rigOriginX,
            double rigOriginY,
            double rigOriginZ,
            double frameOriginX,
            double frameOriginY,
            double frameOriginZ,
            boolean originMoved,
            GridBaker baker,
            boolean buildShadow) {
        Optional<Vec3> endOpt = GeoPoseBridge.extractBoneWorldPoint(
                kinematics, endBone,
                endLocalX, endLocalY, endLocalZ,
                rigOriginX, rigOriginY, rigOriginZ);
        if (endOpt.isEmpty()) {
            return VoxelFrame.EMPTY;
        }
        Vec3 end = endOpt.get();
        RopeSim sim = state.ropeSim;
        boolean changed = sim.step(
                start.x, start.y, start.z,
                end.x, end.y, end.z,
                state.stepScratch, slackFactor);
        if (!changed && !originMoved && state.lastFrame != VoxelFrame.EMPTY) {
            return state.lastFrame;
        }
        double[] worldStable = sim.stablePositions();
        double[] local = new double[worldStable.length];
        for (int i = 0; i < worldStable.length; i += 3) {
            local[i] = worldStable[i] - frameOriginX;
            local[i + 1] = worldStable[i + 1] - frameOriginY;
            local[i + 2] = worldStable[i + 2] - frameOriginZ;
        }
        return baker.bakeCustom(
                spec,
                state.lastFrame == VoxelFrame.EMPTY ? null : state.lastFrame,
                buildShadow,
                writer -> writer.drawPolyline(local, sim.nodeCount(), colorPattern, patternRepeatVoxels));
    }

    private VoxelFrame stepAndBakePendulum(
            InstanceState state,
            Vec3 anchor,
            double frameOriginX,
            double frameOriginY,
            double frameOriginZ,
            boolean originMoved,
            GridBaker baker,
            boolean buildShadow) {
        PendulumSim sim = state.pendulumSim;
        boolean changed = sim.step(
                state.stepScratch.windX, state.stepScratch.windY, state.stepScratch.windZ,
                state.stepScratch.timeSec, state.stepScratch.dt);
        boolean anchorMoved = Double.compare(state.lastAnchorX, anchor.x) != 0
                || Double.compare(state.lastAnchorY, anchor.y) != 0
                || Double.compare(state.lastAnchorZ, anchor.z) != 0;
        if (!changed && !anchorMoved && !originMoved && state.lastFrame != VoxelFrame.EMPTY) {
            return state.lastFrame;
        }
        double[] tipOffset = new double[3];
        sim.stablePointAt(sim.config().length(), tipOffset);
        double x0 = anchor.x - frameOriginX;
        double y0 = anchor.y - frameOriginY;
        double z0 = anchor.z - frameOriginZ;
        double x1 = x0 + tipOffset[0];
        double y1 = y0 + tipOffset[1];
        double z1 = z0 + tipOffset[2];
        double[] line = { x0, y0, z0, x1, y1, z1 };
        return baker.bakeCustom(
                spec,
                state.lastFrame == VoxelFrame.EMPTY ? null : state.lastFrame,
                buildShadow,
                writer -> writer.drawPolyline(line, 2, colorPattern, patternRepeatVoxels));
    }

    public Kind kind() {
        return kind;
    }

    public GridSpec spec() {
        return spec;
    }

    public String anchorBone() {
        return anchorBone;
    }

    public VoxelFrame currentFrame() {
        return currentFrame(0L);
    }

    public VoxelFrame currentFrame(long instanceId) {
        InstanceState state = instanceStates.get(instanceId);
        return state != null ? state.lastFrame : VoxelFrame.EMPTY;
    }

    public void reset(long instanceId) {
        instanceStates.remove(instanceId);
    }

    public void reset() {
        instanceStates.clear();
        ownedBaker.trimPool();
    }

    public static final class ClothBuilder {
        private final String anchorBone;
        private final VoxelTexture texture;
        private final GridSpec spec;
        private ClothConfig config = ClothConfig.DEFAULT;
        private double localX;
        private double localY;
        private double localZ;
        private double rightLocalX = 1.0;
        private double rightLocalZ = 0.0;
        private double backNx;
        private double backNy;
        private double backNz;
        private double backOffset = 0.08;
        private double capsulePadding = 0.05;
        private String[] colliderBones = new String[0];

        private ClothBuilder(String anchorBone, VoxelTexture texture, GridSpec spec) {
            this.anchorBone = Objects.requireNonNull(anchorBone, "anchorBone");
            this.texture = Objects.requireNonNull(texture, "texture");
            this.spec = Objects.requireNonNull(spec, "spec");
        }

        public ClothBuilder clothConfig(ClothConfig config) {
            this.config = Objects.requireNonNull(config, "config");
            return this;
        }

        public ClothBuilder anchorOffset(double x, double y, double z) {
            this.localX = x;
            this.localY = y;
            this.localZ = z;
            return this;
        }

        public ClothBuilder localRightAxis(double rx, double rz) {
            this.rightLocalX = rx;
            this.rightLocalZ = rz;
            return this;
        }

        public ClothBuilder backPlane(double nx, double ny, double nz, double minDist) {
            this.backNx = nx;
            this.backNy = ny;
            this.backNz = nz;
            this.backOffset = minDist;
            return this;
        }

        public ClothBuilder capsulePadding(double padding) {
            this.capsulePadding = padding;
            return this;
        }

        public ClothBuilder colliderBones(String... bones) {
            this.colliderBones = bones != null ? bones.clone() : new String[0];
            return this;
        }

        public GeoPhysicsAttachment build() {
            return new GeoPhysicsAttachment(
                    Kind.CLOTH, spec, anchorBone, null,
                    localX, localY, localZ, 0.0, 0.0, 0.0,
                    rightLocalX, rightLocalZ,
                    backNx, backNy, backNz, backOffset,
                    1.0, capsulePadding, colliderBones,
                    texture, null, 1,
                    config, null, null);
        }
    }

    public static final class RopeBuilder {
        private final String startBone;
        private final String endBone;
        private final GridSpec spec;
        private RopeConfig config = RopeConfig.DEFAULT;
        private double startX;
        private double startY;
        private double startZ;
        private double endX;
        private double endY;
        private double endZ;
        private double slackFactor = 1.08;
        private double capsulePadding = 0.05;
        private String[] colliderBones = new String[0];
        private int[] colorPattern = new int[] { VoxelColor.pack(200, 160, 100, false) };
        private int patternRepeatVoxels = 1;

        private RopeBuilder(String startBone, String endBone, GridSpec spec) {
            this.startBone = Objects.requireNonNull(startBone, "startBone");
            this.endBone = Objects.requireNonNull(endBone, "endBone");
            this.spec = Objects.requireNonNull(spec, "spec");
        }

        public RopeBuilder ropeConfig(RopeConfig config) {
            this.config = Objects.requireNonNull(config, "config");
            return this;
        }

        public RopeBuilder startOffset(double x, double y, double z) {
            this.startX = x;
            this.startY = y;
            this.startZ = z;
            return this;
        }

        public RopeBuilder endOffset(double x, double y, double z) {
            this.endX = x;
            this.endY = y;
            this.endZ = z;
            return this;
        }

        public RopeBuilder slackFactor(double slackFactor) {
            this.slackFactor = slackFactor;
            return this;
        }

        public RopeBuilder solidColor(int packedColor) {
            this.colorPattern = new int[] { packedColor };
            this.patternRepeatVoxels = 1;
            return this;
        }

        public RopeBuilder colorPattern(int[] pattern, int repeatVoxels) {
            Objects.requireNonNull(pattern, "pattern");
            this.colorPattern = Arrays.copyOf(pattern, pattern.length);
            this.patternRepeatVoxels = Math.max(1, repeatVoxels);
            return this;
        }

        public RopeBuilder capsulePadding(double padding) {
            this.capsulePadding = padding;
            return this;
        }

        public RopeBuilder colliderBones(String... bones) {
            this.colliderBones = bones != null ? bones.clone() : new String[0];
            return this;
        }

        public GeoPhysicsAttachment build() {
            return new GeoPhysicsAttachment(
                    Kind.ROPE, spec, startBone, endBone,
                    startX, startY, startZ, endX, endY, endZ,
                    1.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                    slackFactor, capsulePadding, colliderBones,
                    null, colorPattern, patternRepeatVoxels,
                    null, config, null);
        }
    }

    public static final class PendulumBuilder {
        private final String anchorBone;
        private final GridSpec spec;
        private PendulumConfig config = PendulumConfig.DEFAULT;
        private double localX;
        private double localY;
        private double localZ;
        private double capsulePadding = 0.05;
        private String[] colliderBones = new String[0];
        private int[] colorPattern = new int[] { VoxelColor.pack(220, 190, 90, false) };
        private int patternRepeatVoxels = 1;

        private PendulumBuilder(String anchorBone, GridSpec spec) {
            this.anchorBone = Objects.requireNonNull(anchorBone, "anchorBone");
            this.spec = Objects.requireNonNull(spec, "spec");
        }

        public PendulumBuilder pendulumConfig(PendulumConfig config) {
            this.config = Objects.requireNonNull(config, "config");
            return this;
        }

        public PendulumBuilder anchorOffset(double x, double y, double z) {
            this.localX = x;
            this.localY = y;
            this.localZ = z;
            return this;
        }

        public PendulumBuilder solidColor(int packedColor) {
            this.colorPattern = new int[] { packedColor };
            this.patternRepeatVoxels = 1;
            return this;
        }

        public PendulumBuilder colorPattern(int[] pattern, int repeatVoxels) {
            Objects.requireNonNull(pattern, "pattern");
            this.colorPattern = Arrays.copyOf(pattern, pattern.length);
            this.patternRepeatVoxels = Math.max(1, repeatVoxels);
            return this;
        }

        public PendulumBuilder capsulePadding(double padding) {
            this.capsulePadding = padding;
            return this;
        }

        public PendulumBuilder colliderBones(String... bones) {
            this.colliderBones = bones != null ? bones.clone() : new String[0];
            return this;
        }

        public GeoPhysicsAttachment build() {
            return new GeoPhysicsAttachment(
                    Kind.PENDULUM, spec, anchorBone, null,
                    localX, localY, localZ, 0.0, 0.0, 0.0,
                    1.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                    1.0, capsulePadding, colliderBones,
                    null, colorPattern, patternRepeatVoxels,
                    null, null, config);
        }
    }
}
