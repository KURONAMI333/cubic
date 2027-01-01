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
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.core.animatable.GeoAnimatable;
import software.bernie.geckolib.renderer.GeoEntityRenderer;
import software.bernie.geckolib.util.RenderUtils;

/**
 * Drop-in {@link GeoEntityRenderer} replacement supporting both per-bone cubic frame overrides and
 * automatic full/masked world-grid-locked rasterization via {@link #withFullGridLock(GridSpec)}
 * (MC 1.20.1 / GeckoLib 4.8.6).
 *
 * <p>Full-grid frames honor the pre-render event result, GeckoLib's entity visibility rules and the
 * render type; hit color, alpha and packed overlay are not applied to rasterized frames yet.
 */
public class CubicGeoEntityRenderer<T extends Entity & GeoAnimatable> extends GeoEntityRenderer<T> {

    private static final int MAX_INSTANCES = 256;
    private final Map<String, CubicGeoRenderLayer.FrameSupplier> cubicFrames = new LinkedHashMap<>();
    private final GridBaker gridBaker = new GridBaker();
    private RenderOptions renderOptions = RenderOptions.DEFAULT;
    private GridLockMode gridLockMode = GridLockMode.ENTITY_TRANSLATED;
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

    public CubicGeoEntityRenderer(EntityRendererProvider.Context context, net.minecraft.world.entity.EntityType<? extends T> type) {
        super(context, type);
    }

    public CubicGeoEntityRenderer(EntityRendererProvider.Context context, software.bernie.geckolib.model.GeoModel<T> model) {
        super(context, model);
    }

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
                ResourceLocation texId = getGeoModel().getTextureResource(animatable);
                if (geoId != null && texId != null) {
                    currentFullRig = CubicClientModels.buildRig(
                            geoId, texId, resolveEntityPlacement(animatable, partialTick), UvCompatibilityMode.GECKOLIB_4, detectEmissive);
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
            Minecraft minecraft = Minecraft.getInstance();
            boolean invisible = animatable.isInvisible()
                    && (minecraft.player == null || animatable.isInvisibleTo(minecraft.player))
                    && !minecraft.shouldEntityAppearGlowing(animatable);
            mainPassVisible = renderType != null && !invisible;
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
        poseStack.pushPose();
        RenderUtils.translateMatrixToBone(poseStack, bone);
        RenderUtils.translateToPivotPoint(poseStack, bone);
        RenderUtils.rotateMatrixAroundBone(poseStack, bone);
        RenderUtils.scaleMatrixForBone(poseStack, bone);
        if (bone.isTrackingMatrices()) {
            Matrix4f poseState = new Matrix4f(poseStack.last().pose());
            Matrix4f localMatrix = RenderUtils.invertAndMultiplyMatrices(poseState, this.entityRenderTranslations);
            bone.setModelSpaceMatrix(RenderUtils.invertAndMultiplyMatrices(poseState, this.modelRenderTranslations));
            bone.setLocalSpaceMatrix(RenderUtils.translateMatrix(localMatrix, getRenderOffset(this.animatable, 1.0F).toVector3f()));
            bone.setWorldSpaceMatrix(RenderUtils.translateMatrix(new Matrix4f(localMatrix), this.animatable.position().toVector3f()));
        }
        RenderUtils.translateAwayFromPivotPoint(poseStack, bone);

        boolean skippedByFullGridLock = currentFullRig != null && isMaskedInRig(currentFullRig, bone.getName());
        CubicGeoRenderLayer.FrameSupplier supplier = cubicFrames.get(bone.getName());
        VoxelFrame frame = supplier != null && !bone.isHidden() && !skippedByFullGridLock
                ? supplier.supply(currentPose, partialTick)
                : null;
        if (frame != null) {
            CubicGeoRenderLayer.drawFrame(frame, poseStack, packedLight, bufferSource, resolveBoneRenderOptions(partialTick));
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
        PoseStack entityWorldPose = new PoseStack();
        entityWorldPose.last().pose().set(this.entityRenderTranslations);
        RenderOptions drawOpts = renderOptions;
        if (gridLockMode == GridLockMode.WORLD_SNAPPED) {
            Vec3 pos = animatable.getPosition(partialTick);
            drawOpts = renderOptions.withOffset(
                    (float) (renderOptions.offsetX() - (pos.x - Math.floor(pos.x))),
                    (float) (renderOptions.offsetY() - (pos.y - Math.floor(pos.y))),
                    (float) (renderOptions.offsetZ() - (pos.z - Math.floor(pos.z))));
        }
        if (ShaderCompat.isShadowPass()) {
            CubicRenderer.drawShadowWithPose(frame, entityWorldPose, bufferSource, drawOpts);
        } else {
            CubicRenderer.drawWithPose(frame, entityWorldPose, packedLight, bufferSource, drawOpts);
        }
    }

    private RenderOptions resolveBoneRenderOptions(float partialTick) {
        if (gridLockMode != GridLockMode.WORLD_SNAPPED || this.animatable == null) {
            return renderOptions;
        }
        Vec3 pos = this.animatable.getPosition(partialTick);
        double fx = pos.x - Math.floor(pos.x);
        double fy = pos.y - Math.floor(pos.y);
        double fz = pos.z - Math.floor(pos.z);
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
