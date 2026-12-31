package com.kuronami.cubic.internal.neoforge;

import com.kuronami.cubic.client.v1.CubicClientModels;
import com.kuronami.cubic.client.v1.TextureSampler;
import com.kuronami.cubic.internal.CubicConstants;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.AddClientReloadListenersEvent;

/**
 * Client-only NeoForge entrypoint for Cubic (MC 26.3).
 */
@Mod(value = CubicConstants.MOD_ID, dist = Dist.CLIENT)
public final class CubicNeoForgeMod {

    private static final Identifier TEXTURE_RELOAD_ID =
            Identifier.fromNamespaceAndPath(CubicConstants.MOD_ID, "texture_cache");

    public CubicNeoForgeMod(IEventBus modEventBus) {
        modEventBus.addListener(CubicNeoForgeMod::onAddReloadListeners);
    }

    private static void onAddReloadListeners(AddClientReloadListenersEvent event) {
        event.addListener(
                TEXTURE_RELOAD_ID,
                (ResourceManagerReloadListener) resourceManager -> {
                    TextureSampler.clearCache();
                    CubicClientModels.clearCache();
                });
    }
}
