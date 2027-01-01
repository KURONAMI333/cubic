package com.kuronami.cubic.compat.geckolib.v1;

import com.kuronami.cubic.api.model.ModelPlacement;
import com.kuronami.cubic.api.model.UvCompatibilityMode;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.PartMask;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.client.v1.CubicClientModels;
import com.kuronami.cubic.client.v1.CubicRenderer;
import com.kuronami.cubic.client.v1.LightSampler;
import com.kuronami.cubic.client.v1.RenderOptions;
import com.kuronami.cubic.client.v1.ShaderCompat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.renderer.GeoEntityRenderer;
import software.bernie.geckolib.util.RenderUtil;

/**
 * Drop-in {@link GeoEntityRenderer} replacement supporting both per-bone cubic frame overrides and
 * automatic full/masked world-grid-locked rasterization via {@link #withFullGridLock(GridSpec)}
 * with selectable {@link GridLockMode} and shader shadow pass support.
 */
public class CubicGeoEntityRenderer<T extends Entity & GeoAnimatable> extends GeoEntityRenderer<T> {

    private final Map<String, CubicGeoRenderLayer.FrameSupplier> cubicFrames = new LinkedHashMap<>();
    private final GridBaker gridBaker = new GridBaker();
    private RenderOptions renderOptions = RenderOptions.DEFAULT;
    private GridLockMode gridLockMode = GridLockMode.ENTITY_TRANSLATED;
    private GridSpec fullGridSpec;
    private PartMask partMask = PartMask.ALL;
    private boolean detectEmissive;
    private boolean buildShadow = true;
    private VoxelFrame lastFullFrame = VoxelFrame.EMPTY;
    private RigPose currentPose = RigPose.IDENTITY;
    private BakedGeoModel currentModel;
    private boolean posePrepared;
    private VoxelRigDef currentFullRig;
    private boolean mainPassAllowed;
    private RenderType currentRenderType;
    private int currentRenderColour = 0xFFFFFFFF;
    private int currentRenderPackedOverlay = OverlayTexture.NO_OVERLAY;

    public CubicGeoEntityRenderer(EntityRendererProvider.Context context, net.minecraft.world.entity.EntityType<? extends T> type) {
        super(context, type);
    }

    public CubicGeoEntityRenderer(EntityRendererProvider.Context context, software.bernie.geckolib.model.GeoModel<T> model) {
        super(context, model);
    }

    /**
     * Enables automatic world-grid-locked rasterization of the entire entity model (or the subset
     * selected by {@link #withPartMask(PartMask)}) using Cubic's voxel lattice.
     */
    public CubicGeoEntityRenderer<T> withFullGridLock(GridSpec spec) {
        this.fullGridSpec = Objects.requireNonNull(spec, "spec");
        return this;
    }

    public CubicGeoEntityRenderer<T> withPartMask(PartMask mask) {
        this.partMask = mask != null ? mask : PartMask.ALL;
        return this;
    }

    public CubicGeoEntityRenderer<T> withDetectEmissive(boolean detectEmissive) {
        this.detectEmissive = detectEmissive;
        return this;
    }

    public CubicGeoEntityRenderer<T> withShadow(boolean buildShadow) {
        this.buildShadow = buildShadow;
        return this;
    }

    public CubicGeoEntityRenderer<T> addCubicBone(String boneName, VoxelFrame frame) {
        if (boneName != null) {
            cubicFrames.put(boneName, (pose, partialTick) -> frame);
        }
        return this;
    }

    public CubicGeoEntityRenderer<T> addCubicBone(String boneName, CubicGeoRenderLayer.FrameSupplier supplier) {
        if (boneName != null && supplier != null) {
            cubicFrames.put(boneName, supplier);
        }
        return this;
    }

    public CubicGeoEntityRenderer<T> withGridLockMode(GridLockMode mode) {
        this.gridLockMode = mode != null ? mode : GridLockMode.ENTITY_TRANSLATED;
        return this;
    }

    public CubicGeoEntityRenderer<T> withRenderOptions(RenderOptions options) {
        this.renderOptions = options != null ? options : RenderOptions.DEFAULT;
        return this;
    }

    public GridLockMode gridLockMode() {
        return gridLockMode;
    }

    protected ModelPlacement resolveEntityPlacement(T entity, float partialTick) {
        float bodyYaw = entity instanceof LivingEntity living
                ? Mth.rotLerp(partialTick, living.yBodyRotO, living.yBodyRot)
                : Mth.rotLerp(partialTick, entity.yRotO, entity.getYRot());
        ModelPlacement base = ModelPlacement.entityYaw(bodyYaw);
        if (scaleWidth != 1.0f || scaleHeight != 1.0f) {
            base = base.withScale(scaleWidth, scaleHeight);
        }
        if (gridLockMode == GridLockMode.WORLD_SNAPPED) {
            Vec3 pos = entity.getPosition(partialTick);
            double fracX = pos.x - Math.floor(pos.x);
            double fracY = pos.y - Math.floor(pos.y);
            double fracZ = pos.z - Math.floor(pos.z);
            return ModelPlacement.of(
                    base.tx() + fracX,
                    base.ty() + fracY,
                    base.tz() + fracZ,
                    base.rotX(),
                    base.rotY(),
                    base.rotZ()).withScale(base.scaleW(), base.scaleH());
        }
        return base;
    }

    @Override
    public void preRender(
            PoseStack poseStack,
            T animatable,
            BakedGeoModel model,
            MultiBufferSource bufferSource,
            VertexConsumer buffer,
            boolean isReRender,
            float partialTick,
            int packedLight,
            int packedOverlay,
            int colour) {
        super.preRender(poseStack, animatable, model, bufferSource, buffer, isReRender, partialTick, packedLight, packedOverlay, colour);
        if (isReRender) {
            // GeoRenderLayer.reRender() re-enters preRender while the main pass is still in flight.
            // Keep the main pass model/pose/full-grid state intact so renderFinal still has its rig.
            return;
        }
        currentModel = model;
        posePrepared = false;
        currentFullRig = null;
        currentRenderType = null;
        currentRenderColour = colour;
        currentRenderPackedOverlay = packedOverlay;
        if (fullGridSpec != null) {
            ResourceLocation geoId = getGeoModel().getModelResource(animatable, this);
            ResourceLocation texId = getTextureLocation(animatable);
            if (geoId != null && texId != null) {
                currentFullRig = CubicClientModels.buildRig(
                        geoId, texId, resolveEntityPlacement(animatable, partialTick), UvCompatibilityMode.GECKOLIB_4, detectEmissive);
            }
        }
    }

    @Override
    public boolean firePreRenderEvent(
            PoseStack poseStack,
            BakedGeoModel model,
            MultiBufferSource bufferSource,
            float partialTick,
            int packedLight) {
        mainPassAllowed = super.firePreRenderEvent(poseStack, model, bufferSource, partialTick, packedLight);
        return mainPassAllowed;
    }

    @Override
    public void actuallyRender(
            PoseStack poseStack,
            T animatable,
            BakedGeoModel model,
            RenderType renderType,
            MultiBufferSource bufferSource,
            VertexConsumer buffer,
            boolean isReRender,
            float partialTick,
            int packedLight,
            int packedOverlay,
            int colour) {
        if (!isReRender) {
            currentRenderType = renderType;
            currentRenderColour = colour;
            currentRenderPackedOverlay = packedOverlay;
        }
        super.actuallyRender(
                poseStack, animatable, model, renderType, bufferSource, buffer,
                isReRender, partialTick, packedLight, packedOverlay, colour);
    }

    @Override
    public void renderRecursively(
            PoseStack poseStack,
            T animatable,
            GeoBone bone,
            RenderType renderType,
            MultiBufferSource bufferSource,
            VertexConsumer buffer,
            boolean isReRender,
            float partialTick,
            int packedLight,
            int packedOverlay,
            int colour) {
        if (!posePrepared) {
            currentPose = GeoPoseBridge.extractPose(currentModel);
            posePrepared = true;
        }
        if (bone.isTrackingMatrices()) {
            Matrix4f poseState = new Matrix4f(poseStack.last().pose());
            Matrix4f localMatrix = RenderUtil.invertAndMultiplyMatrices(poseState, this.entityRenderTranslations);
            bone.setModelSpaceMatrix(RenderUtil.invertAndMultiplyMatrices(poseState, this.modelRenderTranslations));
            bone.setLocalSpaceMatrix(RenderUtil.translateMatrix(localMatrix, getRenderOffset(this.animatable, 1.0F).toVector3f()));
            Matrix4f worldState = new Matrix4f(bone.getLocalSpaceMatrix());
            bone.setWorldSpaceMatrix(RenderUtil.translateMatrix(worldState, this.animatable.position().toVector3f()));
        }
        poseStack.pushPose();
        RenderUtil.prepMatrixForBone(poseStack, bone);
        buffer = checkAndRefreshBuffer(isReRender, buffer, bufferSource, renderType);
        boolean skippedByFullGridLock = currentFullRig != null && isMaskedInRig(currentFullRig, bone.getName());
        CubicGeoRenderLayer.FrameSupplier supplier = cubicFrames.get(bone.getName());
        if (skippedByFullGridLock || bone.isHidden()) {
            // Full-grid lock/mask and GeckoLib bone visibility take precedence over per-bone frames.
        } else if (supplier != null) {
            if (!(ShaderCompat.isShadowPass() && isInvisibleToCamera(animatable))) {
                VoxelFrame frame = supplier.supply(currentPose, partialTick);
                CubicGeoRenderLayer.drawFrame(
                        frame, poseStack, packedLight, bufferSource,
                        resolveBoneRenderOptions(partialTick, animatable, colour, packedOverlay));
                buffer = checkAndRefreshBuffer(isReRender, buffer, bufferSource, renderType);
            }
        } else {
            renderCubesOfBone(poseStack, bone, buffer, packedLight, packedOverlay, colour);
        }
        if (!isReRender) {
            applyRenderLayersForBone(poseStack, getAnimatable(), bone, renderType, bufferSource, buffer, partialTick, packedLight, packedOverlay);
        }
        renderChildBones(poseStack, animatable, bone, renderType, bufferSource, buffer, isReRender, partialTick, packedLight, packedOverlay, colour);
        poseStack.popPose();
    }

    @Override
    public void renderFinal(
            PoseStack poseStack,
            T animatable,
            BakedGeoModel model,
            MultiBufferSource bufferSource,
            VertexConsumer buffer,
            float partialTick,
            int packedLight,
            int packedOverlay,
            int colour) {
        super.renderFinal(poseStack, animatable, model, bufferSource, buffer, partialTick, packedLight, packedOverlay, colour);
        boolean allowed = mainPassAllowed;
        mainPassAllowed = false;
        if (!allowed || currentFullRig == null || fullGridSpec == null) {
            return;
        }
        boolean shadowPass = ShaderCompat.isShadowPass();
        if (shadowPass && isInvisibleToCamera(animatable)) {
            // Vanilla invisible mobs cast no shadow; keep the full rig out of the shadow silhouette pass.
            return;
        }
        if (currentRenderType == null && !shadowPass) {
            return;
        }
        if (!posePrepared) {
            currentPose = GeoPoseBridge.extractPose(model);
            posePrepared = true;
        }
        lastFullFrame = gridBaker.bake(currentFullRig, currentPose, fullGridSpec, lastFullFrame, buildShadow, partMask);
        if (lastFullFrame == null || lastFullFrame.tileCount() == 0) {
            return;
        }
        Vec3 entityPos = animatable.getPosition(partialTick);
        BlockPos origin = BlockPos.containing(Math.floor(entityPos.x), Math.floor(entityPos.y), Math.floor(entityPos.z));
        Vec3 cameraPos = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        RenderOptions baseOpts = renderOptions
                .withColor(currentRenderColour)
                .withOverlay(currentRenderPackedOverlay);
        RenderOptions drawOpts = gridLockMode == GridLockMode.WORLD_SNAPPED
                ? baseOpts
                : baseOpts.withOffset(
                        (float) (baseOpts.offsetX() + (entityPos.x - origin.getX())),
                        (float) (baseOpts.offsetY() + (entityPos.y - origin.getY())),
                        (float) (baseOpts.offsetZ() + (entityPos.z - origin.getZ())));
        if (shadowPass) {
            CubicRenderer.drawShadow(lastFullFrame, origin, cameraPos, bufferSource, drawOpts);
        } else {
            Level level = animatable.level();
            LightSampler lights = level != null
                    ? LightSampler.fromLevel(level)
                    : LightSampler.constant(packedLight);
            CubicRenderer.draw(lastFullFrame, origin, cameraPos, lights, bufferSource, drawOpts);
        }
    }

    private boolean isInvisibleToCamera(T entity) {
        if (entity == null || !entity.isInvisible()) {
            return false;
        }
        LocalPlayer player = Minecraft.getInstance().player;
        return player == null || !entity.isInvisibleTo(player);
    }

    private RenderOptions resolveBoneRenderOptions(
            float partialTick, T entity, int colour, int packedOverlay) {
        RenderOptions base = renderOptions
                .withColor(colour)
                .withOverlay(packedOverlay);
        if (gridLockMode != GridLockMode.WORLD_SNAPPED || entity == null) {
            return base;
        }
        Vec3 pos = entity.getPosition(partialTick);
        double fx = pos.x - Math.floor(pos.x);
        double fy = pos.y - Math.floor(pos.y);
        double fz = pos.z - Math.floor(pos.z);
        float bodyYaw = entity instanceof LivingEntity living
                ? Mth.rotLerp(partialTick, living.yBodyRotO, living.yBodyRot)
                : Mth.rotLerp(partialTick, entity.yRotO, entity.getYRot());
        double theta = Math.toRadians(180.0 - bodyYaw);
        double cos = Math.cos(theta);
        double sin = Math.sin(theta);
        double worldX = -fx;
        double worldY = -fy;
        double worldZ = -fz;
        double localX = cos * worldX - sin * worldZ;
        double localZ = sin * worldX + cos * worldZ;
        double horizontalScale = (Float.isFinite(scaleWidth) && Math.abs(scaleWidth) > 1e-6) ? scaleWidth : 1.0;
        double verticalScale = (Float.isFinite(scaleHeight) && Math.abs(scaleHeight) > 1e-6) ? scaleHeight : 1.0;
        return base.withOffset(
                (float) (base.offsetX() + localX / horizontalScale),
                (float) (base.offsetY() + worldY / verticalScale),
                (float) (base.offsetZ() + localZ / horizontalScale));
    }

    private boolean isMaskedInRig(VoxelRigDef rig, String boneName) {
        if (partMask.isAll()) {
            return true;
        }
        int idx = rig.partIndex(boneName);
        return idx >= 0 && partMask.matches(rig, idx);
    }
}
