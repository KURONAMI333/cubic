package com.kuronami.cubic.internal.forge;

import com.kuronami.cubic.client.v1.CubicClientModels;
import com.kuronami.cubic.client.v1.TextureSampler;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

/**
 * Client-only initialization isolated from {@link CubicForgeMod} for dedicated server safety.
 */
public final class CubicForgeClient {

    private CubicForgeClient() {
    }

    static void init() {
        FMLJavaModLoadingContext.get().getModEventBus()
                .addListener(CubicForgeClient::onRegisterReloadListeners);
    }

    private static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resourceManager -> {
            TextureSampler.clearCache();
            CubicClientModels.clearCache();
        });
    }
}
