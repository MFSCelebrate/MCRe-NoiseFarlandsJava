package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain;

import java.util.HashMap;
import java.util.Map;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.ChunkKey;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockAquiferSampler;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockCornerColumns;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockProtoChunk;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockSurfaceWindow;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockTerrainFill;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface.BedrockCarvers;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface.BedrockSurfacePass;

/**
 * 🔧 Perlite 逐位转译：bedrock/Overworld.cpp 的 OverworldBackend 主流程（Build 编排 + Biomes +
 * BiomeAt + FindSpawn + LocateBiome）。
 *
 * <p>构造顺序照抄 OverworldBackend：WorldFactory(seed)=Xoroshiro(seed).ForkPositional → terrain →
 * cornerNoises → aquiferNoises → fill → surface(seed) → carvers(LevelSeed32)。Build 顺序：
 * Biomes → Surfaces → Aquifer → NoiseChunk(Corners 四邻) → fill.Run → surface.Build → carvers.Carve。
 * Corners/Biomes/SurfaceTile 的 ChunkCache 在 Java 用 HashMap 缓存（同键同值，语义等价）。
 */
public final class BedrockOverworldBackend {
    /** 一个 chunk 的 Build 结果。 */
    public record Built(BedrockProtoChunk blocks, BedrockBiomeVolume biomes) {
    }

    public final long seed;
    public final BedrockXoroshiro.BedrockPositionalFactory random;
    public final BedrockTerrain terrain;
    public final BedrockCornerColumns.BufferNoises cornerNoises;
    public final BedrockAquiferSampler.AquiferNoises aquiferNoises;
    public final BedrockTerrainFill fill;
    public final BedrockSurfacePass surface;
    public final BedrockCarvers carvers;

    private final BedrockBiomeTree biomeTree = BedrockBiomeTree.overworld();
    private final Map<ChunkKey, BedrockCornerColumns.CornerColumns> cornersCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<ChunkKey, int[]> biomeSamplesCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<ChunkKey, int[]> surfaceTileCache = new java.util.concurrent.ConcurrentHashMap<>();

    public BedrockOverworldBackend(final long seed) {
        this.seed = seed;
        this.random = new BedrockXoroshiro(seed).forkPositional();
        this.terrain = new BedrockTerrain(this.random);
        this.cornerNoises = new BedrockCornerColumns.BufferNoises(this.random);
        this.aquiferNoises = new BedrockAquiferSampler.AquiferNoises(this.random);
        this.fill = new BedrockTerrainFill(this.random);
        this.surface = new BedrockSurfacePass(seed, this.random);
        this.carvers = new BedrockCarvers(BedrockSeedsHelper.levelSeed32(seed));
    }

    private static final class BedrockSeedsHelper {
        static int levelSeed32(final long seed) {
            return (int) seed;
        }
    }

    private static ChunkKey key(final long x, final long z) {
        return new ChunkKey(x, z);
    }

    private BedrockCornerColumns.CornerColumns corners(final long cx, final long cz) {
        return this.cornersCache.computeIfAbsent(key(cx, cz), k -> BedrockCornerColumns.makeCornerColumns(this.terrain, this.cornerNoises, cx, cz));
    }

    /** SamplesAt(x8, z8)：4x4 采样列（每 8 格，minY-8 起）。 */
    private int[] samplesAt(final long x8, final long z8) {
        return this.biomeSamplesCache.computeIfAbsent(key(x8, z8), k -> {
            final BedrockTerrain.DimensionDefinition def = this.terrain.definition();
            final int levels = BedrockBiomeVolume.sampleLevels(def.height);
            final int[] out = new int[levels];
            final BedrockTerrain.ClimateColumn column = this.terrain.column(x8 * BedrockBiomeVolume.K_SAMPLE_SPACING, z8 * BedrockBiomeVolume.K_SAMPLE_SPACING);
            BedrockBiomeTree.Nearest nearest = null;
            for (int i = 0; i < levels; i++) {
                final int y = def.minY + (i - 1) * BedrockBiomeVolume.K_SAMPLE_SPACING;
                nearest = this.biomeTree.find(column.point(y), nearest);
                out[i] = this.biomeTree.biomeId(nearest);
            }
            return out;
        });
    }

    /** Biomes(cx, cz)：4x4 采样列（cx*2-1+x）→ Resolve。 */
    public BedrockBiomeVolume biomes(final long cx, final long cz) {
        final BedrockTerrain.DimensionDefinition def = this.terrain.definition();
        final int levels = BedrockBiomeVolume.sampleLevels(def.height);
        final int[] samples = new int[BedrockBiomeVolume.K_SAMPLE_COLUMNS * BedrockBiomeVolume.K_SAMPLE_COLUMNS * levels];
        for (int x = 0; x < BedrockBiomeVolume.K_SAMPLE_COLUMNS; x++) {
            for (int z = 0; z < BedrockBiomeVolume.K_SAMPLE_COLUMNS; z++) {
                final int[] src = this.samplesAt(cx * 2 - 1 + x, cz * 2 - 1 + z);
                System.arraycopy(src, 0, samples, BedrockBiomeVolume.sampleIndex(x, z, 0, levels), levels);
            }
        }
        return BedrockBiomeVolume.resolve(samples, (int) this.seed, cx, cz, def.minY, def.height);
    }

    /** BiomeAt(x, y, z)：ResolvePoint + y 钳制 + 采样回调。 */
    public int biomeAt(final long x, final int y, final long z) {
        final BedrockTerrain.DimensionDefinition def = this.terrain.definition();
        final int yy = Math.max(def.minY, Math.min(y, def.top() - 1));
        return BedrockBiomeVolume.resolvePoint((int) this.seed, x, yy, z, (sx, sy, sz) -> {
            final int[] samples = this.samplesAt((int) (sx >> 3), (int) (sz >> 3));
            return samples[(sy - def.minY) / BedrockBiomeVolume.K_SAMPLE_SPACING + 1];
        });
    }

    /** SurfaceTile(cx, cz)：PreliminarySurface 的 4x4。 */
    private int[] surfaceTile(final long cx, final long cz) {
        return this.surfaceTileCache.computeIfAbsent(key(cx, cz), k -> {
            final int[] tile = new int[16];
            for (int x = 0; x < 4; x++) {
                for (int z = 0; z < 4; z++) {
                    tile[x * 4 + z] = this.terrain.preliminarySurface(cx * 4L + x, cz * 4L + z);
                }
            }
            return tile;
        });
    }

    private BedrockSurfaceWindow surfaces(final long cx, final long cz) {
        return new BedrockSurfaceWindow(cx, cz, this::surfaceTile);
    }

    // 🔧 性能：Build 结果 LRU 缓存（applyDecorate 的 5x5 区域相邻 chunk 共享——每 chunk 只新建 1 行/列）
    private final Map<ChunkKey, Built> buildCache = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int BUILD_CACHE_LIMIT = 256;

    /** Build：biomes → surfaces → aquifer → noise → fill → surface → carvers（带 LRU 缓存）。 */
    public Built build(final long cx, final long cz) {
        final ChunkKey cacheKey = key(cx, cz);
        final Built cached = this.buildCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        final BedrockTerrain.DimensionDefinition def = this.terrain.definition();
        final BedrockProtoChunk proto = new BedrockProtoChunk(cx, cz, def.minY, def.height);
        final BedrockBiomeVolume biomes = this.biomes(cx, cz);
        final BedrockSurfaceWindow heights = this.surfaces(cx, cz);
        final BedrockAquiferSampler aquifer = new BedrockAquiferSampler(this.aquiferNoises, this.terrain, heights, cx, cz);
        final BedrockCornerColumns.NoiseChunk noise = new BedrockCornerColumns.NoiseChunk(this.corners(cx, cz), this.corners(cx + 1, cz), this.corners(cx, cz + 1), this.corners(cx + 1, cz + 1));
        this.fill.run(this.terrain, noise, aquifer, proto);
        this.surface.build(this.terrain, proto, biomes, heights);
        this.carvers.carve(aquifer, proto);
        final Built built = new Built(proto, biomes);
        this.buildCache.put(cacheKey, built);
        if (this.buildCache.size() > BUILD_CACHE_LIMIT) {
            this.buildCache.clear();
        }
        return built;
    }

    /** FindSpawn：SpawnColumn → Build 该 chunk → 顶实心 + 1。 */
    public int[] findSpawn() {
        final int[] sc = BedrockSpawnColumn.spawnColumn(this.terrain);
        final int sx = sc[0];
        final int sz = sc[1];
        final Built built = this.build(sx >> 4, sz >> 4);
        final BedrockProtoChunk chunk = built.blocks();
        int top = chunk.minY + chunk.height - 1;
        while (top > chunk.minY && chunk.get(sx & 15, top, sz & 15) == 0) {
            top--;
        }
        return new int[] {sx, top + 1, sz};
    }

    /** LocateBiome：环形搜索（step=32，洞穴群系查 {-48,-32,-16,0,16,32,48} 高度）。 */
    public int[] locateBiome(final int biome, final int fromX, final int fromZ, final int radius) {
        if (biome < 0 || biome >= BedrockGeneratorBiomes.COUNT || radius < 0) {
            return null;
        }
        final int index = BedrockBiomeTable.byName(BedrockGeneratorBiomes.packName(biome));
        if (index < 0 || !BedrockBiomeTable.generated(index)) {
            return null;
        }
        final int id = BedrockBiomeTable.id(index);
        final String name = BedrockBiomeTable.name(index);
        final boolean cave = name.equals("lush_caves") || name.equals("dripstone_caves") || name.equals("deep_dark");
        final int step = 32;
        for (int r = 0; r <= radius / step; ++r) {
            final int reach = r * step;
            for (int i = -reach; i <= reach; i += step) {
                int[] hit = this.checkBiome(biome, id, cave, fromX + i, fromZ - reach);
                if (hit != null) {
                    return hit;
                }
                if (r != 0) {
                    hit = this.checkBiome(biome, id, cave, fromX + i, fromZ + reach);
                    if (hit != null) {
                        return hit;
                    }
                }
            }
            for (int i = step - reach; i < reach; i += step) {
                int[] hit = this.checkBiome(biome, id, cave, fromX - reach, fromZ + i);
                if (hit != null) {
                    return hit;
                }
                hit = this.checkBiome(biome, id, cave, fromX + reach, fromZ + i);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    private int[] checkBiome(final int biome, final int id, final boolean cave, final int px, final int pz) {
        if (!cave) {
            final int py = Math.max(this.groundAt(px, pz), BedrockTerrain.K_SEA_LEVEL);
            return this.biomeAt(px, py, pz) == id ? new int[] {px, py, pz} : null;
        }
        for (final int py : new int[] {-48, -32, -16, 0, 16, 32, 48}) {
            if (this.biomeAt(px, py, pz) == id) {
                return new int[] {px, py, pz};
            }
        }
        return null;
    }

    /** GroundAt：SurfaceTile 的高度（quart 反查；kSurfaceNotFound → 海平面；clamp minY+1..minY+height-1）。 */
    private int groundAt(final int x, final int z) {
        final int[] tile = this.surfaceTile(x >> 4, z >> 4);
        final int y = tile[((x & 15) >> 2) * 4 + ((z & 15) >> 2)];
        if (y == BedrockTerrain.K_SURFACE_NOT_FOUND) {
            return BedrockTerrain.K_SEA_LEVEL;
        }
        final BedrockTerrain.DimensionDefinition def = this.terrain.definition();
        return Math.max(def.minY + 1, Math.min(y + 1, def.minY + def.height - 1));
    }
}
