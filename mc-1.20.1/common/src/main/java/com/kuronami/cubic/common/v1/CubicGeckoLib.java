package com.kuronami.cubic.common.v1;

/**
 * GeckoLib presence probe that never links against GeckoLib types, so the class loads safely on a
 * dedicated server or client where GeckoLib is not installed.
 *
 * <p>Only {@code Class.forName(name, false, loader)} is used, which resolves the class name without
 * initializing the class or triggering verification of its GeckoLib-typed members.
 */
public final class CubicGeckoLib {
    private static final String GL3_ANCHOR = "software.bernie.geckolib3.core.IAnimatable";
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
        if (isPresent(GL3_ANCHOR, loader)) {
            return 3;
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

    /**
     * Returns {@code true} when a supported GeckoLib runtime is present on the classpath.
     */
    public static boolean isAvailable() {
        return MAJOR != 0;
    }

    /**
     * Returns the detected GeckoLib major version ({@code 3}, {@code 4}, {@code 5}), or {@code 0}
     * when GeckoLib is absent.
     */
    public static int majorVersion() {
        return MAJOR;
    }
}
