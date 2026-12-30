package com.kuronami.cubic.client.v1;

import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.LevelReader;

/**
 * Functional callback for sampling packed Minecraft lightmap coordinates at world block positions.
 */
@FunctionalInterface
public interface LightSampler {

    /**
     * Samples the packed light value at the given block coordinates.
     *
     * @param blockX world block X coordinate
     * @param blockY world block Y coordinate
     * @param blockZ world block Z coordinate
     * @return packed Minecraft lightmap value
     */
    int sampleLight(int blockX, int blockY, int blockZ);

    /**
     * Returns a sampler that always yields {@code packedLight}.
     *
     * @param packedLight constant packed lightmap value
     * @return constant light sampler
     */
    static LightSampler constant(int packedLight) {
        return (blockX, blockY, blockZ) -> packedLight;
    }

    /**
     * Creates a light sampler backed by {@link LevelRenderer#getLightColor(BlockAndTintGetter, BlockPos)}.
     *
     * <p>If the center block returns {@code 0} (for example, when a tile center falls inside an opaque
     * wall or floor block), the 6 face-adjacent neighbors are sampled and the per-channel maximum of
     * block light and sky light is returned to prevent opaque-block blackouts.
     *
     * <p>Returns {@link LightTexture#FULL_BRIGHT} when {@code level} is {@code null} or when the
     * queried chunk column is not loaded.
     *
     * @param level world light getter, may be {@code null}
     * @return level-backed light sampler
     */
    static LightSampler fromLevel(BlockAndTintGetter level) {
        if (level == null) {
            return constant(LightTexture.FULL_BRIGHT);
        }
        BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();
        return (blockX, blockY, blockZ) -> {
            if (level instanceof LevelReader reader && !reader.hasChunk(blockX >> 4, blockZ >> 4)) {
                return LightTexture.FULL_BRIGHT;
            }
            scratch.set(blockX, blockY, blockZ);
            int center = LevelRenderer.getLightColor(level, scratch);
            if (center != 0) {
                return center;
            }
            return sampleSixNeighborMax(level, scratch, blockX, blockY, blockZ);
        };
    }

    private static int sampleSixNeighborMax(
            BlockAndTintGetter level, BlockPos.MutableBlockPos scratch, int bx, int by, int bz) {
        int maxBlock = 0;
        int maxSky = 0;
        for (int i = 0; i < 6; i++) {
            int nx = bx + (i == 0 ? 1 : (i == 1 ? -1 : 0));
            int ny = by + (i == 2 ? 1 : (i == 3 ? -1 : 0));
            int nz = bz + (i == 4 ? 1 : (i == 5 ? -1 : 0));
            if (level instanceof LevelReader reader && !reader.hasChunk(nx >> 4, nz >> 4)) {
                continue;
            }
            scratch.set(nx, ny, nz);
            int neighbor = LevelRenderer.getLightColor(level, scratch);
            if (neighbor == 0) {
                continue;
            }
            int block = LightTexture.block(neighbor);
            int sky = LightTexture.sky(neighbor);
            if (block > maxBlock) {
                maxBlock = block;
            }
            if (sky > maxSky) {
                maxSky = sky;
            }
        }
        return LightTexture.pack(maxBlock, maxSky);
    }
}
