package com.kuronami.cubic.internal.neoforge;

import com.kuronami.cubic.internal.CubicResourceAccess;
import java.io.IOException;
import java.io.InputStream;
import net.neoforged.fml.ModList;
import net.neoforged.fml.jarcontents.JarContents;
import net.neoforged.neoforgespi.language.IModFileInfo;

/**
 * NeoForge 26.3 (FML 12.x) {@link CubicResourceAccess} implementation reading directly from
 * {@code IModFile.getContents().openFile(...)}.
 */
public final class NeoForgeResourceAccess implements CubicResourceAccess {

    @Override
    public InputStream openModAsset(String modId, String normalizedPath) throws IOException {
        IModFileInfo modFileInfo = ModList.get().getModFileById(modId);
        if (modFileInfo == null) {
            throw new IOException("Mod container '" + modId + "' is not loaded (while resolving '" + normalizedPath + "')");
        }
        JarContents contents = modFileInfo.getFile().getContents();
        if (!contents.containsFile(normalizedPath)) {
            return null;
        }
        return contents.openFile(normalizedPath);
    }
}
