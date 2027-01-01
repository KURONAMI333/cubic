package com.kuronami.cubic.compat.geckolib.v1;

import com.geckolib.animatable.GeoAnimatable;
import com.geckolib.cache.model.BakedGeoModel;
import com.geckolib.cache.model.GeoBone;
import com.geckolib.constant.DataTickets;
import com.geckolib.constant.dataticket.DataTicket;
import com.geckolib.renderer.base.BoneSnapshots;
import com.geckolib.renderer.base.GeoRenderState;
import com.geckolib.renderer.base.GeoRenderer;
import com.geckolib.renderer.base.RenderPassInfo;
import com.geckolib.renderer.layer.GeoRenderLayer;
import com.kuronami.cubic.api.model.ModelPlacement;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.PartMask;
import com.kuronami.cubic.api.rig.RigKinematics;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTexture;
import com.kuronami.cubic.api.wind.WindSample;
import com.kuronami.cubic.api.wind.WorldWind;
import com.kuronami.cubic.client.v1.CubicRenderer;
import com.kuronami.cubic.client.v1.LightSampler;
import com.kuronami.cubic.client.v1.RenderOptions;
import com.kuronami.cubic.client.v1.ShaderCompat;
import com.kuronami.cubic.client.v1.TextureSampler;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * {@link GeoRenderLayer} bridging any existing GeckoLib 5.5.7 renderer to Cubic grid-locked
 * part rendering and/or {@link GeoPhysicsAttachment} cloth/rope/pendulum attachments (MC 26.3).
 *
 * <p>Extracts an immutable {@link RigPose} via {@link RenderPassInfo#addBoneUpdater} from
 * {@link BoneSnapshots}, hides replaced bones per-pass on {@link BoneSnapshots} without mutating
 * {@link GeoBone}, and submits immutable {@link VoxelFrame} snapshots to {@link CubicRenderer}.
 */
public class CubicGeoRenderLayer<T extends GeoAnimatable, O, R extends GeoRenderState>
        extends GeoRenderLayer<T, O, R> {

    private static final DataTicket<PassPoseSession> PASS_POSE_TICKET =
            DataTicket.create("cubic_layer_pass_pose", PassPoseSession.class);

    private static final class PassPoseSession {
        final RenderPassInfo<?> passInfo;
        volatile RigPose extractedPose;

        PassPoseSession(RenderPassInfo<?> passInfo) {
            this.passInfo = passInfo;
        }
    }

    private final List<GeoPhysicsAttachment> attachments = new ArrayList<>();
    private final GridBaker layerBaker = new GridBaker();

    private PartMask partMask;
    private boolean renderMaskedParts;
    private boolean hideMaskedBonesInGeckoLib;
    private GridSpec gridSpec = GridSpec.SUB_16;
    private GridLockMode gridLockMode = GridLockMode.ENTITY_TRANSLATED;
    private RenderOptions renderOptions = RenderOptions.DEFAULT;
    private boolean detectEmissive = false;
    private boolean buildShadow = true;
    private WorldWind windField = WorldWind.DEFAULT;
    private VoxelFrame lastPartFrame = null;
    private long lastTickTime = Long.MIN_VALUE;

    /**
     * Creates a physics-attachment layer (renders attachments without hiding GeckoLib model bones).
     */
    public CubicGeoRenderLayer(
            GeoRenderer<T, O, R> renderer, GeoPhysicsAttachment... attachments) {
        super(Objects.requireNonNull(renderer, "renderer"));
        this.partMask = PartMask.ALL;
        this.renderMaskedParts = false;
        this.hideMaskedBonesInGeckoLib = false;
        if (attachments != null) {
            for (GeoPhysicsAttachment attachment : attachments) {
                if (attachment != null) {
                    this.attachments.add(attachment);
                }
            }
        }
    }

    /**
     * Creates a partial grid-locked replacement layer that hides bones selected by {@code partMask}
     * in GeckoLib and renders them via Cubic's {@link CubicRenderer}.
     */
    public CubicGeoRenderLayer(
            GeoRenderer<T, O, R> renderer,
            PartMask partMask,
            GridSpec gridSpec,
            GridLockMode gridLockMode) {
        super(Objects.requireNonNull(renderer, "renderer"));
        this.partMask = partMask != null ? partMask : PartMask.ALL;
        this.renderMaskedParts = true;
        this.hideMaskedBonesInGeckoLib = true;
        this.gridSpec = gridSpec != null ? gridSpec : GridSpec.SUB_16;
        this.gridLockMode = gridLockMode != null ? gridLockMode : GridLockMode.ENTITY_TRANSLATED;
    }

    public CubicGeoRenderLayer<T, O, R> withAttachment(GeoPhysicsAttachment attachment) {
        if (attachment != null) {
            this.attachments.add(attachment);
        }
        return this;
    }

    public CubicGeoRenderLayer<T, O, R> withPartMask(
            PartMask partMask, boolean renderMaskedParts, boolean hideInGeckoLib) {
        this.partMask = partMask != null ? partMask : PartMask.ALL;
        this.renderMaskedParts = renderMaskedParts;
        this.hideMaskedBonesInGeckoLib = hideInGeckoLib;
        return this;
    }

    public CubicGeoRenderLayer<T, O, R> withGridSpec(GridSpec gridSpec) {
        this.gridSpec = Objects.requireNonNull(gridSpec, "gridSpec");
        return this;
    }

    public CubicGeoRenderLayer<T, O, R> withGridLockMode(GridLockMode mode) {
        this.gridLockMode = Objects.requireNonNull(mode, "mode");
        return this;
    }

    public CubicGeoRenderLayer<T, O, R> withRenderOptions(RenderOptions options) {
        this.renderOptions = Objects.requireNonNull(options, "options");
        return this;
    }

    public CubicGeoRenderLayer<T, O, R> withDetectEmissive(boolean detectEmissive) {
        this.detectEmissive = detectEmissive;
        return this;
    }

    public CubicGeoRenderLayer<T, O, R> withShadow(boolean buildShadow) {
        this.buildShadow = buildShadow;
        return this;
    }

    public CubicGeoRenderLayer<T, O, R> withWind(WorldWind windField) {
        this.windField = Objects.requireNonNull(windField, "windField");
        return this;
    }

    public List<GeoPhysicsAttachment> attachments() {
        return Collections.unmodifiableList(attachments);
    }

    @Override
    public void preRender(RenderPassInfo<R> renderPassInfo, SubmitNodeCollector collector) {
        if (!renderPassInfo.willRender() && !ShaderCompat.isShadowPass()) {
            return;
        }
        R state = renderPassInfo.renderState();
        PassPoseSession existing = state.getGeckolibData(PASS_POSE_TICKET);
        if (existing == null || existing.passInfo != renderPassInfo) {
            final PassPoseSession session = new PassPoseSession(renderPassInfo);
            state.addGeckolibData(PASS_POSE_TICKET, session);
            renderPassInfo.addBoneUpdater((info, snapshots) ->
                    session.extractedPose = GeoPoseBridge.extractPose(info.model(), snapshots));
        }

        if (hideMaskedBonesInGeckoLib) {
            final PartMask maskToHide = this.partMask;
            renderPassInfo.addBoneUpdater((info, snapshots) ->
                    hideMaskedBones(info.model(), snapshots, maskToHide));
        }
    }

    @Override
    public void submitRenderTask(RenderPassInfo<R> renderPassInfo, SubmitNodeCollector collector) {
        if (collector == null) {
            return;
        }
        boolean shadowPass = ShaderCompat.isShadowPass();
        if (!renderPassInfo.willRender() && !shadowPass) {
            return;
        }
        if (!renderMaskedParts && attachments.isEmpty()) {
            return;
        }

        PassPoseSession session = renderPassInfo.renderState().getGeckolibData(PASS_POSE_TICKET);
        if (session == null || session.passInfo != renderPassInfo) {
            return;
        }
        if (session.extractedPose == null) {
            renderPassInfo.renderPosed(() -> { });
        }
        RigPose pose = session.extractedPose != null ? session.extractedPose : RigPose.IDENTITY;

        BakedGeoModel model = renderPassInfo.model();
        VoxelRigDef baseDef = resolveRigDef(renderPassInfo, model);
        if (baseDef == null) {
            return;
        }

        Vec3 cameraPos = resolveCameraPos(renderPassInfo);
        Vec3 worldOrigin = resolveWorldOrigin(renderPassInfo);
        BlockPos blockOrigin = BlockPos.containing(worldOrigin.x, worldOrigin.y, worldOrigin.z);
        double residualX = worldOrigin.x - blockOrigin.getX();
        double residualY = worldOrigin.y - blockOrigin.getY();
        double residualZ = worldOrigin.z - blockOrigin.getZ();

        double offX;
        double offY;
        double offZ;
        if (gridLockMode == GridLockMode.WORLD_SNAPPED) {
            int n = gridSpec.cellsPerBlock();
            offX = Math.rint(residualX * n) / (double) n;
            offY = Math.rint(residualY * n) / (double) n;
            offZ = Math.rint(residualZ * n) / (double) n;
        } else {
            offX = residualX;
            offY = residualY;
            offZ = residualZ;
        }

        ClientLevel level = Minecraft.getInstance().level;
        LightSampler lightSampler = level != null
                ? LightSampler.fromLevel(level)
                : LightSampler.constant(renderPassInfo.packedLight());
        boolean isNether = renderOptions.isNether() || (level != null && level.dimension() == Level.NETHER);
        RenderOptions effectiveOpts = renderOptions
                .withNether(isNether)
                .withOffset(
                        (float) (renderOptions.offsetX() + offX),
                        (float) (renderOptions.offsetY() + offY),
                        (float) (renderOptions.offsetZ() + offZ));

        double frameWorldOriginX = blockOrigin.getX() + effectiveOpts.offsetX();
        double frameWorldOriginY = blockOrigin.getY() + effectiveOpts.offsetY();
        double frameWorldOriginZ = blockOrigin.getZ() + effectiveOpts.offsetZ();

        if (renderMaskedParts) {
            VoxelFrame partFrame = layerBaker.bake(
                    baseDef, pose, gridSpec, lastPartFrame, buildShadow, partMask);
            lastPartFrame = partFrame;
            if (partFrame != null && partFrame.tileCount() > 0) {
                submitImmutableFrame(
                        partFrame, blockOrigin, cameraPos, lightSampler, collector, effectiveOpts, shadowPass);
            }
        }

        if (!attachments.isEmpty()) {
            RigKinematics kinematics = RigKinematics.solve(baseDef, pose, PartMask.ALL);
            long gameTime = level != null ? level.getGameTime() : 0L;
            double timeSec = (gameTime + renderPassInfo.renderState().getPartialTick()) * 0.05;
            double dt = 0.0;
            if (!shadowPass) {
                if (lastTickTime == Long.MIN_VALUE) {
                    dt = 0.05;
                } else {
                    long deltaTicks = gameTime - lastTickTime;
                    if (deltaTicks > 0) {
                        dt = Math.min(0.25, deltaTicks * 0.05);
                    }
                }
                lastTickTime = gameTime;
            }
            WindSample wind = sampleWind(level, worldOrigin, timeSec);
            for (GeoPhysicsAttachment attachment : attachments) {
                VoxelFrame attFrame = attachment.stepAndBake(
                        kinematics,
                        worldOrigin.x, worldOrigin.y, worldOrigin.z,
                        frameWorldOriginX, frameWorldOriginY, frameWorldOriginZ,
                        wind, timeSec, dt, layerBaker, buildShadow);
                if (attFrame != null && attFrame.tileCount() > 0) {
                    submitImmutableFrame(
                            attFrame, blockOrigin, cameraPos, lightSampler, collector, effectiveOpts, shadowPass);
                }
            }
        }
    }

    /**
     * Resolves the {@link ModelPlacement} for the owning renderer and current render state.
     * Subclasses can override to supply entity yaw or block facing placement.
     */
    protected ModelPlacement resolvePlacement(RenderPassInfo<R> renderPassInfo) {
        R state = renderPassInfo.renderState();
        if (state instanceof EntityRenderState) {
            Float bodyYaw = state.getOrDefaultGeckolibData(DataTickets.ENTITY_BODY_YAW, 0.0f);
            return ModelPlacement.entityYaw(bodyYaw != null ? bodyYaw.doubleValue() : 0.0);
        }
        return ModelPlacement.ENTITY_ORIGIN;
    }

    private VoxelRigDef resolveRigDef(RenderPassInfo<R> renderPassInfo, BakedGeoModel model) {
        Identifier texId = getTextureResource(renderPassInfo.renderState());
        if (texId == null) {
            return null;
        }
        VoxelTexture tex = TextureSampler.readDynamic(texId);
        if (tex == null) {
            return null;
        }
        return GeoPoseBridge.toVoxelRigDef(model, tex, resolvePlacement(renderPassInfo), detectEmissive);
    }

    private WindSample sampleWind(ClientLevel level, Vec3 pos, double timeSec) {
        if (level == null || windField == null) {
            return WindSample.ZERO;
        }
        int dimKind = 0;
        if (level.dimension() == Level.NETHER) {
            dimKind = 1;
        } else if (level.dimension() == Level.END) {
            dimKind = 2;
        }
        float rain = level.getRainLevel(1.0f);
        float thunder = level.getThunderLevel(1.0f);
        return windField.sample(pos.x, pos.y, pos.z, timeSec, 1.0f, rain, thunder, dimKind);
    }

    private static void submitImmutableFrame(
            VoxelFrame frame,
            BlockPos blockOrigin,
            Vec3 cameraPos,
            LightSampler lightSampler,
            SubmitNodeCollector collector,
            RenderOptions opts,
            boolean shadowPass) {
        if (shadowPass) {
            CubicRenderer.drawShadow(frame, blockOrigin, cameraPos, collector, opts);
        } else {
            CubicRenderer.draw(frame, blockOrigin, cameraPos, lightSampler, collector, opts);
        }
    }

    private static Vec3 resolveCameraPos(RenderPassInfo<?> info) {
        if (info.cameraState() != null && info.cameraState().pos != null) {
            return info.cameraState().pos;
        }
        return Vec3.ZERO;
    }

    private static Vec3 resolveWorldOrigin(RenderPassInfo<?> info) {
        GeoRenderState state = info.renderState();
        if (state instanceof EntityRenderState es) {
            return new Vec3(es.x, es.y, es.z);
        }
        if (state instanceof BlockEntityRenderState bs && bs.blockPos != null) {
            return Vec3.atLowerCornerOf(bs.blockPos);
        }
        Vec3 pos = state.getGeckolibData(DataTickets.POSITION);
        return pos != null ? pos : Vec3.ZERO;
    }

    private static void hideMaskedBones(
            BakedGeoModel model, BoneSnapshots snapshots, PartMask mask) {
        GeoBone[] roots = model.topLevelBones();
        if (roots == null) {
            return;
        }
        for (GeoBone root : roots) {
            if (root != null) {
                hideMaskedRecursive(root, snapshots, mask);
            }
        }
    }

    private static void hideMaskedRecursive(
            GeoBone bone, BoneSnapshots snapshots, PartMask mask) {
        if (mask.matches(bone.name())) {
            snapshots.ifPresent(bone.name(), snap -> snap.skipRender(true));
        }
        GeoBone[] children = bone.children();
        if (children != null) {
            for (GeoBone child : children) {
                if (child != null) {
                    hideMaskedRecursive(child, snapshots, mask);
                }
            }
        }
    }
}
