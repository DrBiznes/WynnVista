package me.jamino.plumetest;

import com.mojang.renderpearl.api.GpuFormat;

import java.util.ArrayList;
import java.util.List;

/**
 * The islands in the Sky Islands void as stepped models. Which cells of a level hold an island and how thick it is
 * there is worked out as isles() in sky_islands_void_bake.fsh does; a cell reaches as deep as it is thick.
 */
final class Isles {
    static final int CELLS = 1024;
    static final double CELL = 4;
    static final int LEVELS = 3;
    static final double[] TOP = {300, 420, 620};
    static final double[] HEIGHT = {75, 100, 160};
    /** Kinds of faces: the top and the four sides, by the direction they face: west, east, north, south. */
    static final int DIRECTIONS = 5;
    static final int DETAILS = 2;
    private static final int GRID = 64;
    private static final int SQUARES = CELLS / GRID;
    private static final float[] SHARE = {0.12f, 0.15f, 0.18f};
    private static final double REACH = 2.05;
    private static final double DEBRIS = 0.012;
    private static final int WIDTH = 1024;

    /** An island: its first cell, its size in cells, and per detail and direction its first face and how many there are. */
    record Isle(int level, int x, int z, int size, int[][] first, int[][] count) {}

    final List<Isle> isles = new ArrayList<>();
    final Gpu.Image thickness;
    final Gpu.Image quads;
    private final Noise noise = new Noise();
    private final List<int[]> faces = new ArrayList<>();

    Isles() {
        byte[] thick = new byte[CELLS * CELLS * 4];
        for (int level = 0; level < LEVELS; level++) build(level, thick);
        thickness = Gpu.upload("isle thickness", GpuFormat.RGBA8_UNORM, CELLS, CELLS, thick);
        int rows = (faces.size() * 2 + WIDTH - 1) / WIDTH;
        byte[] list = new byte[rows * WIDTH * 8];
        for (int i = 0; i < faces.size(); i++) {
            for (int k = 0; k < 8; k++) {
                short half = Float.floatToFloat16(faces.get(i)[k]);
                list[i * 16 + k * 2] = (byte) half;
                list[i * 16 + k * 2 + 1] = (byte) (half >> 8);
            }
        }
        quads = Gpu.upload("isle faces", GpuFormat.RGBA16_FLOAT, WIDTH, rows, list);
        PlumeTest.LOGGER.info("{} islands with {} faces", isles.size(), faces.size());
    }

    private record Oval(double x, double z, double radius, double turn, double stretch) {}

    private void build(int level, byte[] thick) {
        float seed = 23 + 7 * level;
        float[] best = new float[CELLS * CELLS];
        int[] owner = new int[CELLS * CELLS];
        java.util.Arrays.fill(best, -1000);
        java.util.Arrays.fill(owner, -1);
        List<Oval> ovals = new ArrayList<>();
        for (int z = 0; z < SQUARES; z++) {
            for (int x = 0; x < SQUARES; x++) {
                float[] r = hash(x, z, seed);
                if (r[0] >= SHARE[level]) continue;
                float[] shape = hash(x, z, seed + 0.5f);
                Oval oval = new Oval((x + 0.3 + 0.4 * r[1]) * GRID, (z + 0.3 + 0.4 * r[2]) * GRID,
                        9 + 15 * shape[0] * shape[0], shape[1] * 6.2832, 1 + 0.9 * shape[2]);
                int reach = (int) Math.ceil(oval.radius * REACH);
                for (int cz = (int) oval.z - reach; cz <= oval.z + reach; cz++) {
                    for (int cx = (int) oval.x - reach; cx <= oval.x + reach; cx++) {
                        double fromX = cx + 0.5 - oval.x;
                        double fromZ = cz + 0.5 - oval.z;
                        double alongX = Math.cos(oval.turn) * fromX - Math.sin(oval.turn) * fromZ;
                        double alongZ = (Math.sin(oval.turn) * fromX + Math.cos(oval.turn) * fromZ) * oval.stretch;
                        double inside = 1 - Math.hypot(alongX, alongZ) / oval.radius;
                        if (inside < -1.06) continue;
                        int at = at(cx, cz);
                        float value = (float) (inside + 0.9 * crag((cx + 0.5) / CELLS, (cz + 0.5) / CELLS, level));
                        if (value <= best[at]) continue;
                        best[at] = value;
                        owner[at] = ovals.size();
                    }
                }
                ovals.add(oval);
            }
        }
        int[] deep = new int[CELLS * CELLS];
        for (int i = 0; i < best.length; i++) {
            int t = best[i] > 0 ? Math.min(15, Math.max(1, (int) Math.floor(best[i] * 15 + 0.5))) : 0;
            if (best[i] <= 0 && best[i] > -0.6 && hash(i % CELLS / 3, i / CELLS / 3, seed + 0.9f)[0] < DEBRIS) t = 5;
            thick[i * 4 + level] = (byte) (t * 17);
            deep[i] = t == 0 ? 0 : Math.min(15, t * t * 16 / 225) + 1;
        }
        for (int i = 0; i < ovals.size(); i++) {
            Oval oval = ovals.get(i);
            int reach = (int) Math.ceil(oval.radius * REACH) + 2;
            int x = (int) oval.x - reach & ~1;
            int z = (int) oval.z - reach & ~1;
            int size = 2 * reach + 2;
            int[][] first = new int[DETAILS][DIRECTIONS];
            int[][] count = new int[DETAILS][DIRECTIONS];
            for (int detail = 0; detail < DETAILS; detail++) {
                int step = 1 << detail;
                for (int direction = 0; direction < DIRECTIONS; direction++) {
                    first[detail][direction] = faces.size();
                    if (direction == 0) tops(level, i, x, z, size, step, deep, owner);
                    else sides(level, i, x, z, size, step, direction, deep, owner);
                    count[detail][direction] = faces.size() - first[detail][direction];
                }
            }
            isles.add(new Isle(level, x & CELLS - 1, z & CELLS - 1, size, first, count));
        }
    }

    /** How deep the island goes at a cell, in sixteenths of its level's height; coarser in cells twice as large. */
    private static int deep(int[] deep, int[] owner, int isle, int x, int z, int step) {
        int most = 0;
        int filled = 0;
        for (int dz = 0; dz < step; dz++) {
            for (int dx = 0; dx < step; dx++) {
                int at = at(x + dx, z + dz);
                if (deep[at] == 0 || isle >= 0 && owner[at] != isle) continue;
                filled++;
                most = Math.max(most, deep[at]);
            }
        }
        if (filled * 2 < step * step) return 0;
        return step == 1 ? most : (most + 3) / 4 * 4;
    }

    /** The top as few rectangles as a simple search finds. */
    private void tops(int level, int isle, int x0, int z0, int size, int step, int[] deep, int[] owner) {
        int n = size / step;
        boolean[] open = new boolean[n * n];
        for (int i = 0; i < open.length; i++) open[i] = deep(deep, owner, isle, x0 + i % n * step, z0 + i / n * step, step) > 0;
        for (int z = 0; z < n; z++) {
            for (int x = 0; x < n; x++) {
                if (!open[z * n + x]) continue;
                int width = 1;
                while (x + width < n && open[z * n + x + width]) width++;
                int height = 1;
                while (z + height < n && filled(open, n, x, z + height, width)) height++;
                for (int dz = 0; dz < height; dz++) java.util.Arrays.fill(open, (z + dz) * n + x, (z + dz) * n + x + width, false);
                faces.add(new int[] {x * step, z * step, width * step, height * step, 0, 0, 0, level});
            }
        }
    }

    private static boolean filled(boolean[] open, int n, int x, int z, int width) {
        for (int i = 0; i < width; i++) if (!open[z * n + x + i]) return false;
        return true;
    }

    /** The sides that face one way: where a cell goes deeper than its neighbour, in runs of the same depths. */
    private void sides(int level, int isle, int x0, int z0, int size, int step, int direction, int[] deep, int[] owner) {
        int n = size / step;
        boolean alongZ = direction <= 2;
        int towards = direction % 2 == 1 ? -step : step;
        for (int line = 0; line < n; line++) {
            int start = 0;
            int upper = 0;
            int lower = 0;
            for (int i = 0; i <= n; i++) {
                int from = 0;
                int to = 0;
                if (i < n) {
                    int x = x0 + (alongZ ? line : i) * step;
                    int z = z0 + (alongZ ? i : line) * step;
                    to = deep(deep, owner, isle, x, z, step);
                    from = to == 0 ? 0 : deep(deep, owner, -1, x + (alongZ ? towards : 0), z + (alongZ ? 0 : towards), step);
                    if (from >= to) from = to = 0;
                }
                if (from == upper && to == lower) continue;
                if (lower > upper) {
                    int across = line * step + (towards > 0 ? step : 0);
                    int length = (i - start) * step;
                    faces.add(alongZ ? new int[] {across, start * step, 0, length, upper, lower, direction, level}
                            : new int[] {start * step, across, length, 0, upper, lower, direction, level});
                }
                start = i;
                upper = from;
                lower = to;
            }
        }
    }

    private double crag(double x, double z, int level) {
        double px = x * 4;
        double pz = z * 4;
        double p = 0.17 + 0.23 * level;
        double sum = 0;
        double weight = 0.5;
        for (int octave = 0; octave < 3; octave++) {
            sum += weight * noise.at(px, pz, p);
            weight /= 2;
            px = px * 2 + 0.37;
            pz = pz * 2 + 0.11;
            p = p * 2 + 0.73;
        }
        return sum / 0.875 - 0.5;
    }

    private static int at(int x, int z) {
        return (z & CELLS - 1) * CELLS + (x & CELLS - 1);
    }

    /** hash3() of the shaders. */
    private static float[] hash(float x, float y, float z) {
        x = fract(x * 0.1031f);
        y = fract(y * 0.1030f);
        z = fract(z * 0.0973f);
        float d = x * (y + 33.33f) + y * (x + 33.33f) + z * (z + 33.33f);
        x += d;
        y += d;
        z += d;
        return new float[] {fract((x + y) * z), fract((x + x) * y), fract((y + x) * x)};
    }

    private static float fract(float value) {
        return value - (float) Math.floor(value);
    }
}
