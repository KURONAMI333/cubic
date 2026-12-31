package com.kuronami.cubic.internal.fabric;

import com.kuronami.cubic.internal.CubicResourceAccess;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.api.ModContainer;

/**
 * Fabric 1.20.1 {@link CubicResourceAccess} implementation reading directly from the target
 * mod's {@link ModContainer}.
 */
public final class FabricResourceAccess implements CubicResourceAccess {

    @Override
    public InputStream openModAsset(String modId, String normalizedPath) throws IOException {
        Optional<ModContainer> container = FabricLoader.getInstance().getModContainer(modId);
        if (container.isEmpty()) {
            throw new IOException("Mod container '" + modId + "' is not loaded (while resolving '" + normalizedPath + "')");
        }
        Optional<Path> found = container.get().findPath(normalizedPath);
        if (found.isEmpty() || !Files.isRegularFile(found.get())) {
            return null;
        }
        return Files.newInputStream(found.get());
    }
}
