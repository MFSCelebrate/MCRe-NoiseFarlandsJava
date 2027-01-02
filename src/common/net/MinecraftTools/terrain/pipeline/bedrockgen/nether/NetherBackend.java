package net.MinecraftTools.terrain.pipeline.bedrockgen.nether;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.ChunkKey;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockBlocks;
import net.MinecraftTools.terrain.pipeline.bedrockgen.structure.StructureGenerator;

/**
 * 🔧 Perlite 逐位转译：levelgen/nether/NetherBackend（基岩版下界生成后端）。
 *
 * <p>Generate：Density.Fill → 密度 &gt; 0 写 netherrack、否则 y&lt;32 写岩浆（其余空气）→
 * Climate.Biomes（4x4 quart 群系）→ Surface.Build（各群系材料 + 基岩层）。下界 128 高
 * （y 0..127），群系按 4x4 列组、高度恒同。
 */
public final class NetherBackend {
    public static final int K_HEIGHT = 128;

    private final long seed;
    private final NetherDensity.Density density;
    private final NetherClimate.Climate climate;
    private final NetherSurface surface;
    private final int netherrack;
    private final int lava;
    private final StructureGenerator structures;

    public NetherBackend(final long seed) {
        this.seed = seed;
        this.density = new NetherDensity.Density(seed);
        this.climate = new NetherClimate.Climate(seed);
        this.surface = new NetherSurface(seed);
        this.netherrack = BedrockBlocks.id("netherrack");
        this.lava = BedrockBlocks.id("lava");
        // 🔧 2027-01-02：下界结构（Perlite structure::StructureGenerator：传送门/堡垒/要塞/化石）
        final StructureGenerator.WorldProbe probe =
                new StructureGenerator.WorldProbe();
        probe.seed = seed;
        probe.dimension = StructureGenerator.K_NETHER;
        probe.minY = 0;
        probe.maxY = K_HEIGHT - 1;
        probe.surface = (x, z) -> 64;
        probe.ground = probe.surface;
        probe.biome = (x, y, z) -> NetherClimate.BIOME_NAMES[this.biomeAt(x, z).ordinal()];
        this.structures = StructureGenerator.nether(probe,
                new StructureGenerator.StructureKind(
                        "ruined_portal_nether", NetherStructures::buildRuinedPortal, false),
                new StructureGenerator.StructureKind(
                        "bastion_remnant", NetherStructures::buildBastion, false),
                new StructureGenerator.StructureKind(
                        "fortress", NetherStructures::buildFortress, false),
                new StructureGenerator.StructureKind(
                        "nether_fossil", NetherStructures::buildNetherFossil, false));
    }

    public StructureGenerator structures() {
        return this.structures;
    }

    public long seed() {
        return this.seed;
    }

    public NetherClimate.Climate climate() {
        return this.climate;
    }

    /** 装饰缓存（源 chunk → SourceBlocks；跨 chunk 并发安全，每 backend 一份）。 */
    private final java.util.Map<net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.ChunkKey, NetherView.SourceBlocks> sources =
            NetherScatteredFeatures.newSourceCache();

    public java.util.Map<net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.ChunkKey, NetherView.SourceBlocks> sources() {
        return this.sources;
    }

    public int netherrack() {
        return this.netherrack;
    }

    public int lava() {
        return this.lava;
    }

    /** 一个 chunk 的生成结果：blocks 布局 (x*16 + z)*128 + y；biomes 为 4x4 quart 群系。 */
    public record Generated(int[] blocks, NetherClimate.BiomeGrid biomes) {
    }

    public Generated generate(final long chunkX, final long chunkZ) {
        final float[] densities = new float[16 * 16 * K_HEIGHT];
        this.density.fill(chunkX, chunkZ, densities);
        final int[] blocks = new int[16 * 16 * K_HEIGHT];
        for (int i = 0; i < blocks.length; i++) {
            blocks[i] = densities[i] > 0.0f ? this.netherrack
                    : (i % K_HEIGHT) < NetherDensity.K_SEA_LEVEL ? this.lava : 0;
        }
        final NetherClimate.BiomeGrid biomes = this.climate.biomes(chunkX, chunkZ);
        this.surface.build(chunkX, chunkZ, biomes, blocks);
        return new Generated(blocks, biomes);
    }

    // 🔧 2027-01-02：列缓存（decorate 的 5x5 region 跨 chunk 复用；只读——decorate 写 out 副本）
    private final Map<ChunkKey, NetherView.Column> columns = new ConcurrentHashMap<>();
    private static final int COLUMN_CACHE_LIMIT = 512;

    public NetherView.Column column(final long chunkX, final long chunkZ) {
        final ChunkKey key = new ChunkKey(chunkX, chunkZ);
        NetherView.Column col = this.columns.get(key);
        if (col == null) {
            final Generated g = this.generate(chunkX, chunkZ);
            col = new NetherView.Column(g.blocks());
            for (int lx = 0; lx < 16; lx++) {
                for (int lz = 0; lz < 16; lz++) {
                    col.netBiomes[lx * 16 + lz] = NetherView.netBiomeId(g.biomes().at(lx, lz));
                }
            }
            if (this.columns.size() > COLUMN_CACHE_LIMIT) {
                this.columns.clear();
            }
            this.columns.put(key, col);
        }
        return col;
    }

    /** 方块坐标处的群系（对应 Perlite NetherBackend::BiomeAt）。 */
    public NetherClimate.Biome biomeAt(final long x, final long z) {
        return this.climate.biomes(x >> 4, z >> 4).at((int) (x & 15L), (int) (z & 15L));
    }
}
