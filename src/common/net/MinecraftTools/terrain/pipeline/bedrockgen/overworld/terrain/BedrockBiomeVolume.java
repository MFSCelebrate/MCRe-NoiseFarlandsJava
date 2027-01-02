package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 🔧 Perlite 逐位转译：bedrock/BiomeVolume.hpp/cpp——区块的方块级生物群系。
 *
 * <p>蓝本注释：「climate samples every 8 blocks, and in mixed cells each block takes the nearest of the
 * eight jittered cell corners.」——气候每 8 格采样；混合 cell 内每块取 8 个抖动角点最近者。
 *
 * <p>Jitter 的位运算种子混合逐行照抄（uint32 乘异或 → int64 混合 → 48 位 LCG 三抽）；
 * Nearest 的距离加法顺序 az²+ay²+ax² 照抄。
 */
public final class BedrockBiomeVolume {
    public static final int K_SAMPLE_COLUMNS = 4;
    public static final int K_SAMPLE_SPACING = 8;

    private static final int[][] K_STEPS = {{0, 0, 0}, {0, 0, 1}, {0, 1, 0}, {0, 1, 1}, {1, 0, 0}, {1, 0, 1}, {1, 1, 0}, {1, 1, 1}};

    public static int sampleLevels(final int height) {
        return height / K_SAMPLE_SPACING + 2;
    }

    public static int sampleIndex(final int xi, final int zi, final int yi, final int levels) {
        return (xi * K_SAMPLE_COLUMNS + zi) * levels + yi;
    }

    /** Jitter：cell 坐标 → 三个 [-0.45, 0.45] 域的抖动（48 位 LCG 三抽，位型照抄）。 */
    public static float[] jitter(final int levelSeed, final long x, final int y, final long z) {
        final long x8 = x >> 3;
        final int y8 = y >> 3;
        final long z8 = z >> 3;
        final long mixedLo = (x8 * 3129871L) ^ (long) y8;
        final long mixed = mixedLo ^ (z8 * 116129781L);
        final long hashed = ((mixed * 42317861L + 11L) * mixed) >> 16;
        long state = hashed ^ (levelSeed & 0xFFFFFFFFL) ^ 0x5DEECE66DL;
        final float[] out = new float[3];
        for (int i = 0; i < 3; i++) {
            state = state * 0x5DEECE66DL + 0xB;
            out[i] = ((float) ((state >>> 24) & 0xFFFFFFL) * 5.9604645e-08f - 0.5f) * 0.9f;
        }
        return out;
    }

    private static final class Cell {
        boolean uniform;
        final int[] corners = new int[8];
        final float[][] jitters = new float[8][3];
    }

    /** Nearest：8 角最近（距离加法顺序 az²+ay²+ax² 照抄）。 */
    private static int nearest(final Cell c, final float fx, final float fy, final float fz) {
        int best = 0;
        float bestDistance = Float.POSITIVE_INFINITY;
        for (int corner = 0; corner < 8; corner++) {
            final float[] j = c.jitters[corner];
            final float ax = (fx - (float) K_STEPS[corner][0]) + j[0];
            final float ay = j[1] + (fy - (float) K_STEPS[corner][1]);
            final float az = j[2] + (fz - (float) K_STEPS[corner][2]);
            final float d = az * az + ay * ay + ax * ax;
            if (d < bestDistance) {
                best = corner;
                bestDistance = d;
            }
        }
        return c.corners[best];
    }

    /** FillNearest：8x8x8 块的最近角（布局 (y << 8) | (z << 4) | x，along 预计算）。 */
    private static void fillNearest(final Cell c, final byte[] out, final int outOffset) {
        final int kBlocks = 8;
        final int kCorners = 8;
        final float[][] alongX = new float[kBlocks][kCorners];
        final float[][] alongY = new float[kBlocks][kCorners];
        final float[][] alongZ = new float[kBlocks][kCorners];
        for (int block = 0; block < kBlocks; block++) {
            final float f = (float) block * 0.125f;
            for (int corner = 0; corner < kCorners; corner++) {
                final float[] j = c.jitters[corner];
                final float ax = (f - (float) K_STEPS[corner][0]) + j[0];
                final float ay = j[1] + (f - (float) K_STEPS[corner][1]);
                final float az = j[2] + (f - (float) K_STEPS[corner][2]);
                alongX[block][corner] = ax * ax;
                alongY[block][corner] = ay * ay;
                alongZ[block][corner] = az * az;
            }
        }
        for (int y = 0; y < kBlocks; y++) {
            for (int z = 0; z < kBlocks; z++) {
                final float[] across = new float[kCorners];
                for (int corner = 0; corner < kCorners; corner++) {
                    across[corner] = alongZ[z][corner] + alongY[y][corner];
                }
                for (int x = 0; x < kBlocks; x++) {
                    int best = 0;
                    float bestDistance = across[0] + alongX[x][0];
                    for (int corner = 1; corner < kCorners; corner++) {
                        final float d = across[corner] + alongX[x][corner];
                        best = d < bestDistance ? corner : best;
                        bestDistance = d < bestDistance ? d : bestDistance;
                    }
                    out[outOffset + ((y << 8) | (z << 4) | x)] = (byte) c.corners[best];
                }
            }
        }
    }

    private static boolean allSame(final int[] corners) {
        for (final int v : corners) {
            if (v != corners[0]) {
                return false;
            }
        }
        return true;
    }

    /** ResolvePoint：单点解析（sample 回调按 (sx, sy, sz) 取气候采样）。 */
    public static int resolvePoint(final int levelSeed, final long x, final int y, final long z, final Sample sample) {
        final long ox = (x >> 3) * 8L;
        final int oy = (y >> 3) * 8;
        final long oz = (z >> 3) * 8L;
        final Cell c = new Cell();
        for (int i = 0; i < 8; i++) {
            final long sx = ox + K_STEPS[i][0] * 8L;
            final int sy = oy + K_STEPS[i][1] * 8;
            final long sz = oz + K_STEPS[i][2] * 8L;
            c.corners[i] = sample.at(sx, sy, sz);
        }
        if (allSame(c.corners)) {
            return c.corners[0];
        }
        for (int i = 0; i < 8; i++) {
            c.jitters[i] = jitter(levelSeed, ox + K_STEPS[i][0] * 8L, oy + K_STEPS[i][1] * 8, oz + K_STEPS[i][2] * 8L);
        }
        return nearest(c, (float) (x - ox) * 0.125f, (float) (y - oy) * 0.125f, (float) (z - oz) * 0.125f);
    }

    /** 气候采样回调（🔧 宽化：x/z long）。 */
    public interface Sample {
        int at(long x, int y, long z);
    }

    /** Section：uniform 单 id 或 4096 混合单元。 */
    private static final class Section {
        boolean uniform = true;
        int id;
        byte[] cells;
    }

    private final int minY;
    private final List<Section> sections = new ArrayList<>();

    private BedrockBiomeVolume(final int minY) {
        this.minY = minY;
    }

    /**
     * Resolve：4x4 采样列（起点为区块西/北 8 格、minY 下 8 格，每 8 格一个）→ 区块生物群系体素。
     */
    public static BedrockBiomeVolume resolve(final int[] samples, final int levelSeed, final long chunkX, final long chunkZ, final int minY, final int height) {
        final int levels = sampleLevels(height);
        final long ox = (chunkX << 4) - 8L;
        final int oy = minY - 8;
        final long oz = (chunkZ << 4) - 8L;
        final BedrockBiomeVolume v = new BedrockBiomeVolume(minY);
        for (int section = 0; section < height / 16; section++) {
            final Cell[] cells = new Cell[8];
            for (int i = 0; i < 8; i++) {
                final int hx = (i >> 2) & 1;
                final int hy = i & 1;
                final int hz = (i >> 1) & 1;
                cells[i] = cellOf(samples, levels, levelSeed, ox, oy, oz, hx + 1, hz + 1, section * 2 + hy + 1);
            }
            final Section s = new Section();
            boolean allSame = true;
            for (final Cell c : cells) {
                if (!(c.uniform && c.corners[0] == cells[0].corners[0])) {
                    allSame = false;
                    break;
                }
            }
            if (allSame) {
                s.id = cells[0].corners[0];
                v.sections.add(s);
                continue;
            }
            s.uniform = false;
            s.cells = new byte[4096];
            for (int i = 0; i < 8; i++) {
                final int hx = (i >> 2) & 1;
                final int hy = i & 1;
                final int hz = (i >> 1) & 1;
                final int outOffset = (hy << 11) | (hz << 7) | (hx << 3);
                if (!cells[i].uniform) {
                    fillNearest(cells[i], s.cells, outOffset);
                    continue;
                }
                for (int ly = 0; ly < 8; ly++) {
                    for (int lz = 0; lz < 8; lz++) {
                        Arrays.fill(s.cells, outOffset + ((ly << 8) | (lz << 4)), outOffset + ((ly << 8) | (lz << 4)) + 8, (byte) cells[i].corners[0]);
                    }
                }
            }
            v.sections.add(s);
        }
        return v;
    }

    private static Cell cellOf(final int[] samples, final int levels, final int levelSeed, final long ox, final int oy, final long oz, final int xc, final int zc, final int yc) {
        final Cell c = new Cell();
        for (int i = 0; i < 8; i++) {
            c.corners[i] = samples[sampleIndex(xc + K_STEPS[i][0], zc + K_STEPS[i][2], yc + K_STEPS[i][1], levels)];
        }
        c.uniform = allSame(c.corners);
        if (!c.uniform) {
            for (int i = 0; i < 8; i++) {
                c.jitters[i] = jitter(levelSeed, ox + (xc + K_STEPS[i][0]) * 8, oy + (yc + K_STEPS[i][1]) * 8, oz + (zc + K_STEPS[i][2]) * 8);
            }
        }
        return c;
    }

    /** IdAt：区块本地坐标的方块生物群系。 */
    public int idAt(final int x, final int y, final int z) {
        final int ry = Math.max(0, Math.min(y - this.minY, this.sections.size() * 16 - 1));
        final Section s = this.sections.get(ry >> 4);
        if (s.uniform) {
            return s.id;
        }
        return s.cells[((ry & 15) << 8) | (Math.max(0, Math.min(z, 15)) << 4) | Math.max(0, Math.min(x, 15))] & 0xFF;
    }

    /** MixedAt：该 y 所在 16 格 section 的 4096 混合 id（单一生物群系时 null）。 */
    public byte[] mixedAt(final int y) {
        final int ry = Math.max(0, Math.min(y - this.minY, this.sections.size() * 16 - 1));
        final Section s = this.sections.get(ry >> 4);
        return s.uniform ? null : s.cells;
    }
}
