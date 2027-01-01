package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.collision.PartRaycastHit;
import com.kuronami.cubic.api.collision.PartTaggedCollider;
import com.kuronami.cubic.api.motion.ClothConfig;
import com.kuronami.cubic.api.motion.PendulumConfig;
import com.kuronami.cubic.api.motion.RopeConfig;
import com.kuronami.cubic.api.rig.CollisionSource;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.PartMask;
import com.kuronami.cubic.api.rig.RigKinematics;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelBounds;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTile;
import com.kuronami.cubic.client.v1.CubicRenderer;
import com.kuronami.cubic.client.v1.LightSampler;
import com.kuronami.cubic.client.v1.RenderOptions;
import com.kuronami.cubic.common.v1.CubicGeckoLib;
import com.kuronami.cubic.compat.geckolib.v1.CubicGeoRenderLayer;
import com.kuronami.cubic.compat.geckolib.v1.CubicMolangBridge;
import com.kuronami.cubic.compat.geckolib.v1.GeoPhysicsAttachment;
import com.kuronami.cubic.compat.geckolib.v1.GeoPoseBridge;
import com.mojang.blaze3d.vertex.PoseStack;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import software.bernie.geckolib.animatable.GeoAnimatable;
import software.bernie.geckolib.animatable.instance.AnimatableInstanceCache;
import software.bernie.geckolib.animation.AnimatableManager;
import software.bernie.geckolib.cache.object.BakedGeoModel;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.loading.math.MathParser;
import software.bernie.geckolib.loading.math.MathValue;
import software.bernie.geckolib.model.GeoModel;
import software.bernie.geckolib.renderer.GeoRenderer;

/**
 * Integration test running the Cubic GeckoLib 4.8.4 bridge against real GeckoLib bones,
 * baked model, math parser and the Cubic part collider.
 */
final class GeckoLib4BridgeIntegrationTest {

    private static VoxelRigDef rig() {
        return VoxelRigDef.builder()
                .part("root", 0.0, 0.0, 0.0)
                .addSolidBox("root", -0.25, 0.0, -0.25, 0.5, 0.5, 0.5, 0xCC8844)
                .child("root", "arm", 0.0, 0.5, 0.0)
                .addSolidBox("arm", -0.125, 0.0, -0.125, 0.25, 0.5, 0.25, 0x4488CC)
                .build();
    }

    private static GeoBone[] bones() {
        GeoBone root = new GeoBone(null, "root", false, 0.0, false, false);
        GeoBone arm = new GeoBone(root, "arm", false, 0.0, false, false);
        root.getChildBones().add(arm);
        root.saveInitialSnapshot();
        arm.saveInitialSnapshot();
        return new GeoBone[] {root, arm};
    }

    @Test
    void geckolibAvailabilityAndMajorVersion() {
        assertTrue(CubicGeckoLib.isAvailable());
        assertEquals(4, CubicGeckoLib.majorVersion());
    }

    @Test
    void poseBridgeConvertsGeckoBoneToRigPoseAndGridLockedCollider() {
        GeoBone[] pair = bones();
        GeoBone root = pair[0];
        GeoBone arm = pair[1];
        // GeckoLib 4 GeoBone stores rotations in radians (signed for Axis.XP/YP/ZP).
        float rotRad = (float) (-Math.toRadians(30.0));
        arm.setRotX(rotRad);
        BakedGeoModel model = new BakedGeoModel(List.of(root), null);
        RigPose rotated = GeoPoseBridge.extractPose(model);
        assertEquals(rotRad, rotated.erx("arm"), 1e-6);
        assertEquals(0.0, rotated.erz("arm"), 1e-9);

        arm.setRotX(0.0f);
        arm.setPosX(-16.0f);
        RigPose translated = GeoPoseBridge.extractPose(model);
        assertEquals(1.0, translated.tx("arm"), 1e-9);
        assertEquals(0.0, translated.ty("arm"), 1e-9);
        assertEquals(0.0, translated.tz("arm"), 1e-9);

        RigKinematics kinematics = RigKinematics.solve(rig(), translated);
        double[] world = new double[3];
        assertTrue(kinematics.worldPoint("arm", 0.0, 0.0, 0.0, world));
        assertEquals(1.0, world[0], 1e-9);
        assertEquals(0.5, world[1], 1e-9);

        GridBaker baker = new GridBaker();
        PartTaggedCollider collider = baker.bakePartCollider(
                rig(),
                translated,
                GridSpec.SUB_16,
                PartMask.ALL,
                null,
                null,
                CollisionSource.GEOMETRY_ONLY);
        Optional<PartRaycastHit> hit = collider.raycast(-1.0, 0.75, 0.0, 1.0, 0.0, 0.0, 5.0);
        assertTrue(hit.isPresent());
        assertEquals("arm", hit.get().partName());
        assertEquals(0.875, hit.get().voxelHit().hitX(), 1e-9);

        GeoPhysicsAttachment attachment = GeoPhysicsAttachment.rope(
                rig(), "arm", RopeConfig.DEFAULT, 0.5, 0.05);
        attachment.update(translated, 0.1f, 0.0f, 0.0f, 1.0, 0.05);
        assertTrue(attachment.capsule().isPresent());
        assertTrue(attachment.positions().length > 0);
        assertEquals("arm", attachment.boneName());
    }

    @Test
    void molangBridgeNestsScopesAndIsolatesThreads() throws Exception {
        MathValue expression = MathParser.compileExpression("cubic.wind_x + 1.0");
        assertEquals(1.0, expression.get(), 1e-9);
        try (CubicMolangBridge.Scope outer = CubicMolangBridge.openWindScope(2.0f, 0.0f, 0.0f)) {
            assertEquals(3.0, expression.get(), 1e-9);
            try (CubicMolangBridge.Scope inner =
                    CubicMolangBridge.openScope(Map.of("cubic.wind_x", 5.0))) {
                assertEquals(6.0, expression.get(), 1e-9);
            }
            assertEquals(3.0, expression.get(), 1e-9);
        }
        assertEquals(1.0, expression.get(), 1e-9);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch bothInScope = new CountDownLatch(2);
        try {
            Future<Double> first = pool.submit(() -> {
                try (CubicMolangBridge.Scope scope = CubicMolangBridge.openScope("cubic.wind_x", 10.0)) {
                    bothInScope.countDown();
                    assertTrue(bothInScope.await(5, TimeUnit.SECONDS));
                    return expression.get();
                }
            });
            Future<Double> second = pool.submit(() -> {
                try (CubicMolangBridge.Scope scope = CubicMolangBridge.openScope("cubic.wind_x", 20.0)) {
                    bothInScope.countDown();
                    assertTrue(bothInScope.await(5, TimeUnit.SECONDS));
                    return expression.get();
                }
            });
            assertEquals(11.0, first.get(10, TimeUnit.SECONDS), 1e-9);
            assertEquals(21.0, second.get(10, TimeUnit.SECONDS), 1e-9);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void renderLayerFeedsPoseToFramesAndPhysicsAttachments() {
        GeoBone[] pair = bones();
        GeoBone root = pair[0];
        GeoBone arm = pair[1];
        arm.setPosX(-16.0f);
        BakedGeoModel model = new BakedGeoModel(List.of(root), null);
        GeoAnimatable animatable = new GeoAnimatable() {
            @Override
            public void registerControllers(AnimatableManager.ControllerRegistrar controllers) {
            }

            @Override
            public AnimatableInstanceCache getAnimatableInstanceCache() {
                return null;
            }

            @Override
            public double getTick(Object object) {
                return 0.0;
            }
        };
        GeoRenderer<GeoAnimatable> renderer = new GeoRenderer<>() {
            @Override
            public GeoModel<GeoAnimatable> getGeoModel() {
                return null;
            }

            @Override
            public GeoAnimatable getAnimatable() {
                return animatable;
            }

            @Override
            public void fireCompileRenderLayersEvent() {
            }

            @Override
            public boolean firePreRenderEvent(
                    PoseStack poseStack, BakedGeoModel model, net.minecraft.client.renderer.MultiBufferSource buffers, float partialTick, int packedLight) {
                return false;
            }

            @Override
            public void firePostRenderEvent(
                    PoseStack poseStack, BakedGeoModel model, net.minecraft.client.renderer.MultiBufferSource buffers, float partialTick, int packedLight) {
            }

            @Override
            public void updateAnimatedTextureFrame(GeoAnimatable animatable) {
            }
        };

        AtomicReference<RigPose> suppliedPose = new AtomicReference<>();
        GeoPhysicsAttachment attachment = GeoPhysicsAttachment.rope(
                rig(), "arm", RopeConfig.DEFAULT, 0.5, 0.05);
        CubicGeoRenderLayer<GeoAnimatable> layer = new CubicGeoRenderLayer<>(renderer)
                .addAttachment(attachment)
                .withWind(0.1f, 0.0f, 0.0f)
                .addFrame("arm", (pose, partialTick) -> {
                    suppliedPose.set(pose);
                    return null;
                });
        PoseStack poseStack = new PoseStack();
        layer.preRender(poseStack, animatable, model, null, renderType -> null, null, 0.5f, 0, 0);
        // Simulate GeckoLib mutating bone poses during actuallyRender (after preRender, before render/renderForBone).
        arm.setPosX(-32.0f);
        layer.render(poseStack, animatable, model, null, renderType -> null, null, 0.5f, 0, 0);
        long instanceId = layer.currentInstanceId();
        assertNotNull(suppliedPose.get());
        assertEquals(2.0, suppliedPose.get().tx("arm"), 1e-9);
        assertTrue(attachment.capsule(instanceId).isPresent());
        assertEquals(1, layer.attachments().size());
        assertFalse(attachment.positions(instanceId).length == 0);
        VoxelFrame baked = attachment.currentFrame(instanceId);
        assertNotNull(baked);
        assertTrue(baked.tileCount() > 0);
    }

    @Test
    void physicsAttachmentsBakeRenderableFramesForAllKinds() {
        GeoPhysicsAttachment rope = GeoPhysicsAttachment.rope(
                rig(), "arm", RopeConfig.DEFAULT, 0.5, 0.05).withColor(0xCC8844);
        VoxelFrame ropeFrame = rope.stepAndBake(1L, RigPose.IDENTITY, 0.0f, 0.0f, 0.0f, 1.0, false, null);
        assertNotNull(ropeFrame);
        assertTrue(ropeFrame.tileCount() > 0);

        GeoPhysicsAttachment cloth = GeoPhysicsAttachment.cloth(
                rig(), "arm", ClothConfig.DEFAULT, 0.05).withColor(0x4488CC);
        VoxelFrame clothFrame = cloth.stepAndBake(1L, RigPose.IDENTITY, 0.0f, 0.0f, 0.0f, 1.0, false, null);
        assertNotNull(clothFrame);
        assertTrue(clothFrame.tileCount() > 0);

        GeoPhysicsAttachment pendulum = GeoPhysicsAttachment.pendulum(
                rig(), "arm", PendulumConfig.DEFAULT, 0.05).withColor(0x88CC44);
        VoxelFrame pendulumFrame =
                pendulum.stepAndBake(1L, RigPose.IDENTITY, 0.0f, 0.0f, 0.0f, 1.0, false, null);
        assertNotNull(pendulumFrame);
        assertTrue(pendulumFrame.tileCount() > 0);
    }

    @Test
    void physicsAttachmentsKeepPerInstanceStateAndDoNotAdvanceOnShadowPass() {
        GeoPhysicsAttachment attachment = GeoPhysicsAttachment.rope(
                rig(), "arm", RopeConfig.DEFAULT, 0.5, 0.05);
        RigPose poseA = RigPose.IDENTITY;
        RigPose poseB = RigPose.builder().translate("arm", 2.0, 0.0, 0.0).build();

        VoxelFrame first = attachment.stepAndBake(11L, poseA, 0.2f, 0.0f, 0.0f, 1.0, false, null);
        VoxelFrame second = attachment.stepAndBake(22L, poseB, 0.2f, 0.0f, 0.0f, 1.0, false, null);
        assertTrue(first.tileCount() > 0);
        assertTrue(second.tileCount() > 0);
        double[] firstBefore = attachment.positions(11L);
        double[] secondBefore = attachment.positions(22L);
        assertNotEquals(firstBefore.length, 0);
        assertNotEquals(secondBefore.length, 0);
        assertFalse(Arrays.equals(firstBefore, secondBefore));

        // Shadow passes reuse the last frame and never consume simulation time.
        attachment.stepAndBake(11L, poseA, 0.2f, 0.0f, 0.0f, 50.0, true, null);
        assertArrayEquals(firstBefore, attachment.positions(11L), 1e-12);

        // Same timestamp does not step either.
        attachment.stepAndBake(22L, poseB, 0.2f, 0.0f, 0.0f, 1.0, false, null);
        assertArrayEquals(secondBefore, attachment.positions(22L), 1e-12);

        // Advancing one instance leaves the other instance's physics coordinates untouched.
        attachment.stepAndBake(11L, poseA, 0.5f, 0.0f, 0.0f, 1.05, false, null);
        assertArrayEquals(secondBefore, attachment.positions(22L), 1e-12);
        assertFalse(Arrays.equals(firstBefore, attachment.positions(11L)));

        // A large wall-clock gap is clamped instead of exploding the simulation.
        attachment.stepAndBake(11L, poseA, 0.5f, 0.0f, 0.0f, 100.0, false, null);
        double[] afterGap = attachment.positions(11L);
        for (double value : afterGap) {
            assertTrue(Double.isFinite(value));
        }
    }

    @Test
    void sampleTileLightsUsesSingleCombinedFloorForFractionalOffsets() throws Exception {
        VoxelTile tile = new VoxelTile(
                0, 0, 0, 1, new float[12], new int[] { 0xCC8844 }, new byte[] { 0 },
                0.6f, 0.6f, 0.6f);
        VoxelFrame frame = new VoxelFrame(
                GridSpec.SUB_16, 1L, new VoxelTile[] { tile }, null, VoxelBounds.EMPTY, 1);
        int[] sampled = new int[3];
        LightSampler recorder = (x, y, z) -> {
            sampled[0] = x;
            sampled[1] = y;
            sampled[2] = z;
            return 0;
        };
        Method sampleTileLights = CubicRenderer.class.getDeclaredMethod(
                "sampleTileLights",
                VoxelFrame.class, BlockPos.class, LightSampler.class, int.class, RenderOptions.class);
        sampleTileLights.setAccessible(true);
        int[] lights = (int[]) sampleTileLights.invoke(
                null, frame, BlockPos.ZERO, recorder, 1,
                RenderOptions.DEFAULT.withOffset(0.5f, 0.5f, 0.5f));
        assertEquals(1, lights.length);
        assertEquals(1, sampled[0]);
        assertEquals(1, sampled[1]);
        assertEquals(1, sampled[2]);
    }
}
