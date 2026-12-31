package com.kuronami.cubic.internal;

import java.io.IOException;
import java.io.InputStream;
import java.util.ServiceLoader;

/**
 * Internal platform SPI for mod-scoped resource container access on both dedicated servers and
 * clients (MC 26.3). Registered via {@code META-INF/services} per loader.
 */
public interface CubicResourceAccess {

    InputStream openModAsset(String modId, String normalizedPath) throws IOException;

    static CubicResourceAccess get() {
        return Holder.INSTANCE;
    }

    final class Holder {
        static final CubicResourceAccess INSTANCE = load();

        private Holder() {
        }

        private static CubicResourceAccess load() {
            ServiceLoader<CubicResourceAccess> loader = ServiceLoader.load(
                    CubicResourceAccess.class, CubicResourceAccess.class.getClassLoader());
            return loader.findFirst().orElseThrow(() -> new IllegalStateException(
                    "No CubicResourceAccess SPI provider found on classpath (missing META-INF/services registration)"));
        }
    }
}
