package com.kuronami.cubic;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.kuronami.cubic.api.rig.GridBaker;
import com.kuronami.cubic.api.rig.RigPose;
import com.kuronami.cubic.api.rig.VoxelRigDef;
import com.kuronami.cubic.api.voxel.GridSpec;
import com.kuronami.cubic.api.voxel.VoxelBounds;
import com.kuronami.cubic.api.voxel.VoxelColor;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTexture;
import com.kuronami.cubic.api.voxel.VoxelTile;
import com.kuronami.cubic.api.voxel.VoxelWriter;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * Verifies F1 frame immutability for deferred rendering and scoped VoxelWriter lifetime safety.
 */
final class FrameImmutabilityTest {
    private static final class TileSnapshot {
        final int tileX;
        final int tileY;
        final int tileZ;
        final int quadCount;
        final float[] positions;
        final int[] colors;
        final int[] faceDirs;
        final float centerOffsetX;
        final float centerOffsetY;
        final float centerOffsetZ;

        TileSnapshot(VoxelTile tile) {
            this.tileX = tile.tileX();
            this.tileY = tile.tileY();
            this.tileZ = tile.tileZ();
            this.quadCount = tile.quadCount();
            this.positions = new float[quadCount * 12];
            for (int i = 0; i < positions.length; i++) {
                positions[i] = tile.pos(i);
            }
            this.colors = new int[quadCount];
            this.faceDirs = new int[quadCount];
            for (int q = 0; q < quadCount; q++) {
                colors[q] = tile.color(q);
                faceDirs[q] = tile.faceDir(q);
            }
            this.centerOffsetX = tile.centerBlockOffsetX();
            this.centerOffsetY = tile.centerBlockOffsetY();
            this.centerOffsetZ = tile.centerBlockOffsetZ();
        }

        void assertMatches(VoxelTile tile) {
            assertEquals(tileX, tile.tileX());
            assertEquals(tileY, tile.tileY());
            assertEquals(tileZ, tile.tileZ());
            assertEquals(quadCount, tile.quadCount());
            assertEquals(Float.floatToRawIntBits(centerOffsetX), Float.floatToRawIntBits(tile.centerBlockOffsetX()));
            assertEquals(Float.floatToRawIntBits(centerOffsetY), Float.floatToRawIntBits(tile.centerBlockOffsetY()));
            assertEquals(Float.floatToRawIntBits(centerOffsetZ), Float.floatToRawIntBits(tile.centerBlockOffsetZ()));
            for (int i = 0; i < positions.length; i++) {
                assertEquals(Float.floatToRawIntBits(positions[i]), Float.floatToRawIntBits(tile.pos(i)));
            }
            for (int q = 0; q < quadCount; q++) {
                assertEquals(colors[q], tile.color(q));
                assertEquals(faceDirs[q], tile.faceDir(q));
            }
        }
    }

    @Test
    void previousFrameRemainsBitIdenticalAcrossSubsequentBakesOnSameGridBaker() {
        VoxelRigDef rig = VoxelRigDef.builder()
                .part("hub", 0.0, 0.0, 0.0)
                .addSolidBox("hub", -0.5, -0.5, -0.5, 1.0, 1.0, 1.0, 0xFF775533)
                .child("hub", "arm", 0.0, 0.5, 0.0)
                .addSolidBox("arm", -0.125, 0.0, -0.125, 0.25, 2.5, 0.25, 0xFFCCDDEE)
                .build();

        GridBaker baker = new GridBaker();
        RigPose poseA = RigPose.builder().rotateZ("hub", 0.35).rotateX("arm", -0.25).build();
        VoxelFrame frameA = baker.bake(rig, poseA, GridSpec.SUB_16, null, true);

        // Deep snapshot of frameA
        int tileCount = frameA.tileCount();
        TileSnapshot[] colorSnapshots = new TileSnapshot[tileCount];
        for (int i = 0; i < tileCount; i++) {
            colorSnapshots[i] = new TileSnapshot(frameA.tile(i));
        }
        int shadowTileCount = frameA.shadowTileCount();
        TileSnapshot[] shadowSnapshots = new TileSnapshot[shadowTileCount];
        for (int i = 0; i < shadowTileCount; i++) {
            shadowSnapshots[i] = new TileSnapshot(frameA.shadowTile(i));
        }
        VoxelBounds snapBounds = frameA.bounds();
        long snapHash = frameA.occupancyHash();
        int snapOccupied = frameA.occupiedVoxelCount();
        int snapTotalQuads = frameA.totalQuadCount();
        int snapTotalShadowQuads = frameA.totalShadowQuadCount();

        // Bake poseB and poseC 20 times in a row using the exact same GridBaker
        for (int i = 0; i < 20; i++) {
            double angle = 0.7 + i * 0.13;
            RigPose poseB = RigPose.builder().rotateZ("hub", angle).rotateY("arm", -angle * 0.5).build();
            RigPose poseC = RigPose.builder().rotateX("hub", -angle).rotateZ("arm", angle * 0.8).build();
            baker.bake(rig, poseB, GridSpec.SUB_16, null, true);
            baker.bake(rig, poseC, GridSpec.SUB_16, null, true);
            baker.bakeCustom(GridSpec.SUB_8, null, true, w -> {
                w.drawLine(-1.0, -1.0, -1.0, 2.0, 2.0, 2.0, VoxelColor.pack(255, 0, 0, false));
            });
        }

        // Verify frameA is 100% bit-for-bit untouched
        assertEquals(snapHash, frameA.occupancyHash());
        assertEquals(snapOccupied, frameA.occupiedVoxelCount());
        assertEquals(snapTotalQuads, frameA.totalQuadCount());
        assertEquals(snapTotalShadowQuads, frameA.totalShadowQuadCount());
        assertEquals(snapBounds, frameA.bounds());
        assertEquals(tileCount, frameA.tileCount());
        assertEquals(shadowTileCount, frameA.shadowTileCount());

        for (int i = 0; i < tileCount; i++) {
            colorSnapshots[i].assertMatches(frameA.tile(i));
        }
        for (int i = 0; i < shadowTileCount; i++) {
            shadowSnapshots[i].assertMatches(frameA.shadowTile(i));
        }
    }

    @Test
    void escapedVoxelWriterThrowsIllegalStateExceptionOutsideBakeCustom() {
        GridBaker baker = new GridBaker();
        AtomicReference<VoxelWriter> escaped = new AtomicReference<>();

        baker.bakeCustom(GridSpec.SUB_8, null, false, writer -> {
            writer.setVoxel(0, 0, 0, VoxelColor.pack(255, 255, 255, false));
            escaped.set(writer);
        });

        VoxelWriter stale = escaped.get();
        VoxelTexture tex = VoxelTexture.solid(0xFFFFFF);
        double[] clothPos = {0, 0, 0, 1, 0, 0, 0, 1, 0, 1, 1, 0};

        assertThrows(IllegalStateException.class, stale::spec);
        assertThrows(IllegalStateException.class, () -> stale.setVoxel(1, 1, 1, 0xFF112233));
        assertThrows(IllegalStateException.class, () -> stale.clearVoxel(0, 0, 0));
        assertThrows(IllegalStateException.class, () -> stale.getVoxel(0, 0, 0));
        assertThrows(IllegalStateException.class, () -> stale.hasVoxel(0, 0, 0));
        assertThrows(IllegalStateException.class, stale::currentBounds);
        assertThrows(IllegalStateException.class, () -> stale.drawLine(0, 0, 0, 1, 1, 1, 0xFF112233));
        assertThrows(IllegalStateException.class, () ->
                stale.drawPolyline(new double[] {0, 0, 0, 1, 0, 0}, 2, new int[] {0xFF112233}, 1));
        assertThrows(IllegalStateException.class, () ->
                stale.drawQuad(0, 0, 0, 1, 0, 0, 0, 1, 0, 1, 1, 0, tex, 0, 0, 1, 1));
        assertThrows(IllegalStateException.class, () -> stale.drawClothGrid(clothPos, 2, 2, tex));
        assertThrows(IllegalStateException.class, () ->
                stale.drawClothGrid(clothPos, 2, 2, tex, (x, y, z, out) -> true));
        assertThrows(IllegalStateException.class, () ->
                stale.drawBox(0, 0, 0, null, 1, 1, 1, tex, tex, false));
        assertThrows(IllegalStateException.class, () ->
                stale.drawBox(0, 0, 0, 0, 0, 0, 1, 1, 1, 1, tex, tex, false));
    }
}
