package com.kuronami.cubic.common.v1;

import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.model.BlockbenchAnimation;
import com.kuronami.cubic.api.model.BlockbenchAnimationSet;
import com.kuronami.cubic.api.model.BlockbenchGeometry;
import com.kuronami.cubic.api.model.BlockbenchLoader;
import com.kuronami.cubic.api.model.CollisionClipTable;
import com.kuronami.cubic.api.model.ModelPlacement;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.internal.CubicResourceAccess;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Both-side safe facade for mod-scoped Bedrock {@code .geo.json}/{@code .animation.json} loading
 * and one-line server-synced {@link VoxelShape} / {@link BakedClipShapes} baking (MC 1.21.1).
 *
 * <p>Reads directly from the owning mod's container (never client-only {@code ResourceManager} and
 * never global classpath ambiguity), referencing zero client rendering classes so it is 100% safe
 * on dedicated servers.
 */
public final class CubicModels {
    private static final ConcurrentHashMap<String, BlockbenchGeometry> GEO_CACHE = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, BlockbenchAnimationSet> ANIM_CACHE = new ConcurrentHashMap<>();
    private static final Direction[] HORIZONTAL_FACINGS = {
        Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST
    };

    private CubicModels() {
    }

    /**
     * Loads and caches a Bedrock {@code .geo.json} directly from mod container {@code modId}.
     * Paths without an {@code assets/} or {@code data/} prefix resolve under
     * {@code assets/<modId>/<path>} (supporting both GeckoLib 4 {@code geo/...} and 5 {@code geckolib/models/...}).
     */
    public static BlockbenchGeometry loadGeometry(String modId, String path) {
        Objects.requireNonNull(modId, "modId");
        Objects.requireNonNull(path, "path");
        String normalized = normalizeAssetPath(modId, path);
        String key = modId + ":" + normalized;
        return GEO_CACHE.computeIfAbsent(key, k -> readGeometryFromMod(modId, normalized));
    }

    public static BlockbenchGeometry loadGeometry(ResourceLocation id) {
        Objects.requireNonNull(id, "id");
        return loadGeometry(id.getNamespace(), id.getPath());
    }

    /**
     * Loads and caches a Bedrock {@code .animation.json} directly from mod container {@code modId}.
     */
    public static BlockbenchAnimationSet loadAnimations(String modId, String path) {
        Objects.requireNonNull(modId, "modId");
        Objects.requireNonNull(path, "path");
        String normalized = normalizeAssetPath(modId, path);
        String key = modId + ":" + normalized;
        return ANIM_CACHE.computeIfAbsent(key, k -> readAnimationsFromMod(modId, normalized));
    }

    public static BlockbenchAnimationSet loadAnimations(ResourceLocation id) {
        Objects.requireNonNull(id, "id");
        return loadAnimations(id.getNamespace(), id.getPath());
    }

    /**
     * Maps a Minecraft block {@link Direction} to the matching GeckoLib {@code GeoBlockRenderer}
     * {@link ModelPlacement} (using {@link ModelPlacement#GECKOLIB_BLOCK_UP}/{@code DOWN} for vertical).
     */
    public static ModelPlacement placementFor(Direction facing) {
        Objects.requireNonNull(facing, "facing");
        return switch (facing) {
            case NORTH -> ModelPlacement.BLOCK_NORTH;
            case SOUTH -> ModelPlacement.BLOCK_SOUTH;
            case EAST -> ModelPlacement.BLOCK_EAST;
            case WEST -> ModelPlacement.BLOCK_WEST;
            case UP -> ModelPlacement.GECKOLIB_BLOCK_UP;
            case DOWN -> ModelPlacement.GECKOLIB_BLOCK_DOWN;
        };
    }

    /**
     * Maps a Minecraft block {@link Direction} to a center-pivoted {@link ModelPlacement}
     * (using {@link ModelPlacement#BLOCK_CENTER_UP}/{@code DOWN} so vertical blocks stay inside {@code [0,1]^3}).
     */
    public static ModelPlacement centerPlacementFor(Direction facing) {
        Objects.requireNonNull(facing, "facing");
        return switch (facing) {
            case NORTH -> ModelPlacement.BLOCK_NORTH;
            case SOUTH -> ModelPlacement.BLOCK_SOUTH;
            case EAST -> ModelPlacement.BLOCK_EAST;
            case WEST -> ModelPlacement.BLOCK_WEST;
            case UP -> ModelPlacement.BLOCK_CENTER_UP;
            case DOWN -> ModelPlacement.BLOCK_CENTER_DOWN;
        };
    }

    public static VoxelCollider bakeStaticCollider(
            BlockbenchGeometry geometry, GridSpec spec, ModelPlacement placement) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(placement, "placement");
        GridBaker baker = new GridBaker();
        try {
            return baker.bakeCollider(geometry.toCollisionRigDef(placement), RigPose.IDENTITY, spec, null);
        } finally {
            baker.trimPool();
        }
    }

    public static VoxelCollider bakeStaticCollider(
            String modId, String geoPath, GridSpec spec, ModelPlacement placement) {
        return bakeStaticCollider(loadGeometry(modId, geoPath), spec, placement);
    }

    public static VoxelCollider bakeStaticCollider(
            ResourceLocation geoId, GridSpec spec, ModelPlacement placement) {
        return bakeStaticCollider(loadGeometry(geoId), spec, placement);
    }

    public static Map<BlockPos, VoxelShape> bakeStaticBlockShapes(
            BlockbenchGeometry geometry, GridSpec spec, ModelPlacement placement) {
        return CubicCollision.toBlockShapeMap(bakeStaticCollider(geometry, spec, placement));
    }

    public static Map<BlockPos, VoxelShape> bakeStaticBlockShapes(
            String modId, String geoPath, GridSpec spec, ModelPlacement placement) {
        return bakeStaticBlockShapes(loadGeometry(modId, geoPath), spec, placement);
    }

    public static Map<BlockPos, VoxelShape> bakeStaticBlockShapes(
            ResourceLocation geoId, GridSpec spec, ModelPlacement placement) {
        return bakeStaticBlockShapes(loadGeometry(geoId), spec, placement);
    }

    /**
     * Pre-bakes static per-block {@link VoxelShape} maps for all 4 horizontal facings
     * ({@code NORTH}, {@code SOUTH}, {@code EAST}, {@code WEST}).
     */
    public static Map<Direction, Map<BlockPos, VoxelShape>> bakeStaticDirectionalShapes(
            BlockbenchGeometry geometry, GridSpec spec) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(spec, "spec");
        EnumMap<Direction, Map<BlockPos, VoxelShape>> map = new EnumMap<>(Direction.class);
        GridBaker baker = new GridBaker();
        try {
            for (Direction dir : HORIZONTAL_FACINGS) {
                VoxelCollider col = baker.bakeCollider(
                        geometry.toCollisionRigDef(placementFor(dir)), RigPose.IDENTITY, spec, null);
                map.put(dir, CubicCollision.toBlockShapeMap(col));
            }
        } finally {
            baker.trimPool();
        }
        return Collections.unmodifiableMap(map);
    }

    public static Map<Direction, Map<BlockPos, VoxelShape>> bakeStaticDirectionalShapes(
            ResourceLocation geoId, GridSpec spec) {
        return bakeStaticDirectionalShapes(loadGeometry(geoId), spec);
    }

    public static BakedClipShapes bakeClipShapes(
            BlockbenchGeometry geometry,
            BlockbenchAnimation animation,
            GridSpec spec,
            ModelPlacement placement) {
        return bakeClipShapes(geometry, animation, spec, placement, CollisionClipTable.DEFAULT_SAMPLE_HZ);
    }

    public static BakedClipShapes bakeClipShapes(
            BlockbenchGeometry geometry,
            BlockbenchAnimation animation,
            GridSpec spec,
            ModelPlacement placement,
            int sampleHz) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(animation, "animation");
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(placement, "placement");
        GridBaker baker = new GridBaker();
        try {
            CollisionClipTable table = CollisionClipTable.bake(geometry, animation, spec, placement, sampleHz, baker);
            return new BakedClipShapes(table);
        } finally {
            baker.trimPool();
        }
    }

    public static BakedClipShapes bakeClipShapes(
            ResourceLocation geoId,
            ResourceLocation animId,
            String clipName,
            GridSpec spec,
            ModelPlacement placement,
            int sampleHz) {
        BlockbenchGeometry geo = loadGeometry(geoId);
        BlockbenchAnimation clip = loadAnimations(animId).requireClip(clipName);
        return bakeClipShapes(geo, clip, spec, placement, sampleHz);
    }

    /**
     * Pre-bakes {@link BakedClipShapes} for all 4 horizontal block facings ({@code NORTH/SOUTH/EAST/WEST}).
     */
    public static Map<Direction, BakedClipShapes> bakeDirectionalClipShapes(
            BlockbenchGeometry geometry,
            BlockbenchAnimation animation,
            GridSpec spec,
            int sampleHz) {
        Objects.requireNonNull(geometry, "geometry");
        Objects.requireNonNull(animation, "animation");
        Objects.requireNonNull(spec, "spec");
        EnumMap<Direction, BakedClipShapes> map = new EnumMap<>(Direction.class);
        GridBaker baker = new GridBaker();
        try {
            for (Direction dir : HORIZONTAL_FACINGS) {
                CollisionClipTable table = CollisionClipTable.bake(
                        geometry, animation, spec, placementFor(dir), sampleHz, baker);
                map.put(dir, new BakedClipShapes(table));
            }
        } finally {
            baker.trimPool();
        }
        return Collections.unmodifiableMap(map);
    }

    public static Map<Direction, BakedClipShapes> bakeDirectionalClipShapes(
            ResourceLocation geoId,
            ResourceLocation animId,
            String clipName,
            GridSpec spec,
            int sampleHz) {
        BlockbenchGeometry geo = loadGeometry(geoId);
        BlockbenchAnimation clip = loadAnimations(animId).requireClip(clipName);
        return bakeDirectionalClipShapes(geo, clip, spec, sampleHz);
    }

    /**
     * Clears cached parsed geometries and animation sets.
     */
    public static void clearCache() {
        GEO_CACHE.clear();
        ANIM_CACHE.clear();
    }

    private static BlockbenchGeometry readGeometryFromMod(String modId, String normalizedPath) {
        try (InputStream in = openRequiredAsset(modId, normalizedPath)) {
            return BlockbenchLoader.parseGeometry(in);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static BlockbenchAnimationSet readAnimationsFromMod(String modId, String normalizedPath) {
        try (InputStream in = openRequiredAsset(modId, normalizedPath)) {
            return BlockbenchLoader.parseAnimations(in);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private static InputStream openRequiredAsset(String modId, String normalizedPath) throws IOException {
        InputStream in = CubicResourceAccess.get().openModAsset(modId, normalizedPath);
        if (in == null) {
            throw new IOException(
                    "Resource not found in mod container '" + modId + "': '" + normalizedPath
                            + "'. Verify the path inside the mod JAR (on Fabric with splitEnvironmentSourceSets(), "
                            + "place server-accessible .geo.json/.animation.json under src/main/resources, not src/client/resources).");
        }
        return in;
    }

    private static String normalizeAssetPath(String modId, String rawPath) {
        if (modId.isBlank()) {
            throw new IllegalArgumentException("modId must not be blank");
        }
        String p = rawPath.trim().replace('\\', '/');
        while (p.startsWith("/")) {
            p = p.substring(1);
        }
        if (p.isEmpty()) {
            throw new IllegalArgumentException("Resource path must not be empty");
        }
        if (p.startsWith("assets/") || p.startsWith("data/")) {
            return p;
        }
        return "assets/" + modId + "/" + p;
    }
}
