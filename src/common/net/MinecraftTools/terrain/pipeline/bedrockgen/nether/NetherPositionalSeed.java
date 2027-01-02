package net.MinecraftTools.terrain.pipeline.bedrockgen.nether;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockLegacyRandom;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockSeeds;

/**
 * 🔧 Perlite 逐位转译：levelgen/nether/WastesNoise.hpp 的 PositionalSeed（命名噪声与方块位置的
 * 种子派生）。
 *
 * <p>Named(name)：FNV-1 变体 hash = hash * 31 + c（uint32），与 seed 异或后作 LegacyRandom 种子；
 * At(x,y,z)：BlockSeed(x,y,z) ^ seed。BlockSeed 走 x/z int32 语义（BedrockSeeds.blockSeed）。
 */
public final class NetherPositionalSeed {
    private final long seed;

    public NetherPositionalSeed(final BedrockLegacyRandom parent) {
        this.seed = parent.nextLong();
    }

    public long seed() {
        return this.seed;
    }

    public BedrockLegacyRandom named(final String name) {
        int hash = 0;
        for (int i = 0; i < name.length(); i++) {
            hash = hash * 31 + (name.charAt(i) & 0xFF);
        }
        return new BedrockLegacyRandom((long) hash ^ this.seed);
    }

    public BedrockLegacyRandom at(final int x, final int y, final int z) {
        return new BedrockLegacyRandom(BedrockSeeds.blockSeed(x, y, z) ^ this.seed);
    }
}
