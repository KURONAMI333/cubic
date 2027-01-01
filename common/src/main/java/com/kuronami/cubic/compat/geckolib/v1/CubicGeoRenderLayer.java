package com.kuronami.cubic.compat.geckolib.v1;

import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.client.v1.CubicRenderer;
import com.kuronami.cubic.client.v1.RenderOptions;
import com.kuronami.cubic.client.v1.ShaderCompat;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.entity.Entity;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.renderer.GeoRenderer;
import software.bernie.geckolib.renderer.layer.GeoRenderLayer;

/**
 * GeckoLib render layer that composites Cubic physics attachments and 1/16 grid-locked bone frames
 * onto any existing {@link GeoRenderer} without modifying the model or its animatable type.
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
    private final List<VoxelFrame> renderedAttachmentFrames = new ArrayList<>();
    private final GridBaker attachmentBaker = new GridBaker();
    private RenderOptions renderOptions = RenderOptions.DEFAULT;
    private float windX;
    private float windY;
    private float windZ;
    private RigPose currentPose = RigPose.IDENTITY;
    private BakedGeoModel currentModel;
    private T currentAnimatable;
    private float framePartialTick;
    private long currentInstanceId;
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

    public RigPose currentPose() {
        return currentPose;
    }

    public long currentInstanceId() {
        return currentInstanceId;
    }

    @Override
    public void preRender(
            PoseStack poseStack,
            T animatable,
            BakedGeoModel model,
            RenderType renderType,
            MultiBufferSource bufferSource,
            com.mojang.blaze3d.vertex.VertexConsumer buffer,
            float partialTick,
            int packedLight,
            int packedOverlay) {
        super.preRender(poseStack, animatable, model, renderType, bufferSource, buffer, partialTick, packedLight, packedOverlay);
        // GeckoLib applies bone animations inside actuallyRender, after layer preRender.
        // Defer pose extraction and physics updates until the first renderForBone/render callback.
        currentModel = model;
        currentAnimatable = animatable;
        framePartialTick = partialTick;
        framePrepared = false;
        renderedFrames.clear();
        renderedAttachmentFrames.clear();
    }

    private void prepareFrame() {
        if (framePrepared) {
            return;
        }
        framePrepared = true;
        currentPose = GeoPoseBridge.extractPose(currentModel);
        currentInstanceId = resolveInstanceId(currentAnimatable);
        double nowSeconds = System.nanoTime() * 1e-9;
        boolean shadowPass = ShaderCompat.isShadowPass();
        for (GeoPhysicsAttachment attachment : attachments) {
            VoxelFrame frame = attachment.stepAndBake(
                    currentInstanceId, currentPose, windX, windY, windZ, nowSeconds, shadowPass, attachmentBaker);
            if (frame != null && frame.tileCount() > 0) {
                renderedAttachmentFrames.add(frame);
            }
        }
        for (Map.Entry<String, FrameSupplier> entry : frameSuppliers.entrySet()) {
            VoxelFrame frame = entry.getValue().supply(currentPose, framePartialTick);
            if (frame != null) {
                renderedFrames.put(entry.getKey(), frame);
            }
        }
    }

    private long resolveInstanceId(T animatable) {
        if (animatable == null) {
            return 0L;
        }
        try {
            return renderer != null ? renderer.getInstanceId(animatable) : animatable.hashCode();
        } catch (RuntimeException ex) {
            return animatable.hashCode();
        }
    }

    private boolean isHiddenAnimatable(T animatable) {
        if (!(animatable instanceof Entity entity)) {
            return false;
        }
        if (!entity.isInvisible()) {
            return false;
        }
        net.minecraft.client.player.LocalPlayer player = Minecraft.getInstance().player;
        return player == null || !entity.isInvisibleTo(player);
    }

    private boolean isPoseHidden(String boneName) {
        return boneName != null
                && (currentPose.isSelfHidden(boneName) || currentPose.isSubtreeHidden(boneName));
    }

    @Override
    public void render(
            PoseStack poseStack,
            T animatable,
            BakedGeoModel model,
            RenderType renderType,
            MultiBufferSource bufferSource,
            com.mojang.blaze3d.vertex.VertexConsumer buffer,
            float partialTick,
            int packedLight,
            int packedOverlay) {
        super.render(poseStack, animatable, model, renderType, bufferSource, buffer, partialTick, packedLight, packedOverlay);
        if (currentModel == null) {
            currentModel = model;
            currentAnimatable = animatable;
            framePartialTick = partialTick;
        }
        prepareFrame();
        if (renderType == null || isHiddenAnimatable(animatable)) {
            return;
        }
        RenderOptions options = renderOptions.withOverlay(packedOverlay);
        for (VoxelFrame frame : renderedAttachmentFrames) {
            drawFrame(frame, poseStack, packedLight, bufferSource, options);
        }
    }

    @Override
    public void renderForBone(
            PoseStack poseStack,
            T animatable,
            GeoBone bone,
            RenderType renderType,
            MultiBufferSource bufferSource,
            com.mojang.blaze3d.vertex.VertexConsumer buffer,
            float partialTick,
            int packedLight,
            int packedOverlay) {
        super.renderForBone(poseStack, animatable, bone, renderType, bufferSource, buffer, partialTick, packedLight, packedOverlay);
        if (bone == null) {
            return;
        }
        prepareFrame();
        if (renderType == null
                || bone.isHidden()
                || isPoseHidden(bone.getName())
                || isHiddenAnimatable(animatable)) {
            return;
        }
        VoxelFrame frame = renderedFrames.get(bone.getName());
        if (frame == null) {
            return;
        }
        drawFrame(frame, poseStack, packedLight, bufferSource, renderOptions.withOverlay(packedOverlay));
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
