package net.MinecraftTools.terrain.pipeline.bedrockgen.the_end;

import java.util.ArrayList;
import java.util.List;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.BedrockReposition;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockImprovedNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockLegacyOctave;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNoiseMath;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface.BedrockSurfaceSimplex;

/**
 * 🔧 Perlite 逐位转译：levelgen/end/EndDensity（基岩版末地地形密度：16+16+8 LegacyOctave 栈 +
 * 岛屿高度场，3x3x33 网格插值到 16x16x128）。
 *
 * <p>逐位要点（照抄 Perlite）：
 * <ul>
 * <li>构造：同一 MersenneTwister(seed 低 32 位) 流顺序 16 minimum → 16 maximum → 8 blend →
 *     SurfaceSimplex islands（newOrder = false，轴反序）</li>
 * <li>Corners：网格 3x3x33（x/z 8 格、y 4 格），horizontal 1368.824、vertical 684.412，frequency 从
 *     1.0 每层 ×0.5；blend 用 horizontal/80 与 vertical/160</li>
 * <li>d = lerp(clamp((main/10+1)*0.5,0,1), low/512, high/512) + island - 8；y&gt;14 向 -3000 拉
 *     （(y-14)/64）、y&lt;8 向 -30 拉（(8-y)/7）</li>
 * <li>IslandField：扫描 ±12 chunk；主岛半径 64 chunk（wx²+wz²≤4096）跳过；外岛候选 =
 *     SurfaceSimplex.sample2d(x,z) &lt; -0.9；岛尺寸 = (|x|*3439 + |z|*147) % 13 + 9</li>
 * <li>Height(cellX,cellZ)：基础 clamp(100 - sqrt(x²+z²)*8, -100, 80)，12 chunk 内每岛取
 *     max(…, clamp(100 - sqrt(dx²+dz²)*size, -100, 80))</li>
 * </ul>
 *
 * <p>🔧 ARMv7 逐位一致计算：全部算术/转换走 {@link BedrockNoiseMath}（useDArchitectureMathCalculate = ARMv7 时
 * 委托 ARMv7_MathHelper 的 VFP / VCVT / 整数溢出路径与链条；关闭时原 Java 语义逐位不变）。
 */
public final class EndDensity {
    public static final int K_TERRAIN_HEIGHT = 128;
    private static final int K_GRID_WIDTH = 3;
    private static final int K_GRID_HEIGHT = 33;
    private static final int K_GRID_SIZE = K_GRID_WIDTH * K_GRID_WIDTH * K_GRID_HEIGHT;
    private static final int K_ISLAND_REACH = 12;

    private EndDensity() {
    }

    /** 方块坐标（8 格 cell 坐标）上方的岛屿高度场（🔧 偏移缩放：坐标过 BedrockReposition 主变换）。 */
    public static final class IslandField {
        private final double[] islandX;
        private final double[] islandZ;
        private final float[] islandSize;

        IslandField(final BedrockSurfaceSimplex noise, final long minChunkX, final long minChunkZ,
                    final long maxChunkX, final long maxChunkZ) {
            final boolean reposition = BedrockReposition.hasMainTransform();
            final List<Double> xs = new ArrayList<>();
            final List<Double> zs = new ArrayList<>();
            final List<Float> sizes = new ArrayList<>();
            for (long x = minChunkX - K_ISLAND_REACH; x <= maxChunkX + K_ISLAND_REACH; x++) {
                for (long z = minChunkZ - K_ISLAND_REACH; z <= maxChunkZ + K_ISLAND_REACH; z++) {
                    final double wx = reposition
                            ? BedrockNoiseMath.ddiv(BedrockNoiseMath.f2d(
                                    BedrockReposition.blockX(BedrockNoiseMath.lmul(x, 16L))), 16.0)
                            : BedrockNoiseMath.l2d(x);
                    final double wz = reposition
                            ? BedrockNoiseMath.ddiv(BedrockNoiseMath.f2d(
                                    BedrockReposition.blockZ(BedrockNoiseMath.lmul(z, 16L))), 16.0)
                            : BedrockNoiseMath.l2d(z);
                    final double radius2 = BedrockNoiseMath.dadd(
                            BedrockNoiseMath.dmul(wx, wx), BedrockNoiseMath.dmul(wz, wz));
                    if (radius2 <= 4096.0
                            || noise.sample2d(BedrockNoiseMath.d2f(wx), BedrockNoiseMath.d2f(wz)) >= -0.9f) {
                        continue;
                    }
                    xs.add(wx);
                    zs.add(wz);
                    final double span = BedrockNoiseMath.dadd(
                            BedrockNoiseMath.dmul(BedrockNoiseMath.dabs(wx), 3439.0),
                            BedrockNoiseMath.dmul(BedrockNoiseMath.dabs(wz), 147.0));
                    sizes.add(BedrockNoiseMath.d2f(BedrockNoiseMath.dadd(span % 13.0, 9.0)));
                }
            }
            this.islandX = new double[xs.size()];
            this.islandZ = new double[zs.size()];
            this.islandSize = new float[sizes.size()];
            for (int i = 0; i < xs.size(); i++) {
                this.islandX[i] = xs.get(i);
                this.islandZ[i] = zs.get(i);
                this.islandSize[i] = sizes.get(i);
            }
        }

        public float height(final long cellX, final long cellZ) {
            final boolean reposition = BedrockReposition.hasMainTransform();
            final double cx = reposition
                    ? BedrockNoiseMath.ddiv(BedrockNoiseMath.f2d(
                            BedrockReposition.blockX(BedrockNoiseMath.lmul(cellX, 8L))), 8.0)
                    : BedrockNoiseMath.l2d(cellX);
            final double cz = reposition
                    ? BedrockNoiseMath.ddiv(BedrockNoiseMath.f2d(
                            BedrockReposition.blockZ(BedrockNoiseMath.lmul(cellZ, 8L))), 8.0)
                    : BedrockNoiseMath.l2d(cellZ);
            final long chunkX = (long) BedrockNoiseMath.dfloor(BedrockNoiseMath.ddiv(cx, 2.0));
            final long chunkZ = (long) BedrockNoiseMath.dfloor(BedrockNoiseMath.ddiv(cz, 2.0));
            final float x = BedrockNoiseMath.d2f(cx);
            final float z = BedrockNoiseMath.d2f(cz);
            float result = clamp(BedrockNoiseMath.sub(100.0f, BedrockNoiseMath.mul(
                    BedrockNoiseMath.sqrt(BedrockNoiseMath.add(
                            BedrockNoiseMath.mul(x, x), BedrockNoiseMath.mul(z, z))), 8.0f)), -100.0f, 80.0f);
            for (int i = 0; i < this.islandX.length; i++) {
                if (Math.abs(this.islandX[i] - chunkX) > K_ISLAND_REACH
                        || Math.abs(this.islandZ[i] - chunkZ) > K_ISLAND_REACH) {
                    continue;
                }
                final float dx = BedrockNoiseMath.d2f(BedrockNoiseMath.dsub(cx,
                        BedrockNoiseMath.dmul(this.islandX[i], 2.0)));
                final float dz = BedrockNoiseMath.d2f(BedrockNoiseMath.dsub(cz,
                        BedrockNoiseMath.dmul(this.islandZ[i], 2.0)));
                result = Math.max(result, clamp(BedrockNoiseMath.sub(100.0f, BedrockNoiseMath.mul(
                        BedrockNoiseMath.sqrt(BedrockNoiseMath.add(
                                BedrockNoiseMath.mul(dx, dx), BedrockNoiseMath.mul(dz, dz))),
                        this.islandSize[i])), -100.0f, 80.0f));
            }
            return result;
        }
    }

    /** 末地地形密度（16x16x128，正值 = end_stone）。 */
    public static final class Density {
        private final List<BedrockLegacyOctave> minimum = new ArrayList<>(16);
        private final List<BedrockLegacyOctave> maximum = new ArrayList<>(16);
        private final List<BedrockLegacyOctave> blend = new ArrayList<>(8);
        private final BedrockSurfaceSimplex islands;

        public Density(final long seed) {
            final BedrockMersenneTwister random = new BedrockMersenneTwister((int) seed);
            for (int i = 0; i < 16; i++) {
                this.minimum.add(new BedrockLegacyOctave(random));
            }
            for (int i = 0; i < 16; i++) {
                this.maximum.add(new BedrockLegacyOctave(random));
            }
            for (int i = 0; i < 8; i++) {
                this.blend.add(new BedrockLegacyOctave(random));
            }
            this.islands = new BedrockSurfaceSimplex(random, false);
        }

        public IslandField islands(final long minChunkX, final long minChunkZ, final long maxChunkX,
                                   final long maxChunkZ) {
            return new IslandField(this.islands, minChunkX, minChunkZ, maxChunkX, maxChunkZ);
        }

        private float[] corners(final long cx, final long cz, final IslandField field) {
            final float[] low = new float[K_GRID_SIZE];
            final float[] high = new float[K_GRID_SIZE];
            final float[] main = new float[K_GRID_SIZE];
            final float horizontal = 1368.824f;
            final float vertical = 684.412f;
            final float horizontalBlend = BedrockNoiseMath.div(horizontal, 80.0f);
            final float verticalBlend = BedrockNoiseMath.div(vertical, 160.0f);
            float frequency = 1.0f;
            for (int i = 0; i < this.minimum.size(); i++, frequency = BedrockNoiseMath.mul(frequency, 0.5f)) {
                this.minimum.get(i).add(low, K_GRID_WIDTH, K_GRID_HEIGHT, cx, cz, horizontal, vertical, frequency, 8.0f);
                this.maximum.get(i).add(high, K_GRID_WIDTH, K_GRID_HEIGHT, cx, cz, horizontal, vertical, frequency, 8.0f);
                if (i < this.blend.size()) {
                    this.blend.get(i).add(main, K_GRID_WIDTH, K_GRID_HEIGHT, cx, cz, horizontalBlend,
                            verticalBlend, frequency, 8.0f);
                }
            }
            for (int x = 0; x < K_GRID_WIDTH; x++) {
                for (int z = 0; z < K_GRID_WIDTH; z++) {
                    final float island = field.height(
                            BedrockNoiseMath.ladd(BedrockNoiseMath.lmul(cx, 2L), BedrockNoiseMath.i2l(x)),
                            BedrockNoiseMath.ladd(BedrockNoiseMath.lmul(cz, 2L), BedrockNoiseMath.i2l(z)));
                    for (int y = 0; y < K_GRID_HEIGHT; y++) {
                        final int i = (x * K_GRID_WIDTH + z) * K_GRID_HEIGHT + y;
                        final float mix = clamp(BedrockNoiseMath.mul(BedrockNoiseMath.add(
                                BedrockNoiseMath.div(main[i], 10.0f), 1.0f), 0.5f), 0.0f, 1.0f);
                        float d = BedrockNoiseMath.sub(BedrockNoiseMath.add(
                                BedrockImprovedNoise.lerp(mix, BedrockNoiseMath.div(low[i], 512.0f),
                                        BedrockNoiseMath.div(high[i], 512.0f)), island), 8.0f);
                        if (y > 14) {
                            d = BedrockImprovedNoise.lerp(clamp(BedrockNoiseMath.div(
                                    BedrockNoiseMath.i2f(BedrockNoiseMath.isub(y, 14)), 64.0f),
                                    0.0f, 1.0f), d, -3000.0f);
                        }
                        if (y < 8) {
                            d = BedrockImprovedNoise.lerp(clamp(BedrockNoiseMath.div(
                                    BedrockNoiseMath.i2f(BedrockNoiseMath.isub(8, y)), 7.0f),
                                    0.0f, 1.0f), d, -30.0f);
                        }
                        low[i] = d;
                    }
                }
            }
            return low;
        }

        /** Fill：16x16x128，布局 (x*16 + z)*128 + y，正值 = end_stone。 */
        public void fill(final long cx, final long cz, final IslandField field, final float[] out) {
            final float[] grid = this.corners(cx, cz, field);
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    final int a = x / 8;
                    final int b = z / 8;
                    final float dx = BedrockNoiseMath.div(BedrockNoiseMath.i2f(x % 8), 8.0f);
                    final float dz = BedrockNoiseMath.div(BedrockNoiseMath.i2f(z % 8), 8.0f);
                    float below = plane(grid, a, b, dx, dz, 0);
                    for (int cell = 0; cell < K_GRID_HEIGHT - 1; cell++) {
                        final float above = plane(grid, a, b, dx, dz, cell + 1);
                        for (int y = 0; y < 4; y++) {
                            out[(x * 16 + z) * K_TERRAIN_HEIGHT + cell * 4 + y] =
                                    BedrockImprovedNoise.lerp(BedrockNoiseMath.div(
                                            BedrockNoiseMath.i2f(y), 4.0f), below, above);
                        }
                        below = above;
                    }
                }
            }
        }

        private static float plane(final float[] grid, final int a, final int b, final float dx, final float dz,
                                   final int t) {
            return BedrockImprovedNoise.lerp(dz,
                    BedrockImprovedNoise.lerp(dx, at(grid, a, b, t), at(grid, a + 1, b, t)),
                    BedrockImprovedNoise.lerp(dx, at(grid, a, b + 1, t), at(grid, a + 1, b + 1, t)));
        }

        private static float at(final float[] grid, final int x, final int z, final int y) {
            return grid[(x * K_GRID_WIDTH + z) * K_GRID_HEIGHT + y];
        }
    }

    private static float clamp(final float v, final float lo, final float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
