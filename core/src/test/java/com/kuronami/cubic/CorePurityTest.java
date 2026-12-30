package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.internal.GridVoxelWriter;
import com.kuronami.cubic.internal.RigRasterizer;
import com.kuronami.cubic.internal.SparseTiledGrid;
import com.kuronami.cubic.internal.TilePool;
import com.kuronami.cubic.internal.TiledVoxelMesher;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.lang.reflect.WildcardType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Verifies pure Java 17 isolation of core sources, zero internal type leakage on public API
 * boundaries, and zero static mutable state in GridBaker and TilePool.
 */
final class CorePurityTest {
    private static final String[] BANNED_TOKENS = {
        "net.minecraft",
        "net.neoforged",
        "net.minecraftforge",
        "net.fabricmc",
        "com.mojang",
        "org.joml",
        "revox"
    };

    private static final String INTERNAL_PREFIX = "com.kuronami.cubic.internal";

    @Test
    void coreMainSourcesContainZeroMinecraftJomlOrLegacyReferences() throws IOException {
        Path mainJava = resolveCoreMainJava();
        assertTrue(Files.isDirectory(mainJava), "Missing main java dir: " + mainJava);

        List<Path> javaFiles;
        try (Stream<Path> walk = Files.walk(mainJava)) {
            javaFiles = walk.filter(p -> p.toString().endsWith(".java")).sorted().toList();
        }
        assertFalse(javaFiles.isEmpty(), "Expected Java source files in " + mainJava);

        for (Path file : javaFiles) {
            String content = Files.readString(file, StandardCharsets.UTF_8);
            String lower = content.toLowerCase(Locale.ROOT);
            for (String banned : BANNED_TOKENS) {
                assertFalse(
                        lower.contains(banned),
                        "Banned reference '" + banned + "' found in " + mainJava.relativize(file));
            }
        }
    }

    @Test
    void publicApiSurfaceDoesNotLeakAnyInternalTypes() throws IOException, ClassNotFoundException {
        Path apiDir = resolveCoreMainJava().resolve("com/kuronami/cubic/api");
        assertTrue(Files.isDirectory(apiDir), "Missing api dir: " + apiDir);

        List<Class<?>> apiClasses = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(apiDir)) {
            List<Path> files = walk.filter(p -> p.toString().endsWith(".java")).sorted().toList();
            Path mainRoot = resolveCoreMainJava();
            for (Path f : files) {
                String rel = mainRoot.relativize(f).toString();
                String className = rel.substring(0, rel.length() - ".java".length()).replace('/', '.').replace('\\', '.');
                Class<?> top = Class.forName(className);
                collectPublicClasses(top, apiClasses);
            }
        }
        assertFalse(apiClasses.isEmpty());

        for (Class<?> clazz : apiClasses) {
            if (!Modifier.isPublic(clazz.getModifiers())) {
                continue;
            }
            for (Field field : clazz.getDeclaredFields()) {
                if (Modifier.isPublic(field.getModifiers())) {
                    assertNoInternalType(field.getGenericType(), clazz.getName() + "#" + field.getName());
                }
            }
            for (Constructor<?> ctor : clazz.getDeclaredConstructors()) {
                if (Modifier.isPublic(ctor.getModifiers())) {
                    for (Type pt : ctor.getGenericParameterTypes()) {
                        assertNoInternalType(pt, clazz.getName() + "<init>");
                    }
                }
            }
            for (Method method : clazz.getDeclaredMethods()) {
                if (Modifier.isPublic(method.getModifiers())) {
                    assertNoInternalType(method.getGenericReturnType(), clazz.getName() + "#" + method.getName() + " return");
                    for (Type pt : method.getGenericParameterTypes()) {
                        assertNoInternalType(pt, clazz.getName() + "#" + method.getName() + " param");
                    }
                }
            }
        }
    }

    @Test
    void gridBakerAndTilePoolHaveZeroStaticNonFinalFields() {
        assertZeroStaticNonFinalFields(GridBaker.class);
        assertZeroStaticNonFinalFields(TilePool.class);
        assertZeroStaticNonFinalFields(SparseTiledGrid.class);
        assertZeroStaticNonFinalFields(TiledVoxelMesher.class);
        assertZeroStaticNonFinalFields(RigRasterizer.class);
        assertZeroStaticNonFinalFields(GridVoxelWriter.class);
    }

    private static void assertZeroStaticNonFinalFields(Class<?> clazz) {
        for (Field f : clazz.getDeclaredFields()) {
            int mod = f.getModifiers();
            assertFalse(
                    Modifier.isStatic(mod) && !Modifier.isFinal(mod),
                    "Mutable static field found in " + clazz.getName() + ": " + f.getName());
        }
    }

    private static void collectPublicClasses(Class<?> clazz, List<Class<?>> out) {
        out.add(clazz);
        for (Class<?> nested : clazz.getDeclaredClasses()) {
            if (Modifier.isPublic(nested.getModifiers())) {
                collectPublicClasses(nested, out);
            }
        }
    }

    private static void assertNoInternalType(Type type, String context) {
        if (type instanceof Class<?> c) {
            Class<?> component = c;
            while (component.isArray()) {
                component = component.getComponentType();
            }
            assertFalse(
                    component.getName().startsWith(INTERNAL_PREFIX),
                    "Internal type leaked in public API (" + context + "): " + component.getName());
        } else if (type instanceof ParameterizedType pt) {
            assertNoInternalType(pt.getRawType(), context);
            for (Type arg : pt.getActualTypeArguments()) {
                assertNoInternalType(arg, context);
            }
        } else if (type instanceof GenericArrayType gat) {
            assertNoInternalType(gat.getGenericComponentType(), context);
        } else if (type instanceof WildcardType wt) {
            for (Type b : wt.getUpperBounds()) {
                assertNoInternalType(b, context);
            }
            for (Type b : wt.getLowerBounds()) {
                assertNoInternalType(b, context);
            }
        } else if (type instanceof TypeVariable<?> tv) {
            for (Type b : tv.getBounds()) {
                assertNoInternalType(b, context);
            }
        }
    }

    private static Path resolveCoreMainJava() {
        String prop = System.getProperty("cubic.coreDir");
        if (prop != null && !prop.isBlank()) {
            Path p = Path.of(prop).resolve("src/main/java");
            if (Files.isDirectory(p)) {
                return p;
            }
        }
        Path direct = Path.of("src/main/java");
        if (Files.isDirectory(direct)) {
            return direct;
        }
        return Path.of("core/src/main/java");
    }
}
