package com.kuronami.cubic.api.rig;

/**
 * Selects how {@link GridBaker} determines voxel occupancy when building a
 * {@link com.kuronami.cubic.api.collision.VoxelCollider}.
 */
public enum CollisionSource {
    /**
     * Default mode: rasterizes pure rig box geometry while ignoring texture transparency and
     * hidden faces. Guarantees identical collision shapes between dedicated server and client
     * even when client resource packs alter textures.
     */
    GEOMETRY_ONLY,

    /**
     * Uses the visually occupied voxels after applying face visibility and texture alpha masking.
     * Only use for server-side collision when both client and server share the exact same mask.
     */
    OCCUPIED_VOXELS
}
