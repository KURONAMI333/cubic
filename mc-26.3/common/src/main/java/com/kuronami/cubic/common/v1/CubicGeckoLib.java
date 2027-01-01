package com.kuronami.cubic.common.v1;

/**
 * Both-side safe GeckoLib presence and major-version probe without referencing any GeckoLib types.
 *
 * <p>Uses {@code Class.forName(..., false, classLoader)} so probing never triggers GeckoLib static
 * class initialization and never throws {@link NoClassDefFoundError} when GeckoLib is absent on
 * dedicated servers or standalone clients.
 */
public final class CubicGeckoLib {
    private static final String GECKOLIB_5_MARKER = "com.geckolib.GeckoLibConstants";
    private static final String GECKOLIB_4_MARKER = "software.bernie.geckolib.GeckoLibConstants";
    private static final String GECKOLIB_4_LEGACY_MARKER = "software.bernie.geckolib.GeckoLib";

    private static final int MAJOR_VERSION = detectMajorVersion();

    private CubicGeckoLib() {
    }

    /**
     * Returns {@code true} when GeckoLib 4 or GeckoLib 5 is present on the runtime classpath.
     */
    public static boolean isAvailable() {
        return MAJOR_VERSION > 0;
    }

    /**
     * Returns the detected GeckoLib major version ({@code 5} for GeckoLib 5, {@code 4} for
     * GeckoLib 4, or {@code 0} if GeckoLib is not installed).
     */
    public static int majorVersion() {
        return MAJOR_VERSION;
    }

    private static int detectMajorVersion() {
        ClassLoader loader = CubicGeckoLib.class.getClassLoader();
        if (hasClass(GECKOLIB_5_MARKER, loader)) {
            return 5;
        }
        if (hasClass(GECKOLIB_4_MARKER, loader) || hasClass(GECKOLIB_4_LEGACY_MARKER, loader)) {
            return 4;
        }
        return 0;
    }

    private static boolean hasClass(String className, ClassLoader loader) {
        try {
            Class.forName(className, false, loader);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
