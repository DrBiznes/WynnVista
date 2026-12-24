package me.jamino.plumetest;

import com.mojang.renderpearl.api.GpuFormat;

/** The shaders' noise on the CPU, for textures and meshes that are made once or seldom. */
final class Noise {
    private static final int DETAIL_SIZE = 512;

    private final byte[] values = Gpu.noiseValues();

    /** 0..1, repeating every 1 along each axis; the same as noise() in noise.glsl. */
    double at(double x, double y, double z) {
        x = (x - Math.floor(x)) * 32;
        y = (y - Math.floor(y)) * 32;
        z = (z - Math.floor(z)) * 32;
        int ix = (int) x;
        int iy = (int) y;
        int iz = (int) z;
        double fx = smooth(x - ix);
        double fy = smooth(y - iy);
        double fz = smooth(z - iz);
        double low = lerp(lerp(value(ix, iy, iz), value(ix + 1, iy, iz), fx), lerp(value(ix, iy + 1, iz), value(ix + 1, iy + 1, iz), fx), fy);
        double high = lerp(lerp(value(ix, iy, iz + 1), value(ix + 1, iy, iz + 1), fx),
                lerp(value(ix, iy + 1, iz + 1), value(ix + 1, iy + 1, iz + 1), fx), fy);
        return lerp(low, high, fz);
    }

    /**
     * One repeat of the noise at one height, with smaller levels for far away: soft billows, sharp wisps, the coarsest
     * part, shafts.
     */
    static Gpu.Image detailImage() {
        Noise noise = new Noise();
        int levels = Integer.numberOfTrailingZeros(DETAIL_SIZE) - 2;
        float[] values = new float[DETAIL_SIZE * DETAIL_SIZE * 4];
        for (int y = 0; y < DETAIL_SIZE; y++) {
            for (int x = 0; x < DETAIL_SIZE; x++) {
                double u = (x + 0.5) / DETAIL_SIZE;
                double v = (y + 0.5) / DETAIL_SIZE;
                double soft = 0;
                double sharp = 0;
                double weight = 0.5;
                for (int octave = 0; octave < 3; octave++) {
                    double n = noise.at(u * (1 << octave), 0.13 + 0.31 * octave, v * (1 << octave));
                    soft += weight * n / 0.875;
                    sharp += Math.pow(n, 8) / 3;
                    weight /= 2;
                }
                double shaft = noise.at(u * 4, 0, v * 4);
                int at = (y * DETAIL_SIZE + x) * 4;
                values[at] = (float) soft;
                values[at + 1] = (float) sharp;
                values[at + 2] = (float) noise.at(u, 0.13, v);
                values[at + 3] = (float) (shaft * shaft);
            }
        }
        return Gpu.upload("detail", GpuFormat.RGBA8_UNORM, DETAIL_SIZE, DETAIL_SIZE, levels(values, DETAIL_SIZE, levels));
    }

    /** A square four-channel image of 0..1 and its halves, as bytes. */
    static byte[][] levels(float[] image, int size, int count) {
        byte[][] levels = new byte[count][];
        for (int level = 0; level < count; level++) {
            byte[] bytes = new byte[size * size * 4];
            for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) Math.round(Math.max(0, Math.min(1, image[i])) * 255);
            levels[level] = bytes;
            int half = size / 2;
            float[] next = new float[half * half * 4];
            for (int y = 0; y < half; y++) {
                for (int x = 0; x < half; x++) {
                    for (int channel = 0; channel < 4; channel++) {
                        int at = (2 * y * size + 2 * x) * 4 + channel;
                        next[(y * half + x) * 4 + channel] = (image[at] + image[at + 4] + image[at + size * 4] + image[at + size * 4 + 4]) / 4;
                    }
                }
            }
            image = next;
            size = half;
        }
        return levels;
    }

    private double value(int x, int y, int z) {
        return (values[(z & 31) * 1024 + (y & 31) * 32 + (x & 31)] & 255) / 255.0;
    }

    private static double smooth(double t) { return t * t * (3 - 2 * t); }
    private static double lerp(double a, double b, double t) { return a + (b - a) * t; }
}
