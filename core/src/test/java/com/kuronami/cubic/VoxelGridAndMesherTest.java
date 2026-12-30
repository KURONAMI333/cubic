package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelBounds;
import com.kuronami.cubic.api.voxel.VoxelColor;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Verifies unlimited-dimension sparse tiled grid storage, cross-tile 32^3 culling (0 internal seam faces),
 * strict CCW outward face normals, greedy merging, and shadow silhouette equivalence.
 */
final class VoxelGridAndMesherTest {
    private static final GridSpec SPEC = GridSpec.SUB_16;
    private static final float CELL = SPEC.cellSize();

    @ParameterizedTest
    @ValueSource(ints = {36, 37, 64, 65, 90, 178})
    void solidCubeAcrossTileBoundariesHasZeroInternalFacesAndExactNormals(int side) {
        int min = -side / 2;
        int max = min + side - 1;
        int colorA = VoxelColor.pack(200, 120, 60, false);
        int colorB = VoxelColor.pack(60, 140, 210, false);

        GridBaker baker = new GridBaker();
        VoxelFrame frame = baker.bakeCustom(SPEC, null, true, writer -> {
            for (int y = min; y <= max; y++) {
                for (int z = min; z <= max; z++) {
                    for (int x = min; x <= max; x++) {
                        int c = ((x + y + z) & 1) == 0 ? colorA : colorB;
                        writer.setVoxel(x, y, z, c);
                    }
                }
            }
            assertTrue(writer.hasVoxel(min, min, min));
            assertTrue(writer.hasVoxel(0, 0, 0));
            assertTrue(writer.hasVoxel(max, max, max));
            assertFalse(writer.hasVoxel(min - 1, min, min));
            assertFalse(writer.hasVoxel(max + 1, max, max));
            assertEquals(colorA, writer.getVoxel(0, 0, 0));
            assertEquals(colorB, writer.getVoxel(1, 0, 0));
        });

        long expectedVoxels = (long) side * side * side;
        assertEquals(expectedVoxels, frame.occupiedVoxelCount());

        VoxelBounds bounds = frame.bounds();
        assertFalse(bounds.isEmpty());
        assertEquals(min, bounds.minVx());
        assertEquals(min, bounds.minVy());
        assertEquals(min, bounds.minVz());
        assertEquals(max, bounds.maxVx());
        assertEquals(max, bounds.maxVy());
        assertEquals(max, bounds.maxVz());

        long expectedExposedUnitFaces = 6L * side * side;
        long colorAreaUnits = verifyTilesAndComputeUnitArea(frame, true, min, max, null);
        long shadowAreaUnits = verifyTilesAndComputeUnitArea(frame, false, min, max, null);

        assertEquals(expectedExposedUnitFaces, colorAreaUnits);
        assertEquals(expectedExposedUnitFaces, shadowAreaUnits);
        assertTrue(
                frame.totalShadowQuadCount() < frame.totalQuadCount(),
                "Checkerboard cube shadow quads should greedy-merge strictly below multi-color quads");
    }

    @ParameterizedTest
    @ValueSource(ints = {36, 37, 64, 65, 90, 178})
    void hollowBoxSpanningNegativeAndPositiveCoordinatesMatchesReferenceExposedFaces(int side) {
        int wall = 2;
        int min = -(side / 2);
        int max = min + side - 1;
        int innerMin = min + wall;
        int innerMax = max - wall;

        boolean[][][] ref = new boolean[side][side][side];
        long expectedOccupied = 0;
        int cOuter = VoxelColor.pack(180, 180, 190, false);
        int cInner = VoxelColor.pack(90, 110, 160, false);

        for (int ix = 0; ix < side; ix++) {
            int x = min + ix;
            for (int iy = 0; iy < side; iy++) {
                int y = min + iy;
                for (int iz = 0; iz < side; iz++) {
                    int z = min + iz;
                    boolean insideCavity = x >= innerMin && x <= innerMax
                            && y >= innerMin && y <= innerMax
                            && z >= innerMin && z <= innerMax;
                    if (!insideCavity) {
                        ref[ix][iy][iz] = true;
                        expectedOccupied++;
                    }
                }
            }
        }

        long refExposedFaces = countReferenceExposedFaces(ref, side, side, side);

        GridBaker baker = new GridBaker();
        VoxelFrame frame = baker.bakeCustom(SPEC, null, true, writer -> {
            for (int ix = 0; ix < side; ix++) {
                int x = min + ix;
                for (int iy = 0; iy < side; iy++) {
                    int y = min + iy;
                    for (int iz = 0; iz < side; iz++) {
                        if (ref[ix][iy][iz]) {
                            int z = min + iz;
                            boolean onBoundary = (x == min || x == max || y == min || y == max || z == min || z == max);
                            writer.setVoxel(x, y, z, onBoundary ? cOuter : cInner);
                        }
                    }
                }
            }
            for (int ix = 0; ix < side; ix += 7) {
                int x = min + ix;
                for (int iy = 0; iy < side; iy += 7) {
                    int y = min + iy;
                    for (int iz = 0; iz < side; iz += 7) {
                        int z = min + iz;
                        assertEquals(ref[ix][iy][iz], writer.hasVoxel(x, y, z));
                    }
                }
            }
        });

        assertEquals(expectedOccupied, frame.occupiedVoxelCount());
        long colorAreaUnits = verifyTilesAndComputeUnitArea(frame, true, min, max, ref);
        long shadowAreaUnits = verifyTilesAndComputeUnitArea(frame, false, min, max, ref);

        assertEquals(refExposedFaces, colorAreaUnits);
        assertEquals(refExposedFaces, shadowAreaUnits);
        assertTrue(frame.totalShadowQuadCount() <= frame.totalQuadCount());
    }

    @Test
    void negativeAndPositiveCrossTileBridgeHasZeroSeamQuadsOnTileBoundaryPlanes() {
        // Box spanning [-40..39] x [-35..34] x [-33..36] crossing -32, 0, +32 on all axes.
        int minX = -40, maxX = 39;
        int minY = -35, maxY = 34;
        int minZ = -33, maxZ = 36;
        int sx = maxX - minX + 1;
        int sy = maxY - minY + 1;
        int sz = maxZ - minZ + 1;
        int color = VoxelColor.pack(220, 80, 40, false);

        GridBaker baker = new GridBaker();
        VoxelFrame frame = baker.bakeCustom(SPEC, null, true, writer -> {
            for (int x = minX; x <= maxX; x++) {
                for (int y = minY; y <= maxY; y++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        writer.setVoxel(x, y, z, color);
                    }
                }
            }
            assertEquals(color, writer.getVoxel(-32, -32, -32));
            assertEquals(color, writer.getVoxel(31, 31, 31));
            assertEquals(0, writer.getVoxel(-41, 0, 0));
        });

        assertEquals((long) sx * sy * sz, frame.occupiedVoxelCount());
        long expectedFaces = 2L * (sx * sy + sy * sz + sx * sz);

        long totalColorUnits = 0;
        for (int t = 0; t < frame.tileCount(); t++) {
            VoxelTile tile = frame.tile(t);
            for (int q = 0; q < tile.quadCount(); q++) {
                int dir = tile.faceDir(q);
                verifyQuadOutwardNormalAndRect(tile, q, dir);
                // Verify no quad lies on an interior 32*k plane along X, Y, or Z
                float planeCoord = switch (dir) {
                    case VoxelTile.FACE_POS_X, VoxelTile.FACE_NEG_X -> tile.pos(q * 12);
                    case VoxelTile.FACE_POS_Y, VoxelTile.FACE_NEG_Y -> tile.pos(q * 12 + 1);
                    case VoxelTile.FACE_POS_Z, VoxelTile.FACE_NEG_Z -> tile.pos(q * 12 + 2);
                    default -> throw new AssertionError("Invalid dir " + dir);
                };
                int planeVoxel = Math.round(planeCoord / CELL);
                if (dir == VoxelTile.FACE_POS_X || dir == VoxelTile.FACE_NEG_X) {
                    assertTrue(
                            planeVoxel == minX || planeVoxel == maxX + 1,
                            "Unexpected X quad at interior plane vx=" + planeVoxel);
                } else if (dir == VoxelTile.FACE_POS_Y || dir == VoxelTile.FACE_NEG_Y) {
                    assertTrue(
                            planeVoxel == minY || planeVoxel == maxY + 1,
                            "Unexpected Y quad at interior plane vy=" + planeVoxel);
                } else {
                    assertTrue(
                            planeVoxel == minZ || planeVoxel == maxZ + 1,
                            "Unexpected Z quad at interior plane vz=" + planeVoxel);
                }
                totalColorUnits += quadAreaUnits(tile, q, dir);
            }
        }
        assertEquals(expectedFaces, totalColorUnits);
        assertEquals(expectedFaces, sumShadowAreaUnits(frame));
    }

    private static long verifyTilesAndComputeUnitArea(
            VoxelFrame frame, boolean colorTiles, int minCoord, int maxCoord, boolean[][][] ref) {
        int count = colorTiles ? frame.tileCount() : frame.shadowTileCount();
        long areaSum = 0;
        int side = maxCoord - minCoord + 1;

        for (int t = 0; t < count; t++) {
            VoxelTile tile = colorTiles ? frame.tile(t) : frame.shadowTile(t);
            for (int q = 0; q < tile.quadCount(); q++) {
                int dir = tile.faceDir(q);
                verifyQuadOutwardNormalAndRect(tile, q, dir);
                int units = quadAreaUnits(tile, q, dir);
                areaSum += units;

                // Strictly verify that any quad on a 32*k tile boundary plane is NOT an internal face
                float planeCoord = switch (dir) {
                    case VoxelTile.FACE_POS_X, VoxelTile.FACE_NEG_X -> tile.pos(q * 12);
                    case VoxelTile.FACE_POS_Y, VoxelTile.FACE_NEG_Y -> tile.pos(q * 12 + 1);
                    case VoxelTile.FACE_POS_Z, VoxelTile.FACE_NEG_Z -> tile.pos(q * 12 + 2);
                    default -> throw new AssertionError("Invalid dir: " + dir);
                };
                int planeVoxel = Math.round(planeCoord / CELL);
                assertEquals(planeVoxel * CELL, planeCoord, 1e-5f);

                if (ref == null) {
                    // Solid cube: no face may exist strictly inside (minCoord, maxCoord + 1)
                    if (planeVoxel > minCoord && planeVoxel <= maxCoord) {
                        throw new AssertionError(
                                "Internal seam quad detected at planeVoxel=" + planeVoxel + " dir=" + dir);
                    }
                } else if (Math.floorMod(planeVoxel, 32) == 0) {
                    // On 32*k boundary planes, sample center of the quad and confirm neighbor occlusion rules
                    verifyBoundaryQuadNotInternal(tile, q, dir, planeVoxel, minCoord, side, ref);
                }
            }
        }
        return areaSum;
    }

    private static void verifyBoundaryQuadNotInternal(
            VoxelTile tile, int q, int dir, int planeVoxel, int minCoord, int side, boolean[][][] ref) {
        int b = q * 12;
        float cx = 0.25f * (tile.pos(b) + tile.pos(b + 3) + tile.pos(b + 6) + tile.pos(b + 9));
        float cy = 0.25f * (tile.pos(b + 1) + tile.pos(b + 4) + tile.pos(b + 7) + tile.pos(b + 10));
        float cz = 0.25f * (tile.pos(b + 2) + tile.pos(b + 5) + tile.pos(b + 8) + tile.pos(b + 11));
        int vx = (int) Math.floor(cx / CELL);
        int vy = (int) Math.floor(cy / CELL);
        int vz = (int) Math.floor(cz / CELL);

        switch (dir) {
            case VoxelTile.FACE_POS_X -> {
                assertTrue(isOccupied(ref, minCoord, side, planeVoxel - 1, vy, vz));
                assertFalse(isOccupied(ref, minCoord, side, planeVoxel, vy, vz));
            }
            case VoxelTile.FACE_NEG_X -> {
                assertTrue(isOccupied(ref, minCoord, side, planeVoxel, vy, vz));
                assertFalse(isOccupied(ref, minCoord, side, planeVoxel - 1, vy, vz));
            }
            case VoxelTile.FACE_POS_Y -> {
                assertTrue(isOccupied(ref, minCoord, side, vx, planeVoxel - 1, vz));
                assertFalse(isOccupied(ref, minCoord, side, vx, planeVoxel, vz));
            }
            case VoxelTile.FACE_NEG_Y -> {
                assertTrue(isOccupied(ref, minCoord, side, vx, planeVoxel, vz));
                assertFalse(isOccupied(ref, minCoord, side, vx, planeVoxel - 1, vz));
            }
            case VoxelTile.FACE_POS_Z -> {
                assertTrue(isOccupied(ref, minCoord, side, vx, vy, planeVoxel - 1));
                assertFalse(isOccupied(ref, minCoord, side, vx, vy, planeVoxel));
            }
            case VoxelTile.FACE_NEG_Z -> {
                assertTrue(isOccupied(ref, minCoord, side, vx, vy, planeVoxel));
                assertFalse(isOccupied(ref, minCoord, side, vx, vy, planeVoxel - 1));
            }
            default -> throw new AssertionError("Invalid dir: " + dir);
        }
    }

    private static boolean isOccupied(boolean[][][] ref, int minCoord, int side, int x, int y, int z) {
        int ix = x - minCoord;
        int iy = y - minCoord;
        int iz = z - minCoord;
        if (ix < 0 || ix >= side || iy < 0 || iy >= side || iz < 0 || iz >= side) {
            return false;
        }
        return ref[ix][iy][iz];
    }

    private static long sumShadowAreaUnits(VoxelFrame frame) {
        long sum = 0;
        for (int t = 0; t < frame.shadowTileCount(); t++) {
            VoxelTile tile = frame.shadowTile(t);
            for (int q = 0; q < tile.quadCount(); q++) {
                int dir = tile.faceDir(q);
                verifyQuadOutwardNormalAndRect(tile, q, dir);
                sum += quadAreaUnits(tile, q, dir);
            }
        }
        return sum;
    }

    private static void verifyQuadOutwardNormalAndRect(VoxelTile tile, int q, int dir) {
        int b = q * 12;
        double x0 = tile.pos(b), y0 = tile.pos(b + 1), z0 = tile.pos(b + 2);
        double x1 = tile.pos(b + 3), y1 = tile.pos(b + 4), z1 = tile.pos(b + 5);
        double x2 = tile.pos(b + 6), y2 = tile.pos(b + 7), z2 = tile.pos(b + 8);
        double x3 = tile.pos(b + 9), y3 = tile.pos(b + 10), z3 = tile.pos(b + 11);

        // Parallelogram closure check: v0 + v2 == v1 + v3
        assertEquals(x0 + x2, x1 + x3, 1e-5);
        assertEquals(y0 + y2, y1 + y3, 1e-5);
        assertEquals(z0 + z2, z1 + z3, 1e-5);

        double ax = x1 - x0, ay = y1 - y0, az = z1 - z0;
        double bx = x2 - x0, by = y2 - y0, bz = z2 - z0;
        double nx = ay * bz - az * by;
        double ny = az * bx - ax * bz;
        double nz = ax * by - ay * bx;
        double len = Math.sqrt(nx * nx + ny * ny + nz * nz);
        assertTrue(len > 0.0, "Degenerate quad with zero normal");
        nx /= len;
        ny /= len;
        nz /= len;

        double ex = switch (dir) {
            case VoxelTile.FACE_POS_X -> 1.0;
            case VoxelTile.FACE_NEG_X -> -1.0;
            default -> 0.0;
        };
        double ey = switch (dir) {
            case VoxelTile.FACE_POS_Y -> 1.0;
            case VoxelTile.FACE_NEG_Y -> -1.0;
            default -> 0.0;
        };
        double ez = switch (dir) {
            case VoxelTile.FACE_POS_Z -> 1.0;
            case VoxelTile.FACE_NEG_Z -> -1.0;
            default -> 0.0;
        };
        assertEquals(ex, nx, 1e-5, "Normal X mismatch for dir=" + dir);
        assertEquals(ey, ny, 1e-5, "Normal Y mismatch for dir=" + dir);
        assertEquals(ez, nz, 1e-5, "Normal Z mismatch for dir=" + dir);
    }

    private static int quadAreaUnits(VoxelTile tile, int q, int dir) {
        int b = q * 12;
        double x0 = tile.pos(b), y0 = tile.pos(b + 1), z0 = tile.pos(b + 2);
        double x1 = tile.pos(b + 3), y1 = tile.pos(b + 4), z1 = tile.pos(b + 5);
        double x2 = tile.pos(b + 6), y2 = tile.pos(b + 7), z2 = tile.pos(b + 8);
        double ax = x1 - x0, ay = y1 - y0, az = z1 - z0;
        double bx = x2 - x0, by = y2 - y0, bz = z2 - z0;
        double cx = ay * bz - az * by;
        double cy = az * bx - ax * bz;
        double cz = ax * by - ay * bx;
        // Cross product of triangle (v0, v1, v2) has magnitude equal to rectangle area
        double areaWorld = Math.sqrt(cx * cx + cy * cy + cz * cz);
        double unitArea = (double) CELL * CELL;
        double units = areaWorld / unitArea;
        long rounded = Math.round(units);
        assertEquals(rounded, units, 1e-3, "Quad area not an integer multiple of cell^2 for dir=" + dir);
        assertTrue(rounded >= 1);
        return (int) rounded;
    }

    private static long countReferenceExposedFaces(boolean[][][] ref, int sx, int sy, int sz) {
        long count = 0;
        for (int x = 0; x < sx; x++) {
            for (int y = 0; y < sy; y++) {
                for (int z = 0; z < sz; z++) {
                    if (!ref[x][y][z]) {
                        continue;
                    }
                    if (x == sx - 1 || !ref[x + 1][y][z]) count++;
                    if (x == 0 || !ref[x - 1][y][z]) count++;
                    if (y == sy - 1 || !ref[x][y + 1][z]) count++;
                    if (y == 0 || !ref[x][y - 1][z]) count++;
                    if (z == sz - 1 || !ref[x][y][z + 1]) count++;
                    if (z == 0 || !ref[x][y][z - 1]) count++;
                }
            }
        }
        return count;
    }
}
