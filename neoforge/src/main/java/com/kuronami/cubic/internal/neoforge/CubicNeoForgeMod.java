package com.kuronami.cubic.internal.neoforge;

import com.kuronami.cubic.client.v1.CubicClientModels;
import com.kuronami.cubic.client.v1.TextureSampler;
import com.kuronami.cubic.internal.CubicConstants;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;

/**
 * Client-only NeoForge entrypoint for Cubic (MC 1.21.1).
 */
@Mod(value = CubicConstants.MOD_ID, dist = Dist.CLIENT)
public final class CubicNeoForgeMod {

    public CubicNeoForgeMod(IEventBus modEventBus) {
        modEventBus.addListener(CubicNeoForgeMod::onRegisterReloadListeners);
    }

    private static void onRegisterReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) resourceManager -> {
            TextureSampler.clearCache();
            CubicClientModels.clearCache();
        });
    }
}
