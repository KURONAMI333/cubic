package com.kuronami.cubic.api.model;

import com.kuronami.cubic.api.rig.BoxUvLayout;
import com.kuronami.cubic.api.rig.FaceUv;
import com.kuronami.cubic.api.rig.VoxelBox;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.VoxelTexture;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Immutable parsed Bedrock 1.12.0+ geometry model (bones, rest pivots/rotations, cubes, box and
 * per-face UVs, and non-fatal {@link LoadReport} diagnostics).
 *
 * <p>Converts deterministically into visual {@link VoxelRigDef} instances (via
 * {@link #toVoxelRigDef}) or texture-independent collision rigs (via {@link #toCollisionRigDef}).
 */
public final class BlockbenchGeometry {
    /**
     * Thickness in blocks applied along the single zero axis of intentional decorative plates
     * (e.g. whiskers, fins, ribbons) during visual rasterization.
     */
    public static final double VISUAL_THIN_EPS = 1e-4;

    private static final double INV_16 = 1.0 / 16.0;
    private static final VoxelTexture COLLISION_DUMMY_TEX = VoxelTexture.solid(0xFFFFFF);

    static final class PerFaceUv {
        final double u;
        final double v;
        final double uSize;
        final double vSize;
        final int rotationDeg;

        PerFaceUv(double u, double v, double uSize, double vSize, int rotationDeg) {
            this.u = u;
            this.v = v;
            this.uSize = uSize;
            this.vSize = vSize;
            this.rotationDeg = rotationDeg;
        }
    }

    static final class CubeDef {
        final double ox;
        final double oy;
        final double oz;
        final double sx;
        final double sy;
        final double sz;
        final boolean hasPivot;
        final double px;
        final double py;
        final double pz;
        final double rx;
        final double ry;
        final double rz;
        final Double inflate;
        final Boolean mirror;
        final boolean boxUv;
        final double boxU;
        final double boxV;
        final PerFaceUv north;
        final PerFaceUv south;
        final PerFaceUv east;
        final PerFaceUv west;
        final PerFaceUv up;
        final PerFaceUv down;

        CubeDef(
                double ox, double oy, double oz,
                double sx, double sy, double sz,
                boolean hasPivot, double px, double py, double pz,
                double rx, double ry, double rz,
                Double inflate, Boolean mirror,
                boolean boxUv, double boxU, double boxV,
                PerFaceUv north, PerFaceUv south, PerFaceUv east,
                PerFaceUv west, PerFaceUv up, PerFaceUv down) {
            this.ox = ox;
            this.oy = oy;
            this.oz = oz;
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.hasPivot = hasPivot;
            this.px = px;
            this.py = py;
            this.pz = pz;
            this.rx = rx;
            this.ry = ry;
            this.rz = rz;
            this.inflate = inflate;
            this.mirror = mirror;
            this.boxUv = boxUv;
            this.boxU = boxU;
            this.boxV = boxV;
            this.north = north;
            this.south = south;
            this.east = east;
            this.west = west;
            this.up = up;
            this.down = down;
        }
    }

    static final class BoneDef {
        final String name;
        final String parent;
        final double px;
        final double py;
        final double pz;
        final double rx;
        final double ry;
        final double rz;
        final Double inflate;
        final boolean mirror;
        final boolean neverRender;
        final List<CubeDef> cubes;

        BoneDef(
                String name, String parent,
                double px, double py, double pz,
                double rx, double ry, double rz,
                Double inflate, boolean mirror, boolean neverRender,
                List<CubeDef> cubes) {
            this.name = name;
            this.parent = parent;
            this.px = px;
            this.py = py;
            this.pz = pz;
            this.rx = rx;
            this.ry = ry;
            this.rz = rz;
            this.inflate = inflate;
            this.mirror = mirror;
            this.neverRender = neverRender;
            this.cubes = cubes;
        }
    }

    private enum CubeKind {
        NORMAL,
        THIN_PLATE_X,
        THIN_PLATE_Y,
        THIN_PLATE_Z,
        DEGENERATE
    }

    private final String identifier;
    private final int textureWidth;
    private final int textureHeight;
    private final double visibleBoundsWidth;
    private final double visibleBoundsHeight;
    private final double[] visibleBoundsOffset;
    private final List<BoneDef> bones;
    private final List<String> boneNames;
    private final int totalCubeCount;
    private final LoadReport report;

    BlockbenchGeometry(
            String identifier,
            int textureWidth,
            int textureHeight,
            double visibleBoundsWidth,
            double visibleBoundsHeight,
            double[] visibleBoundsOffset,
            List<BoneDef> bones,
            LoadReport report) {
        this.identifier = identifier;
        this.textureWidth = textureWidth;
        this.textureHeight = textureHeight;
        this.visibleBoundsWidth = visibleBoundsWidth;
        this.visibleBoundsHeight = visibleBoundsHeight;
        this.visibleBoundsOffset = visibleBoundsOffset.clone();
        this.bones = Collections.unmodifiableList(bones);
        List<String> names = new ArrayList<>(bones.size());
        int cubes = 0;
        for (BoneDef b : bones) {
            names.add(b.name);
            cubes += b.cubes.size();
        }
        this.boneNames = Collections.unmodifiableList(names);
        this.totalCubeCount = cubes;
        this.report = report;
    }

    public String identifier() {
        return identifier;
    }

    public int textureWidth() {
        return textureWidth;
    }

    public int textureHeight() {
        return textureHeight;
    }

    public double visibleBoundsWidth() {
        return visibleBoundsWidth;
    }

    public double visibleBoundsHeight() {
        return visibleBoundsHeight;
    }

    public double[] visibleBoundsOffset() {
        return visibleBoundsOffset.clone();
    }

    public int boneCount() {
        return bones.size();
    }

    public List<String> boneNames() {
        return boneNames;
    }

    public int cubeCount() {
        return totalCubeCount;
    }

    public LoadReport report() {
        return report;
    }

    public VoxelRigDef toVoxelRigDef(VoxelTexture texture) {
        return toVoxelRigDef(texture, ModelPlacement.ENTITY_ORIGIN, UvCompatibilityMode.GECKOLIB_4, false);
    }

    public VoxelRigDef toVoxelRigDef(VoxelTexture texture, ModelPlacement placement) {
        return toVoxelRigDef(texture, placement, UvCompatibilityMode.GECKOLIB_4, false);
    }

    public VoxelRigDef toVoxelRigDef(
            VoxelTexture texture, ModelPlacement placement, UvCompatibilityMode uvMode) {
        return toVoxelRigDef(texture, placement, uvMode, false);
    }

    public VoxelRigDef toVoxelRigDef(
            VoxelTexture texture,
            ModelPlacement placement,
            UvCompatibilityMode uvMode,
            boolean detectEmissive) {
        Objects.requireNonNull(texture, "texture");
        Objects.requireNonNull(placement, "placement");
        Objects.requireNonNull(uvMode, "uvMode");
        return buildRigDef(texture, placement, uvMode, detectEmissive, false, true);
    }

    public VoxelRigDef toCollisionRigDef() {
        return toCollisionRigDef(ModelPlacement.ENTITY_ORIGIN, false);
    }

    public VoxelRigDef toCollisionRigDef(ModelPlacement placement) {
        return toCollisionRigDef(placement, false);
    }

    public VoxelRigDef toCollisionRigDef(ModelPlacement placement, boolean includeZeroThicknessPlates) {
        Objects.requireNonNull(placement, "placement");
        return buildRigDef(
                COLLISION_DUMMY_TEX,
                placement,
                UvCompatibilityMode.GECKOLIB_4,
                false,
                true,
                includeZeroThicknessPlates);
    }

    private VoxelRigDef buildRigDef(
            VoxelTexture texture,
            ModelPlacement placement,
            UvCompatibilityMode uvMode,
            boolean detectEmissive,
            boolean collisionMode,
            boolean includeZeroThicknessPlates) {
        VoxelRigDef.Builder rb = VoxelRigDef.builder();
        placement.applyTo(rb);

        Map<String, BoneDef> boneByName = new HashMap<>(bones.size() * 2);
        Set<String> usedNames = new HashSet<>(bones.size() * 2);
        for (BoneDef bone : bones) {
            boneByName.put(bone.name, bone);
            usedNames.add(bone.name);
        }

        // Register all bones first (including neverRender bones as 0-box transform nodes).
        for (BoneDef bone : bones) {
            double gx = -bone.px * INV_16;
            double gy = bone.py * INV_16;
            double gz = bone.pz * INV_16;
            double restRx = -StrictMath.toRadians(bone.rx);
            double restRy = -StrictMath.toRadians(bone.ry);
            double restRz = StrictMath.toRadians(bone.rz);

            BoneDef parent = bone.parent != null ? boneByName.get(bone.parent) : null;
            if (parent == null) {
                rb.part(bone.name, gx, gy, gz, restRx, restRy, restRz);
            } else {
                double pgx = -parent.px * INV_16;
                double pgy = parent.py * INV_16;
                double pgz = parent.pz * INV_16;
                rb.child(parent.name, bone.name, gx - pgx, gy - pgy, gz - pgz, restRx, restRy, restRz);
            }
        }

        // Add cubes to each visible bone (neverRender bones remain in hierarchy with 0 boxes).
        for (BoneDef bone : bones) {
            if (bone.neverRender) {
                continue;
            }
            double bgx = -bone.px * INV_16;
            double bgy = bone.py * INV_16;
            double bgz = bone.pz * INV_16;

            for (int ci = 0; ci < bone.cubes.size(); ci++) {
                CubeDef cube = bone.cubes.get(ci);
                double inf = cube.inflate != null ? cube.inflate : (bone.inflate != null ? bone.inflate : 0.0);
                CubeKind kind = classifyCube(cube.sx, cube.sy, cube.sz, inf);
                if (kind == CubeKind.DEGENERATE) {
                    continue;
                }
                boolean isThinPlate = kind != CubeKind.NORMAL;
                if (isThinPlate && !includeZeroThicknessPlates) {
                    continue;
                }

                double effX = cube.sx + 2.0 * inf;
                double effY = cube.sy + 2.0 * inf;
                double effZ = cube.sz + 2.0 * inf;

                double gx0;
                double gxSize;
                if (kind == CubeKind.THIN_PLATE_X) {
                    gx0 = -cube.ox * INV_16 - 0.5 * VISUAL_THIN_EPS;
                    gxSize = VISUAL_THIN_EPS;
                } else {
                    gx0 = -(cube.ox + cube.sx + inf) * INV_16;
                    gxSize = effX * INV_16;
                }

                double gy0;
                double gySize;
                if (kind == CubeKind.THIN_PLATE_Y) {
                    gy0 = cube.oy * INV_16 - 0.5 * VISUAL_THIN_EPS;
                    gySize = VISUAL_THIN_EPS;
                } else {
                    gy0 = (cube.oy - inf) * INV_16;
                    gySize = effY * INV_16;
                }

                double gz0;
                double gzSize;
                if (kind == CubeKind.THIN_PLATE_Z) {
                    gz0 = cube.oz * INV_16 - 0.5 * VISUAL_THIN_EPS;
                    gzSize = VISUAL_THIN_EPS;
                } else {
                    gz0 = (cube.oz - inf) * INV_16;
                    gzSize = effZ * INV_16;
                }

                BoxUvLayout layout = collisionMode
                        ? BoxUvLayout.ofAll(texture)
                        : buildUvLayout(bone, cube, texture, uvMode, kind);

                boolean hasCubeRot = cube.rx != 0.0 || cube.ry != 0.0 || cube.rz != 0.0;
                if (hasCubeRot) {
                    double cgx = cube.hasPivot ? -cube.px * INV_16 : bgx;
                    double cgy = cube.hasPivot ? cube.py * INV_16 : bgy;
                    double cgz = cube.hasPivot ? cube.pz * INV_16 : bgz;
                    String synthName = allocateSyntheticPartName(bone.name, ci, usedNames);
                    rb.ownedChild(
                            bone.name,
                            synthName,
                            bone.name,
                            cgx - bgx,
                            cgy - bgy,
                            cgz - bgz,
                            -StrictMath.toRadians(cube.rx),
                            -StrictMath.toRadians(cube.ry),
                            StrictMath.toRadians(cube.rz));
                    rb.addBox(
                            synthName,
                            new VoxelBox(
                                    gx0 - cgx, gy0 - cgy, gz0 - cgz,
                                    gxSize, gySize, gzSize,
                                    layout, detectEmissive));
                } else {
                    rb.addBox(
                            bone.name,
                            new VoxelBox(
                                    gx0 - bgx, gy0 - bgy, gz0 - bgz,
                                    gxSize, gySize, gzSize,
                                    layout, detectEmissive));
                }
            }
        }

        return rb.build();
    }

    private BoxUvLayout buildUvLayout(
            BoneDef bone,
            CubeDef cube,
            VoxelTexture texture,
            UvCompatibilityMode uvMode,
            CubeKind kind) {
        double invW = 1.0 / textureWidth;
        double invH = 1.0 / textureHeight;
        boolean mirror = uvMode == UvCompatibilityMode.GECKOLIB_4
                ? Boolean.TRUE.equals(cube.mirror)
                : (cube.mirror != null ? cube.mirror : bone.mirror);

        FaceUv posX;
        FaceUv negX;
        FaceUv posY;
        FaceUv negY;
        FaceUv posZ;
        FaceUv negZ;

        if (cube.boxUv) {
            double u = cube.boxU;
            double v = cube.boxV;
            double fx = StrictMath.floor(cube.sx);
            double fy = StrictMath.floor(cube.sy);
            double fz = StrictMath.floor(cube.sz);

            double wU0 = (u + fz + fx) * invW;
            double wV0 = (v + fz) * invH;
            double wU1 = (u + fz + fx + fz) * invW;
            double wV1 = (v + fz + fy) * invH;

            double eU0 = u * invW;
            double eV0 = (v + fz) * invH;
            double eU1 = (u + fz) * invW;
            double eV1 = (v + fz + fy) * invH;

            double nU0 = (u + fz) * invW;
            double nV0 = (v + fz) * invH;
            double nU1 = (u + fz + fx) * invW;
            double nV1 = (v + fz + fy) * invH;

            double sU0 = (u + fz + fx + fz) * invW;
            double sV0 = (v + fz) * invH;
            double sU1 = (u + fz + fx + fz + fx) * invW;
            double sV1 = (v + fz + fy) * invH;

            double upU0 = (u + fz) * invW;
            double upV0 = v * invH;
            double upU1 = (u + fz + fx) * invW;
            double upV1 = (v + fz) * invH;

            // Positive rectangle for Box UV DOWN: [u+fz+fx, v] .. [u+fz+2*fx, v+fz]
            double dnU0 = (u + fz + fx) * invW;
            double dnV0 = v * invH;
            double dnU1 = (u + fz + 2.0 * fx) * invW;
            double dnV1 = (v + fz) * invH;

            if (!mirror) {
                negX = FaceUv.of(texture, wU0, wV0, wU1, wV1, 0);
                posX = FaceUv.of(texture, eU0, eV0, eU1, eV1, 0);
                negZ = FaceUv.of(texture, nU0, nV0, nU1, nV1, 0);
                posZ = FaceUv.of(texture, sU0, sV0, sU1, sV1, 0);
                posY = FaceUv.of(texture, upU1, upV1, upU0, upV0, 0);
                negY = FaceUv.of(texture, dnU1, dnV0, dnU0, dnV1, 0);
            } else {
                posX = FaceUv.of(texture, wU1, wV0, wU0, wV1, 0);
                negX = FaceUv.of(texture, eU1, eV0, eU0, eV1, 0);
                negZ = FaceUv.of(texture, nU1, nV0, nU0, nV1, 0);
                posZ = FaceUv.of(texture, sU1, sV0, sU0, sV1, 0);
                posY = FaceUv.of(texture, upU0, upV1, upU1, upV0, 0);
                negY = FaceUv.of(texture, dnU0, dnV0, dnU1, dnV1, 0);
            }
        } else {
            boolean geckoMirrored = mirror && uvMode == UvCompatibilityMode.GECKOLIB_4;
            if (!geckoMirrored) {
                negX = perFaceNormal(texture, cube.west, invW, invH);
                posX = perFaceNormal(texture, cube.east, invW, invH);
                negZ = perFaceNormal(texture, cube.north, invW, invH);
                posZ = perFaceNormal(texture, cube.south, invW, invH);
                posY = perFaceUpDownNormal(texture, cube.up, invW, invH);
                negY = perFaceUpDownNormal(texture, cube.down, invW, invH);
            } else {
                posX = perFaceMirroredSide(texture, cube.west, invW, invH);
                negX = perFaceMirroredSide(texture, cube.east, invW, invH);
                negZ = perFaceMirroredSide(texture, cube.north, invW, invH);
                posZ = perFaceMirroredSide(texture, cube.south, invW, invH);
                // GeckoLib 4 Per-Face + mirror swaps UP <-> DOWN
                negY = perFaceUpDownMirrored(texture, cube.up, invW, invH);
                posY = perFaceUpDownMirrored(texture, cube.down, invW, invH);
            }
        }

        // Auto double-side single-sided zero-thickness decorative plates along their thin axis.
        if (kind == CubeKind.THIN_PLATE_X) {
            if (posX.visible() && !negX.visible()) {
                negX = mirrorOpposingFace(posX, false);
            } else if (negX.visible() && !posX.visible()) {
                posX = mirrorOpposingFace(negX, false);
            }
        } else if (kind == CubeKind.THIN_PLATE_Y) {
            if (posY.visible() && !negY.visible()) {
                negY = mirrorOpposingFace(posY, true);
            } else if (negY.visible() && !posY.visible()) {
                posY = mirrorOpposingFace(negY, true);
            }
        } else if (kind == CubeKind.THIN_PLATE_Z) {
            if (posZ.visible() && !negZ.visible()) {
                negZ = mirrorOpposingFace(posZ, false);
            } else if (negZ.visible() && !posZ.visible()) {
                posZ = mirrorOpposingFace(negZ, false);
            }
        }

        return BoxUvLayout.ofFaces(posX, negX, posY, negY, posZ, negZ);
    }

    private static FaceUv perFaceNormal(VoxelTexture tex, PerFaceUv f, double invW, double invH) {
        if (f == null) return FaceUv.hidden();
        double u0 = f.u * invW;
        double v0 = f.v * invH;
        double u1 = (f.u + f.uSize) * invW;
        double v1 = (f.v + f.vSize) * invH;
        return FaceUv.of(tex, u0, v0, u1, v1, f.rotationDeg);
    }

    private static FaceUv perFaceUpDownNormal(VoxelTexture tex, PerFaceUv f, double invW, double invH) {
        if (f == null) return FaceUv.hidden();
        double u0 = f.u * invW;
        double v0 = f.v * invH;
        double u1 = (f.u + f.uSize) * invW;
        double v1 = (f.v + f.vSize) * invH;
        return FaceUv.of(tex, u1, v1, u0, v0, f.rotationDeg);
    }

    private static FaceUv perFaceMirroredSide(VoxelTexture tex, PerFaceUv f, double invW, double invH) {
        if (f == null) return FaceUv.hidden();
        double u0 = f.u * invW;
        double v0 = f.v * invH;
        double u1 = (f.u + f.uSize) * invW;
        double v1 = (f.v + f.vSize) * invH;
        return FaceUv.of(tex, u1, v0, u0, v1, f.rotationDeg);
    }

    private static FaceUv perFaceUpDownMirrored(VoxelTexture tex, PerFaceUv f, double invW, double invH) {
        if (f == null) return FaceUv.hidden();
        double u0 = f.u * invW;
        double v0 = f.v * invH;
        double u1 = (f.u + f.uSize) * invW;
        double v1 = (f.v + f.vSize) * invH;
        return FaceUv.of(tex, u0, v1, u1, v0, f.rotationDeg);
    }

    private static FaceUv mirrorOpposingFace(FaceUv face, boolean flipLocalV) {
        boolean swapV = (face.rotationDeg() == 90 || face.rotationDeg() == 270) ? !flipLocalV : flipLocalV;
        if (swapV) {
            return FaceUv.of(face.texture(), face.u0(), face.v1(), face.u1(), face.v0(), face.rotationDeg());
        }
        return FaceUv.of(face.texture(), face.u1(), face.v0(), face.u0(), face.v1(), face.rotationDeg());
    }

    static int classifyCubeCode(double sx, double sy, double sz, double inflate) {
        return switch (classifyCube(sx, sy, sz, inflate)) {
            case NORMAL -> 0;
            case THIN_PLATE_X, THIN_PLATE_Y, THIN_PLATE_Z -> 1;
            case DEGENERATE -> 2;
        };
    }

    private static CubeKind classifyCube(double sx, double sy, double sz, double inflate) {
        double ex = sx + 2.0 * inflate;
        double ey = sy + 2.0 * inflate;
        double ez = sz + 2.0 * inflate;
        if (ex > 0.0 && ey > 0.0 && ez > 0.0) {
            return CubeKind.NORMAL;
        }
        if (ex < 0.0 || ey < 0.0 || ez < 0.0) {
            return CubeKind.DEGENERATE;
        }
        // Check intentional 1-axis zero-thickness decorative plate: origSize == 0 && eff == 0 on exactly 1 axis
        boolean xZero = sx == 0.0 && ex == 0.0;
        boolean yZero = sy == 0.0 && ey == 0.0;
        boolean zZero = sz == 0.0 && ez == 0.0;
        if (xZero && ey > 0.0 && ez > 0.0) {
            return CubeKind.THIN_PLATE_X;
        }
        if (yZero && ex > 0.0 && ez > 0.0) {
            return CubeKind.THIN_PLATE_Y;
        }
        if (zZero && ex > 0.0 && ey > 0.0) {
            return CubeKind.THIN_PLATE_Z;
        }
        return CubeKind.DEGENERATE;
    }

    private static String allocateSyntheticPartName(String boneName, int cubeIndex, Set<String> usedNames) {
        String base = boneName + "$cube$" + cubeIndex;
        String candidate = base;
        int suffix = 1;
        while (!usedNames.add(candidate)) {
            candidate = base + "$" + (suffix++);
        }
        return candidate;
    }

    @Override
    public String toString() {
        return "BlockbenchGeometry[id=" + identifier
                + ", tex=" + textureWidth + "x" + textureHeight
                + ", bones=" + bones.size()
                + ", cubes=" + totalCubeCount + "]";
    }
}
