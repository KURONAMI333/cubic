package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.kuronami.cubic.api.rig.BoxUvLayout;
import com.kuronami.cubic.api.rig.FaceUv;
import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelBox;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelColor;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTexture;
import org.junit.jupiter.api.Test;

/**
 * Verifies H5 minimum-margin face selection (100% top coverage on 16x2x16 thin slabs) and
 * 6-face signed per-face UV mapping without mirror inversion, plus FaceUv rotations/sub-rects.
 */
final class SixFaceUvAndThinBoxTest {

    @Test
    void thin16x2x16PlateHas100PercentTopAndBottomCoverageWithoutSideBleed() {
        int topRgb = 0x22CC44;
        int bottomRgb = 0x2244CC;
        int sideRgb = 0xCC2222;

        BoxUvLayout layout = BoxUvLayout.builder()
                .posY(FaceUv.of(VoxelTexture.solid(topRgb)))
                .negY(FaceUv.of(VoxelTexture.solid(bottomRgb)))
                .sides(FaceUv.of(VoxelTexture.solid(sideRgb)))
                .build();

        GridBaker baker = new GridBaker();
        int[] topMatches = {0};
        int[] bottomMatches = {0};

        VoxelFrame frame = baker.bakeCustom(GridSpec.SUB_16, null, false, writer -> {
            // 1.0 x (2/16) x 1.0 box centered at (0.5, 1/16, 0.5) -> vx=[0..15], vy=[0..1], vz=[0..15]
            writer.drawBox(0.5, 1.0 / 16.0, 0.5, null, 1.0, 2.0 / 16.0, 1.0, layout, false);
            for (int vz = 0; vz < 16; vz++) {
                for (int vx = 0; vx < 16; vx++) {
                    assertTrue(writer.hasVoxel(vx, 1, vz), "Missing top voxel (" + vx + ",1," + vz + ")");
                    assertTrue(writer.hasVoxel(vx, 0, vz), "Missing bottom voxel (" + vx + ",0," + vz + ")");
                    if (VoxelColor.rgb(writer.getVoxel(vx, 1, vz)) == topRgb) {
                        topMatches[0]++;
                    }
                    if (VoxelColor.rgb(writer.getVoxel(vx, 0, vz)) == bottomRgb) {
                        bottomMatches[0]++;
                    }
                }
            }
        });

        assertEquals(512, frame.occupiedVoxelCount());
        assertEquals(256, topMatches[0], "Top layer of 16x2x16 slab must be 256/256 top face");
        assertEquals(256, bottomMatches[0], "Bottom layer of 16x2x16 slab must be 256/256 bottom face");
    }

    @Test
    void sixFacesHaveDistinctColorsAndZeroHorizontalMirrorInversion() {
        // 4x4 asymmetric texture per face:
        // top-left (u<0.5, v<0.5) = unique corner marker per face;
        // top-right (u>=0.5, v<0.5) = faceBase | 0x001000;
        // bottom-left (u<0.5, v>=0.5) = faceBase | 0x000010;
        // bottom-right = faceBase.
        VoxelTexture tPosX = makeQuadrantTexture(0xE00000, 0xE0AA00, 0xE000AA, 0xE05555);
        VoxelTexture tNegX = makeQuadrantTexture(0x00E000, 0xAAE000, 0x00E0AA, 0x55E055);
        VoxelTexture tPosY = makeQuadrantTexture(0x0000E0, 0xAA00E0, 0x00AAE0, 0x5555E0);
        VoxelTexture tNegY = makeQuadrantTexture(0xE0E000, 0xE0E088, 0x88E000, 0x888800);
        VoxelTexture tPosZ = makeQuadrantTexture(0x00E0E0, 0x88E0E0, 0x0088E0, 0x008888);
        VoxelTexture tNegZ = makeQuadrantTexture(0xE000E0, 0xE088E0, 0x8800E0, 0x880088);

        BoxUvLayout layout = BoxUvLayout.ofFaces(
                FaceUv.of(tPosX), FaceUv.of(tNegX),
                FaceUv.of(tPosY), FaceUv.of(tNegY),
                FaceUv.of(tPosZ), FaceUv.of(tNegZ));

        GridBaker baker = new GridBaker();
        baker.bakeCustom(GridSpec.SUB_16, null, false, writer -> {
            // 16x16x16 cube at [0..15]^3
            writer.drawBox(0.5, 0.5, 0.5, null, 1.0, 1.0, 1.0, layout, false);

            // Inspect interior pixels of each outer face (away from 45-deg edge ties):
            // +Z (South, z=15) viewed from +Z: left is -X (x=4), right is +X (x=11), top is +Y (y=11), bottom is -Y (y=4)
            assertEquals(0x00E0E0, VoxelColor.rgb(writer.getVoxel(4, 11, 15)), "+Z top-left");
            assertEquals(0x88E0E0, VoxelColor.rgb(writer.getVoxel(11, 11, 15)), "+Z top-right");
            assertEquals(0x0088E0, VoxelColor.rgb(writer.getVoxel(4, 4, 15)), "+Z bottom-left");
            assertEquals(0x008888, VoxelColor.rgb(writer.getVoxel(11, 4, 15)), "+Z bottom-right");

            // -Z (North, z=0) viewed from -Z: left is +X (x=11), right is -X (x=4), top is +Y (y=11), bottom is -Y (y=4)
            assertEquals(0xE000E0, VoxelColor.rgb(writer.getVoxel(11, 11, 0)), "-Z top-left");
            assertEquals(0xE088E0, VoxelColor.rgb(writer.getVoxel(4, 11, 0)), "-Z top-right");
            assertEquals(0x8800E0, VoxelColor.rgb(writer.getVoxel(11, 4, 0)), "-Z bottom-left");
            assertEquals(0x880088, VoxelColor.rgb(writer.getVoxel(4, 4, 0)), "-Z bottom-right");

            // +X (East, x=15) viewed from +X: left is +Z (z=11), right is -Z (z=4), top is +Y (y=11), bottom is -Y (y=4)
            assertEquals(0xE00000, VoxelColor.rgb(writer.getVoxel(15, 11, 11)), "+X top-left");
            assertEquals(0xE0AA00, VoxelColor.rgb(writer.getVoxel(15, 11, 4)), "+X top-right");
            assertEquals(0xE000AA, VoxelColor.rgb(writer.getVoxel(15, 4, 11)), "+X bottom-left");
            assertEquals(0xE05555, VoxelColor.rgb(writer.getVoxel(15, 4, 4)), "+X bottom-right");

            // -X (West, x=0) viewed from -X: left is -Z (z=4), right is +Z (z=11), top is +Y (y=11), bottom is -Y (y=4)
            assertEquals(0x00E000, VoxelColor.rgb(writer.getVoxel(0, 11, 4)), "-X top-left");
            assertEquals(0xAAE000, VoxelColor.rgb(writer.getVoxel(0, 11, 11)), "-X top-right");
            assertEquals(0x00E0AA, VoxelColor.rgb(writer.getVoxel(0, 4, 4)), "-X bottom-left");
            assertEquals(0x55E055, VoxelColor.rgb(writer.getVoxel(0, 4, 11)), "-X bottom-right");

            // +Y (Top, y=15): u: -X -> +X, v: -Z -> +Z
            assertEquals(0x0000E0, VoxelColor.rgb(writer.getVoxel(4, 15, 4)), "+Y top-left");
            assertEquals(0xAA00E0, VoxelColor.rgb(writer.getVoxel(11, 15, 4)), "+Y top-right");
            assertEquals(0x00AAE0, VoxelColor.rgb(writer.getVoxel(4, 15, 11)), "+Y bottom-left");
            assertEquals(0x5555E0, VoxelColor.rgb(writer.getVoxel(11, 15, 11)), "+Y bottom-right");

            // -Y (Bottom, y=0): u: -X -> +X, v: +Z -> -Z
            assertEquals(0xE0E000, VoxelColor.rgb(writer.getVoxel(4, 0, 11)), "-Y top-left");
            assertEquals(0xE0E088, VoxelColor.rgb(writer.getVoxel(11, 0, 11)), "-Y top-right");
            assertEquals(0x88E000, VoxelColor.rgb(writer.getVoxel(4, 0, 4)), "-Y bottom-left");
            assertEquals(0x888800, VoxelColor.rgb(writer.getVoxel(11, 0, 4)), "-Y bottom-right");
        });
    }

    @Test
    void faceUvSupportsRotationsSubRectTexelsAndHiddenFaces() {
        VoxelTexture quad = makeQuadrantTexture(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00);
        // Rot 0: top-left (0.1, 0.1) -> red
        assertEquals(0xFFFF0000, FaceUv.of(quad, 0, 0, 1, 1, 0).sampleArgb(0.1, 0.1));
        // Rot 90 CW: original top-left (red) rotates to top-right (u=0.9, v=0.1)
        assertEquals(0xFFFF0000, FaceUv.of(quad, 0, 0, 1, 1, 90).sampleArgb(0.9, 0.1));
        // Rot 180: original top-left rotates to bottom-right (u=0.9, v=0.9)
        assertEquals(0xFFFF0000, FaceUv.of(quad, 0, 0, 1, 1, 180).sampleArgb(0.9, 0.9));
        // Rot 270 CW: original top-left rotates to bottom-left (u=0.1, v=0.9)
        assertEquals(0xFFFF0000, FaceUv.of(quad, 0, 0, 1, 1, 270).sampleArgb(0.1, 0.9));

        // Texel sub-rect covering only bottom-right quadrant (yellow)
        FaceUv sub = FaceUv.ofTexels(quad, 2, 2, 4, 4);
        assertEquals(0xFFFFFF00, sub.sampleArgb(0.2, 0.2));
        assertEquals(0xFFFFFF00, sub.sampleArgb(0.8, 0.8));

        // Hidden face returns 0 (transparent)
        assertEquals(0, FaceUv.hidden().sampleArgb(0.5, 0.5));
        assertThrows(IllegalArgumentException.class, () -> FaceUv.of(quad, 0, 0, 1, 1, 45));

        // Rig with VoxelBox(BoxUvLayout) works identically
        VoxelRigDef rig = VoxelRigDef.builder()
                .part("root", 0, 0, 0)
                .addBox("root", new VoxelBox(0, 0, 0, 1, 1, 1, BoxUvLayout.ofAll(FaceUv.of(quad)), false))
                .build();
        VoxelFrame frame = new GridBaker().bake(rig, RigPose.IDENTITY, GridSpec.SUB_4, null, false);
        assertEquals(64, frame.occupiedVoxelCount());
    }

    private static VoxelTexture makeQuadrantTexture(int tl, int tr, int bl, int br) {
        int[] argb = new int[16];
        for (int y = 0; y < 4; y++) {
            for (int x = 0; x < 4; x++) {
                int rgb = (y < 2) ? (x < 2 ? tl : tr) : (x < 2 ? bl : br);
                argb[y * 4 + x] = 0xFF000000 | (rgb & 0xFFFFFF);
            }
        }
        return VoxelTexture.of(4, 4, argb);
    }
}
