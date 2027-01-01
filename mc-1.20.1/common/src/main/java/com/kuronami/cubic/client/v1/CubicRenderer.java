package com.kuronami.cubic.client.v1;

import com.kuronami.cubic.api.voxel.VoxelColor;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTile;
import com.kuronami.cubic.internal.CubicConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

/**
 * Client renderer bridging immutable {@link VoxelFrame} geometry to Minecraft's standard
 * {@link RenderType#entitySolid(ResourceLocation)} pipeline with shader-safe normals and
 * grid-locked world placement (MC 1.20.1).
 */
public final class CubicRenderer {

    /** Solid white 16x16 texture used with vertex-colored {@link RenderType#entitySolid(ResourceLocation)}. */
    public static final ResourceLocation WHITE_TEXTURE =
            new ResourceLocation(CubicConstants.MOD_ID, "textures/misc/white_16x16.png");

    private static final float[] FACE_SHADE = { 0.6f, 0.6f, 1.0f, 0.5f, 0.8f, 0.8f };
    private static final float NETHER_SHADE_SCALE = 0.885f;
    private static final float[] NORMAL_X = { 1.0f, -1.0f, 0.0f, 0.0f, 0.0f, 0.0f };
    private static final float[] NORMAL_Y = { 0.0f, 0.0f, 1.0f, -1.0f, 0.0f, 0.0f };
    private static final float[] NORMAL_Z = { 0.0f, 0.0f, 0.0f, 0.0f, 1.0f, -1.0f };

    private CubicRenderer() {
    }

    /**
     * Draws {@code frame} grid-locked in world space by pushing pure translation only (no rotation or scale)
     * onto the camera-rotated {@code worldCameraPose}, sampling per-tile lighting from {@code lightSampler}.
     *
     * <p>In MC 1.20.1, camera orientation and view bobbing live on the active world {@link PoseStack}
     * rather than {@code RenderSystem.getModelViewStack()}. Pass the camera-rotated world pose stack
     * from the enclosing render hook (for example, {@code RenderLevelStageEvent.getPoseStack()} on Forge
     * or {@code WorldRenderContext.matrixStack()} on Fabric, or a camera-rotated pose stack with block
     * translation removed). {@code worldCameraPose} is always restored via {@code popPose()} in a
     * {@code finally} block.
     */
    public static void draw(
            VoxelFrame frame,
            PoseStack worldCameraPose,
            BlockPos origin,
            Vec3 cameraPos,
            LightSampler lightSampler,
            MultiBufferSource bufferSource,
            RenderOptions options) {
        if (frame == null || frame.tileCount() == 0 || worldCameraPose == null
                || origin == null || cameraPos == null || bufferSource == null) {
            return;
        }
        RenderOptions opts = options != null ? options : RenderOptions.DEFAULT;
        LightSampler sampler = lightSampler != null ? lightSampler : LightSampler.constant(LightTexture.FULL_BRIGHT);

        int tileCount = frame.tileCount();
        int[] tileLights = sampleTileLights(frame, origin, sampler, tileCount, opts);

        worldCameraPose.pushPose();
        try {
            worldCameraPose.translate(
                    (origin.getX() - cameraPos.x) + opts.offsetX(),
                    (origin.getY() - cameraPos.y) + opts.offsetY(),
                    (origin.getZ() - cameraPos.z) + opts.offsetZ());

            VertexConsumer vc = bufferSource.getBuffer(RenderType.entitySolid(WHITE_TEXTURE));
            emitFrameWithTileLights(frame, tileLights, worldCameraPose.last(), vc, opts);
        } finally {
            worldCameraPose.popPose();
        }
    }

    /**
     * Draws {@code frame} grid-locked in world space using {@code worldCameraPose} with {@link RenderOptions#DEFAULT}.
     */
    public static void draw(
            VoxelFrame frame,
            PoseStack worldCameraPose,
            BlockPos origin,
            Vec3 cameraPos,
            LightSampler lightSampler,
            MultiBufferSource bufferSource) {
        draw(frame, worldCameraPose, origin, cameraPos, lightSampler, bufferSource, RenderOptions.DEFAULT);
    }

    /**
     * Draws the shadow silhouette of {@code frame} grid-locked in world space by pushing pure translation
     * only onto {@code worldCameraPose}.
     *
     * <p><strong>Shadow pass only:</strong> Invoke this method exclusively inside a shader shadow pass
     * (guarded by {@link ShaderCompat#isShadowPass()}). Calling it during the main color pass renders an
     * opaque white silhouette.
     */
    public static void drawShadow(
            VoxelFrame frame,
            PoseStack worldCameraPose,
            BlockPos origin,
            Vec3 cameraPos,
            MultiBufferSource bufferSource,
            RenderOptions options) {
        if (frame == null || worldCameraPose == null || origin == null || cameraPos == null || bufferSource == null) {
            return;
        }
        boolean useShadow = frame.hasShadow();
        int tileCount = useShadow ? frame.shadowTileCount() : frame.tileCount();
        if (tileCount <= 0) {
            return;
        }
        RenderOptions opts = options != null ? options : RenderOptions.DEFAULT;

        worldCameraPose.pushPose();
        try {
            worldCameraPose.translate(
                    (origin.getX() - cameraPos.x) + opts.offsetX(),
                    (origin.getY() - cameraPos.y) + opts.offsetY(),
                    (origin.getZ() - cameraPos.z) + opts.offsetZ());

            VertexConsumer vc = bufferSource.getBuffer(RenderType.entitySolid(WHITE_TEXTURE));
            emitShadowTiles(frame, useShadow, tileCount, worldCameraPose.last(), vc, 0.0f, 0.0f, 0.0f);
        } finally {
            worldCameraPose.popPose();
        }
    }

    /**
     * Draws the shadow silhouette of {@code frame} grid-locked in world space with {@link RenderOptions#DEFAULT}.
     *
     * <p><strong>Shadow pass only:</strong> Guard calls with {@link ShaderCompat#isShadowPass()}.
     */
    public static void drawShadow(
            VoxelFrame frame,
            PoseStack worldCameraPose,
            BlockPos origin,
            Vec3 cameraPos,
            MultiBufferSource bufferSource) {
        drawShadow(frame, worldCameraPose, origin, cameraPos, bufferSource, RenderOptions.DEFAULT);
    }

    /**
     * Escape hatch for entity attachments and block entity renderers that supply an existing {@link PoseStack}.
     */
    public static void drawWithPose(
            VoxelFrame frame,
            PoseStack poseStack,
            int packedLight,
            MultiBufferSource bufferSource,
            RenderOptions options) {
        if (frame == null || frame.tileCount() == 0 || poseStack == null || bufferSource == null) {
            return;
        }
        VertexConsumer vc = bufferSource.getBuffer(RenderType.entitySolid(WHITE_TEXTURE));
        emitToConsumer(frame, poseStack.last(), vc, packedLight, options);
    }

    /**
     * Escape hatch drawing the shadow silhouette of {@code frame} using an existing {@link PoseStack}.
     */
    public static void drawShadowWithPose(
            VoxelFrame frame,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            RenderOptions options) {
        if (frame == null || poseStack == null || bufferSource == null) {
            return;
        }
        boolean useShadow = frame.hasShadow();
        int tileCount = useShadow ? frame.shadowTileCount() : frame.tileCount();
        if (tileCount <= 0) {
            return;
        }
        VertexConsumer vc = bufferSource.getBuffer(RenderType.entitySolid(WHITE_TEXTURE));
        emitShadowToConsumer(frame, poseStack.last(), vc, options);
    }

    /**
     * Escape hatch emitting all tiles of {@code frame} directly into a {@link VertexConsumer}.
     */
    public static void emitToConsumer(
            VoxelFrame frame,
            PoseStack.Pose pose,
            VertexConsumer vc,
            int packedLight,
            RenderOptions options) {
        if (frame == null || frame.tileCount() == 0 || pose == null || vc == null) {
            return;
        }
        RenderOptions opts = options != null ? options : RenderOptions.DEFAULT;
        boolean useVanillaShade = !ShaderCompat.isShaderPackInUse() && opts.vanillaDirectionalShade();
        boolean isNether = opts.isNether();
        boolean forceEmissive = opts.forceEmissive();
        float ox = opts.offsetX();
        float oy = opts.offsetY();
        float oz = opts.offsetZ();

        int tileCount = frame.tileCount();
        for (int i = 0; i < tileCount; i++) {
            emitTile(frame.tile(i), pose, vc, packedLight, useVanillaShade, isNether, forceEmissive, ox, oy, oz);
        }
    }

    /**
     * Escape hatch emitting the shadow silhouette of {@code frame} directly into a {@link VertexConsumer}.
     */
    public static void emitShadowToConsumer(
            VoxelFrame frame,
            PoseStack.Pose pose,
            VertexConsumer vc,
            RenderOptions options) {
        if (frame == null || pose == null || vc == null) {
            return;
        }
        boolean useShadow = frame.hasShadow();
        int tileCount = useShadow ? frame.shadowTileCount() : frame.tileCount();
        if (tileCount <= 0) {
            return;
        }
        RenderOptions opts = options != null ? options : RenderOptions.DEFAULT;
        emitShadowTiles(frame, useShadow, tileCount, pose, vc, opts.offsetX(), opts.offsetY(), opts.offsetZ());
    }

    private static int[] sampleTileLights(
            VoxelFrame frame, BlockPos origin, LightSampler sampler, int tileCount, RenderOptions opts) {
        int[] tileLights = new int[tileCount];
        int ox = origin.getX();
        int oy = origin.getY();
        int oz = origin.getZ();
        for (int i = 0; i < tileCount; i++) {
            VoxelTile tile = frame.tile(i);
            if (tile.isEmpty()) {
                tileLights[i] = LightTexture.FULL_BRIGHT;
                continue;
            }
            int bx = (int) Math.floor(ox + (double) tile.centerBlockOffsetX() + opts.offsetX());
            int by = (int) Math.floor(oy + (double) tile.centerBlockOffsetY() + opts.offsetY());
            int bz = (int) Math.floor(oz + (double) tile.centerBlockOffsetZ() + opts.offsetZ());
            tileLights[i] = sampler.sampleLight(bx, by, bz);
        }
        return tileLights;
    }

    private static void emitFrameWithTileLights(
            VoxelFrame frame,
            int[] tileLights,
            PoseStack.Pose pose,
            VertexConsumer vc,
            RenderOptions opts) {
        boolean useVanillaShade = !ShaderCompat.isShaderPackInUse() && opts.vanillaDirectionalShade();
        boolean isNether = opts.isNether();
        boolean forceEmissive = opts.forceEmissive();
        int tileCount = frame.tileCount();
        for (int i = 0; i < tileCount; i++) {
            emitTile(frame.tile(i), pose, vc, tileLights[i], useVanillaShade, isNether, forceEmissive, 0.0f, 0.0f, 0.0f);
        }
    }

    private static void emitTile(
            VoxelTile tile,
            PoseStack.Pose pose,
            VertexConsumer vc,
            int packedLight,
            boolean useVanillaShade,
            boolean isNether,
            boolean forceEmissive,
            float offsetX,
            float offsetY,
            float offsetZ) {
        int quadCount = tile.quadCount();
        if (quadCount <= 0) {
            return;
        }
        for (int q = 0; q < quadCount; q++) {
            int pBase = q * 12;
            int color = tile.color(q);
            int dir = tile.faceDir(q);
            if (dir > 5) {
                dir = VoxelTile.FACE_POS_Y;
            }

            int r = VoxelColor.r(color);
            int g = VoxelColor.g(color);
            int b = VoxelColor.b(color);

            float nx;
            float ny;
            float nz;
            if (useVanillaShade) {
                float shade = FACE_SHADE[dir];
                if (isNether) {
                    shade *= NETHER_SHADE_SCALE;
                }
                r = clampColor(Math.round(r * shade));
                g = clampColor(Math.round(g * shade));
                b = clampColor(Math.round(b * shade));
                nx = 0.0f;
                ny = 1.0f;
                nz = 0.0f;
            } else {
                nx = NORMAL_X[dir];
                ny = NORMAL_Y[dir];
                nz = NORMAL_Z[dir];
            }

            boolean emissive = forceEmissive || VoxelColor.isEmissive(color);
            int light = emissive ? LightTexture.FULL_BRIGHT : packedLight;

            emitVertex(vc, pose, tile.pos(pBase) + offsetX, tile.pos(pBase + 1) + offsetY, tile.pos(pBase + 2) + offsetZ, r, g, b, 0.0f, 0.0f, light, nx, ny, nz);
            emitVertex(vc, pose, tile.pos(pBase + 3) + offsetX, tile.pos(pBase + 4) + offsetY, tile.pos(pBase + 5) + offsetZ, r, g, b, 0.0f, 1.0f, light, nx, ny, nz);
            emitVertex(vc, pose, tile.pos(pBase + 6) + offsetX, tile.pos(pBase + 7) + offsetY, tile.pos(pBase + 8) + offsetZ, r, g, b, 1.0f, 1.0f, light, nx, ny, nz);
            emitVertex(vc, pose, tile.pos(pBase + 9) + offsetX, tile.pos(pBase + 10) + offsetY, tile.pos(pBase + 11) + offsetZ, r, g, b, 1.0f, 0.0f, light, nx, ny, nz);
        }
    }

    private static void emitShadowTiles(
            VoxelFrame frame,
            boolean useShadow,
            int tileCount,
            PoseStack.Pose pose,
            VertexConsumer vc,
            float offsetX,
            float offsetY,
            float offsetZ) {
        for (int i = 0; i < tileCount; i++) {
            VoxelTile tile = useShadow ? frame.shadowTile(i) : frame.tile(i);
            int quadCount = tile.quadCount();
            if (quadCount <= 0) {
                continue;
            }
            for (int q = 0; q < quadCount; q++) {
                int pBase = q * 12;
                int dir = tile.faceDir(q);
                if (dir > 5) {
                    dir = VoxelTile.FACE_POS_Y;
                }
                float nx = NORMAL_X[dir];
                float ny = NORMAL_Y[dir];
                float nz = NORMAL_Z[dir];

                emitVertex(vc, pose, tile.pos(pBase) + offsetX, tile.pos(pBase + 1) + offsetY, tile.pos(pBase + 2) + offsetZ, 255, 255, 255, 0.0f, 0.0f, LightTexture.FULL_BRIGHT, nx, ny, nz);
                emitVertex(vc, pose, tile.pos(pBase + 3) + offsetX, tile.pos(pBase + 4) + offsetY, tile.pos(pBase + 5) + offsetZ, 255, 255, 255, 0.0f, 1.0f, LightTexture.FULL_BRIGHT, nx, ny, nz);
                emitVertex(vc, pose, tile.pos(pBase + 6) + offsetX, tile.pos(pBase + 7) + offsetY, tile.pos(pBase + 8) + offsetZ, 255, 255, 255, 1.0f, 1.0f, LightTexture.FULL_BRIGHT, nx, ny, nz);
                emitVertex(vc, pose, tile.pos(pBase + 9) + offsetX, tile.pos(pBase + 10) + offsetY, tile.pos(pBase + 11) + offsetZ, 255, 255, 255, 1.0f, 0.0f, LightTexture.FULL_BRIGHT, nx, ny, nz);
            }
        }
    }

    private static void emitVertex(
            VertexConsumer vc,
            PoseStack.Pose pose,
            float x,
            float y,
            float z,
            int r,
            int g,
            int b,
            float u,
            float v,
            int light,
            float nx,
            float ny,
            float nz) {
        vc.vertex(pose.pose(), x, y, z)
                .color(r, g, b, 255)
                .uv(u, v)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(light)
                .normal(pose.normal(), nx, ny, nz)
                .endVertex();
    }

    private static int clampColor(int value) {
        return Math.max(0, Math.min(255, value));
    }
}
