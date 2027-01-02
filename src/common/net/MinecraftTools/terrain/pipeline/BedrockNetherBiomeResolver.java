package net.MinecraftTools.terrain.pipeline;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.MinecraftTools.terrain.pipeline.bedrockgen.nether.NetherBackend;
import net.MinecraftTools.terrain.pipeline.bedrockgen.nether.NetherClimate;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.ChunkKey;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;

/**
 * 🔧 MCRe：下界管线 fillBiomes 的 BiomeResolver——按 quart 查 {@link NetherBackend#biomeAt} 的
 * 4x4 quart 群系（高度恒同），网络群系名 → MCRe Holder（从 biomeSource.possibleBiomes() 按路径名匹配）。
 */
public final class BedrockNetherBiomeResolver implements BiomeResolver {
    private static final int CACHE_LIMIT = 512;

    private final NetherBackend backend;
    private final Set<Holder<Biome>> possibleBiomes;
    private final Map<ChunkKey, NetherClimate.BiomeGrid> grids = new ConcurrentHashMap<>();
    private final Map<String, Holder<Biome>> byName = new ConcurrentHashMap<>();

    public BedrockNetherBiomeResolver(final NetherBackend backend, final BiomeSource source) {
        this.backend = backend;
        this.possibleBiomes = source.possibleBiomes();
    }

    @Override
    public Holder<Biome> getNoiseBiome(final long quartX, final long quartY, final long quartZ,
                                       final Climate.Sampler sampler) {
        final long cx = quartX >> 2;
        final long cz = quartZ >> 2;
        NetherClimate.BiomeGrid grid = this.grids.get(new ChunkKey(cx, cz));
        if (grid == null) {
            grid = this.backend.climate().biomes(cx, cz);
            if (this.grids.size() > CACHE_LIMIT) {
                this.grids.clear();
            }
            this.grids.put(new ChunkKey(cx, cz), grid);
        }
        final NetherClimate.Biome biome = grid.at((int) (quartX & 3L) * 4, (int) (quartZ & 3L) * 4);
        final String name = NetherClimate.BIOME_NAMES[biome.ordinal()];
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
