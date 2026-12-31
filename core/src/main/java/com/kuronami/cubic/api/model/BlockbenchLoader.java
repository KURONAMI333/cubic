package com.kuronami.cubic.api.model;

import com.kuronami.cubic.internal.model.EasingFunctions;
import com.kuronami.cubic.internal.model.MinimalJsonParser;
import com.kuronami.cubic.internal.model.MolangExpr;
import com.kuronami.cubic.internal.model.MolangParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Pure Java 17 zero-dependency loader for Bedrock/Blockbench {@code .geo.json} and
 * {@code .animation.json} assets.
 */
public final class BlockbenchLoader {
    private static final int READ_BUF_SIZE = 8192;

    private BlockbenchLoader() {
    }

    public static BlockbenchGeometry parseGeometry(String json) {
        return parseGeometry(json, null);
    }

    public static BlockbenchGeometry parseGeometry(String json, String geometryIdentifier) {
        Objects.requireNonNull(json, "json");
        return parseGeometryInternal(json, geometryIdentifier, null);
    }

    public static BlockbenchGeometry parseGeometry(Reader reader) throws IOException {
        Objects.requireNonNull(reader, "reader");
        return parseGeometry(readBounded(reader));
    }

    public static BlockbenchGeometry parseGeometry(InputStream in) throws IOException {
        Objects.requireNonNull(in, "in");
        return parseGeometry(new InputStreamReader(in, StandardCharsets.UTF_8));
    }

    public static BlockbenchAnimationSet parseAnimations(String json) {
        Objects.requireNonNull(json, "json");
        Map<String, Object> root = MinimalJsonParser.parseObject(json);
        Map<String, Object> animsObj = MinimalJsonParser.asObject(root.get("animations"));
        if (animsObj == null) {
            throw new IllegalArgumentException("Missing 'animations' object in Bedrock animation JSON");
        }

        List<LoadReport.Entry> diagnostics = new ArrayList<>();
        Map<String, BlockbenchAnimation> clips = new LinkedHashMap<>();

        for (Map.Entry<String, Object> entry : animsObj.entrySet()) {
            String clipName = entry.getKey();
            Map<String, Object> clipObj = MinimalJsonParser.asObject(entry.getValue());
            if (clipObj == null) {
                diagnostics.add(new LoadReport.Entry(
                        LoadReport.Severity.WARN,
                        "INVALID_CLIP",
                        clipName,
                        "Skipped non-object animation clip"));
                continue;
            }
            BlockbenchAnimation clip = parseSingleAnimation(clipName, clipObj, diagnostics);
            clips.put(clipName, clip);
        }

        return new BlockbenchAnimationSet(clips, LoadReport.of(diagnostics));
    }

    public static BlockbenchAnimationSet parseAnimations(Reader reader) throws IOException {
        Objects.requireNonNull(reader, "reader");
        return parseAnimations(readBounded(reader));
    }

    public static BlockbenchAnimationSet parseAnimations(InputStream in) throws IOException {
        Objects.requireNonNull(in, "in");
        return parseAnimations(new InputStreamReader(in, StandardCharsets.UTF_8));
    }

    /**
     * Loads a {@code .geo.json} asset from a {@link ClassLoader}. Leading {@code '/'} characters
     * are stripped automatically, and multiple classpath matches emit a {@link LoadReport} warning.
     */
    public static BlockbenchGeometry loadGeometryFromClasspath(ClassLoader classLoader, String path)
            throws IOException {
        LoadedClasspathResource res = readClasspathResource(classLoader, path);
        List<LoadReport.Entry> extra = res.warning != null ? List.of(res.warning) : null;
        return parseGeometryInternal(res.content, null, extra);
    }

    /**
     * Loads an {@code .animation.json} asset from a {@link ClassLoader}. Leading {@code '/'}
     * characters are stripped automatically, and multiple classpath matches emit a
     * {@link LoadReport} warning.
     */
    public static BlockbenchAnimationSet loadAnimationsFromClasspath(ClassLoader classLoader, String path)
            throws IOException {
        LoadedClasspathResource res = readClasspathResource(classLoader, path);
        BlockbenchAnimationSet set = parseAnimations(res.content);
        if (res.warning != null) {
            return new BlockbenchAnimationSet(
                    set.clips(),
                    set.report().merged(LoadReport.of(List.of(res.warning))));
        }
        return set;
    }

    private static BlockbenchGeometry parseGeometryInternal(
            String json, String geometryIdentifier, List<LoadReport.Entry> extraDiagnostics) {
        Map<String, Object> root = MinimalJsonParser.parseObject(json);
        List<LoadReport.Entry> diagnostics = new ArrayList<>();
        if (extraDiagnostics != null) {
            diagnostics.addAll(extraDiagnostics);
        }
        return parseGeometryCore(root, geometryIdentifier, diagnostics);
    }

    private static BlockbenchGeometry parseGeometryCore(
            Map<String, Object> root, String geometryIdentifier, List<LoadReport.Entry> diagnostics) {
        Map<String, Object> geoObj = null;
        String fallbackId = "geometry.unknown";
        boolean legacyFormat = false;

        Object modern = root.get("minecraft:geometry");
        if (modern instanceof List<?> list && !list.isEmpty()) {
            for (Object item : list) {
                Map<String, Object> candidate = MinimalJsonParser.asObject(item);
                if (candidate == null) {
                    continue;
                }
                Map<String, Object> desc = MinimalJsonParser.asObject(candidate.get("description"));
                String id = desc != null ? MinimalJsonParser.asString(desc.get("identifier")) : null;
                if (geometryIdentifier == null || geometryIdentifier.equals(id)) {
                    geoObj = candidate;
                    break;
                }
            }
            if (geoObj == null && geometryIdentifier != null) {
                throw new IllegalArgumentException(
                        "Geometry identifier '" + geometryIdentifier + "' not found in minecraft:geometry");
            }
        } else {
            for (Map.Entry<String, Object> entry : root.entrySet()) {
                if (entry.getKey().startsWith("geometry.") && entry.getValue() instanceof Map<?, ?>) {
                    if (geometryIdentifier == null || geometryIdentifier.equals(entry.getKey())) {
                        geoObj = MinimalJsonParser.asObject(entry.getValue());
                        fallbackId = entry.getKey();
                        legacyFormat = true;
                        diagnostics.add(new LoadReport.Entry(
                                LoadReport.Severity.INFO,
                                "LEGACY_GEO_FORMAT",
                                entry.getKey(),
                                "Loaded legacy pre-1.12.0 geometry entry"));
                        break;
                    }
                }
            }
        }

        if (geoObj == null) {
            throw new IllegalArgumentException("No valid Bedrock geometry entry found in JSON");
        }

        Map<String, Object> desc = legacyFormat
                ? geoObj
                : MinimalJsonParser.asObject(geoObj.get("description"));
        String identifier = desc != null && MinimalJsonParser.asString(desc.get("identifier")) != null
                ? MinimalJsonParser.asString(desc.get("identifier"))
                : fallbackId;

        int texW = readPositiveInt(desc, "texture_width", "texturewidth", 16, identifier, diagnostics);
        int texH = readPositiveInt(desc, "texture_height", "textureheight", 16, identifier, diagnostics);
        double visW = desc != null && MinimalJsonParser.asDouble(desc.get("visible_bounds_width")) != null
                ? MinimalJsonParser.asDouble(desc.get("visible_bounds_width"))
                : 0.0;
        double visH = desc != null && MinimalJsonParser.asDouble(desc.get("visible_bounds_height")) != null
                ? MinimalJsonParser.asDouble(desc.get("visible_bounds_height"))
                : 0.0;
        double[] visOff = readVec3(desc != null ? desc.get("visible_bounds_offset") : null, 0.0, 0.0, 0.0);

        List<Object> rawBones = MinimalJsonParser.asArray(geoObj.get("bones"));
        List<BlockbenchGeometry.BoneDef> bones = new ArrayList<>();
        Set<String> seenBones = new HashSet<>();

        if (rawBones != null) {
            for (int bi = 0; bi < rawBones.size(); bi++) {
                Map<String, Object> boneObj = MinimalJsonParser.asObject(rawBones.get(bi));
                if (boneObj == null) {
                    continue;
                }
                String boneName = MinimalJsonParser.asString(boneObj.get("name"));
                if (boneName == null || boneName.isEmpty()) {
                    diagnostics.add(new LoadReport.Entry(
                            LoadReport.Severity.WARN,
                            "UNNAMED_BONE",
                            "bones[" + bi + "]",
                            "Skipped bone with missing or empty name"));
                    continue;
                }
                if (!seenBones.add(boneName)) {
                    diagnostics.add(new LoadReport.Entry(
                            LoadReport.Severity.WARN,
                            "DUPLICATE_BONE",
                            boneName,
                            "Skipped duplicate bone definition"));
                    continue;
                }
                String parent = MinimalJsonParser.asString(boneObj.get("parent"));
                if (parent != null && parent.isEmpty()) {
                    parent = null;
                }
                double[] pivot = readVec3(boneObj.get("pivot"), 0.0, 0.0, 0.0);
                double[] rot = readVec3(boneObj.get("rotation"), 0.0, 0.0, 0.0);
                Double boneInflate = MinimalJsonParser.asDouble(boneObj.get("inflate"));
                boolean boneMirror = Boolean.TRUE.equals(MinimalJsonParser.asBoolean(boneObj.get("mirror")));
                boolean neverRender = Boolean.TRUE.equals(MinimalJsonParser.asBoolean(boneObj.get("neverRender")));

                List<BlockbenchGeometry.CubeDef> cubes = new ArrayList<>();
                List<Object> rawCubes = MinimalJsonParser.asArray(boneObj.get("cubes"));
                if (rawCubes != null) {
                    for (int ci = 0; ci < rawCubes.size(); ci++) {
                        Map<String, Object> cubeObj = MinimalJsonParser.asObject(rawCubes.get(ci));
                        if (cubeObj == null) {
                            continue;
                        }
                        String target = boneName + ".cubes[" + ci + "]";
                        BlockbenchGeometry.CubeDef cube = parseCube(cubeObj, boneInflate, target, diagnostics);
                        cubes.add(cube);
                    }
                }
                bones.add(new BlockbenchGeometry.BoneDef(
                        boneName, parent,
                        pivot[0], pivot[1], pivot[2],
                        rot[0], rot[1], rot[2],
                        boneInflate, boneMirror, neverRender,
                        Collections.unmodifiableList(cubes)));
            }
        }

        for (BlockbenchGeometry.BoneDef b : bones) {
            if (b.parent != null && !seenBones.contains(b.parent)) {
                diagnostics.add(new LoadReport.Entry(
                        LoadReport.Severity.WARN,
                        "MISSING_PARENT_BONE",
                        b.name,
                        "Parent bone '" + b.parent + "' not found; promoted to root"));
            }
        }

        return new BlockbenchGeometry(
                identifier, texW, texH, visW, visH, visOff, bones, LoadReport.of(diagnostics));
    }

    private static BlockbenchGeometry.CubeDef parseCube(
            Map<String, Object> cubeObj,
            Double boneInflate,
            String target,
            List<LoadReport.Entry> diagnostics) {
        double[] origin = readVec3(cubeObj.get("origin"), 0.0, 0.0, 0.0);
        double[] size = readVec3(cubeObj.get("size"), 0.0, 0.0, 0.0);
        boolean hasPivot = cubeObj.get("pivot") instanceof List<?>;
        double[] pivot = hasPivot ? readVec3(cubeObj.get("pivot"), 0.0, 0.0, 0.0) : new double[3];
        double[] rot = readVec3(cubeObj.get("rotation"), 0.0, 0.0, 0.0);
        Double cubeInflate = MinimalJsonParser.asDouble(cubeObj.get("inflate"));
        Boolean mirror = MinimalJsonParser.asBoolean(cubeObj.get("mirror"));

        double effInf = cubeInflate != null ? cubeInflate : (boneInflate != null ? boneInflate : 0.0);
        int cls = BlockbenchGeometry.classifyCubeCode(size[0], size[1], size[2], effInf);
        if (cls == 1) {
            diagnostics.add(new LoadReport.Entry(
                    LoadReport.Severity.INFO,
                    "ZERO_THICKNESS_PLATE",
                    target,
                    "Zero-thickness decorative plate expanded to visual thin epsilon and excluded from default collision"));
        } else if (cls == 2) {
            diagnostics.add(new LoadReport.Entry(
                    LoadReport.Severity.WARN,
                    "DEGENERATE_CUBE",
                    target,
                    "Skipped collapsed/degenerate cube (size=[" + size[0] + "," + size[1] + "," + size[2]
                            + "], inflate=" + effInf + ")"));
        }

        Object uvObj = cubeObj.get("uv");
        boolean boxUv = true;
        double boxU = 0.0;
        double boxV = 0.0;
        BlockbenchGeometry.PerFaceUv north = null;
        BlockbenchGeometry.PerFaceUv south = null;
        BlockbenchGeometry.PerFaceUv east = null;
        BlockbenchGeometry.PerFaceUv west = null;
        BlockbenchGeometry.PerFaceUv up = null;
        BlockbenchGeometry.PerFaceUv down = null;

        if (uvObj instanceof List<?> uvArr) {
            boxUv = true;
            if (uvArr.size() >= 2) {
                Double u = MinimalJsonParser.asDouble(uvArr.get(0));
                Double v = MinimalJsonParser.asDouble(uvArr.get(1));
                boxU = u != null ? u : 0.0;
                boxV = v != null ? v : 0.0;
            }
        } else if (uvObj instanceof Map<?, ?>) {
            boxUv = false;
            Map<String, Object> uvMap = MinimalJsonParser.asObject(uvObj);
            north = parsePerFace(uvMap.get("north"), target + ".uv.north", diagnostics);
            south = parsePerFace(uvMap.get("south"), target + ".uv.south", diagnostics);
            east = parsePerFace(uvMap.get("east"), target + ".uv.east", diagnostics);
            west = parsePerFace(uvMap.get("west"), target + ".uv.west", diagnostics);
            up = parsePerFace(uvMap.get("up"), target + ".uv.up", diagnostics);
            down = parsePerFace(uvMap.get("down"), target + ".uv.down", diagnostics);
        }

        return new BlockbenchGeometry.CubeDef(
                origin[0], origin[1], origin[2],
                size[0], size[1], size[2],
                hasPivot, pivot[0], pivot[1], pivot[2],
                rot[0], rot[1], rot[2],
                cubeInflate, mirror,
                boxUv, boxU, boxV,
                north, south, east, west, up, down);
    }

    private static BlockbenchGeometry.PerFaceUv parsePerFace(
            Object faceObj, String target, List<LoadReport.Entry> diagnostics) {
        Map<String, Object> map = MinimalJsonParser.asObject(faceObj);
        if (map == null) {
            return null;
        }
        double[] uv = readVec2(map.get("uv"), 0.0, 0.0);
        double[] uvSize = readVec2(map.get("uv_size"), 0.0, 0.0);
        int rot = 0;
        Double rawRot = MinimalJsonParser.asDouble(map.get("uv_rotation"));
        if (rawRot != null) {
            int rounded = (int) StrictMath.rint(rawRot);
            int mod = Math.floorMod(rounded, 360);
            if (mod != 0 && mod != 90 && mod != 180 && mod != 270) {
                int snapped = Math.floorMod((int) (StrictMath.rint(mod / 90.0) * 90.0), 360);
                diagnostics.add(new LoadReport.Entry(
                        LoadReport.Severity.WARN,
                        "NON_90_UV_ROTATION",
                        target,
                        "Non-90-degree uv_rotation " + rawRot + " snapped to " + snapped));
                rot = snapped;
            } else {
                rot = mod;
            }
        }
        return new BlockbenchGeometry.PerFaceUv(uv[0], uv[1], uvSize[0], uvSize[1], rot);
    }

    private static BlockbenchAnimation parseSingleAnimation(
            String clipName, Map<String, Object> clipObj, List<LoadReport.Entry> diagnostics) {
        LoopMode loopMode = parseLoopMode(clipObj.get("loop"));
        Double explicitLen = MinimalJsonParser.asDouble(clipObj.get("animation_length"));

        Map<String, Object> bonesObj = MinimalJsonParser.asObject(clipObj.get("bones"));
        Map<String, BlockbenchAnimation.BoneTrack> tracks = new LinkedHashMap<>();
        boolean[] anyDynamic = {false};
        double[] maxTime = {0.0};

        if (bonesObj != null) {
            for (Map.Entry<String, Object> entry : bonesObj.entrySet()) {
                String boneName = entry.getKey();
                Map<String, Object> boneObj = MinimalJsonParser.asObject(entry.getValue());
                if (boneObj == null) {
                    continue;
                }
                List<BlockbenchAnimation.Keyframe3> rot = parseChannel(
                        boneObj.get("rotation"), 0.0, clipName + "." + boneName + ".rotation",
                        anyDynamic, maxTime, diagnostics);
                List<BlockbenchAnimation.Keyframe3> pos = parseChannel(
                        boneObj.get("position"), 0.0, clipName + "." + boneName + ".position",
                        anyDynamic, maxTime, diagnostics);
                List<BlockbenchAnimation.Keyframe3> scl = parseChannel(
                        boneObj.get("scale"), 1.0, clipName + "." + boneName + ".scale",
                        anyDynamic, maxTime, diagnostics);
                tracks.put(boneName, new BlockbenchAnimation.BoneTrack(boneName, rot, pos, scl));
            }
        }

        double lengthSec = explicitLen != null ? Math.max(0.0, explicitLen) : maxTime[0];
        return new BlockbenchAnimation(clipName, lengthSec, loopMode, tracks, anyDynamic[0]);
    }

    private static LoopMode parseLoopMode(Object raw) {
        if (raw instanceof Boolean b) {
            return b ? LoopMode.LOOP : LoopMode.PLAY_ONCE;
        }
        if (raw instanceof String s) {
            String lower = s.trim().toLowerCase(Locale.ROOT);
            if ("hold_on_last_frame".equals(lower)) {
                return LoopMode.HOLD_ON_LAST_FRAME;
            }
            if ("loop".equals(lower) || "true".equals(lower)) {
                return LoopMode.LOOP;
            }
        }
        return LoopMode.PLAY_ONCE;
    }

    private static List<BlockbenchAnimation.Keyframe3> parseChannel(
            Object channelObj,
            double defaultVal,
            String target,
            boolean[] anyDynamic,
            double[] maxTime,
            List<LoadReport.Entry> diagnostics) {
        if (channelObj == null) {
            return Collections.emptyList();
        }
        List<BlockbenchAnimation.Keyframe3> frames = new ArrayList<>();

        if (channelObj instanceof Number || channelObj instanceof String) {
            MolangExpr[] vec = parseVectorExprs(channelObj, defaultVal, target, anyDynamic, diagnostics);
            frames.add(new BlockbenchAnimation.Keyframe3(
                    0.0, vec[0], vec[1], vec[2], EasingFunctions.Kind.LINEAR, null, false));
            return Collections.unmodifiableList(frames);
        }
        if (channelObj instanceof List<?>) {
            MolangExpr[] vec = parseVectorExprs(channelObj, defaultVal, target, anyDynamic, diagnostics);
            frames.add(new BlockbenchAnimation.Keyframe3(
                    0.0, vec[0], vec[1], vec[2], EasingFunctions.Kind.LINEAR, null, false));
            return Collections.unmodifiableList(frames);
        }
        Map<String, Object> map = MinimalJsonParser.asObject(channelObj);
        if (map == null) {
            return Collections.emptyList();
        }
        if (map.containsKey("vector") || map.containsKey("pre") || map.containsKey("post")) {
            addKeyframeObject(0.0, map, defaultVal, target, anyDynamic, frames, diagnostics);
            return Collections.unmodifiableList(frames);
        }

        // Map of timestamp string -> keyframe entry
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            double ts;
            try {
                ts = Double.parseDouble(entry.getKey().trim());
                if (!Double.isFinite(ts) || ts < 0.0) {
                    throw new NumberFormatException("Negative or non-finite timestamp");
                }
            } catch (NumberFormatException ex) {
                diagnostics.add(new LoadReport.Entry(
                        LoadReport.Severity.WARN,
                        "INVALID_KEYFRAME_TIME",
                        target + "[" + entry.getKey() + "]",
                        "Skipped keyframe with invalid timestamp '" + entry.getKey() + "'"));
                continue;
            }
            if (ts > maxTime[0]) {
                maxTime[0] = ts;
            }
            Object val = entry.getValue();
            if (val instanceof Map<?, ?>) {
                addKeyframeObject(
                        ts, MinimalJsonParser.asObject(val), defaultVal,
                        target + "@" + entry.getKey(), anyDynamic, frames, diagnostics);
            } else {
                MolangExpr[] vec = parseVectorExprs(
                        val, defaultVal, target + "@" + entry.getKey(), anyDynamic, diagnostics);
                frames.add(new BlockbenchAnimation.Keyframe3(
                        ts, vec[0], vec[1], vec[2], EasingFunctions.Kind.LINEAR, null, false));
            }
        }

        // Sort strictly ascending by timestamp (stable sort keeps pre before post at ts == 0.0).
        frames.sort(Comparator.comparingDouble(kf -> kf.timeSec));
        return Collections.unmodifiableList(frames);
    }

    private static void addKeyframeObject(
            double ts,
            Map<String, Object> obj,
            double defaultVal,
            String target,
            boolean[] anyDynamic,
            List<BlockbenchAnimation.Keyframe3> out,
            List<LoadReport.Entry> diagnostics) {
        String easingName = MinimalJsonParser.asString(obj.get("easing"));
        String lerpMode = MinimalJsonParser.asString(obj.get("lerp_mode"));
        Double easingArg = parseFirstEasingArg(obj.get("easingArgs"));

        EasingFunctions.Kind easingKind = resolveEasing(
                easingName != null ? easingName : lerpMode, target, diagnostics);
        boolean outgoingCatmull = "catmullrom".equalsIgnoreCase(lerpMode);

        if (obj.containsKey("vector")) {
            MolangExpr[] vec = parseVectorExprs(obj.get("vector"), defaultVal, target, anyDynamic, diagnostics);
            out.add(new BlockbenchAnimation.Keyframe3(
                    ts, vec[0], vec[1], vec[2], easingKind, easingArg, outgoingCatmull));
            return;
        }
        boolean added = false;
        if (obj.containsKey("pre")) {
            double preTs = ts == 0.0 ? 0.0 : ts - 0.001;
            Object preVal = unwrapVectorContainer(obj.get("pre"));
            MolangExpr[] vec = parseVectorExprs(preVal, defaultVal, target + ".pre", anyDynamic, diagnostics);
            out.add(new BlockbenchAnimation.Keyframe3(
                    preTs, vec[0], vec[1], vec[2], EasingFunctions.Kind.LINEAR, null, false));
            added = true;
        }
        if (obj.containsKey("post")) {
            Object postVal = unwrapVectorContainer(obj.get("post"));
            MolangExpr[] vec = parseVectorExprs(postVal, defaultVal, target + ".post", anyDynamic, diagnostics);
            out.add(new BlockbenchAnimation.Keyframe3(
                    ts, vec[0], vec[1], vec[2], easingKind, easingArg, outgoingCatmull));
            added = true;
        }
        if (!added) {
            diagnostics.add(new LoadReport.Entry(
                    LoadReport.Severity.WARN,
                    "EMPTY_KEYFRAME_OBJECT",
                    target,
                    "Keyframe object missing vector/pre/post; skipped"));
        }
    }

    private static Object unwrapVectorContainer(Object val) {
        Map<String, Object> m = MinimalJsonParser.asObject(val);
        if (m != null && m.containsKey("vector")) {
            return m.get("vector");
        }
        return val;
    }

    private static EasingFunctions.Kind resolveEasing(
            String name, String target, List<LoadReport.Entry> diagnostics) {
        if (name == null || name.isBlank()) {
            return EasingFunctions.Kind.LINEAR;
        }
        EasingFunctions.Kind kind = EasingFunctions.parseOrNull(name);
        if (kind == null) {
            diagnostics.add(new LoadReport.Entry(
                    LoadReport.Severity.WARN,
                    "UNKNOWN_EASING",
                    target,
                    "Unknown easing '" + name + "'; falling back to linear"));
            return EasingFunctions.Kind.LINEAR;
        }
        return kind;
    }

    private static Double parseFirstEasingArg(Object raw) {
        List<Object> arr = MinimalJsonParser.asArray(raw);
        if (arr == null || arr.isEmpty()) {
            return null;
        }
        Object first = arr.get(0);
        Double d = MinimalJsonParser.asDouble(first);
        if (d != null) {
            return d;
        }
        String s = MinimalJsonParser.asString(first);
        if (s != null) {
            try {
                MolangParser.ParseResult pr = MolangParser.parse(s);
                return pr.expr().evaluate(null);
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }

    private static MolangExpr[] parseVectorExprs(
            Object val,
            double defaultVal,
            String target,
            boolean[] anyDynamic,
            List<LoadReport.Entry> diagnostics) {
        if (val instanceof Number || val instanceof String) {
            MolangExpr e = parseSingleExpr(val, defaultVal, target, anyDynamic, diagnostics);
            return new MolangExpr[] {e, e, e};
        }
        List<Object> list = MinimalJsonParser.asArray(val);
        if (list == null) {
            MolangExpr d = MolangExpr.constant(defaultVal);
            return new MolangExpr[] {d, d, d};
        }
        MolangExpr x = list.size() > 0 ? parseSingleExpr(list.get(0), defaultVal, target + "[0]", anyDynamic, diagnostics) : MolangExpr.constant(defaultVal);
        MolangExpr y = list.size() > 1 ? parseSingleExpr(list.get(1), defaultVal, target + "[1]", anyDynamic, diagnostics) : MolangExpr.constant(defaultVal);
        MolangExpr z = list.size() > 2 ? parseSingleExpr(list.get(2), defaultVal, target + "[2]", anyDynamic, diagnostics) : MolangExpr.constant(defaultVal);
        return new MolangExpr[] {x, y, z};
    }

    private static MolangExpr parseSingleExpr(
            Object val,
            double defaultVal,
            String target,
            boolean[] anyDynamic,
            List<LoadReport.Entry> diagnostics) {
        Double num = MinimalJsonParser.asDouble(val);
        if (num != null) {
            return MolangExpr.constant(num);
        }
        String str = MinimalJsonParser.asString(val);
        if (str != null) {
            try {
                MolangParser.ParseResult res = MolangParser.parse(str);
                if (res.isDynamic()) {
                    anyDynamic[0] = true;
                }
                for (String w : res.warnings()) {
                    diagnostics.add(new LoadReport.Entry(
                            LoadReport.Severity.WARN,
                            "MOLANG_WARNING",
                            target,
                            w + " (expr='" + str + "')"));
                }
                return res.expr();
            } catch (IllegalArgumentException ex) {
                diagnostics.add(new LoadReport.Entry(
                        LoadReport.Severity.WARN,
                        "MOLANG_PARSE_ERROR",
                        target,
                        "Failed to parse Molang '" + str + "': " + ex.getMessage()));
                return MolangExpr.constant(defaultVal);
            }
        }
        return MolangExpr.constant(defaultVal);
    }

    private static int readPositiveInt(
            Map<String, Object> obj,
            String primaryKey,
            String fallbackKey,
            int defaultValue,
            String target,
            List<LoadReport.Entry> diagnostics) {
        if (obj == null) {
            return defaultValue;
        }
        Double v = MinimalJsonParser.asDouble(obj.get(primaryKey));
        if (v == null && fallbackKey != null) {
            v = MinimalJsonParser.asDouble(obj.get(fallbackKey));
        }
        if (v == null) {
            return defaultValue;
        }
        int iv = (int) StrictMath.rint(v);
        if (iv <= 0) {
            diagnostics.add(new LoadReport.Entry(
                    LoadReport.Severity.WARN,
                    "INVALID_TEXTURE_SIZE",
                    target,
                    "Non-positive " + primaryKey + "=" + v + "; defaulting to " + defaultValue));
            return defaultValue;
        }
        return iv;
    }

    private static double[] readVec3(Object val, double dx, double dy, double dz) {
        List<Object> arr = MinimalJsonParser.asArray(val);
        if (arr == null) {
            return new double[] {dx, dy, dz};
        }
        double x = arr.size() > 0 && MinimalJsonParser.asDouble(arr.get(0)) != null ? MinimalJsonParser.asDouble(arr.get(0)) : dx;
        double y = arr.size() > 1 && MinimalJsonParser.asDouble(arr.get(1)) != null ? MinimalJsonParser.asDouble(arr.get(1)) : dy;
        double z = arr.size() > 2 && MinimalJsonParser.asDouble(arr.get(2)) != null ? MinimalJsonParser.asDouble(arr.get(2)) : dz;
        return new double[] {x, y, z};
    }

    private static double[] readVec2(Object val, double dx, double dy) {
        List<Object> arr = MinimalJsonParser.asArray(val);
        if (arr == null) {
            return new double[] {dx, dy};
        }
        double x = arr.size() > 0 && MinimalJsonParser.asDouble(arr.get(0)) != null ? MinimalJsonParser.asDouble(arr.get(0)) : dx;
        double y = arr.size() > 1 && MinimalJsonParser.asDouble(arr.get(1)) != null ? MinimalJsonParser.asDouble(arr.get(1)) : dy;
        return new double[] {x, y};
    }

    private record LoadedClasspathResource(String content, LoadReport.Entry warning) {
    }

    private static LoadedClasspathResource readClasspathResource(ClassLoader classLoader, String path)
            throws IOException {
        Objects.requireNonNull(classLoader, "classLoader");
        Objects.requireNonNull(path, "path");
        String normalized = stripLeadingSlashes(path.trim());
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("Classpath resource path must not be empty");
        }
        Enumeration<URL> urls = classLoader.getResources(normalized);
        List<URL> hits = new ArrayList<>();
        while (urls.hasMoreElements()) {
            hits.add(urls.nextElement());
        }
        if (hits.isEmpty()) {
            throw new IOException("Classpath resource not found: " + normalized);
        }
        LoadReport.Entry warning = null;
        if (hits.size() > 1) {
            warning = new LoadReport.Entry(
                    LoadReport.Severity.WARN,
                    "CLASSPATH_MULTIPLE_HITS",
                    normalized,
                    "Found " + hits.size() + " classpath resources for '" + normalized
                            + "'; loaded first URL (" + hits.get(0) + ")");
        }
        String content;
        try (InputStream in = hits.get(0).openStream();
             Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
            content = readBounded(reader);
        }
        return new LoadedClasspathResource(content, warning);
    }

    private static String stripLeadingSlashes(String path) {
        int i = 0;
        while (i < path.length() && path.charAt(i) == '/') {
            i++;
        }
        return i == 0 ? path : path.substring(i);
    }

    private static String readBounded(Reader reader) throws IOException {
        StringBuilder sb = new StringBuilder(4096);
        char[] buf = new char[READ_BUF_SIZE];
        int read;
        while ((read = reader.read(buf)) >= 0) {
            if (sb.length() + read > MinimalJsonParser.MAX_INPUT_CHARS) {
                throw new IOException(
                        "Input exceeds maximum supported JSON size of " + MinimalJsonParser.MAX_INPUT_CHARS + " chars");
            }
            sb.append(buf, 0, read);
        }
        return sb.toString();
    }
}
