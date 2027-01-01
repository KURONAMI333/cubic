package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.model.BlockbenchAnimator;
import com.kuronami.cubic.api.model.BlockbenchLoader;
import com.kuronami.cubic.api.model.CollisionClipTable;
import com.kuronami.cubic.api.model.PoseModifier;
import com.kuronami.cubic.api.model.RigAnimLayer;
import com.kuronami.cubic.api.model.RigAnimPlayer;
import com.kuronami.cubic.api.collision.PartRaycastHit;
import com.kuronami.cubic.api.collision.PartTaggedCollider;
import com.kuronami.cubic.api.rig.FrameCache;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.PartCapsule;
import com.kuronami.cubic.api.rig.PartMask;
import com.kuronami.cubic.api.rig.PartTransform;
import com.kuronami.cubic.api.rig.RigKinematics;
import com.kuronami.cubic.internal.GridVoxelWriter;
import com.kuronami.cubic.internal.RigHierarchySolver;
import com.kuronami.cubic.internal.RigRasterizer;
import com.kuronami.cubic.internal.SparseTiledGrid;
import com.kuronami.cubic.internal.TilePool;
import com.kuronami.cubic.internal.TiledVoxelMesher;
import com.kuronami.cubic.internal.collision.VoxelColliderBuilder;
import com.kuronami.cubic.internal.model.EasingFunctions;
import com.kuronami.cubic.internal.model.MinimalJsonParser;
import com.kuronami.cubic.internal.model.MolangExpr;
import com.kuronami.cubic.internal.model.MolangParser;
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
    void deterministicGeometryClassesUseStrictMathInsteadOfMathTranscendentals() throws IOException {
        Path mainJava = resolveCoreMainJava();
        List<Path> deterministicFiles = new ArrayList<>();
        String[] explicitRelPaths = {
            "com/kuronami/cubic/api/rig/RigPose.java",
            "com/kuronami/cubic/api/rig/PartTransform.java",
            "com/kuronami/cubic/api/rig/PartCapsule.java",
            "com/kuronami/cubic/api/rig/PartMask.java",
            "com/kuronami/cubic/api/rig/RigKinematics.java",
            "com/kuronami/cubic/internal/RigRasterizer.java",
            "com/kuronami/cubic/internal/RigHierarchySolver.java",
            "com/kuronami/cubic/api/collision/CatenaryCurve.java",
            "com/kuronami/cubic/api/collision/PartRaycastHit.java",
            "com/kuronami/cubic/api/collision/PartTaggedCollider.java",
            "com/kuronami/cubic/api/collision/EntityCollisionHelper.java",
            "com/kuronami/cubic/api/collision/VoxelCollider.java",
            "com/kuronami/cubic/api/collision/TranslatingCollider.java"
        };
        for (String rel : explicitRelPaths) {
            Path file = mainJava.resolve(rel);
            assertTrue(Files.isRegularFile(file), "Missing deterministic source: " + rel);
            deterministicFiles.add(file);
        }
        String[] autoScanDirs = {
            "com/kuronami/cubic/api/model",
            "com/kuronami/cubic/internal/model"
        };
        for (String dirRel : autoScanDirs) {
            Path dir = mainJava.resolve(dirRel);
            assertTrue(Files.isDirectory(dir), "Missing deterministic dir: " + dirRel);
            try (Stream<Path> walk = Files.walk(dir)) {
                walk.filter(p -> p.toString().endsWith(".java")).sorted().forEach(deterministicFiles::add);
            }
        }
        String[] bannedMathCalls = {
            "Math.sin(",
            "Math.cos(",
            "Math.tan(",
            "Math.asin(",
            "Math.acos(",
            "Math.atan(",
            "Math.sqrt(",
            "Math.atan2(",
            "Math.hypot(",
            "Math.pow(",
            "Math.exp(",
            "Math.log(",
            "Math.sinh(",
            "Math.cosh(",
            "Math.tanh(",
            "Math.cbrt("
        };
        for (Path file : deterministicFiles) {
            String rel = mainJava.relativize(file).toString();
            String content = Files.readString(file, StandardCharsets.UTF_8);
            for (String call : bannedMathCalls) {
                // Ensure every match is preceded by "Strict", not bare "Math."
                int idx = content.indexOf(call);
                while (idx >= 0) {
                    boolean isStrict = idx >= 6 && content.regionMatches(idx - 6, "Strict", 0, 6);
                    assertTrue(
                            isStrict,
                            "Non-StrictMath call '" + call + "' found in " + rel + " at offset " + idx);
                    idx = content.indexOf(call, idx + call.length());
                }
            }
        }
    }

    @Test
    void gridBakerAndTilePoolHaveZeroStaticNonFinalFields() {
        assertZeroStaticNonFinalFields(GridBaker.class);
        assertZeroStaticNonFinalFields(FrameCache.class);
        assertZeroStaticNonFinalFields(TilePool.class);
        assertZeroStaticNonFinalFields(SparseTiledGrid.class);
        assertZeroStaticNonFinalFields(TiledVoxelMesher.class);
        assertZeroStaticNonFinalFields(VoxelColliderBuilder.class);
        assertZeroStaticNonFinalFields(RigRasterizer.class);
        assertZeroStaticNonFinalFields(RigHierarchySolver.class);
        assertZeroStaticNonFinalFields(PartMask.class);
        assertZeroStaticNonFinalFields(PartTransform.class);
        assertZeroStaticNonFinalFields(PartCapsule.class);
        assertZeroStaticNonFinalFields(RigKinematics.class);
        assertZeroStaticNonFinalFields(PartRaycastHit.class);
        assertZeroStaticNonFinalFields(PartTaggedCollider.class);
        assertZeroStaticNonFinalFields(GridVoxelWriter.class);
        assertZeroStaticNonFinalFields(BlockbenchLoader.class);
        assertZeroStaticNonFinalFields(BlockbenchAnimator.class);
        assertZeroStaticNonFinalFields(CollisionClipTable.class);
        assertZeroStaticNonFinalFields(RigAnimPlayer.class);
        assertZeroStaticNonFinalFields(RigAnimLayer.class);
        assertZeroStaticNonFinalFields(PoseModifier.class);
        assertZeroStaticNonFinalFields(MinimalJsonParser.class);
        assertZeroStaticNonFinalFields(MolangParser.class);
        assertZeroStaticNonFinalFields(MolangExpr.class);
        assertZeroStaticNonFinalFields(EasingFunctions.class);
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
