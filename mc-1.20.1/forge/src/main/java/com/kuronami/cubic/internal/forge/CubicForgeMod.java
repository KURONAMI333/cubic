package com.kuronami.cubic.internal.forge;

import com.kuronami.cubic.internal.CubicConstants;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.fml.DistExecutor;
import net.minecraftforge.fml.common.Mod;

/**
 * Forge entrypoint for Cubic (MC 1.20.1). Delegates client initialization exclusively on {@link Dist#CLIENT}.
 */
@Mod(CubicConstants.MOD_ID)
public final class CubicForgeMod {

    public CubicForgeMod() {
        DistExecutor.unsafeRunWhenOn(Dist.CLIENT, () -> () -> CubicForgeClient.init());
    }
}
