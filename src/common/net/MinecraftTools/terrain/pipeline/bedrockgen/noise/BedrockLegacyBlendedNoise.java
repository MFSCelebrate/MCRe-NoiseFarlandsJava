package net.MinecraftTools.terrain.pipeline.bedrockgen.noise;

import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockWrap;

import java.util.ArrayList;

import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockXoroshiro;

/**
 * 🔧 Perlite 逐位转译：bedrock/OverworldNoise 的 LegacyBlendedNoise（旧版 limit/main 噪声）。
 *
 * <p>minLimit/maxLimit 各 16 层、main 8 层（HashOf("minecraft:terrain") 连续播种）；
 * Fill 的尺度 limit = 684.412f、main = {8.55515f, 4.277575f, 8.55515f}（与 Java BlendedNoise 同源）。
 *
 * <p>Level 的 origin = (float)RouterDouble(random) * 256.0f——⚠️ 先转 float 再乘 256.0f（与
 * ImprovedNoise 的先 double 乘顺序不同，照抄）；perm 为 int[512] 镜像布局。
 *
 * <p>ReadArea：4×4×gridLevels 网格采样；special 分支（y 与 yStart 同 cell 时用 yStart 纯小数），
 * 非 special 用 t 对八度步长取模；cache[4] 按 cachedY 复用（y 缓存）。
 */
public final class BedrockLegacyBlendedNoise {
    public static final int K_GRID_COLUMNS = 4;

    /** TerrainBuffers：minLimit/maxLimit/main 三组网格缓冲。 */
    public static final class TerrainBuffers {
        public float[] minLimit = new float[0];
        public float[] maxLimit = new float[0];
        public float[] main = new float[0];
    }

    private static final class Level {
        private final float[] origin = new float[3];
        private final int[] perm = new int[512];

        Level(final BedrockXoroshiro random) {
            for (int i = 0; i < 3; i++) {
                this.origin[i] = (float) BedrockXoroshiro.routerDouble(random) * 256.0f;
            }
            for (int i = 0; i < 256; i++) {
                this.perm[i] = i;
            }
            for (int i = 0; i < 256; i++) {
                final int j = random.nextInt(256 - i) + i;
                final int tmp = this.perm[i];
                this.perm[i] = this.perm[j];
                this.perm[j] = tmp;
            }
            for (int i = 0; i < 256; i++) {
                this.perm[i + 256] = this.perm[i];
            }
        }

        private int hash(final int index) {
            return this.perm[index];
        }

        private void readArea(final float power, final float[] out, final float[] position, final float[] scale, final int gridLevels,
                              final float[] gridX, final float[] gridY, final float[] gridZ, final float yStartCoord) {
            final ArrayList<float[]> rows = new ArrayList<>(); // 每行 7 元素：{y, fadeT, special(0/1), gy, first0, first1, second0, second1} → 8 元素
            final ArrayList<float[]> rowsMeta = rows; // 别名（保持结构清晰）
            final float inverse = 1.0f / power;
            // 🔧 MCRe：yStartCoord 恒等时为 0.0f（= 原 0.0f * scale[1] + origin[1]）；变换时 = cellY(方块 Y=0)
            final float yStart = yStartCoord * scale[1] + this.origin[1];
            int cachedY = -1;
            final float[] cache = {0.0f, 0.0f, 0.0f, 0.0f};
            int index = 0;
            for (int i = 0; i < K_GRID_COLUMNS; i++) {
                // 🔧 MCRe：gridX 非 null（偏移缩放生效）→ 用逐列变换后的 quart 坐标；null → 原表达式（逐位不变）
                final float fx = gridX != null ? gridX[i] * scale[0] + this.origin[0]
                        : ((float) i + position[0]) * scale[0] + this.origin[0];
                final float floorX = (float) Math.floor(fx);
                final int x = BedrockImprovedNoise.satCast(floorX) & 255;
                final float u = fx - BedrockWrap.remainderFloor(floorX);
                final float fu = BedrockImprovedNoise.fade(u);
                rowsMeta.clear();
                for (int j = 0; j < gridLevels; j++) {
                    final float fy = gridY != null ? gridY[j] * scale[1] + this.origin[1]
                            : ((float) j + position[1]) * scale[1] + this.origin[1];
                    final float floorY = (float) Math.floor(fy);
                    final int y = BedrockImprovedNoise.satCast(floorY) & 255;
                    final float t = fy - BedrockWrap.remainderFloor(floorY);
                    final boolean special = BedrockImprovedNoise.satCast(yStart) == BedrockImprovedNoise.satCast(fy);
                    final float gy = special ? yStart - (float) BedrockImprovedNoise.satCast(yStart) : t - (float) Math.floor(t / scale[1]) * scale[1];
                    final int a = this.perm[x] + y;
                    final int b = this.perm[x + 1] + y;
                    rowsMeta.add(new float[] {(float) y, BedrockImprovedNoise.fade(t), special ? 1.0f : 0.0f, gy, (float) this.hash(a), (float) this.hash(b), (float) this.hash(a + 1), (float) this.hash(b + 1)});
                }
                for (int k = 0; k < K_GRID_COLUMNS; k++) {
                    final float fz = gridZ != null ? gridZ[k] * scale[2] + this.origin[2]
                            : ((float) k + position[2]) * scale[2] + this.origin[2];
                    final float floorZ = (float) Math.floor(fz);
                    final int z = BedrockImprovedNoise.satCast(floorZ) & 255;
                    final float w = fz - BedrockWrap.remainderFloor(floorZ);
                    final float fadeW = BedrockImprovedNoise.fade(w);
                    for (final float[] row : rowsMeta) {
                        final boolean special = row[2] != 0.0f;
                        final int rowY = (int) row[0];
                        if (special || rowY != cachedY) {
                            final float gy = row[3];
                            final int ha = (int) row[4];
                            final int hb = (int) row[5];
                            final int ha1 = (int) row[6];
                            final int hb1 = (int) row[7];
                            cache[0] = BedrockImprovedNoise.lerp(fu, BedrockImprovedNoise.gradient(this.hash(ha + z), u, gy, w), BedrockImprovedNoise.gradient(this.hash(hb + z), u - 1.0f, gy, w));
                            cache[1] = BedrockImprovedNoise.lerp(fu, BedrockImprovedNoise.gradient(this.hash(ha1 + z), u, gy - 1.0f, w), BedrockImprovedNoise.gradient(this.hash(hb1 + z), u - 1.0f, gy - 1.0f, w));
                            cache[2] = BedrockImprovedNoise.lerp(fu, BedrockImprovedNoise.gradient(this.hash(ha + z + 1), u, gy, w - 1.0f), BedrockImprovedNoise.gradient(this.hash(hb + z + 1), u - 1.0f, gy, w - 1.0f));
                            cache[3] = BedrockImprovedNoise.lerp(fu, BedrockImprovedNoise.gradient(this.hash(ha1 + z + 1), u, gy - 1.0f, w - 1.0f), BedrockImprovedNoise.gradient(this.hash(hb1 + z + 1), u - 1.0f, gy - 1.0f, w - 1.0f));
                            cachedY = rowY;
                        }
                        final float v0 = BedrockImprovedNoise.lerp(row[1], cache[0], cache[1]);
                        final float v1 = BedrockImprovedNoise.lerp(row[1], cache[2], cache[3]);
                        out[index] += BedrockImprovedNoise.lerp(fadeW, v0, v1) * inverse;
                        index++;
                    }
                }
            }
        }
    }

    private final Level[] minLimit;
    private final Level[] maxLimit;
    private final Level[] main;

    public BedrockLegacyBlendedNoise(final BedrockXoroshiro.BedrockPositionalFactory factory) {
        final BedrockXoroshiro random = factory.hashOf("minecraft:terrain");
        this.minLimit = levels(random, 16);
        this.maxLimit = levels(random, 16);
        this.main = levels(random, 8);
    }

    private static Level[] levels(final BedrockXoroshiro random, final int count) {
        final Level[] v = new Level[count];
        for (int i = 0; i < count; i++) {
            v[i] = new Level(random);
        }
        return v;
    }

    private static void accumulate(final Level[] levels, final float[] out, final float[] position, final float[] scale, final int gridLevels,
                                   final float[] gridX, final float[] gridY, final float[] gridZ, final float yStartCoord) {
        java.util.Arrays.fill(out, 0.0f);
        float frequency = 1.0f;
        for (final Level level : levels) {
            level.readArea(frequency, out, position, new float[] {scale[0] * frequency, scale[1] * frequency, scale[2] * frequency}, gridLevels,
                    gridX, gridY, gridZ, yStartCoord);
            frequency *= 0.5f;
        }
    }

    /** Fill：三组网格缓冲（minLimit/maxLimit/main）。 */
    public void fill(final TerrainBuffers buffers, final float[] position, final int gridLevels) {
        this.fill(buffers, position, gridLevels, null, null, null, 0.0f);
    }

    /**
     * 🔧 MCRe：Fill（偏移缩放版）——gridX/gridZ（长度 4，quart 采样坐标）、gridY（长度 gridLevels，cell Y 采样坐标）
     * 为逐列/逐行过 WorldReposition 后的坐标；null 时走原 position 表达式（逐位不变）。
     * yStartCoord = cellY(方块 Y=0)（恒等时为 0.0f）。
     */
    public void fill(final TerrainBuffers buffers, final float[] position, final int gridLevels,
                     final float[] gridX, final float[] gridY, final float[] gridZ, final float yStartCoord) {
        final int size = K_GRID_COLUMNS * K_GRID_COLUMNS * gridLevels;
        buffers.minLimit = new float[size];
        buffers.maxLimit = new float[size];
        buffers.main = new float[size];
        final float limit = 684.412f;
        accumulate(this.minLimit, buffers.minLimit, position, new float[] {limit, limit, limit}, gridLevels, gridX, gridY, gridZ, yStartCoord);
        accumulate(this.maxLimit, buffers.maxLimit, position, new float[] {limit, limit, limit}, gridLevels, gridX, gridY, gridZ, yStartCoord);
        accumulate(this.main, buffers.main, position, new float[] {8.55515f, 4.277575f, 8.55515f}, gridLevels, gridX, gridY, gridZ, yStartCoord);
    }
}
