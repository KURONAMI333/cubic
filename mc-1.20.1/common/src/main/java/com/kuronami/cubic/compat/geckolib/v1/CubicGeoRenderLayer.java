package com.kuronami.cubic.compat.geckolib.v1;

import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.client.v1.CubicRenderer;
import com.kuronami.cubic.client.v1.RenderOptions;
import com.kuronami.cubic.client.v1.ShaderCompat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.core.animatable.GeoAnimatable;
import software.bernie.geckolib.renderer.GeoRenderer;
import software.bernie.geckolib.renderer.layer.GeoRenderLayer;

/**
 * GeckoLib 4 render layer that composites Cubic physics attachments and 1/16 grid-locked bone
 * frames onto any existing {@link GeoRenderer} without modifying the model or animatable type.
 */
public class CubicGeoRenderLayer<T extends GeoAnimatable> extends GeoRenderLayer<T> {

    /**
     * Supplies a bone-local cubic frame for the current rendered pose.
     */
    @FunctionalInterface
    public interface FrameSupplier {
        VoxelFrame supply(RigPose pose, float partialTick);
    }

    private final Map<String, FrameSupplier> frameSuppliers = new LinkedHashMap<>();
    private final Map<String, VoxelFrame> renderedFrames = new LinkedHashMap<>();
    private final List<GeoPhysicsAttachment> attachments = new ArrayList<>();
    private final List<VoxelFrame> attachmentFrames = new ArrayList<>();
    private final GridBaker layerBaker = new GridBaker();
    private RenderOptions renderOptions = RenderOptions.DEFAULT;
    private float windX;
    private float windY;
    private float windZ;
    private RigPose currentPose = RigPose.IDENTITY;
    private BakedGeoModel currentModel;
    private T currentAnimatable;
    private float framePartialTick;
    private boolean framePrepared;

    public CubicGeoRenderLayer(GeoRenderer<T> renderer) {
        super(renderer);
    }

    public CubicGeoRenderLayer<T> addAttachment(GeoPhysicsAttachment attachment) {
        if (attachment != null && !attachments.contains(attachment)) {
            attachments.add(attachment);
        }
        return this;
    }

    public CubicGeoRenderLayer<T> addFrame(String boneName, VoxelFrame frame) {
        if (boneName != null) {
            frameSuppliers.put(boneName, (pose, partialTick) -> frame);
        }
        return this;
    }

    public CubicGeoRenderLayer<T> addFrame(String boneName, FrameSupplier supplier) {
        if (boneName != null && supplier != null) {
            frameSuppliers.put(boneName, supplier);
        }
        return this;
    }

    public CubicGeoRenderLayer<T> clearFrames() {
        frameSuppliers.clear();
        renderedFrames.clear();
        return this;
    }

    public CubicGeoRenderLayer<T> withRenderOptions(RenderOptions options) {
        this.renderOptions = options != null ? options : RenderOptions.DEFAULT;
        return this;
    }

    public CubicGeoRenderLayer<T> withWind(float windX, float windY, float windZ) {
        this.windX = windX;
        this.windY = windY;
        this.windZ = windZ;
        return this;
    }

    public RenderOptions renderOptions() {
        return renderOptions;
    }

    public List<GeoPhysicsAttachment> attachments() {
        return Collections.unmodifiableList(attachments);
    }

    /**
     * Pose used for the current frame. Valid after {@link #renderForBone} or {@link #render} has
     * prepared the frame; {@link RigPose#IDENTITY} before first render.
     */
    public RigPose currentPose() {
        return currentPose;
    }

    @Override
    public void preRender(
            PoseStack poseStack,
            T animatable,
            BakedGeoModel model,
            RenderType renderType,
            MultiBufferSource bufferSource,
            VertexConsumer buffer,
            float partialTick,
            int packedLight,
            int packedOverlay) {
        super.preRender(poseStack, animatable, model, renderType, bufferSource, buffer, partialTick, packedLight, packedOverlay);
        // GeckoLib updates bone animations inside actuallyRender, after layer preRender.
        // Defer pose extraction and frame supply until the first per-bone or post-model call.
        currentModel = model;
        currentAnimatable = animatable;
        framePartialTick = partialTick;
        framePrepared = false;
        renderedFrames.clear();
        attachmentFrames.clear();
    }

    private void prepareFrame() {
        if (framePrepared) {
            return;
        }
        framePrepared = true;
        currentPose = GeoPoseBridge.extractPose(currentModel);
        long instanceId = currentAnimatable != null && getRenderer() != null
                ? getRenderer().getInstanceId(currentAnimatable)
                : 0L;
        double nowSeconds = System.nanoTime() * 1e-9;
        boolean shadowPass = ShaderCompat.isShadowPass();
        attachmentFrames.clear();
        for (GeoPhysicsAttachment attachment : attachments) {
            VoxelFrame frame = attachment.stepAndBake(
                    instanceId, currentPose, windX, windY, windZ, nowSeconds, shadowPass, layerBaker);
            if (frame != null && frame.tileCount() > 0) {
                attachmentFrames.add(frame);
            }
        }
        for (Map.Entry<String, FrameSupplier> entry : frameSuppliers.entrySet()) {
            VoxelFrame frame = entry.getValue().supply(currentPose, framePartialTick);
            if (frame != null) {
                renderedFrames.put(entry.getKey(), frame);
            }
        }
    }

    @Override
    public void render(
            PoseStack poseStack,
            T animatable,
            BakedGeoModel model,
            RenderType renderType,
            MultiBufferSource bufferSource,
            VertexConsumer buffer,
            float partialTick,
            int packedLight,
            int packedOverlay) {
        prepareFrame();
        super.render(poseStack, animatable, model, renderType, bufferSource, buffer, partialTick, packedLight, packedOverlay);
        if (renderType == null || isHiddenAnimatable(animatable)) {
            return;
        }
        for (VoxelFrame frame : attachmentFrames) {
            drawFrame(frame, poseStack, packedLight, bufferSource, renderOptions);
        }
    }

    private boolean isHiddenAnimatable(T animatable) {
        if (!(animatable instanceof net.minecraft.world.entity.Entity entity) || !entity.isInvisible()) {
            return false;
        }
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        return mc.player == null || entity.isInvisibleTo(mc.player);
    }

    @Override
    public void renderForBone(
            PoseStack poseStack,
            T animatable,
            GeoBone bone,
            RenderType renderType,
            MultiBufferSource bufferSource,
            VertexConsumer buffer,
            float partialTick,
            int packedLight,
            int packedOverlay) {
        if (bone == null || bone.isHidden()) {
            return;
        }
        super.renderForBone(poseStack, animatable, bone, renderType, bufferSource, buffer, partialTick, packedLight, packedOverlay);
        prepareFrame();
        if (renderType == null || isHiddenAnimatable(animatable)) {
            return;
        }
        VoxelFrame frame = renderedFrames.get(bone.getName());
        if (frame == null) {
            return;
        }
        drawFrame(frame, poseStack, packedLight, bufferSource, renderOptions);
    }

    /**
     * Draws a bone-local cubic frame, routing to the shadow silhouette during a shader shadow pass.
     */
    public static void drawFrame(
            VoxelFrame frame,
            PoseStack poseStack,
            int packedLight,
            MultiBufferSource bufferSource,
            RenderOptions options) {
        if (frame == null || poseStack == null || bufferSource == null) {
            return;
        }
        RenderOptions resolved = options != null ? options : RenderOptions.DEFAULT;
        if (ShaderCompat.isShadowPass()) {
            CubicRenderer.drawShadowWithPose(frame, poseStack, bufferSource, resolved);
        } else {
            CubicRenderer.drawWithPose(frame, poseStack, packedLight, bufferSource, resolved);
        }
    }
}
