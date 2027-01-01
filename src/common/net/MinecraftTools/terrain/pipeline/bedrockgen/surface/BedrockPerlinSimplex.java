package net.MinecraftTools.terrain.pipeline.bedrockgen.surface;

import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockXoroshiro;

import java.util.ArrayList;
import java.util.List;

/**
 * 🔧 Perlite 逐位转译：bedrock/Surface.hpp 的 PerlinSimplex（simplex 八度层叠）。
 *
 * <p>Sum2d/Sum3d：每层 Sample 除以 frequency（先乘 frequency 进采样、再除回）；Region：
 * 16x16 网格，AddRegion(buffer, chunkX*16, chunkZ*16, frequency * scale, 0.55f / frequency)。
 */
public final class BedrockPerlinSimplex {
    private final List<BedrockSurfaceSimplex> levels = new ArrayList<>();

    public BedrockPerlinSimplex(final BedrockMersenneTwister random, final int levels, final boolean newOrder) {
        for (int i = 0; i < levels; i++) {
            this.levels.add(new BedrockSurfaceSimplex(random, newOrder));
        }
    }

    public BedrockPerlinSimplex(final BedrockXoroshiro random, final int levels, final boolean newOrder) {
        for (int i = 0; i < levels; i++) {
            this.levels.add(new BedrockSurfaceSimplex(random, newOrder));
        }
    }

    public float sum2d(final float x, final float z) {
        float sum = 0.0f;
        float frequency = 1.0f;
        for (final BedrockSurfaceSimplex l : this.levels) {
            sum += l.sample2d(frequency * x, frequency * z) / frequency;
            frequency *= 0.5f;
        }
        return sum;
    }

    public float sum3d(final float x, final float y, final float z) {
        float sum = 0.0f;
        float frequency = 1.0f;
        for (final BedrockSurfaceSimplex l : this.levels) {
            sum += l.sample3d(x * frequency, y * frequency, z * frequency) / frequency;
            frequency *= 0.5f;
        }
        return sum;
    }

    public float[] region(final long chunkX, final long chunkZ) {
        return this.region(chunkX, chunkZ, 0.125f);
    }

    public float[] region(final long chunkX, final long chunkZ, final float scale) {
        final float[] buffer = new float[256];
        float frequency = 1.0f;
        for (final BedrockSurfaceSimplex l : this.levels) {
            // 🔧 MCRe：传方块坐标（addRegion 内部按 surface 变换取采样坐标；恒等时 = (float)(chunkX*16) 原表达式）
            l.addRegion(buffer, chunkX * 16L, chunkZ * 16L, frequency * scale, 0.55f / frequency);
            frequency *= 0.5f;
        }
        return buffer;
    }
}
