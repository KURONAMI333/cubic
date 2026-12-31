package com.kuronami.cubic.internal.neoforge;

import com.kuronami.cubic.internal.CubicResourceAccess;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.IModFileInfo;

/**
 * NeoForge 1.21.1 {@link CubicResourceAccess} implementation reading directly from the target
 * mod's {@code IModFile}.
 */
public final class NeoForgeResourceAccess implements CubicResourceAccess {

    @Override
    public InputStream openModAsset(String modId, String normalizedPath) throws IOException {
        IModFileInfo modFileInfo = ModList.get().getModFileById(modId);
        if (modFileInfo == null) {
            throw new IOException("Mod container '" + modId + "' is not loaded (while resolving '" + normalizedPath + "')");
        }
        Path resource = modFileInfo.getFile().findResource(normalizedPath.split("/"));
        if (resource == null || !Files.isRegularFile(resource)) {
            return null;
        }
        return Files.newInputStream(resource);
    }
}
