package net.MinecraftTools.terrain.pipeline;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.ChunkKey;
import net.MinecraftTools.terrain.pipeline.bedrockgen.the_end.EndBackend;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;

/**
 * 🔧 MCRe：末地管线 fillBiomes 的 BiomeResolver——按 chunk 查 {@link EndBackend#biomeOf} 的单一群系
 * （高度恒同），群系名 → MCRe Holder（从 biomeSource.possibleBiomes() 按路径名匹配）。
 */
public final class BedrockEndBiomeResolver implements BiomeResolver {
    private static final int CACHE_LIMIT = 512;

    private final EndBackend backend;
    private final Set<Holder<Biome>> possibleBiomes;
    private final Map<ChunkKey, Integer> biomes = new ConcurrentHashMap<>();
    private final Map<String, Holder<Biome>> byName = new ConcurrentHashMap<>();

    public BedrockEndBiomeResolver(final EndBackend backend, final BiomeSource source) {
        this.backend = backend;
        this.possibleBiomes = source.possibleBiomes();
    }

    @Override
    public Holder<Biome> getNoiseBiome(final long quartX, final long quartY, final long quartZ,
                                       final Climate.Sampler sampler) {
        final long cx = quartX >> 2;
        final long cz = quartZ >> 2;
        final ChunkKey key = new ChunkKey(cx, cz);
        Integer biome = this.biomes.get(key);
        if (biome == null) {
            biome = this.backend.biomeOf(cx, cz);
            if (this.biomes.size() > CACHE_LIMIT) {
                this.biomes.clear();
            }
            this.biomes.put(key, biome);
        }
        final String name = EndBackend.BIOME_NAMES[biome];
        return this.byName.computeIfAbsent(name, this::lookup);
    }

    private Holder<Biome> lookup(final String name) {
        for (final Holder<Biome> h : this.possibleBiomes) {
            final var key = h.unwrapKey();
            if (key.isPresent() && key.get().identifier().getPath().equals(name)) {
                return h;
            }
        }
        return this.possibleBiomes.iterator().next();
    }
}
