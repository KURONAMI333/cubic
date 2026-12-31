package com.kuronami.cubic.api.rig;

import com.kuronami.cubic.api.collision.VoxelCollider;
import com.kuronami.cubic.api.voxel.VoxelFrame;
import com.kuronami.cubic.api.voxel.VoxelTile;
import java.util.Objects;

/**
 * Immutable snapshot pairing a baked {@link VoxelFrame} with an optional {@link VoxelCollider}.
 */
public final class BakedRigSnapshot {
    public static final BakedRigSnapshot EMPTY = new BakedRigSnapshot(VoxelFrame.EMPTY, VoxelCollider.EMPTY);

    private final VoxelFrame frame;
    private final VoxelCollider collider;
    private final long estimatedMemoryBytes;

    public BakedRigSnapshot(VoxelFrame frame, VoxelCollider collider) {
        this.frame = Objects.requireNonNull(frame, "frame");
        this.collider = collider;
        this.estimatedMemoryBytes = computeEstimatedMemoryBytes(frame, collider);
    }

    public VoxelFrame frame() {
        return frame;
    }

    /**
     * Returns the associated {@link VoxelCollider}, or {@code null} when built without collision.
     */
    public VoxelCollider collider() {
        return collider;
    }

    public boolean hasCollider() {
        return collider != null;
    }

    public boolean isEmpty() {
        return frame.isEmpty() && (collider == null || collider.isEmpty());
    }

    public long geometryHash() {
        return collider != null ? collider.geometryHash() : frame.geometryHash();
    }

    public long estimatedMemoryBytes() {
        return estimatedMemoryBytes;
    }

    private static long computeEstimatedMemoryBytes(VoxelFrame frame, VoxelCollider collider) {
        long bytes = 128L;
        for (int i = 0; i < frame.tileCount(); i++) {
            bytes += estimateTileBytes(frame.tile(i));
        }
        for (int i = 0; i < frame.shadowTileCount(); i++) {
            bytes += estimateTileBytes(frame.shadowTile(i));
        }
        if (collider != null) {
            bytes += collider.estimatedMemoryBytes();
        }
        return bytes;
    }

    private static long estimateTileBytes(VoxelTile tile) {
        long q = tile.quadCount();
        return 64L + (q * 12L * 4L) + (q * 4L) + q;
    }

    @Override
    public String toString() {
        return "BakedRigSnapshot[frame=" + frame + ", collider=" + collider + "]";
    }
}
