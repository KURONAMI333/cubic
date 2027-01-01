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
import net.minecraft.client.renderer.entity.EntityRendererProvider;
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
        currentModel = model;
        posePrepared = false;
        currentFullRig = null;
        if (fullGridSpec != null && !isReRender) {
            ResourceLocation geoId = getGeoModel().getModelResource(animatable, this);
            ResourceLocation texId = getTextureLocation(animatable);
            if (geoId != null && texId != null) {
                currentFullRig = CubicClientModels.loadRig(
                        geoId, texId, resolveEntityPlacement(animatable, partialTick), UvCompatibilityMode.GECKOLIB_4, detectEmissive);
            }
        }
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
        if (supplier != null) {
            VoxelFrame frame = supplier.supply(currentPose, partialTick);
            CubicGeoRenderLayer.drawFrame(frame, poseStack, packedLight, bufferSource, resolveBoneRenderOptions());
            buffer = checkAndRefreshBuffer(isReRender, buffer, bufferSource, renderType);
        } else if (!skippedByFullGridLock) {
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
        if (currentFullRig == null || fullGridSpec == null) {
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
        RenderOptions drawOpts = gridLockMode == GridLockMode.WORLD_SNAPPED
                ? renderOptions
                : renderOptions.withOffset(
                        (float) (renderOptions.offsetX() + (entityPos.x - origin.getX())),
                        (float) (renderOptions.offsetY() + (entityPos.y - origin.getY())),
                        (float) (renderOptions.offsetZ() + (entityPos.z - origin.getZ())));
        if (ShaderCompat.isShadowPass()) {
            CubicRenderer.drawShadow(lastFullFrame, origin, cameraPos, bufferSource, drawOpts);
        } else {
            Level level = animatable.level();
            LightSampler lights = level != null
                    ? LightSampler.fromLevel(level)
                    : LightSampler.constant(packedLight);
            CubicRenderer.draw(lastFullFrame, origin, cameraPos, lights, bufferSource, drawOpts);
        }
    }

    private RenderOptions resolveBoneRenderOptions() {
        if (gridLockMode != GridLockMode.WORLD_SNAPPED || this.animatable == null) {
            return renderOptions;
        }
        double fx = this.animatable.getX() - Math.floor(this.animatable.getX());
        double fy = this.animatable.getY() - Math.floor(this.animatable.getY());
        double fz = this.animatable.getZ() - Math.floor(this.animatable.getZ());
        return renderOptions.withOffset(
                (float) (renderOptions.offsetX() - fx),
                (float) (renderOptions.offsetY() - fy),
                (float) (renderOptions.offsetZ() - fz));
    }

    private boolean isMaskedInRig(VoxelRigDef rig, String boneName) {
        if (partMask.isAll()) {
            return true;
        }
        int idx = rig.partIndex(boneName);
        return idx >= 0 && partMask.matches(rig, idx);
    }
}
