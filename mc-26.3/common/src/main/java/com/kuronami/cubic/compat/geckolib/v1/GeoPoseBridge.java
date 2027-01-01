package com.kuronami.cubic.compat.geckolib.v1;

import com.geckolib.animation.state.BoneSnapshot;
import com.geckolib.cache.model.BakedGeoModel;
import com.geckolib.cache.model.GeoBone;
import com.geckolib.cache.model.GeoQuad;
import com.geckolib.cache.model.GeoVertex;
import com.geckolib.cache.model.cuboid.CuboidGeoBone;
import com.geckolib.cache.model.cuboid.GeoCube;
import com.geckolib.renderer.base.BoneSnapshots;
import com.kuronami.cubic.api.model.BlockbenchGeometry;
import com.kuronami.cubic.api.model.ModelPlacement;
import com.kuronami.cubic.api.motion.MotionStep;
import com.kuronami.cubic.api.rig.BoxUvLayout;
import com.kuronami.cubic.api.rig.FaceUv;
import com.kuronami.cubic.api.rig.PartCapsule;
import com.kuronami.cubic.api.rig.RigKinematics;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelBox;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.VoxelTexture;
import com.kuronami.cubic.client.v1.TextureSampler;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

/**
 * Bridge converting GeckoLib 5.5.7 {@link BoneSnapshots} and {@link BakedGeoModel} structures into
 * Cubic immutable {@link RigPose}, {@link VoxelRigDef}, world bone anchor points, and physics
 * capsule colliders (MC 26.3).
 *
 * <p>All pose reads go exclusively through {@link BoneSnapshots} inside a {@code BoneUpdater}
 * callback, never touching ephemeral per-bone runtime fields outside the active pass.
 */
public final class GeoPoseBridge {
    private static final double INV_16 = 1.0 / 16.0;
    private static final double EPS = 1e-6;
    private static final int MAX_MODEL_CACHE_ENTRIES = 128;
    private static final AtomicLong LAST_SEEN_TEXTURE_GENERATION =
            new AtomicLong(TextureSampler.cacheGeneration());

    private static final class ModelCacheKey {
        private final BakedGeoModel model;
        private final VoxelTexture texture;
        private final ModelPlacement placement;
        private final boolean detectEmissive;

        private ModelCacheKey(
                BakedGeoModel model,
                VoxelTexture texture,
                ModelPlacement placement,
                boolean detectEmissive) {
            this.model = model;
            this.texture = texture;
            this.placement = placement;
            this.detectEmissive = detectEmissive;
        }

        @Override
        public boolean equals(Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof ModelCacheKey other)) {
                return false;
            }
            // Identity comparison on VoxelTexture avoids O(W*H) ARGB array equality on cache lookups.
            return detectEmissive == other.detectEmissive
                    && texture == other.texture
                    && Objects.equals(model, other.model)
                    && Objects.equals(placement, other.placement);
        }

        @Override
        public int hashCode() {
            int h = Objects.hashCode(model);
            h = 31 * h + System.identityHashCode(texture);
            h = 31 * h + Objects.hashCode(placement);
            h = 31 * h + Boolean.hashCode(detectEmissive);
            return h;
        }
    }

    private static final Map<ModelCacheKey, VoxelRigDef> RIG_CACHE = Collections.synchronizedMap(
            new LinkedHashMap<ModelCacheKey, VoxelRigDef>(32, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<ModelCacheKey, VoxelRigDef> eldest) {
                    return size() > MAX_MODEL_CACHE_ENTRIES;
                }
            });

    private GeoPoseBridge() {
    }

    /**
     * Extracts an immutable {@link RigPose} from {@code snapshots} for all bones in {@code model}.
     *
     * <p>GeckoLib 5 {@link BoneSnapshot#getRotX()}/{@code Y}/{@code Z} already store pure delta
     * radians relative to {@code GeoBone.baseRot}, and translations are stored in model pixel units
     * with {@code (-tx/16, +ty/16, +tz/16)} matching Cubic's coordinate space.
     */
    public static RigPose extractPose(BakedGeoModel model, BoneSnapshots snapshots) {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(snapshots, "snapshots");
        RigPose.Builder builder = RigPose.builder();
        boolean anyChange = false;
        GeoBone[] roots = model.topLevelBones();
        if (roots != null) {
            for (GeoBone root : roots) {
                if (root != null && visitSnapshot(root, snapshots, builder)) {
                    anyChange = true;
                }
            }
        }
        return anyChange ? builder.build() : RigPose.IDENTITY;
    }

    private static boolean visitSnapshot(
            GeoBone bone, BoneSnapshots snapshots, RigPose.Builder builder) {
        boolean changed = false;
        Optional<BoneSnapshot> opt = snapshots.get(bone.name());
        if (opt.isPresent()) {
            BoneSnapshot snap = opt.get();
            String name = bone.name();
            float tx = snap.getTranslateX();
            float ty = snap.getTranslateY();
            float tz = snap.getTranslateZ();
            if (tx != 0.0f || ty != 0.0f || tz != 0.0f) {
                builder.translate(name, -(double) tx * INV_16, (double) ty * INV_16, (double) tz * INV_16);
                changed = true;
            }
            float rx = snap.getRotX();
            float ry = snap.getRotY();
            float rz = snap.getRotZ();
            if (rx != 0.0f || ry != 0.0f || rz != 0.0f) {
                builder.addEulerXYZ(name, rx, ry, rz);
                changed = true;
            }
            float sx = snap.getScaleX();
            float sy = snap.getScaleY();
            float sz = snap.getScaleZ();
            if (sx != 1.0f || sy != 1.0f || sz != 1.0f) {
                builder.scale(name, sx, sy, sz);
                changed = true;
            }
            if (snap.areChildrenHidden()) {
                builder.hideSubtree(name);
                changed = true;
            }
            if (snap.isHidden()) {
                builder.hideSelf(name);
                changed = true;
            }
        }
        GeoBone[] children = bone.children();
        if (children != null) {
            for (GeoBone child : children) {
                if (child != null && visitSnapshot(child, snapshots, builder)) {
                    changed = true;
                }
            }
        }
        return changed;
    }

    /**
     * Converts {@code model} into a cached {@link VoxelRigDef} using {@link ModelPlacement#ENTITY_ORIGIN}.
     */
    public static VoxelRigDef toVoxelRigDef(BakedGeoModel model, VoxelTexture texture) {
        return toVoxelRigDef(model, texture, ModelPlacement.ENTITY_ORIGIN, false);
    }

    /**
     * Converts {@code model} into a cached {@link VoxelRigDef} with the given {@code placement}.
     */
    public static VoxelRigDef toVoxelRigDef(
            BakedGeoModel model, VoxelTexture texture, ModelPlacement placement) {
        return toVoxelRigDef(model, texture, placement, false);
    }

    /**
     * Converts a GeckoLib 5 {@link BakedGeoModel} into an immutable {@link VoxelRigDef}, preserving
     * bone hierarchy, rest rotations, cube pivots/rotations via {@code ownedChild}, and 6-face UVs.
     */
    public static VoxelRigDef toVoxelRigDef(
            BakedGeoModel model,
            VoxelTexture texture,
            ModelPlacement placement,
            boolean detectEmissive) {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(texture, "texture");
        evictIfReloaded();
        ModelPlacement effectivePlacement = placement != null ? placement : ModelPlacement.ENTITY_ORIGIN;

        ModelCacheKey key = new ModelCacheKey(model, texture, effectivePlacement, detectEmissive);
        VoxelRigDef cached = RIG_CACHE.get(key);
        if (cached != null) {
            return cached;
        }

        VoxelRigDef built = buildVoxelRigDef(model, texture, effectivePlacement, detectEmissive);
        RIG_CACHE.put(key, built);
        return built;
    }

    /**
     * Converts a GeckoLib 5 {@link BakedGeoModel} into an immutable {@link VoxelRigDef} without
     * consulting or populating {@code RIG_CACHE}. Use this for dynamic placements (such as per-frame
     * interpolated entity yaw) that would otherwise thrash the cache.
     */
    public static VoxelRigDef buildVoxelRigDef(
            BakedGeoModel model,
            VoxelTexture texture) {
        return buildVoxelRigDef(model, texture, ModelPlacement.ENTITY_ORIGIN, false);
    }

    /**
     * Converts a GeckoLib 5 {@link BakedGeoModel} into an immutable {@link VoxelRigDef} without
     * consulting or populating {@code RIG_CACHE}.
     */
    public static VoxelRigDef buildVoxelRigDef(
            BakedGeoModel model,
            VoxelTexture texture,
            ModelPlacement placement) {
        return buildVoxelRigDef(model, texture, placement, false);
    }

    /**
     * Converts a GeckoLib 5 {@link BakedGeoModel} into an immutable {@link VoxelRigDef} without
     * consulting or populating {@code RIG_CACHE}.
     */
    public static VoxelRigDef buildVoxelRigDef(
            BakedGeoModel model,
            VoxelTexture texture,
            ModelPlacement placement,
            boolean detectEmissive) {
        Objects.requireNonNull(model, "model");
        Objects.requireNonNull(texture, "texture");
        ModelPlacement effectivePlacement = placement != null ? placement : ModelPlacement.ENTITY_ORIGIN;

        VoxelRigDef.Builder rb = VoxelRigDef.builder();
        if (!effectivePlacement.isIdentity()) {
            double[] eff = effectivePlacement.effectiveTranslation();
            rb.rootPlacement(
                    eff[0], eff[1], eff[2],
                    effectivePlacement.scaleW(), effectivePlacement.scaleH(),
                    effectivePlacement.rotX(), effectivePlacement.rotY(), effectivePlacement.rotZ());
        }

        Set<String> usedNames = new HashSet<>();
        List<GeoBone> orderedBones = new ArrayList<>();
        GeoBone[] roots = model.topLevelBones();
        if (roots != null) {
            for (GeoBone root : roots) {
                if (root != null) {
                    collectBonesTopo(root, usedNames, orderedBones);
                }
            }
        }

        for (GeoBone bone : orderedBones) {
            double gx = bone.pivotX() * INV_16;
            double gy = bone.pivotY() * INV_16;
            double gz = bone.pivotZ() * INV_16;
            GeoBone parent = bone.parent();
            if (parent == null) {
                rb.part(bone.name(), gx, gy, gz, bone.baseRotX(), bone.baseRotY(), bone.baseRotZ());
            } else {
                double pgx = parent.pivotX() * INV_16;
                double pgy = parent.pivotY() * INV_16;
                double pgz = parent.pivotZ() * INV_16;
                rb.child(
                        parent.name(),
                        bone.name(),
                        gx - pgx,
                        gy - pgy,
                        gz - pgz,
                        bone.baseRotX(),
                        bone.baseRotY(),
                        bone.baseRotZ());
            }
        }

        for (GeoBone bone : orderedBones) {
            if (!(bone instanceof CuboidGeoBone cuboidBone) || cuboidBone.cubes == null) {
                continue;
            }
            double bgx = bone.pivotX() * INV_16;
            double bgy = bone.pivotY() * INV_16;
            double bgz = bone.pivotZ() * INV_16;
            GeoCube[] cubes = cuboidBone.cubes;
            for (int ci = 0; ci < cubes.length; ci++) {
                GeoCube cube = cubes[ci];
                if (cube == null) {
                    continue;
                }
                addCubeToRig(rb, bone.name(), bgx, bgy, bgz, cube, ci, usedNames, texture, detectEmissive);
            }
        }

        return rb.build();
    }

    private static void evictIfReloaded() {
        long currentGen = TextureSampler.cacheGeneration();
        long prevGen = LAST_SEEN_TEXTURE_GENERATION.get();
        if (currentGen != prevGen && LAST_SEEN_TEXTURE_GENERATION.compareAndSet(prevGen, currentGen)) {
            RIG_CACHE.clear();
        }
    }

    /**
     * Evicts all cached {@link VoxelRigDef} conversions.
     */
    public static void clearCache() {
        LAST_SEEN_TEXTURE_GENERATION.set(TextureSampler.cacheGeneration());
        RIG_CACHE.clear();
    }

    /**
     * Transforms a bone-local point into world space using solved {@link RigKinematics} plus origin.
     */
    public static Optional<Vec3> extractBoneWorldPoint(
            RigKinematics kinematics,
            String boneName,
            double localX,
            double localY,
            double localZ,
            double originX,
            double originY,
            double originZ) {
        Objects.requireNonNull(kinematics, "kinematics");
        if (boneName == null) {
            return Optional.empty();
        }
        double[] out = new double[3];
        if (!kinematics.worldPoint(boneName, localX, localY, localZ, out)) {
            return Optional.empty();
        }
        return Optional.of(new Vec3(originX + out[0], originY + out[1], originZ + out[2]));
    }

    /**
     * Transforms a bone-local point into world space relative to {@code origin}.
     */
    public static Optional<Vec3> extractBoneWorldPoint(
            RigKinematics kinematics,
            String boneName,
            double localX,
            double localY,
            double localZ,
            Vec3 origin) {
        Objects.requireNonNull(origin, "origin");
        return extractBoneWorldPoint(kinematics, boneName, localX, localY, localZ, origin.x, origin.y, origin.z);
    }

    /**
     * Transforms a bone-local point into world space relative to {@code origin}.
     */
    public static Optional<Vec3> extractBoneWorldPoint(
            RigKinematics kinematics,
            String boneName,
            double localX,
            double localY,
            double localZ,
            BlockPos origin) {
        Objects.requireNonNull(origin, "origin");
        return extractBoneWorldPoint(
                kinematics, boneName, localX, localY, localZ,
                origin.getX(), origin.getY(), origin.getZ());
    }

    /**
     * Transforms a bone-local direction vector into rig/world orientation using {@link RigKinematics}.
     */
    public static Optional<Vec3> extractBoneDirection(
            RigKinematics kinematics,
            String boneName,
            double localDx,
            double localDy,
            double localDz) {
        Objects.requireNonNull(kinematics, "kinematics");
        if (boneName == null) {
            return Optional.empty();
        }
        double[] out = new double[3];
        if (!kinematics.worldDirection(boneName, localDx, localDy, localDz, out)) {
            return Optional.empty();
        }
        return Optional.of(new Vec3(out[0], out[1], out[2]));
    }

    /**
     * Derives world-space {@link PartCapsule}s for the requested bones.
     */
    public static List<PartCapsule> extractBoneCapsules(
            RigKinematics kinematics,
            double originX,
            double originY,
            double originZ,
            double padding,
            String... boneNames) {
        Objects.requireNonNull(kinematics, "kinematics");
        if (boneNames == null || boneNames.length == 0) {
            return Collections.emptyList();
        }
        List<PartCapsule> capsules = new ArrayList<>(boneNames.length);
        for (String boneName : boneNames) {
            if (boneName == null) {
                continue;
            }
            Optional<PartCapsule> opt = kinematics.partCapsule(boneName, padding);
            if (opt.isPresent()) {
                PartCapsule c = opt.get();
                capsules.add(PartCapsule.of(
                        originX + c.ax(), originY + c.ay(), originZ + c.az(),
                        originX + c.bx(), originY + c.by(), originZ + c.bz(),
                        c.radius()));
            }
        }
        return Collections.unmodifiableList(capsules);
    }

    /**
     * Appends bone-derived capsule colliders (up to {@link MotionStep#MAX_COLLIDERS}) onto {@code step}
     * in world coordinates, returning the number of colliders added.
     */
    public static int applyBoneCapsules(
            RigKinematics kinematics,
            MotionStep step,
            double originX,
            double originY,
            double originZ,
            double padding,
            String... boneNames) {
        if (boneNames == null || boneNames.length == 0) {
            return 0;
        }
        return applyBoneCapsules(kinematics, step, originX, originY, originZ, padding, List.of(boneNames));
    }

    /**
     * Appends bone-derived capsule colliders (up to {@link MotionStep#MAX_COLLIDERS}) onto {@code step}
     * in world coordinates, returning the number of colliders added.
     */
    public static int applyBoneCapsules(
            RigKinematics kinematics,
            MotionStep step,
            double originX,
            double originY,
            double originZ,
            double padding,
            Collection<String> boneNames) {
        Objects.requireNonNull(kinematics, "kinematics");
        Objects.requireNonNull(step, "step");
        if (boneNames == null || boneNames.isEmpty()) {
            return 0;
        }
        int added = 0;
        for (String boneName : boneNames) {
            if (step.colliderCount() >= MotionStep.MAX_COLLIDERS) {
                break;
            }
            if (boneName == null) {
                continue;
            }
            Optional<PartCapsule> opt = kinematics.partCapsule(boneName, padding);
            if (opt.isEmpty()) {
                continue;
            }
            PartCapsule cap = opt.get();
            double cx = originX + (cap.ax() + cap.bx()) * 0.5;
            double cz = originZ + (cap.az() + cap.bz()) * 0.5;
            double y0 = originY + Math.min(cap.ay(), cap.by());
            double y1 = originY + Math.max(cap.ay(), cap.by());
            double horizHalf = Math.hypot(cap.bx() - cap.ax(), cap.bz() - cap.az()) * 0.5;
            double effRadius = cap.radius() + horizHalf;
            if (effRadius > 0.0 && step.addCapsuleCollider(cx, y0, y1, cz, effRadius)) {
                added++;
            }
        }
        return added;
    }

    private static void collectBonesTopo(
            GeoBone bone, Set<String> usedNames, List<GeoBone> orderedBones) {
        usedNames.add(bone.name());
        orderedBones.add(bone);
        GeoBone[] children = bone.children();
        if (children != null) {
            for (GeoBone child : children) {
                if (child != null) {
                    collectBonesTopo(child, usedNames, orderedBones);
                }
            }
        }
    }

    private static void addCubeToRig(
            VoxelRigDef.Builder rb,
            String boneName,
            double bgx,
            double bgy,
            double bgz,
            GeoCube cube,
            int cubeIndex,
            Set<String> usedNames,
            VoxelTexture texture,
            boolean detectEmissive) {
        GeoQuad[] quads = cube.quads();
        if (quads == null || quads.length == 0) {
            return;
        }
        double minX = Double.POSITIVE_INFINITY;
        double minY = Double.POSITIVE_INFINITY;
        double minZ = Double.POSITIVE_INFINITY;
        double maxX = Double.NEGATIVE_INFINITY;
        double maxY = Double.NEGATIVE_INFINITY;
        double maxZ = Double.NEGATIVE_INFINITY;
        boolean anyVertex = false;

        for (GeoQuad quad : quads) {
            if (quad == null || quad.vertices() == null) {
                continue;
            }
            for (GeoVertex v : quad.vertices()) {
                if (v == null) {
                    continue;
                }
                double vx = v.posX();
                double vy = v.posY();
                double vz = v.posZ();
                if (vx < minX) minX = vx;
                if (vy < minY) minY = vy;
                if (vz < minZ) minZ = vz;
                if (vx > maxX) maxX = vx;
                if (vy > maxY) maxY = vy;
                if (vz > maxZ) maxZ = vz;
                anyVertex = true;
            }
        }
        if (!anyVertex) {
            return;
        }

        double rawSx = maxX - minX;
        double rawSy = maxY - minY;
        double rawSz = maxZ - minZ;
        int zeroAxes = (rawSx <= EPS ? 1 : 0) + (rawSy <= EPS ? 1 : 0) + (rawSz <= EPS ? 1 : 0);
        if (zeroAxes >= 2) {
            return;
        }

        double ox = minX;
        double oy = minY;
        double oz = minZ;
        double sx = rawSx;
        double sy = rawSy;
        double sz = rawSz;
        if (rawSx <= EPS) {
            ox -= 0.5 * BlockbenchGeometry.VISUAL_THIN_EPS;
            sx = BlockbenchGeometry.VISUAL_THIN_EPS;
        } else if (rawSy <= EPS) {
            oy -= 0.5 * BlockbenchGeometry.VISUAL_THIN_EPS;
            sy = BlockbenchGeometry.VISUAL_THIN_EPS;
        } else if (rawSz <= EPS) {
            oz -= 0.5 * BlockbenchGeometry.VISUAL_THIN_EPS;
            sz = BlockbenchGeometry.VISUAL_THIN_EPS;
        }

        BoxUvLayout layout = extractCubeUvLayout(quads, minX, maxX, minY, maxY, minZ, maxZ, texture);
        if (cube.hasRotation()) {
            Vec3 cp = cube.pivot() != null ? cube.pivot() : Vec3.ZERO;
            Vec3 cr = cube.rotation() != null ? cube.rotation() : Vec3.ZERO;
            double cgx = cp.x * INV_16;
            double cgy = cp.y * INV_16;
            double cgz = cp.z * INV_16;
            String synthName = allocateSyntheticName(boneName, cubeIndex, usedNames);
            rb.ownedChild(
                    boneName, synthName, boneName,
                    cgx - bgx, cgy - bgy, cgz - bgz,
                    cr.x, cr.y, cr.z);
            rb.addBox(synthName, new VoxelBox(ox - cgx, oy - cgy, oz - cgz, sx, sy, sz, layout, detectEmissive));
        } else {
            rb.addBox(boneName, new VoxelBox(ox - bgx, oy - bgy, oz - bgz, sx, sy, sz, layout, detectEmissive));
        }
    }

    private static BoxUvLayout extractCubeUvLayout(
            GeoQuad[] quads,
            double minX, double maxX,
            double minY, double maxY,
            double minZ, double maxZ,
            VoxelTexture texture) {
        FaceUv posX = FaceUv.hidden();
        FaceUv negX = FaceUv.hidden();
        FaceUv posY = FaceUv.hidden();
        FaceUv negY = FaceUv.hidden();
        FaceUv posZ = FaceUv.hidden();
        FaceUv negZ = FaceUv.hidden();

        for (GeoQuad quad : quads) {
            if (quad == null || quad.vertices() == null || quad.vertices().length < 4) {
                continue;
            }
            int faceIdx = classifyQuadFace(quad, minX, maxX, minY, maxY, minZ, maxZ);
            if (faceIdx < 0) {
                continue;
            }
            FaceUv faceUv = extractFaceUv(quad, faceIdx, minX, maxX, minY, maxY, minZ, maxZ, texture);
            switch (faceIdx) {
                case BoxUvLayout.POS_X -> posX = faceUv;
                case BoxUvLayout.NEG_X -> negX = faceUv;
                case BoxUvLayout.POS_Y -> posY = faceUv;
                case BoxUvLayout.NEG_Y -> negY = faceUv;
                case BoxUvLayout.POS_Z -> posZ = faceUv;
                case BoxUvLayout.NEG_Z -> negZ = faceUv;
                default -> { }
            }
        }
        return BoxUvLayout.ofFaces(posX, negX, posY, negY, posZ, negZ);
    }

    private static int classifyQuadFace(
            GeoQuad quad,
            double minX, double maxX,
            double minY, double maxY,
            double minZ, double maxZ) {
        GeoVertex[] vs = quad.vertices();
        boolean allMinX = true, allMaxX = true;
        boolean allMinY = true, allMaxY = true;
        boolean allMinZ = true, allMaxZ = true;
        for (GeoVertex v : vs) {
            if (v == null) {
                return -1;
            }
            if (Math.abs(v.posX() - minX) > EPS) allMinX = false;
            if (Math.abs(v.posX() - maxX) > EPS) allMaxX = false;
            if (Math.abs(v.posY() - minY) > EPS) allMinY = false;
            if (Math.abs(v.posY() - maxY) > EPS) allMaxY = false;
            if (Math.abs(v.posZ() - minZ) > EPS) allMinZ = false;
            if (Math.abs(v.posZ() - maxZ) > EPS) allMaxZ = false;
        }
        float nx = quad.normalX();
        float ny = quad.normalY();
        float nz = quad.normalZ();
        if (allMaxX && (!allMinX || nx >= 0.0f)) return BoxUvLayout.POS_X;
        if (allMinX && (!allMaxX || nx < 0.0f)) return BoxUvLayout.NEG_X;
        if (allMaxY && (!allMinY || ny >= 0.0f)) return BoxUvLayout.POS_Y;
        if (allMinY && (!allMaxY || ny < 0.0f)) return BoxUvLayout.NEG_Y;
        if (allMaxZ && (!allMinZ || nz >= 0.0f)) return BoxUvLayout.POS_Z;
        if (allMinZ && (!allMaxZ || nz < 0.0f)) return BoxUvLayout.NEG_Z;
        return -1;
    }

    private static FaceUv extractFaceUv(
            GeoQuad quad,
            int faceIdx,
            double minX, double maxX,
            double minY, double maxY,
            double minZ, double maxZ,
            VoxelTexture texture) {
        double[] c00 = {0, 0};
        double[] c10 = {0, 0};
        double[] c01 = {0, 0};
        double[] c11 = {0, 0};
        boolean f00 = false, f10 = false, f01 = false, f11 = false;

        double midX = (minX + maxX) * 0.5;
        double midY = (minY + maxY) * 0.5;
        double midZ = (minZ + maxZ) * 0.5;

        for (GeoVertex v : quad.vertices()) {
            boolean highU;
            boolean highV;
            switch (faceIdx) {
                case BoxUvLayout.POS_Y -> {
                    highU = v.posX() >= midX;
                    highV = v.posZ() >= midZ;
                }
                case BoxUvLayout.NEG_Y -> {
                    highU = v.posX() >= midX;
                    highV = v.posZ() < midZ;
                }
                case BoxUvLayout.POS_Z -> {
                    highU = v.posX() >= midX;
                    highV = v.posY() < midY;
                }
                case BoxUvLayout.NEG_Z -> {
                    highU = v.posX() < midX;
                    highV = v.posY() < midY;
                }
                case BoxUvLayout.POS_X -> {
                    highU = v.posZ() < midZ;
                    highV = v.posY() < midY;
                }
                case BoxUvLayout.NEG_X -> {
                    highU = v.posZ() >= midZ;
                    highV = v.posY() < midY;
                }
                default -> {
                    return FaceUv.hidden();
                }
            }
            if (!highU && !highV) {
                c00[0] = v.texU();
                c00[1] = v.texV();
                f00 = true;
            } else if (highU && !highV) {
                c10[0] = v.texU();
                c10[1] = v.texV();
                f10 = true;
            } else if (!highU) {
                c01[0] = v.texU();
                c01[1] = v.texV();
                f01 = true;
            } else {
                c11[0] = v.texU();
                c11[1] = v.texV();
                f11 = true;
            }
        }
        if (!f00 || !f10 || !f01 || !f11) {
            GeoVertex[] vs = quad.vertices();
            return FaceUv.of(texture, vs[0].texU(), vs[0].texV(), vs[2].texU(), vs[2].texV(), 0);
        }
        if (Math.abs(c01[0] - c00[0]) > Math.abs(c10[0] - c00[0])) {
            return FaceUv.of(texture, c00[0], c10[1], c11[0], c00[1], 90);
        }
        return FaceUv.of(texture, c00[0], c00[1], c11[0], c11[1], 0);
    }

    private static String allocateSyntheticName(
            String boneName, int cubeIndex, Set<String> usedNames) {
        String candidate = boneName + "$cube$" + cubeIndex;
        int suffix = 0;
        while (usedNames.contains(candidate)) {
            candidate = boneName + "$cube$" + cubeIndex + "_" + (++suffix);
        }
        usedNames.add(candidate);
        return candidate;
    }
}
