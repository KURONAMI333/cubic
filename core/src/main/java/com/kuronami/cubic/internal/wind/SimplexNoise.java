package com.kuronami.cubic.internal.wind;

/**
 * Pure Java 17 deterministic, thread-safe, immutable 3D Simplex noise generator.
 */
public final class SimplexNoise {
    private static final double F3 = 1.0 / 3.0;
    private static final double G3 = 1.0 / 6.0;

    private static final int[][] GRAD3 = {
        {1, 1, 0}, {-1, 1, 0}, {1, -1, 0}, {-1, -1, 0},
        {1, 0, 1}, {-1, 0, 1}, {1, 0, -1}, {-1, 0, -1},
        {0, 1, 1}, {0, -1, 1}, {0, 1, -1}, {0, -1, -1}
    };

    private final short[] perm;
    private final short[] permMod12;

    public SimplexNoise(long seed) {
        short[] p = new short[256];
        for (int i = 0; i < 256; i++) {
            p[i] = (short) i;
        }
        long state = seed;
        for (int i = 255; i > 0; i--) {
            state = splitMix64(state);
            int j = (int) Long.remainderUnsigned(state, i + 1);
            short tmp = p[i];
            p[i] = p[j];
            p[j] = tmp;
        }
        this.perm = new short[512];
        this.permMod12 = new short[512];
        for (int i = 0; i < 512; i++) {
            short v = p[i & 255];
            this.perm[i] = v;
            this.permMod12[i] = (short) (v % 12);
        }
    }

    /**
     * Evaluates 3D Simplex noise at {@code (x, y, z)}, returning a value in approximately {@code [-1, 1]}.
     */
    public double noise(double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            return 0.0;
        }

        double s = (x + y + z) * F3;
        int i = fastFloor(x + s);
        int j = fastFloor(y + s);
        int k = fastFloor(z + s);

        double t = (i + j + k) * G3;
        double x0 = x - (i - t);
        double y0 = y - (j - t);
        double z0 = z - (k - t);

        int i1, j1, k1;
        int i2, j2, k2;
        if (x0 >= y0) {
            if (y0 >= z0) {
                i1 = 1; j1 = 0; k1 = 0;
                i2 = 1; j2 = 1; k2 = 0;
            } else if (x0 >= z0) {
                i1 = 1; j1 = 0; k1 = 0;
                i2 = 1; j2 = 0; k2 = 1;
            } else {
                i1 = 0; j1 = 0; k1 = 1;
                i2 = 1; j2 = 0; k2 = 1;
            }
        } else {
            if (y0 < z0) {
                i1 = 0; j1 = 0; k1 = 1;
                i2 = 0; j2 = 1; k2 = 1;
            } else if (x0 < z0) {
                i1 = 0; j1 = 1; k1 = 0;
                i2 = 0; j2 = 1; k2 = 1;
            } else {
                i1 = 0; j1 = 1; k1 = 0;
                i2 = 1; j2 = 1; k2 = 0;
            }
        }

        double x1 = x0 - i1 + G3;
        double y1 = y0 - j1 + G3;
        double z1 = z0 - k1 + G3;
        double x2 = x0 - i2 + 2.0 * G3;
        double y2 = y0 - j2 + 2.0 * G3;
        double z2 = z0 - k2 + 2.0 * G3;
        double x3 = x0 - 1.0 + 3.0 * G3;
        double y3 = y0 - 1.0 + 3.0 * G3;
        double z3 = z0 - 1.0 + 3.0 * G3;

        int ii = i & 255;
        int jj = j & 255;
        int kk = k & 255;

        int gi0 = permMod12[ii + perm[jj + perm[kk]]];
        int gi1 = permMod12[ii + i1 + perm[jj + j1 + perm[kk + k1]]];
        int gi2 = permMod12[ii + i2 + perm[jj + j2 + perm[kk + k2]]];
        int gi3 = permMod12[ii + 1 + perm[jj + 1 + perm[kk + 1]]];

        double n0 = cornerContribution(gi0, x0, y0, z0);
        double n1 = cornerContribution(gi1, x1, y1, z1);
        double n2 = cornerContribution(gi2, x2, y2, z2);
        double n3 = cornerContribution(gi3, x3, y3, z3);

        return 32.0 * (n0 + n1 + n2 + n3);
    }

    private static double cornerContribution(int gradIndex, double dx, double dy, double dz) {
        double t = 0.6 - dx * dx - dy * dy - dz * dz;
        if (t < 0.0) {
            return 0.0;
        }
        t *= t;
        int[] g = GRAD3[gradIndex];
        return t * t * (g[0] * dx + g[1] * dy + g[2] * dz);
    }

    private static int fastFloor(double value) {
        int xi = (int) value;
        return value < xi ? xi - 1 : xi;
    }

    private static long splitMix64(long x) {
        long z = x + 0x9E3779B97F4A7C15L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
