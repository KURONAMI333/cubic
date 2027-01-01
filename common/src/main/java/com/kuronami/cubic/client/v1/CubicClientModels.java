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
 * (MC 1.21.1). Automatically evicted on client resource reloads ({@code F3+T}).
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

    /**
     * Loads and caches a visual {@link VoxelRigDef} using {@code geoId} (mod-scoped) and the active
     * client texture at {@code textureId}. Returns {@code null} if {@code textureId} cannot be
     * loaded from active resource packs.
     */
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
     * Builds an uncached visual {@link VoxelRigDef} for per-frame dynamic placements (for example
     * interpolated entity yaw or world-snapped offsets). The underlying texture and Bedrock geometry
     * lookups still use their own caches, and the result is not inserted into the LRU cache so
     * dynamic keys cannot evict stable model entries.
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

    /**
     * Evicts all cached client visual rigs. Automatically invoked on client resource reloads ({@code F3+T}).
     */
    public static void clearCache() {
        CACHE.clear();
    }
}
