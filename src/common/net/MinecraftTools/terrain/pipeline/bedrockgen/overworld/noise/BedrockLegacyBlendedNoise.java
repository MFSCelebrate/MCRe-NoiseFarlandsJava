package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise;

import java.util.ArrayList;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;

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
 *
 * <p>🔧 ARMv7 逐位一致计算：全部算术/转换走 {@link BedrockNoiseMath}（useDArchitectureMathCalculate = ARMv7 时
 * 委托 ARMv7_MathHelper 的 VFP / VCVT / 整数溢出路径与链条；关闭时原 Java 语义逐位不变）。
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
                this.origin[i] = BedrockNoiseMath.mul(BedrockNoiseMath.d2f(BedrockXoroshiro.routerDouble(random)), 256.0f);
            }
            for (int i = 0; i < 256; i++) {
                this.perm[i] = i;
            }
            for (int i = 0; i < 256; i++) {
                final int j = BedrockNoiseMath.iadd(random.nextInt(BedrockNoiseMath.isub(256, i)), i);
                final int tmp = this.perm[i];
                this.perm[i] = this.perm[j];
                this.perm[j] = tmp;
            }
            for (int i = 0; i < 256; i++) {
                this.perm[BedrockNoiseMath.iadd(i, 256)] = this.perm[i];
            }
        }

        private int hash(final int index) {
            return this.perm[index];
        }

        private void readArea(final float power, final float[] out, final float[] position, final float[] scale, final int gridLevels,
                              final float[] gridX, final float[] gridY, final float[] gridZ, final float yStartCoord) {
            final ArrayList<float[]> rows = new ArrayList<>(); // 每行 8 元素：{y, fadeT, special(0/1), gy, first0, first1, second0, second1}
            final ArrayList<float[]> rowsMeta = rows; // 别名（保持结构清晰）
            final float inverse = BedrockNoiseMath.div(1.0f, power);
            // 🔧 MCRe：yStartCoord 恒等时为 0.0f（= 原 0.0f * scale[1] + origin[1]）；变换时 = cellY(方块 Y=0)
            final float yStart = BedrockNoiseMath.add(BedrockNoiseMath.mul(yStartCoord, scale[1]), this.origin[1]);
            int cachedY = -1;
            final float[] cache = {0.0f, 0.0f, 0.0f, 0.0f};
            int index = 0;
            for (int i = 0; i < K_GRID_COLUMNS; i++) {
                // 🔧 MCRe：gridX 非 null（偏移缩放生效）→ 用逐列变换后的 quart 坐标；null → 原表达式（逐位不变）
                final float fx = gridX != null
                        ? BedrockNoiseMath.add(BedrockNoiseMath.mul(gridX[i], scale[0]), this.origin[0])
                        : BedrockNoiseMath.add(BedrockNoiseMath.mul(
                                BedrockNoiseMath.add(BedrockNoiseMath.i2f(i), position[0]), scale[0]), this.origin[0]);
                final float floorX = BedrockNoiseMath.floor(fx);
                final int x = BedrockNoiseMath.satCast(floorX) & 255;
                final float u = BedrockNoiseMath.sub(fx, BedrockNoiseMath.remainderFloor(floorX));
                final float fu = BedrockImprovedNoise.fade(u);
                rowsMeta.clear();
                for (int j = 0; j < gridLevels; j++) {
                    final float fy = gridY != null
                            ? BedrockNoiseMath.add(BedrockNoiseMath.mul(gridY[j], scale[1]), this.origin[1])
                            : BedrockNoiseMath.add(BedrockNoiseMath.mul(
                                    BedrockNoiseMath.add(BedrockNoiseMath.i2f(j), position[1]), scale[1]), this.origin[1]);
                    final float floorY = BedrockNoiseMath.floor(fy);
                    final int y = BedrockNoiseMath.satCast(floorY) & 255;
                    final float t = BedrockNoiseMath.sub(fy, BedrockNoiseMath.remainderFloor(floorY));
                    final boolean special = BedrockNoiseMath.satCast(yStart) == BedrockNoiseMath.satCast(fy);
                    final float gy = special
                            ? BedrockNoiseMath.sub(yStart, BedrockNoiseMath.i2f(BedrockNoiseMath.satCast(yStart)))
                            : BedrockNoiseMath.sub(t, BedrockNoiseMath.mul(
                                    BedrockNoiseMath.floor(BedrockNoiseMath.div(t, scale[1])), scale[1]));
                    final int a = BedrockNoiseMath.iadd(this.perm[x], y);
                    final int b = BedrockNoiseMath.iadd(this.perm[BedrockNoiseMath.iadd(x, 1)], y);
                    rowsMeta.add(new float[] {BedrockNoiseMath.i2f(y), BedrockImprovedNoise.fade(t), special ? 1.0f : 0.0f, gy,
                            BedrockNoiseMath.i2f(this.hash(a)), BedrockNoiseMath.i2f(this.hash(b)),
                            BedrockNoiseMath.i2f(this.hash(BedrockNoiseMath.iadd(a, 1))),
                            BedrockNoiseMath.i2f(this.hash(BedrockNoiseMath.iadd(b, 1)))});
                }
                for (int k = 0; k < K_GRID_COLUMNS; k++) {
                    final float fz = gridZ != null
                            ? BedrockNoiseMath.add(BedrockNoiseMath.mul(gridZ[k], scale[2]), this.origin[2])
                            : BedrockNoiseMath.add(BedrockNoiseMath.mul(
                                    BedrockNoiseMath.add(BedrockNoiseMath.i2f(k), position[2]), scale[2]), this.origin[2]);
                    final float floorZ = BedrockNoiseMath.floor(fz);
                    final int z = BedrockNoiseMath.satCast(floorZ) & 255;
                    final float w = BedrockNoiseMath.sub(fz, BedrockNoiseMath.remainderFloor(floorZ));
                    final float fadeW = BedrockImprovedNoise.fade(w);
                    for (final float[] row : rowsMeta) {
                        final boolean special = row[2] != 0.0f;
                        final int rowY = BedrockNoiseMath.f2i(row[0]);
                        if (special || rowY != cachedY) {
                            final float gy = row[3];
                            final int ha = BedrockNoiseMath.f2i(row[4]);
                            final int hb = BedrockNoiseMath.f2i(row[5]);
                            final int ha1 = BedrockNoiseMath.f2i(row[6]);
                            final int hb1 = BedrockNoiseMath.f2i(row[7]);
                            final int haZ = BedrockNoiseMath.iadd(ha, z);
                            final int hbZ = BedrockNoiseMath.iadd(hb, z);
                            final int ha1Z = BedrockNoiseMath.iadd(ha1, z);
                            final int hb1Z = BedrockNoiseMath.iadd(hb1, z);
                            final float uMinus1 = BedrockNoiseMath.sub(u, 1.0f);
                            final float gyMinus1 = BedrockNoiseMath.sub(gy, 1.0f);
                            final float wMinus1 = BedrockNoiseMath.sub(w, 1.0f);
                            cache[0] = BedrockImprovedNoise.lerp(fu,
                                    BedrockImprovedNoise.gradient(this.hash(haZ), u, gy, w),
                                    BedrockImprovedNoise.gradient(this.hash(hbZ), uMinus1, gy, w));
                            cache[1] = BedrockImprovedNoise.lerp(fu,
                                    BedrockImprovedNoise.gradient(this.hash(ha1Z), u, gyMinus1, w),
                                    BedrockImprovedNoise.gradient(this.hash(hb1Z), uMinus1, gyMinus1, w));
                            cache[2] = BedrockImprovedNoise.lerp(fu,
                                    BedrockImprovedNoise.gradient(this.hash(BedrockNoiseMath.iadd(haZ, 1)), u, gy, wMinus1),
                                    BedrockImprovedNoise.gradient(this.hash(BedrockNoiseMath.iadd(hbZ, 1)), uMinus1, gy, wMinus1));
                            cache[3] = BedrockImprovedNoise.lerp(fu,
                                    BedrockImprovedNoise.gradient(this.hash(BedrockNoiseMath.iadd(ha1Z, 1)), u, gyMinus1, wMinus1),
                                    BedrockImprovedNoise.gradient(this.hash(BedrockNoiseMath.iadd(hb1Z, 1)), uMinus1, gyMinus1, wMinus1));
                            cachedY = rowY;
                        }
                        final float v0 = BedrockImprovedNoise.lerp(row[1], cache[0], cache[1]);
                        final float v1 = BedrockImprovedNoise.lerp(row[1], cache[2], cache[3]);
                        out[index] = BedrockNoiseMath.add(out[index], BedrockNoiseMath.mul(BedrockImprovedNoise.lerp(fadeW, v0, v1), inverse));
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
            level.readArea(frequency, out, position, new float[] {
                    BedrockNoiseMath.mul(scale[0], frequency),
                    BedrockNoiseMath.mul(scale[1], frequency),
                    BedrockNoiseMath.mul(scale[2], frequency)}, gridLevels, gridX, gridY, gridZ, yStartCoord);
            frequency = BedrockNoiseMath.mul(frequency, 0.5f);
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
        final int size = BedrockNoiseMath.imul(BedrockNoiseMath.imul(K_GRID_COLUMNS, K_GRID_COLUMNS), gridLevels);
        buffers.minLimit = new float[size];
        buffers.maxLimit = new float[size];
        buffers.main = new float[size];
        final float limit = 684.412f;
        accumulate(this.minLimit, buffers.minLimit, position, new float[] {limit, limit, limit}, gridLevels, gridX, gridY, gridZ, yStartCoord);
        accumulate(this.maxLimit, buffers.maxLimit, position, new float[] {limit, limit, limit}, gridLevels, gridX, gridY, gridZ, yStartCoord);
        accumulate(this.main, buffers.main, position, new float[] {8.55515f, 4.277575f, 8.55515f}, gridLevels, gridX, gridY, gridZ, yStartCoord);
    }
}
