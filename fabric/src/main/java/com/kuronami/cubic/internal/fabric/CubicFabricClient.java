package com.kuronami.cubic.internal.fabric;

import com.kuronami.cubic.client.v1.CubicClientModels;
import com.kuronami.cubic.client.v1.TextureSampler;
import com.kuronami.cubic.internal.CubicConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;

/**
 * Client-only Fabric entrypoint for Cubic (MC 1.21.1).
 */
public final class CubicFabricClient implements ClientModInitializer {

    private static final ResourceLocation TEXTURE_RELOAD_ID =
            ResourceLocation.fromNamespaceAndPath(CubicConstants.MOD_ID, "texture_cache");

    @Override
    public void onInitializeClient() {
        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                new SimpleSynchronousResourceReloadListener() {
                    @Override
                    public ResourceLocation getFabricId() {
                        return TEXTURE_RELOAD_ID;
                    }

                    @Override
                    public void onResourceManagerReload(ResourceManager resourceManager) {
                        TextureSampler.clearCache();
                        CubicClientModels.clearCache();
                    }
                }
        );
    }
}
