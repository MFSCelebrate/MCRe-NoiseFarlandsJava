package net.MinecraftTools.terrain.pipeline.bedrockgen.nether;

import java.util.ArrayList;
import java.util.List;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.BedrockReposition;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockLegacyOctave;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNoiseMath;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;

/**
 * 🔧 Perlite 逐位转译：levelgen/nether/NetherNoise 的 Climate（基岩版下界群系：温度/湿度两场 +
 * 五站点最近邻）。
 *
 * <p>逐位要点（照抄 Perlite）：
 * <ul>
 * <li>2 个场（温度、湿度）各 4 个 LegacyOctave，种子 MersenneTwister(seed + i)</li>
 * <li>频率 (low ? 1 : 2) * (j &gt;= 2 ? 1.0181268 : 1) / 512；权重 low 2/3、否则 1/3；累加后 ×1.1111111</li>
 * <li>量化 ×10000 clamp ±2e9（int32 截断）；站点 Wastes(0,0,0)、CrimsonForest(4000,0,0)、
 *     SoulSandValley(0,-5000,0)、BasaltDeltas(-5000,0,1750)、WarpedForest(0,5000,3750)；
 *     距离 dt²+dh²+offset²，平局保前一个（nearest 跨 quart 延续）</li>
 * <li>每 chunk 4x4 quart（16 个），高度上恒同</li>
 * </ul>
 */
public final class NetherClimate {
    public enum Biome {
        WASTES, SOUL_SAND_VALLEY, CRIMSON_FOREST, WARPED_FOREST, BASALT_DELTAS
    }

    /** 生成器群系枚举 → Minecraft 群系路径名（顺序与 Biome 枚举一致）。 */
    public static final String[] BIOME_NAMES = {
            "nether_wastes", "soul_sand_valley", "crimson_forest", "warped_forest", "basalt_deltas"
    };

    private NetherClimate() {
    }

    public static final class BiomeGrid {
        public final Biome[] quarts = new Biome[16];

        public Biome at(final int x, final int z) {
            return this.quarts[((x & 15) >> 2) * 4 + ((z & 15) >> 2)];
        }
    }

    public static final class Climate {
        private final List<List<BedrockLegacyOctave>> fields = new ArrayList<>(2);

        public Climate(final long seed) {
            for (int i = 0; i < 2; i++) {
                final BedrockMersenneTwister random = new BedrockMersenneTwister(
                        BedrockNoiseMath.iadd((int) seed, i));
                final List<BedrockLegacyOctave> field = new ArrayList<>(4);
                for (int octave = 0; octave < 4; octave++) {
                    field.add(new BedrockLegacyOctave(random));
                }
                this.fields.add(field);
            }
        }

        /** 温度、湿度（🔧 偏移缩放：采样坐标过 BedrockReposition 主变换，恒等时走原 (float)x 表达式）。 */
        private float[] at(final long x, final long z) {
            final float fx;
            final float fz;
            if (BedrockReposition.hasMainTransform()) {
                fx = BedrockReposition.blockX(x);
                fz = BedrockReposition.blockZ(z);
            } else {
                fx = (float) x;
                fz = (float) z;
            }
            final float[] result = new float[2];
            for (int i = 0; i < this.fields.size(); i++) {
                final List<BedrockLegacyOctave> field = this.fields.get(i);
                for (int j = 0; j < field.size(); j++) {
                    final boolean low = (j & 1) != 0;
                    final float frequency = BedrockNoiseMath.div(BedrockNoiseMath.mul(
                            low ? 1.0f : 2.0f, j >= 2 ? 1.0181268f : 1.0f), 512.0f);
                    result[i] = BedrockNoiseMath.add(result[i], BedrockNoiseMath.mul(
                            field.get(j).sample(BedrockNoiseMath.mul(fx, frequency), 0.0f,
                                    BedrockNoiseMath.mul(fz, frequency)),
                            low ? 2.0f / 3.0f : 1.0f / 3.0f));
                }
                result[i] = BedrockNoiseMath.mul(result[i], 1.1111111f);
            }
            return result;
        }

        public BiomeGrid biomes(final long chunkX, final long chunkZ) {
            final BiomeGrid grid = new BiomeGrid();
            Site nearest = null;
            // Equal distances keep the previous site, so the search starts from it.
            for (int qx = 0; qx < 4; qx++) {
                for (int qz = 0; qz < 4; qz++) {
                    final float[] climate = this.at(chunkX * 16L + qx * 4L, chunkZ * 16L + qz * 4L);
                    final long temperature = quantize(climate[0]);
                    final long humidity = quantize(climate[1]);
                    long best = nearest != null ? distance(nearest, temperature, humidity) : Long.MAX_VALUE;
                    for (final Site s : SITES) {
                        final long d = distance(s, temperature, humidity);
                        if (d < best) {
                            best = d;
                            nearest = s;
                        }
                    }
                    grid.quarts[qx * 4 + qz] = nearest.biome;
                }
            }
            return grid;
        }
    }

    private record Site(int temperature, int humidity, int offset, Biome biome) {
    }

    private static final Site[] SITES = {
            new Site(0, 0, 0, Biome.WASTES),
            new Site(4000, 0, 0, Biome.CRIMSON_FOREST),
            new Site(0, -5000, 0, Biome.SOUL_SAND_VALLEY),
            new Site(-5000, 0, 1750, Biome.BASALT_DELTAS),
            new Site(0, 5000, 3750, Biome.WARPED_FOREST)
    };

    private static long quantize(final float v) {
        return (long) BedrockNoiseMath.f2i(clamp(BedrockNoiseMath.mul(v, 10000.0f), -2.0e9f, 2.0e9f));
    }

    private static long distance(final Site s, final long temperature, final long humidity) {
        final long dt = BedrockNoiseMath.lsub(temperature, s.temperature);
        final long dh = BedrockNoiseMath.lsub(humidity, s.humidity);
        return BedrockNoiseMath.ladd(BedrockNoiseMath.ladd(
                BedrockNoiseMath.lmul(dt, dt), BedrockNoiseMath.lmul(dh, dh)),
                BedrockNoiseMath.lmul(s.offset, (long) s.offset));
    }

    private static float clamp(final float v, final float lo, final float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
