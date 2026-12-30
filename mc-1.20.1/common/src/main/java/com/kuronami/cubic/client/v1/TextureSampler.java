package com.kuronami.cubic.client.v1;

import com.kuronami.cubic.api.voxel.VoxelTexture;
import com.kuronami.cubic.internal.CubicConstants;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import java.io.InputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.opengl.GL11;

/**
 * Loads and caches {@link VoxelTexture} pixel buffers from client resource packs and dynamic textures (MC 1.20.1).
 */
public final class TextureSampler {

    private static final int MAX_CACHE_ENTRIES = 256;
    private static final int MAX_TEXTURE_DIM = 4096;
    private static final VoxelTexture MISSING_SENTINEL = VoxelTexture.of(1, 1, new int[] { 0 });

    private static final Map<ResourceLocation, VoxelTexture> CACHE = Collections.synchronizedMap(
            new LinkedHashMap<ResourceLocation, VoxelTexture>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<ResourceLocation, VoxelTexture> eldest) {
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
     * @param id texture resource location
     * @return loaded texture, or {@code null} if unavailable
     */
    public static VoxelTexture read(ResourceLocation id) {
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
     * Reads a texture from cache, resource packs, a registered {@link DynamicTexture}, or (when on
     * the render thread) via GPU download for dynamically uploaded textures such as player capes.
     *
     * @param id texture resource location
     * @return sampled texture, or {@code null} if unavailable
     */
    public static VoxelTexture readDynamic(ResourceLocation id) {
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

        AbstractTexture texture = tm.getTexture(id, null);
        if (texture instanceof DynamicTexture dynamicTexture) {
            NativeImage pixels = dynamicTexture.getPixels();
            VoxelTexture sampled = extractTexture(pixels);
            if (sampled != null) {
                CACHE.put(id, sampled);
            }
            return sampled;
        }

        if (texture == null || !RenderSystem.isOnRenderThread()) {
            return null;
        }

        int texId = texture.getId();
        if (texId <= 0) {
            return null;
        }

        int prevBinding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            GlStateManager._bindTexture(texId);
            int width = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
            int height = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
            if (width <= 0 || height <= 0 || width > MAX_TEXTURE_DIM || height > MAX_TEXTURE_DIM) {
                return null;
            }
            try (NativeImage downloaded = new NativeImage(width, height, false)) {
                downloaded.downloadTexture(0, false);
                VoxelTexture sampled = extractTexture(downloaded);
                if (sampled != null) {
                    CACHE.put(id, sampled);
                }
                return sampled;
            }
        } catch (Throwable t) {
            CubicConstants.LOGGER.debug("Failed to download GPU texture {}: {}", id, t.getMessage());
            return null;
        } finally {
            GlStateManager._bindTexture(prevBinding);
        }
    }

    /**
     * Evicts all cached textures. Automatically invoked on client resource reloads ({@code F3+T}).
     */
    public static void clearCache() {
        CACHE.clear();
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
                argb[rowOffset + x] = abgrToArgb(image.getPixelRGBA(x, y));
            }
        }
        return VoxelTexture.of(width, height, argb);
    }

    private static int abgrToArgb(int abgr) {
        return (abgr & 0xFF00FF00) | ((abgr & 0xFF) << 16) | ((abgr >>> 16) & 0xFF);
    }
}
