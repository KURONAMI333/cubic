package com.kuronami.cubic.compat.geckolib.v1;

import com.geckolib.constant.DataTickets;
import com.geckolib.renderer.base.GeoRenderState;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.wind.WindSample;
import com.kuronami.cubic.api.wind.WorldWind;
import com.kuronami.cubic.client.v1.CubicRenderer;
import com.kuronami.cubic.client.v1.LightSampler;
import com.kuronami.cubic.client.v1.RenderOptions;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * Package-private shared helpers for GeckoLib 5.5.7 renderers and layers (MC 26.3).
 */
final class GeoCompatSupport {

    static final int MAX_INSTANCE_CACHE_ENTRIES = 256;

    private GeoCompatSupport() {
    }

    static <V> Map<Long, V> newLruMap(int maxEntries) {
        return Collections.synchronizedMap(
                new LinkedHashMap<Long, V>(16, 0.75f, true) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<Long, V> eldest) {
                        return size() > maxEntries;
                    }
                });
    }

    static long resolveEntityInstanceId(GeoRenderState state) {
        Long id = state.getGeckolibData(DataTickets.ANIMATABLE_INSTANCE_ID);
        return id != null ? id : 0L;
    }

    static long resolveBlockInstanceId(BlockEntityRenderState blockState, BlockPos origin) {
        if (blockState != null && blockState.blockPos != null) {
            return blockState.blockPos.asLong();
        }
        if (blockState instanceof GeoRenderState geoState) {
            Long id = geoState.getGeckolibData(DataTickets.ANIMATABLE_INSTANCE_ID);
            if (id != null) {
                return id;
            }
        }
        return origin != null ? origin.asLong() : 0L;
    }

    static long resolveLayerInstanceId(GeoRenderState state) {
        if (state instanceof BlockEntityRenderState bs && bs.blockPos != null) {
            return bs.blockPos.asLong();
        }
        Long id = state.getGeckolibData(DataTickets.ANIMATABLE_INSTANCE_ID);
        return id != null ? id : 0L;
    }

    static double snapOffset(double residual, GridSpec spec, GridLockMode mode) {
        if (mode == GridLockMode.WORLD_SNAPPED) {
            int n = spec.cellsPerBlock();
            return Math.rint(residual * n) / (double) n;
        }
        return residual;
    }

    static void submitFrame(
            VoxelFrame frame,
            BlockPos origin,
            Vec3 cameraPos,
            LightSampler lightSampler,
            SubmitNodeCollector collector,
            RenderOptions opts,
            boolean shadowPass) {
        if (shadowPass) {
            CubicRenderer.drawShadow(frame, origin, cameraPos, collector, opts);
        } else {
            CubicRenderer.draw(frame, origin, cameraPos, lightSampler, collector, opts);
        }
    }

    static WindSample sampleWind(
            WorldWind windField, ClientLevel level, double x, double y, double z, double timeSec) {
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
