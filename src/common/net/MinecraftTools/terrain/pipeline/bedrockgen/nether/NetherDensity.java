package net.MinecraftTools.terrain.pipeline.bedrockgen.nether;

import java.util.ArrayList;
import java.util.List;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockImprovedNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockLegacyOctave;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNoiseMath;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;

/**
 * 🔧 Perlite 逐位转译：levelgen/nether/NetherNoise（基岩版下界地形密度）。
 *
 * <p>逐位要点（照抄 Perlite）：
 * <ul>
 * <li>16 minimum + 16 maximum + 8 blend 个 LegacyOctave，同一条 MersenneTwister(seed 低 32 位) 流</li>
 * <li>网格 5x5x17（x/z 4 格、y 8 格），horizontal 684.412、vertical 2053.236，frequency 从 1.0
 *     每层 ×0.5；blend 用 horizontal/80 与 vertical/60</li>
 * <li>余弦剖面封顶封底：adjust = cos(y*pi*6/17)*2，边缘 4 层再减 (4-edge)³*10</li>
 * <li>d = lerp(clamp((main/10+1)*0.5,0,1), low/512, high/512) - profile；y&gt;13 向 -10 拉
 *     （(y-13)/3）</li>
 * <li>Fill：x/z 4 格一 cell（5 个角点 → 4 cell）、y 8 格一 cell（17 层 → 16 cell × 8 = 128）</li>
 * </ul>
 *
 * <p>🔧 ARMv7 逐位一致计算：全部算术/转换走 {@link BedrockNoiseMath}（useDArchitectureMathCalculate = ARMv7 时
 * 委托 ARMv7_MathHelper 的 VFP / VCVT / 整数溢出路径与链条；关闭时原 Java 语义逐位不变）。
 */
public final class NetherDensity {
    public static final int K_HEIGHT = 128;
    public static final int K_SEA_LEVEL = 32;
    private static final int K_GRID_WIDTH = 5;
    private static final int K_GRID_HEIGHT = 17;
    private static final int K_GRID_SIZE = K_GRID_WIDTH * K_GRID_WIDTH * K_GRID_HEIGHT;

    private NetherDensity() {
    }

    /** 下界地形密度（16x16x128，正值 = netherrack）。 */
    public static final class Density {
        private final List<BedrockLegacyOctave> minimum = new ArrayList<>(16);
        private final List<BedrockLegacyOctave> maximum = new ArrayList<>(16);
        private final List<BedrockLegacyOctave> blend = new ArrayList<>(8);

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
        }

        private float[] corners(final long cx, final long cz) {
            final float[] low = new float[K_GRID_SIZE];
            final float[] high = new float[K_GRID_SIZE];
            final float[] main = new float[K_GRID_SIZE];
            final float horizontal = 684.412f;
            final float vertical = 2053.236f;
            final float horizontalBlend = BedrockNoiseMath.div(horizontal, 80.0f);
            final float verticalBlend = BedrockNoiseMath.div(vertical, 60.0f);
            float frequency = 1.0f;
            for (int i = 0; i < this.minimum.size(); i++, frequency = BedrockNoiseMath.mul(frequency, 0.5f)) {
                this.minimum.get(i).add(low, K_GRID_WIDTH, K_GRID_HEIGHT, cx, cz, horizontal, vertical, frequency, 4.0f);
                this.maximum.get(i).add(high, K_GRID_WIDTH, K_GRID_HEIGHT, cx, cz, horizontal, vertical, frequency, 4.0f);
                if (i < this.blend.size()) {
                    this.blend.get(i).add(main, K_GRID_WIDTH, K_GRID_HEIGHT, cx, cz, horizontalBlend,
                            verticalBlend, frequency, 4.0f);
                }
            }
            // Closes the floor and the roof with a six-period cosine profile.
            final float[] profile = new float[K_GRID_HEIGHT];
            for (int y = 0; y < K_GRID_HEIGHT; y++) {
                float adjust = BedrockNoiseMath.mul((float) Math.cos(BedrockNoiseMath.div(
                        BedrockNoiseMath.mul(BedrockNoiseMath.mul(BedrockNoiseMath.i2f(y), (float) Math.PI), 6.0f),
                        17.0f)), 2.0f);
                final float edge = BedrockNoiseMath.i2f(Math.min(y, 16 - y));
                if (edge < 4.0f) {
                    final float e = BedrockNoiseMath.sub(4.0f, edge);
                    adjust = BedrockNoiseMath.sub(adjust, BedrockNoiseMath.mul(BedrockNoiseMath.mul(
                            BedrockNoiseMath.mul(e, e), e), 10.0f));
                }
                profile[y] = adjust;
            }
            for (int i = 0; i < low.length; i++) {
                final int y = i % K_GRID_HEIGHT;
                final float mix = clamp(BedrockNoiseMath.mul(BedrockNoiseMath.add(
                        BedrockNoiseMath.div(main[i], 10.0f), 1.0f), 0.5f), 0.0f, 1.0f);
                float d = BedrockNoiseMath.sub(BedrockImprovedNoise.lerp(mix,
                        BedrockNoiseMath.div(low[i], 512.0f), BedrockNoiseMath.div(high[i], 512.0f)), profile[y]);
                if (y > 13) {
                    d = BedrockImprovedNoise.lerp(BedrockNoiseMath.div(
                            BedrockNoiseMath.i2f(BedrockNoiseMath.isub(y, 13)), 3.0f), d, -10.0f);
                }
                low[i] = d;
            }
            return low;
        }

        /** Fill：16x16x128，布局 (x*16 + z)*128 + y，正值 = netherrack。 */
        public void fill(final long cx, final long cz, final float[] out) {
            final float[] grid = this.corners(cx, cz);
            for (int x = 0; x < 16; x++) {
                for (int z = 0; z < 16; z++) {
                    final int a = x / 4;
                    final int b = z / 4;
                    final float dx = BedrockNoiseMath.div(BedrockNoiseMath.i2f(x % 4), 4.0f);
                    final float dz = BedrockNoiseMath.div(BedrockNoiseMath.i2f(z % 4), 4.0f);
                    float below = plane(grid, a, b, dx, dz, 0);
                    for (int cell = 0; cell < K_GRID_HEIGHT - 1; cell++) {
                        final float above = plane(grid, a, b, dx, dz, cell + 1);
                        for (int y = 0; y < 8; y++) {
                            out[(x * 16 + z) * K_HEIGHT + cell * 8 + y] =
                                    BedrockImprovedNoise.lerp(BedrockNoiseMath.div(
                                            BedrockNoiseMath.i2f(y), 8.0f), below, above);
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
