package net.MinecraftTools.terrain.pipeline;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.ChunkKey;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockBiomeTable;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockBiomeVolume;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockOverworldBackend;

/**
 * 🔧 阶段 5：fillBiomes 接管的 BiomeResolver——按 quart 坐标查 Perlite 的 BiomeVolume
 * （chunk = quart >> 2；方块坐标 = (quart & 3) * 4, quartY * 4），网络 id → 名字 → MCRe Holder。
 *
 * <p>宽坐标：quart long → (int) 截断（Bedrock int 域 wrap 语义）。Holder 从 biomeSource.possibleBiomes()
 * 按名字匹配（路径名 = Perlite 的 biome 名）。
 */
public final class BedrockBiomeResolver implements BiomeResolver {
    private final BedrockOverworldBackend backend;
    private final Set<Holder<Biome>> possibleBiomes;
    private final Map<ChunkKey, BedrockBiomeVolume> volumes = new ConcurrentHashMap<>();
    private final Map<String, Holder<Biome>> byName = new ConcurrentHashMap<>();

    public BedrockBiomeResolver(final BedrockOverworldBackend backend, final BiomeSource source) {
        this.backend = backend;
        this.possibleBiomes = source.possibleBiomes();
    }

    @Override
    public Holder<Biome> getNoiseBiome(final long quartX, final long quartY, final long quartZ, final Climate.Sampler sampler) {
        final long cx = quartX >> 2;
        final long cz = quartZ >> 2;
        final ChunkKey key = new ChunkKey(cx, cz);
        final BedrockBiomeVolume volume = this.volumes.computeIfAbsent(key, k -> this.backend.biomes(cx, cz));
        final int x = (int) (quartX & 3L) * 4;
        final int y = (int) (quartY * 4L);
        final int z = (int) (quartZ & 3L) * 4;
        final int netId = volume.idAt(x, y, z);
        final int idx = BedrockBiomeTable.byId(netId);
        final String name = idx >= 0 ? BedrockBiomeTable.name(idx) : "plains";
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
