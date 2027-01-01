package com.kuronami.cubic.common.v1;

/**
 * GeckoLib presence probe that never links against GeckoLib types, so the class loads safely on a
 * dedicated server or client where GeckoLib is not installed.
 */
public final class CubicGeckoLib {
    private static final String GL4_ANCHOR = "software.bernie.geckolib.cache.object.GeoBone";
    private static final String GL5_ANCHOR = "com.geckolib.cache.model.GeoBone";

    private static final int MAJOR = detectMajorVersion();

    private CubicGeckoLib() {
    }

    private static int detectMajorVersion() {
        ClassLoader loader = CubicGeckoLib.class.getClassLoader();
        if (isPresent(GL4_ANCHOR, loader)) {
            return 4;
        }
        if (isPresent(GL5_ANCHOR, loader)) {
            return 5;
        }
        return 0;
    }

    private static boolean isPresent(String name, ClassLoader loader) {
        try {
            Class.forName(name, false, loader);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static boolean isAvailable() {
        return MAJOR != 0;
    }

    public static int majorVersion() {
        return MAJOR;
    }
}
