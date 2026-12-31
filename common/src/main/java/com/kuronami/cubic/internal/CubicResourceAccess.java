package com.kuronami.cubic.internal;

import java.io.IOException;
import java.io.InputStream;
import java.util.ServiceLoader;

/**
 * Internal platform SPI for mod-scoped resource container access on both dedicated servers and
 * clients (avoiding global {@code ClassLoader} collisions and client-only {@code ResourceManager}
 * dependencies). Registered via {@code META-INF/services} per loader.
 */
public interface CubicResourceAccess {

    /**
     * Opens a resource stream inside the mod container identified by {@code modId} at the
     * normalized relative path {@code normalizedPath} (e.g. {@code "assets/<modId>/geo/foo.geo.json"}).
     *
     * @return an open {@link InputStream}, or {@code null} if the mod container exists but does not
     *         contain {@code normalizedPath}
     * @throws IOException if the mod container is not loaded or an I/O error occurs
     */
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
