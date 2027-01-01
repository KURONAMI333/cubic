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
import com.kuronami.cubic.common.v1.CubicModels;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.renderer.GeoBlockRenderer;
import software.bernie.geckolib.util.RenderUtil;

/**
 * Drop-in {@link GeoBlockRenderer} replacement supporting both per-bone cubic frame overrides and
 * automatic full/masked world-grid-locked rasterization via {@link #withFullGridLock(GridSpec)}.
 *
 * <p>Preserves GeckoLib's animation controllers, Molang, render layers, and shader shadow pass
 * without mutating any {@link GeoBone} visibility flags.
 */
public class CubicGeoBlockRenderer<T extends BlockEntity & GeoAnimatable> extends GeoBlockRenderer<T> {

    private final Map<String, CubicGeoRenderLayer.FrameSupplier> cubicFrames = new LinkedHashMap<>();
    private final GridBaker gridBaker = new GridBaker();
    private RenderOptions renderOptions = RenderOptions.DEFAULT;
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

    public CubicGeoBlockRenderer(net.minecraft.world.level.block.entity.BlockEntityType<? extends T> type) {
        super(type);
    }

    public CubicGeoBlockRenderer(software.bernie.geckolib.model.GeoModel<T> model) {
        super(model);
    }

    /**
     * Enables automatic world-grid-locked rasterization of the entire model (or the subset
     * selected by {@link #withPartMask(PartMask)}) using Cubic's 1/16 world lattice.
     */
    public CubicGeoBlockRenderer<T> withFullGridLock(GridSpec spec) {
        this.fullGridSpec = Objects.requireNonNull(spec, "spec");
        return this;
    }

    public CubicGeoBlockRenderer<T> withPartMask(PartMask mask) {
        this.partMask = mask != null ? mask : PartMask.ALL;
        return this;
    }

    public CubicGeoBlockRenderer<T> withDetectEmissive(boolean detectEmissive) {
        this.detectEmissive = detectEmissive;
        return this;
    }

    public CubicGeoBlockRenderer<T> withShadow(boolean buildShadow) {
        this.buildShadow = buildShadow;
        return this;
    }

    public CubicGeoBlockRenderer<T> addCubicBone(String boneName, VoxelFrame frame) {
        if (boneName != null) {
            cubicFrames.put(boneName, (pose, partialTick) -> frame);
        }
        return this;
    }

    public CubicGeoBlockRenderer<T> addCubicBone(String boneName, CubicGeoRenderLayer.FrameSupplier supplier) {
        if (boneName != null && supplier != null) {
            cubicFrames.put(boneName, supplier);
        }
        return this;
    }

    public CubicGeoBlockRenderer<T> withRenderOptions(RenderOptions options) {
        this.renderOptions = options != null ? options : RenderOptions.DEFAULT;
        return this;
    }

    protected ModelPlacement resolvePlacement(T animatable) {
        Direction facing = getFacing(animatable);
        ModelPlacement base = CubicModels.placementFor(facing != null ? facing : Direction.NORTH);
        if (scaleWidth != 1.0f || scaleHeight != 1.0f) {
            return base.withScale(scaleWidth, scaleHeight);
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
                currentFullRig = CubicClientModels.loadRig(
                        geoId, texId, resolvePlacement(animatable), UvCompatibilityMode.GECKOLIB_4, detectEmissive);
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
            Matrix4f localMatrix = RenderUtil.invertAndMultiplyMatrices(poseState, this.blockRenderTranslations);
            Matrix4f worldState = new Matrix4f(localMatrix);
            BlockPos pos = this.animatable.getBlockPos();
            bone.setModelSpaceMatrix(RenderUtil.invertAndMultiplyMatrices(poseState, this.modelRenderTranslations));
            bone.setLocalSpaceMatrix(localMatrix);
            bone.setWorldSpaceMatrix(worldState.translate(new Vector3f(pos.getX(), pos.getY(), pos.getZ())));
        }
        poseStack.pushPose();
        RenderUtil.prepMatrixForBone(poseStack, bone);
        buffer = checkAndRefreshBuffer(isReRender, buffer, bufferSource, renderType);
        boolean skippedByFullGridLock = currentFullRig != null && isMaskedInRig(currentFullRig, bone.getName());
        CubicGeoRenderLayer.FrameSupplier supplier = cubicFrames.get(bone.getName());
        if (skippedByFullGridLock || bone.isHidden()) {
            // Full-grid lock/mask and GeckoLib bone visibility take precedence over per-bone frames.
        } else if (supplier != null) {
            VoxelFrame frame = supplier.supply(currentPose, partialTick);
            RenderOptions boneOptions = renderOptions
                    .withColor(colour)
                    .withOverlay(packedOverlay);
            CubicGeoRenderLayer.drawFrame(frame, poseStack, packedLight, bufferSource, boneOptions);
            buffer = checkAndRefreshBuffer(isReRender, buffer, bufferSource, renderType);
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
        BlockPos origin = animatable.getBlockPos();
        Vec3 cameraPos = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        RenderOptions drawOptions = renderOptions
                .withColor(currentRenderColour)
                .withOverlay(currentRenderPackedOverlay);
        if (shadowPass) {
            CubicRenderer.drawShadow(lastFullFrame, origin, cameraPos, bufferSource, drawOptions);
        } else {
            Level level = animatable.getLevel();
            LightSampler lights = level != null
                    ? LightSampler.fromLevel(level)
                    : LightSampler.constant(packedLight);
            CubicRenderer.draw(lastFullFrame, origin, cameraPos, lights, bufferSource, drawOptions);
        }
    }

    private boolean isMaskedInRig(VoxelRigDef rig, String boneName) {
        if (partMask.isAll()) {
            return true;
        }
        int idx = rig.partIndex(boneName);
        return idx >= 0 && partMask.matches(rig, idx);
    }
}
