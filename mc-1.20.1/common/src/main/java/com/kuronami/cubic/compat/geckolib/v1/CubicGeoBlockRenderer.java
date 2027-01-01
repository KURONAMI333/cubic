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
import com.kuronami.cubic.client.v1.RenderOptions;
import com.kuronami.cubic.client.v1.ShaderCompat;
import com.kuronami.cubic.common.v1.CubicModels;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.core.animatable.GeoAnimatable;
import software.bernie.geckolib.renderer.GeoBlockRenderer;
import software.bernie.geckolib.util.RenderUtils;

/**
 * Drop-in {@link GeoBlockRenderer} replacement supporting both per-bone cubic frame overrides and
 * automatic full/masked world-grid-locked rasterization via {@link #withFullGridLock(GridSpec)}
 * (MC 1.20.1 / GeckoLib 4.8.6).
 *
 * <p>Full-grid frames honor the pre-render event result and the render type; hit color, alpha and
 * packed overlay are not applied to rasterized frames yet.
 */
public class CubicGeoBlockRenderer<T extends BlockEntity & GeoAnimatable> extends GeoBlockRenderer<T> {

    private static final int MAX_INSTANCES = 256;

    private final Map<String, CubicGeoRenderLayer.FrameSupplier> cubicFrames = new LinkedHashMap<>();
    private final GridBaker gridBaker = new GridBaker();
    private RenderOptions renderOptions = RenderOptions.DEFAULT;
    private GridSpec fullGridSpec;
    private PartMask partMask = PartMask.ALL;
    private boolean detectEmissive;
    private boolean buildShadow = true;
    private final Map<Long, VoxelFrame> lastFullFrames = Collections.synchronizedMap(
            new LinkedHashMap<Long, VoxelFrame>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, VoxelFrame> eldest) {
                    return size() > MAX_INSTANCES;
                }
            }
    );
    private RigPose currentPose = RigPose.IDENTITY;
    private BakedGeoModel currentModel;
    private boolean posePrepared;
    private VoxelRigDef currentFullRig;
    private boolean mainPassAllowed = true;
    private boolean mainPassVisible;

    public CubicGeoBlockRenderer(net.minecraft.world.level.block.entity.BlockEntityType<? extends T> type) {
        super(type);
    }

    public CubicGeoBlockRenderer(software.bernie.geckolib.model.GeoModel<T> model) {
        super(model);
    }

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
            float red,
            float green,
            float blue,
            float alpha) {
        super.preRender(poseStack, animatable, model, bufferSource, buffer, isReRender, partialTick, packedLight, packedOverlay, red, green, blue, alpha);
        if (!isReRender) {
            currentModel = model;
            posePrepared = false;
            currentFullRig = null;
            mainPassVisible = false;
            if (fullGridSpec != null) {
                ResourceLocation geoId = getGeoModel().getModelResource(animatable);
                ResourceLocation texId = getTextureLocation(animatable);
                if (geoId != null && texId != null) {
                    currentFullRig = CubicClientModels.loadRig(
                            geoId, texId, resolvePlacement(animatable), UvCompatibilityMode.GECKOLIB_4, detectEmissive);
                }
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
        boolean allowed = super.firePreRenderEvent(poseStack, model, bufferSource, partialTick, packedLight);
        mainPassAllowed = allowed;
        return allowed;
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
            float red,
            float green,
            float blue,
            float alpha) {
        super.actuallyRender(poseStack, animatable, model, renderType, bufferSource, buffer, isReRender, partialTick, packedLight, packedOverlay, red, green, blue, alpha);
        if (!isReRender) {
            mainPassVisible = renderType != null;
        }
    }

    @Override
    public void doPostRenderCleanup() {
        super.doPostRenderCleanup();
        currentFullRig = null;
        currentModel = null;
        posePrepared = false;
        currentPose = RigPose.IDENTITY;
        mainPassVisible = false;
        mainPassAllowed = true;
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
            float red,
            float green,
            float blue,
            float alpha) {
        if (!posePrepared) {
            currentPose = GeoPoseBridge.extractPose(currentModel);
            posePrepared = true;
        }
        if (bone.isTrackingMatrices()) {
            Matrix4f poseState = new Matrix4f(poseStack.last().pose());
            Matrix4f localMatrix = RenderUtils.invertAndMultiplyMatrices(poseState, this.blockRenderTranslations);
            Matrix4f worldState = new Matrix4f(localMatrix);
            BlockPos pos = this.animatable.getBlockPos();
            bone.setModelSpaceMatrix(RenderUtils.invertAndMultiplyMatrices(poseState, this.modelRenderTranslations));
            bone.setLocalSpaceMatrix(localMatrix);
            bone.setWorldSpaceMatrix(worldState.translate(new Vector3f(pos.getX(), pos.getY(), pos.getZ())));
        }
        poseStack.pushPose();
        RenderUtils.prepMatrixForBone(poseStack, bone);
        boolean skippedByFullGridLock = currentFullRig != null && isMaskedInRig(currentFullRig, bone.getName());
        CubicGeoRenderLayer.FrameSupplier supplier = cubicFrames.get(bone.getName());
        VoxelFrame frame = supplier != null && !bone.isHidden() && !skippedByFullGridLock
                ? supplier.supply(currentPose, partialTick)
                : null;
        if (frame != null) {
            CubicGeoRenderLayer.drawFrame(frame, poseStack, packedLight, bufferSource, renderOptions);
        } else if (!skippedByFullGridLock) {
            renderCubesOfBone(poseStack, bone, buffer, packedLight, packedOverlay, red, green, blue, alpha);
        }
        if (!isReRender) {
            applyRenderLayersForBone(poseStack, animatable, bone, renderType, bufferSource, buffer, partialTick, packedLight, packedOverlay);
        }
        renderChildBones(poseStack, animatable, bone, renderType, bufferSource, buffer, isReRender, partialTick, packedLight, packedOverlay, red, green, blue, alpha);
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
            float red,
            float green,
            float blue,
            float alpha) {
        super.renderFinal(poseStack, animatable, model, bufferSource, buffer, partialTick, packedLight, packedOverlay, red, green, blue, alpha);
        if (!mainPassAllowed || !mainPassVisible) {
            return;
        }
        if (currentFullRig == null || fullGridSpec == null) {
            return;
        }
        if (!posePrepared) {
            currentPose = GeoPoseBridge.extractPose(model);
            posePrepared = true;
        }
        long instanceId = getInstanceId(animatable);
        VoxelFrame previous = lastFullFrames.get(instanceId);
        VoxelFrame frame = gridBaker.bake(
                currentFullRig, currentPose, fullGridSpec,
                previous != null ? previous : VoxelFrame.EMPTY, buildShadow, partMask);
        if (frame == null) {
            frame = VoxelFrame.EMPTY;
        }
        lastFullFrames.put(instanceId, frame);
        if (frame.tileCount() == 0) {
            return;
        }
        PoseStack blockWorldPose = new PoseStack();
        blockWorldPose.last().pose().set(this.blockRenderTranslations);
        if (ShaderCompat.isShadowPass()) {
            CubicRenderer.drawShadowWithPose(frame, blockWorldPose, bufferSource, renderOptions);
        } else {
            CubicRenderer.drawWithPose(frame, blockWorldPose, packedLight, bufferSource, renderOptions);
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
