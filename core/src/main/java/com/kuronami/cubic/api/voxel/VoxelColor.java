package com.kuronami.cubic.api.voxel;

import java.util.Objects;

/**
 * Bit-packed voxel color representation and texture color utilities.
 *
 * <p>Bit layout of a packed voxel color:
 * <ul>
 *   <li>Bits 0..23: RGB ({@code 0x00RRGGBB})</li>
 *   <li>Bit 24: {@link #FLAG_EMISSIVE}</li>
 *   <li>Bits 25..26: shade group (2 bits)</li>
 *   <li>Bits 27..29: material tag (3 bits)</li>
 *   <li>Bit 31: {@link #FLAG_OCCUPIED}</li>
 * </ul>
 */
public final class VoxelColor {
    public static final int FLAG_OCCUPIED = 0x80000000;
    public static final int FLAG_EMISSIVE = 0x01000000;
    public static final int SHADE_GROUP_SHIFT = 25;
    public static final int SHADE_GROUP_MASK = 0x3;
    public static final int MATERIAL_SHIFT = 27;
    public static final int MATERIAL_MASK = 0x7;
    public static final int RGB_MASK = 0x00FFFFFF;
    public static final int EMPTY = 0;
    public static final int SHADOW_SILHOUETTE = FLAG_OCCUPIED | RGB_MASK;

    private static final int EMISSIVE_SALIENCE_BONUS = 65536;

    private VoxelColor() {
    }

    public static int pack(int r, int g, int b, boolean emissive) {
        return pack(r, g, b, emissive, 0, 0);
    }

    public static int pack(int r, int g, int b, boolean emissive, int shadeGroup, int material) {
        int cr = clampByte(r);
        int cg = clampByte(g);
        int cb = clampByte(b);
        int packed = FLAG_OCCUPIED | (cr << 16) | (cg << 8) | cb;
        if (emissive) {
            packed |= FLAG_EMISSIVE;
        }
        packed |= (shadeGroup & SHADE_GROUP_MASK) << SHADE_GROUP_SHIFT;
        packed |= (material & MATERIAL_MASK) << MATERIAL_SHIFT;
        return packed;
    }

    public static int packRgb(int rgb, boolean emissive) {
        return FLAG_OCCUPIED | (emissive ? FLAG_EMISSIVE : 0) | (rgb & RGB_MASK);
    }

    public static int r(int packed) {
        return (packed >>> 16) & 0xFF;
    }

    public static int g(int packed) {
        return (packed >>> 8) & 0xFF;
    }

    public static int b(int packed) {
        return packed & 0xFF;
    }

    public static int rgb(int packed) {
        return packed & RGB_MASK;
    }

    public static boolean isEmissive(int packed) {
        return (packed & FLAG_EMISSIVE) != 0;
    }

    public static boolean isOccupied(int packed) {
        return (packed & FLAG_OCCUPIED) != 0;
    }

    public static int shadeGroup(int packed) {
        return (packed >>> SHADE_GROUP_SHIFT) & SHADE_GROUP_MASK;
    }

    public static int material(int packed) {
        return (packed >>> MATERIAL_SHIFT) & MATERIAL_MASK;
    }

    /**
     * Composites {@code srcArgb} multiplied by {@code tintRgb} over {@code dstArgb} using
     * standard Porter-Duff SrcOver blending.
     */
    public static int alphaBlendSrcOver(int dstArgb, int srcArgb, int tintRgb) {
        int sa = (srcArgb >>> 24) & 0xFF;
        if (sa == 0) {
            return dstArgb;
        }
        int tr = (tintRgb >>> 16) & 0xFF;
        int tg = (tintRgb >>> 8) & 0xFF;
        int tb = tintRgb & 0xFF;

        int sr = (((srcArgb >>> 16) & 0xFF) * tr + 127) / 255;
        int sg = (((srcArgb >>> 8) & 0xFF) * tg + 127) / 255;
        int sb = ((srcArgb & 0xFF) * tb + 127) / 255;

        if (sa == 255) {
            return 0xFF000000 | (sr << 16) | (sg << 8) | sb;
        }

        int da = (dstArgb >>> 24) & 0xFF;
        if (da == 0) {
            return (sa << 24) | (sr << 16) | (sg << 8) | sb;
        }

        int dr = (dstArgb >>> 16) & 0xFF;
        int dg = (dstArgb >>> 8) & 0xFF;
        int db = dstArgb & 0xFF;

        double saf = sa / 255.0;
        double daf = da / 255.0;
        double invSaf = 1.0 - saf;
        double outA = saf + daf * invSaf;
        if (outA <= 1e-6) {
            return 0;
        }
        double invOutA = 1.0 / outA;
        int outR = clampByte((int) Math.round((sr * saf + dr * daf * invSaf) * invOutA));
        int outG = clampByte((int) Math.round((sg * saf + dg * daf * invSaf) * invOutA));
        int outB = clampByte((int) Math.round((sb * saf + db * daf * invSaf) * invOutA));
        int outAi = clampByte((int) Math.round(outA * 255.0));
        return (outAi << 24) | (outR << 16) | (outG << 8) | outB;
    }

    /**
     * Resamples an ARGB image while preserving pixels that stand out from {@code baseRgb}
     * (and emissive core pixels) instead of blurring thin patterns away.
     */
    public static void sampleSaliencePreserving(
            int[] pixels, int width, int height, int baseRgb, int targetW, int targetH, int[] out) {
        validateSampleBuffers(pixels, width, height, targetW, targetH, out);
        int baseR = (baseRgb >>> 16) & 0xFF;
        int baseG = (baseRgb >>> 8) & 0xFF;
        int baseB = baseRgb & 0xFF;

        for (int ty = 0; ty < targetH; ty++) {
            int y0;
            int y1;
            if (targetH >= height) {
                y0 = Math.min(height - 1, (int) (((ty + 0.5) * height) / targetH));
                y1 = y0 + 1;
            } else {
                y0 = (ty * height) / targetH;
                y1 = Math.min(height, Math.max(y0 + 1, ((ty + 1) * height) / targetH));
            }
            double cy = (y0 + y1 - 1) * 0.5;

            for (int tx = 0; tx < targetW; tx++) {
                int x0;
                int x1;
                if (targetW >= width) {
                    x0 = Math.min(width - 1, (int) (((tx + 0.5) * width) / targetW));
                    x1 = x0 + 1;
                } else {
                    x0 = (tx * width) / targetW;
                    x1 = Math.min(width, Math.max(x0 + 1, ((tx + 1) * width) / targetW));
                }
                double cx = (x0 + x1 - 1) * 0.5;

                int bestArgb = 0;
                long bestScore = Long.MIN_VALUE;
                double bestCenterDistSq = Double.POSITIVE_INFINITY;

                for (int sy = y0; sy < y1; sy++) {
                    int rowOffset = sy * width;
                    double dy = sy - cy;
                    for (int sx = x0; sx < x1; sx++) {
                        int argb = pixels[rowOffset + sx];
                        int alpha = (argb >>> 24) & 0xFF;
                        if (alpha == 0) {
                            continue;
                        }
                        int dr = ((argb >>> 16) & 0xFF) - baseR;
                        int dg = ((argb >>> 8) & 0xFF) - baseG;
                        int db = (argb & 0xFF) - baseB;
                        long score = (long) dr * dr + (long) dg * dg + (long) db * db;
                        if (isEmissiveCorePixel(argb)) {
                            score += EMISSIVE_SALIENCE_BONUS;
                        }
                        double dx = sx - cx;
                        double centerDistSq = dx * dx + dy * dy;
                        if (score > bestScore
                                || (score == bestScore && centerDistSq < bestCenterDistSq)) {
                            bestScore = score;
                            bestCenterDistSq = centerDistSq;
                            bestArgb = argb;
                        }
                    }
                }
                out[ty * targetW + tx] = bestArgb;
            }
        }
    }

    /**
     * Resamples an ARGB image using nearest-neighbor sampling at pixel centers.
     */
    public static void sampleNearest(int[] pixels, int width, int height, int targetW, int targetH, int[] out) {
        validateSampleBuffers(pixels, width, height, targetW, targetH, out);
        for (int ty = 0; ty < targetH; ty++) {
            int sy = Math.min(height - 1, (int) (((ty + 0.5) * height) / targetH));
            int srcRow = sy * width;
            int dstRow = ty * targetW;
            for (int tx = 0; tx < targetW; tx++) {
                int sx = Math.min(width - 1, (int) (((tx + 0.5) * width) / targetW));
                out[dstRow + tx] = pixels[srcRow + sx];
            }
        }
    }

    /**
     * Heuristic detecting bright warm (flame/torch) or soul cyan-blue emissive core pixels.
     */
    public static boolean isEmissiveCorePixel(int argb) {
        if ((argb >>> 24) == 0) {
            return false;
        }
        int r = (argb >>> 16) & 0xFF;
        int g = (argb >>> 8) & 0xFF;
        int b = argb & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        if (max < 170 || (max - min) < 55) {
            return false;
        }
        if (r == max && (r - b) >= 55) {
            return true;
        }
        return b >= 150 && g >= 120 && (Math.min(b, g) - r) >= 45;
    }

    private static void validateSampleBuffers(
            int[] pixels, int width, int height, int targetW, int targetH, int[] out) {
        Objects.requireNonNull(pixels, "pixels");
        Objects.requireNonNull(out, "out");
        if (width <= 0 || height <= 0) {
            throw new IllegalArgumentException("Source dimensions must be positive: " + width + "x" + height);
        }
        if (targetW <= 0 || targetH <= 0) {
            throw new IllegalArgumentException("Target dimensions must be positive: " + targetW + "x" + targetH);
        }
        if ((long) width * height > pixels.length) {
            throw new IllegalArgumentException("pixels buffer too small for " + width + "x" + height);
        }
        if ((long) targetW * targetH > out.length) {
            throw new IllegalArgumentException("out buffer too small for " + targetW + "x" + targetH);
        }
    }

    private static int clampByte(int v) {
        if (v < 0) {
            return 0;
        }
        return Math.min(v, 255);
    }
}
