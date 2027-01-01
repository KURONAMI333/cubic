package com.kuronami.cubic.compat.geckolib.v1;

import com.geckolib.animatable.GeoAnimatable;
import com.geckolib.cache.model.BakedGeoModel;
import com.geckolib.constant.DataTickets;
import com.geckolib.constant.dataticket.DataTicket;
import com.geckolib.model.GeoModel;
import com.geckolib.renderer.GeoEntityRenderer;
import com.geckolib.renderer.base.GeoRenderState;
import com.geckolib.renderer.base.RenderPassInfo;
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
import net.minecraft.client.renderer.OrderedSubmitNodeCollector;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.entity.state.LivingEntityRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Drop-in replacement for GeckoLib 5.5.7 {@link GeoEntityRenderer} that rasterizes animated entity
 * models onto Cubic's axis-aligned voxel grid with {@link GridLockMode} support,
 * {@link ShaderCompat#isShadowPass()} handling, and optional {@link GeoPhysicsAttachment}s (MC 26.3).
 */
public class CubicGeoEntityRenderer<T extends Entity & GeoAnimatable, R extends EntityRenderState>
        extends GeoEntityRenderer<T, R> {

    private static final DataTicket<PassPoseSession> ENTITY_PASS_POSE_TICKET =
            DataTicket.create("cubic_entity_pass_pose", PassPoseSession.class);

    private static final class PassPoseSession {
        final RenderPassInfo<?> passInfo;
        volatile RigPose extractedPose;

        PassPoseSession(RenderPassInfo<?> passInfo) {
            this.passInfo = passInfo;
        }
    }

    private final GridBaker baker = new GridBaker();
    private final List<GeoPhysicsAttachment> attachments = new ArrayList<>();

    private GridSpec gridSpec = GridSpec.SUB_16;
    private GridLockMode gridLockMode = GridLockMode.ENTITY_TRANSLATED;
    private RenderOptions renderOptions = RenderOptions.DEFAULT;
    private PartMask partMask = PartMask.ALL;
    private boolean detectEmissive = false;
    private boolean buildShadow = true;
    private WorldWind windField = WorldWind.DEFAULT;
    private VoxelFrame lastFrame = null;
    private long lastTickTime = Long.MIN_VALUE;

    public CubicGeoEntityRenderer(
            EntityRendererProvider.Context context, EntityType<? extends T> type) {
        super(context, type);
    }

    public CubicGeoEntityRenderer(
            EntityRendererProvider.Context context, GeoModel<T> model) {
        super(context, model);
    }

    @Override
    public CubicGeoEntityRenderer<T, R> withScale(float scale) {
        super.withScale(scale);
        return this;
    }

    @Override
    public CubicGeoEntityRenderer<T, R> withScale(float scaleWidth, float scaleHeight) {
        super.withScale(scaleWidth, scaleHeight);
        return this;
    }

    public CubicGeoEntityRenderer<T, R> withGridSpec(GridSpec gridSpec) {
        this.gridSpec = Objects.requireNonNull(gridSpec, "gridSpec");
        return this;
    }

    public CubicGeoEntityRenderer<T, R> withGridLockMode(GridLockMode mode) {
        this.gridLockMode = Objects.requireNonNull(mode, "mode");
        return this;
    }

    public CubicGeoEntityRenderer<T, R> withRenderOptions(RenderOptions options) {
        this.renderOptions = Objects.requireNonNull(options, "options");
        return this;
    }

    public CubicGeoEntityRenderer<T, R> withPartMask(PartMask partMask) {
        this.partMask = Objects.requireNonNull(partMask, "partMask");
        return this;
    }

    public CubicGeoEntityRenderer<T, R> withDetectEmissive(boolean detectEmissive) {
        this.detectEmissive = detectEmissive;
        return this;
    }

    public CubicGeoEntityRenderer<T, R> withShadow(boolean buildShadow) {
        this.buildShadow = buildShadow;
        return this;
    }

    public CubicGeoEntityRenderer<T, R> withPhysicsAttachment(GeoPhysicsAttachment attachment) {
        if (attachment != null) {
            this.attachments.add(attachment);
        }
        return this;
    }

    public CubicGeoEntityRenderer<T, R> withWind(WorldWind windField) {
        this.windField = Objects.requireNonNull(windField, "windField");
        return this;
    }

    public List<GeoPhysicsAttachment> physicsAttachments() {
        return Collections.unmodifiableList(attachments);
    }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void preRenderPass(RenderPassInfo renderPassInfo, SubmitNodeCollector collector) {
        super.preRenderPass(renderPassInfo, collector);
        GeoRenderState state = renderPassInfo.renderState();
        PassPoseSession existing = state.getGeckolibData(ENTITY_PASS_POSE_TICKET);
        if (existing == null || existing.passInfo != renderPassInfo) {
            final PassPoseSession session = new PassPoseSession(renderPassInfo);
            state.addGeckolibData(ENTITY_PASS_POSE_TICKET, session);
            renderPassInfo.addBoneUpdater((info, snapshots) ->
                    session.extractedPose = GeoPoseBridge.extractPose(info.model(), snapshots));
        }
    }

    @Override
    @SuppressWarnings({"rawtypes", "unchecked"})
    public void submitRenderTasks(
            RenderPassInfo renderPassInfo,
            OrderedSubmitNodeCollector collector,
            RenderType renderType) {
        boolean shadowPass = ShaderCompat.isShadowPass();
        if ((renderType == null && !shadowPass) || !(collector instanceof SubmitNodeCollector snc)) {
            return;
        }
        BakedGeoModel model = renderPassInfo.model();
        if (model == null || model.isMissingno()) {
            super.submitRenderTasks(renderPassInfo, collector, renderType);
            return;
        }

        R entityState = (R) renderPassInfo.renderState();
        GeoRenderState state = (GeoRenderState) entityState;
        PassPoseSession session = state.getGeckolibData(ENTITY_PASS_POSE_TICKET);
        if (session != null && session.passInfo == renderPassInfo && session.extractedPose == null) {
            renderPassInfo.renderPosed(() -> { });
        }
        RigPose pose = session != null && session.extractedPose != null
                ? session.extractedPose
                : RigPose.IDENTITY;

        Identifier textureId = getTextureLocation(entityState);
        if (textureId == null) {
            return;
        }
        VoxelTexture texture = TextureSampler.readDynamic(textureId);
        if (texture == null) {
            return;
        }

        float bodyYaw = state.getOrDefaultGeckolibData(DataTickets.ENTITY_BODY_YAW, 0.0f);
        float livingScale = entityState instanceof LivingEntityRenderState living ? living.scale : 1.0f;
        ModelPlacement placement = ModelPlacement.entityYaw(bodyYaw)
                .withScale(scaleWidth * livingScale, scaleHeight * livingScale);
        VoxelRigDef rigDef = GeoPoseBridge.toVoxelRigDef(model, texture, placement, detectEmissive);

        double wx = entityState.x;
        double wy = entityState.y;
        double wz = entityState.z;
        BlockPos origin = BlockPos.containing(wx, wy, wz);
        double residualX = wx - origin.getX();
        double residualY = wy - origin.getY();
        double residualZ = wz - origin.getZ();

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

        Vec3 cameraPos = renderPassInfo.cameraState() != null && renderPassInfo.cameraState().pos != null
                ? renderPassInfo.cameraState().pos
                : Vec3.ZERO;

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

        VoxelFrame baked = baker.bake(rigDef, pose, gridSpec, lastFrame, buildShadow, partMask);
        lastFrame = baked;
        if (baked != null && baked.tileCount() > 0) {
            if (shadowPass) {
                CubicRenderer.drawShadow(baked, origin, cameraPos, snc, effectiveOpts);
            } else {
                CubicRenderer.draw(baked, origin, cameraPos, lightSampler, snc, effectiveOpts);
            }
        }

        if (!attachments.isEmpty()) {
            RigKinematics kinematics = RigKinematics.solve(rigDef, pose, PartMask.ALL);
            long gameTime = level != null ? level.getGameTime() : 0L;
            double timeSec = (gameTime + state.getPartialTick()) * 0.05;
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
            double frameOriginX = origin.getX() + effectiveOpts.offsetX();
            double frameOriginY = origin.getY() + effectiveOpts.offsetY();
            double frameOriginZ = origin.getZ() + effectiveOpts.offsetZ();
            WindSample wind = sampleWind(level, wx, wy, wz, timeSec);
            for (GeoPhysicsAttachment attachment : attachments) {
                VoxelFrame attFrame = attachment.stepAndBake(
                        kinematics,
                        wx, wy, wz,
                        frameOriginX, frameOriginY, frameOriginZ,
                        wind, timeSec, dt, baker, buildShadow);
                if (attFrame != null && attFrame.tileCount() > 0) {
                    if (shadowPass) {
                        CubicRenderer.drawShadow(attFrame, origin, cameraPos, snc, effectiveOpts);
                    } else {
                        CubicRenderer.draw(attFrame, origin, cameraPos, lightSampler, snc, effectiveOpts);
                    }
                }
            }
        }
    }

    private WindSample sampleWind(
            ClientLevel level, double x, double y, double z, double timeSec) {
        if (level == null || windField == null) {
            return WindSample.ZERO;
        }
        int dimKind = 0;
        if (level.dimension() == Level.NETHER) {
            dimKind = 1;
        } else if (level.dimension() == Level.END) {
            dimKind = 2;
        }
        return windField.sample(
                x, y, z, timeSec, 1.0f,
                level.getRainLevel(1.0f), level.getThunderLevel(1.0f), dimKind);
    }
}
