package com.kuronami.cubic.client.v1;

import com.kuronami.cubic.api.voxel.VoxelTexture;
import com.kuronami.cubic.internal.CubicConstants;
import com.mojang.blaze3d.platform.NativeImage;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Loads and caches {@link VoxelTexture} pixel buffers from client resource packs and dynamic textures (MC 26.3).
 */
public final class TextureSampler {

    private static final int MAX_CACHE_ENTRIES = 256;
    private static final int MAX_TEXTURE_DIM = 4096;
    private static final VoxelTexture MISSING_SENTINEL = VoxelTexture.of(1, 1, new int[] { 0 });
    private static final AtomicLong CACHE_GENERATION = new AtomicLong();

    private static final Map<Identifier, VoxelTexture> CACHE = Collections.synchronizedMap(
            new LinkedHashMap<Identifier, VoxelTexture>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Identifier, VoxelTexture> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            }
    );

    private TextureSampler() {
    }

    /**
     * Reads a texture from the active client resource packs into an immutable {@link VoxelTexture},
     * preserving arbitrary {@code W x H} dimensions and alpha values, backed by a 256-entry LRU cache.
     *
     * @param id texture identifier
     * @return loaded texture, or {@code null} if unavailable
     */
    public static VoxelTexture read(Identifier id) {
        if (id == null) {
            return null;
        }
        VoxelTexture cached = CACHE.get(id);
        if (cached != null) {
            return cached == MISSING_SENTINEL ? null : cached;
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return null;
        }
        ResourceManager rm = mc.getResourceManager();
        if (rm == null) {
            return null;
        }

        Optional<Resource> resource = rm.getResource(id);
        if (resource.isEmpty()) {
            CACHE.put(id, MISSING_SENTINEL);
            return null;
        }

        try (InputStream stream = resource.get().open(); NativeImage image = NativeImage.read(stream)) {
            VoxelTexture texture = extractTexture(image);
            CACHE.put(id, texture != null ? texture : MISSING_SENTINEL);
            return texture;
        } catch (Throwable t) {
            CubicConstants.LOGGER.debug("Failed to read resource texture {}: {}", id, t.getMessage());
            CACHE.put(id, MISSING_SENTINEL);
            return null;
        }
    }

    /**
     * Reads a texture from cache, resource packs, or a registered {@link DynamicTexture}.
     *
     * <p>In vanilla MC 26.3, {@code SkinTextureDownloader} registers downloaded player skins and capes
     * as {@link DynamicTexture} instances, so they are read directly via {@link DynamicTexture#getPixels()}
     * without GPU readback. GPU readback for custom non-{@link DynamicTexture} {@link AbstractTexture}
     * subclasses is not supported on MC 26.3 and returns {@code null}.
     *
     * @param id texture identifier
     * @return sampled texture, or {@code null} if unavailable
     */
    public static VoxelTexture readDynamic(Identifier id) {
        if (id == null) {
            return null;
        }
        VoxelTexture cached = CACHE.get(id);
        if (cached != null && cached != MISSING_SENTINEL) {
            return cached;
        }

        if (cached == null) {
            VoxelTexture fromResource = read(id);
            if (fromResource != null) {
                return fromResource;
            }
        }

        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return null;
        }
        TextureManager tm = mc.getTextureManager();
        if (tm == null) {
            return null;
        }

        try {
            AbstractTexture texture = tm.getTexture(id);
            if (texture instanceof DynamicTexture dynamicTexture) {
                NativeImage pixels = dynamicTexture.getPixels();
                VoxelTexture sampled = extractTexture(pixels);
                if (sampled != null) {
                    CACHE.put(id, sampled);
                }
                return sampled;
            }
        } catch (Throwable t) {
            CubicConstants.LOGGER.debug("Failed to sample dynamic texture {}: {}", id, t.getMessage());
        }
        return null;
    }

    /**
     * Returns the monotonically increasing cache generation counter incremented on each
     * {@link #clearCache()} call. Downstream caches can poll this to invalidate on resource reload
     * without introducing compile/load dependencies from {@code client.v1} into optional compat modules.
     */
    public static long cacheGeneration() {
        return CACHE_GENERATION.get();
    }

    /**
     * Evicts all cached textures. Automatically invoked on client resource reloads ({@code F3+T}).
     */
    public static void clearCache() {
        CACHE.clear();
        CACHE_GENERATION.incrementAndGet();
    }

    private static VoxelTexture extractTexture(NativeImage image) {
        if (image == null || image.format() != NativeImage.Format.RGBA) {
            return null;
        }
        int width = image.getWidth();
        int height = image.getHeight();
        if (width <= 0 || height <= 0 || width > MAX_TEXTURE_DIM || height > MAX_TEXTURE_DIM) {
            return null;
        }
        long pixelCount = (long) width * (long) height;
        if (pixelCount > (long) MAX_TEXTURE_DIM * (long) MAX_TEXTURE_DIM) {
            return null;
        }
        int[] argb = new int[(int) pixelCount];
        for (int y = 0; y < height; y++) {
            int rowOffset = y * width;
            for (int x = 0; x < width; x++) {
                argb[rowOffset + x] = image.getPixel(x, y);
            }
        }
        return VoxelTexture.of(width, height, argb);
    }
}
