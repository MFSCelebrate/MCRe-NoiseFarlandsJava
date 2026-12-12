package net.minecraft.world.level.biome;

import net.minecraft.core.Holder;

public interface BiomeResolver {
    /** 🔧 256bit 坐标链（宽化生成）：quart 坐标 long 化——2^33 格外群系不再冻结。 */
    Holder<Biome> getNoiseBiome(final long quartX, final long quartY, final long quartZ, final Climate.Sampler sampler);
}