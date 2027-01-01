package com.kuronami.cubic.client.v1;

import com.kuronami.cubic.api.model.BlockbenchGeometry;
import com.kuronami.cubic.api.model.ModelPlacement;
import com.kuronami.cubic.api.model.UvCompatibilityMode;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.VoxelTexture;
import com.kuronami.cubic.common.v1.CubicModels;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.resources.ResourceLocation;

/**
 * Client-only helper combining {@link CubicModels} Bedrock geometry with active client resource-pack
 * textures sampled via {@link TextureSampler} into cached visual {@link VoxelRigDef} instances
 * (MC 1.20.1). Automatically evicted on client resource reloads ({@code F3+T}).
 */
public final class CubicClientModels {
    private static final int MAX_CACHE_ENTRIES = 128;

    private record CacheKey(
            ResourceLocation geoId,
            ResourceLocation textureId,
            ModelPlacement placement,
            UvCompatibilityMode uvMode,
            boolean detectEmissive) {
    }

    private static final Map<CacheKey, VoxelRigDef> CACHE = Collections.synchronizedMap(
            new LinkedHashMap<CacheKey, VoxelRigDef>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<CacheKey, VoxelRigDef> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            }
    );

    private CubicClientModels() {
    }

    public static VoxelRigDef loadRig(ResourceLocation geoId, ResourceLocation textureId) {
        return loadRig(geoId, textureId, ModelPlacement.ENTITY_ORIGIN, UvCompatibilityMode.GECKOLIB_4, false);
    }

    public static VoxelRigDef loadRig(
            ResourceLocation geoId, ResourceLocation textureId, ModelPlacement placement) {
        return loadRig(geoId, textureId, placement, UvCompatibilityMode.GECKOLIB_4, false);
    }

    public static VoxelRigDef loadRig(
            ResourceLocation geoId,
            ResourceLocation textureId,
            ModelPlacement placement,
            UvCompatibilityMode uvMode) {
        return loadRig(geoId, textureId, placement, uvMode, false);
    }

    public static VoxelRigDef loadRig(
            ResourceLocation geoId,
            ResourceLocation textureId,
            ModelPlacement placement,
            UvCompatibilityMode uvMode,
            boolean detectEmissive) {
        Objects.requireNonNull(geoId, "geoId");
        Objects.requireNonNull(textureId, "textureId");
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(uvMode, "uvMode");

        CacheKey key = new CacheKey(geoId, textureId, placement, uvMode, detectEmissive);
        VoxelRigDef cached = CACHE.get(key);
        if (cached != null) {
            return cached;
        }
        VoxelRigDef rig = buildRig(geoId, textureId, placement, uvMode, detectEmissive);
        if (rig == null) {
            return null;
        }
        CACHE.put(key, rig);
        return rig;
    }

    /**
     * Builds a {@link VoxelRigDef} without registering it in the shared LRU cache. Intended for
     * placements that change every frame (entity yaw, interpolated grid-snap offsets), which would
     * otherwise thrash the cached entries. Texture sampling and geometry parsing still reuse the
     * underlying {@link TextureSampler} and {@link CubicModels} caches.
     */
    public static VoxelRigDef buildRig(
            ResourceLocation geoId,
            ResourceLocation textureId,
            ModelPlacement placement,
            UvCompatibilityMode uvMode,
            boolean detectEmissive) {
        Objects.requireNonNull(geoId, "geoId");
        Objects.requireNonNull(textureId, "textureId");
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(uvMode, "uvMode");

        VoxelTexture tex = TextureSampler.read(textureId);
        if (tex == null) {
            return null;
        }
        BlockbenchGeometry geo = CubicModels.loadGeometry(geoId);
        return geo.toVoxelRigDef(tex, placement, uvMode, detectEmissive);
    }

    public static void clearCache() {
        CACHE.clear();
    }
}
