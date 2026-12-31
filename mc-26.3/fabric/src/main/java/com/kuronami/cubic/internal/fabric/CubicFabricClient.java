package com.kuronami.cubic.internal.fabric;

import com.kuronami.cubic.client.v1.CubicClientModels;
import com.kuronami.cubic.client.v1.TextureSampler;
import com.kuronami.cubic.internal.CubicConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;

/**
 * Client-only Fabric entrypoint for Cubic (MC 26.3).
 */
public final class CubicFabricClient implements ClientModInitializer {

    private static final Identifier TEXTURE_RELOAD_ID =
            Identifier.fromNamespaceAndPath(CubicConstants.MOD_ID, "texture_cache");

    @Override
    public void onInitializeClient() {
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                TEXTURE_RELOAD_ID,
                (ResourceManagerReloadListener) resourceManager -> {
                    TextureSampler.clearCache();
                    CubicClientModels.clearCache();
                });
    }
}
