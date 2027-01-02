package net.MinecraftTools.terrain.pipeline.bedrockgen.the_end;

import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.ChunkKey;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockBlocks;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNoiseMath;

/**
 * 🔧 Perlite 逐位转译：levelgen/end/EndBackend（基岩版末地生成后端）。
 *
 * <p>Generate：Islands(cx, cz, cx+1, cz+1) → Density.Fill → 密度 &gt; 0 写 end_stone → 群系
 * BiomeOf（主岛半径 64 chunk → the_end；否则 (Height(chunk*2+1) - 8)/128：&gt;0.25 highlands、
 * ≥-0.0625 midlands、&lt;-0.21875 small_end_islands、否则 end_barrens）。末地 128 高（y 0..127），
 * 群系按 chunk 单一（整列恒同）。
 */
public final class EndBackend {
    public static final int K_TERRAIN_HEIGHT = 128;

    public static final int BIOME_CENTER = 0;
    public static final int BIOME_HIGHLANDS = 1;
    public static final int BIOME_MIDLANDS = 2;
    public static final int BIOME_ISLANDS = 3;
    public static final int BIOME_BARRENS = 4;
    /** 生成器群系索引 → Minecraft 群系路径名。 */
    public static final String[] BIOME_NAMES = {
            "the_end", "end_highlands", "end_midlands", "small_end_islands", "end_barrens"
    };

    private final long seed;
    private final EndDensity.Density density;
    private final int endStone;

    public EndBackend(final long seed) {
        this.seed = seed;
        this.density = new EndDensity.Density(seed);
        this.endStone = BedrockBlocks.id("end_stone");
    }

    public long seed() {
        return this.seed;
    }

    public int endStone() {
        return this.endStone;
    }

    public EndDensity.Density density() {
        return this.density;
    }

    // 🔧 2027-01-02：列缓存（decorate 的 5x5 region 跨 chunk 复用；只读——decorate 写 out 副本）
    private final Map<ChunkKey, EndGen.Column> columns = new ConcurrentHashMap<>();
    private static final int COLUMN_CACHE_LIMIT = 512;

    public EndGen.Column column(final long chunkX, final long chunkZ) {
        final ChunkKey key = new ChunkKey(chunkX, chunkZ);
        EndGen.Column col = this.columns.get(key);
        if (col == null) {
            final Generated g = this.generate(chunkX, chunkZ);
            col = new EndGen.Column(g.blocks());
            Arrays.fill(col.biomes, g.biome());
            if (this.columns.size() > COLUMN_CACHE_LIMIT) {
                this.columns.clear();
            }
            this.columns.put(key, col);
        }
        return col;
    }

    /** 一个 chunk 的生成结果：blocks 布局 (x*16 + z)*128 + y；biome 为 BIOME_* 索引。 */
    public record Generated(int[] blocks, int biome) {
    }

    public Generated generate(final long chunkX, final long chunkZ) {
        final EndDensity.IslandField field = this.density.islands(chunkX, chunkZ, chunkX + 1, chunkZ + 1);
        final float[] densities = new float[16 * 16 * K_TERRAIN_HEIGHT];
        this.density.fill(chunkX, chunkZ, field, densities);
        final int[] blocks = new int[16 * 16 * K_TERRAIN_HEIGHT];
        for (int i = 0; i < blocks.length; i++) {
            blocks[i] = densities[i] > 0.0f ? this.endStone : 0;
        }
        return new Generated(blocks, this.biomeOf(chunkX, chunkZ, field));
    }

    public int biomeOf(final long chunkX, final long chunkZ) {
        return this.biomeOf(chunkX, chunkZ, this.density.islands(chunkX, chunkZ, chunkX + 1, chunkZ + 1));
    }

    private int biomeOf(final long chunkX, final long chunkZ, final EndDensity.IslandField field) {
        final long x = chunkX;
        final long z = chunkZ;
        if (x * x + z * z <= 4096L) {
            return BIOME_CENTER;
        }
        final float height = BedrockNoiseMath.div(BedrockNoiseMath.sub(
                field.height(BedrockNoiseMath.ladd(BedrockNoiseMath.lmul(chunkX, 2L), 1L),
                        BedrockNoiseMath.ladd(BedrockNoiseMath.lmul(chunkZ, 2L), 1L)), 8.0f), 128.0f);
        return height > 0.25f ? BIOME_HIGHLANDS
                : height >= -0.0625f ? BIOME_MIDLANDS
                : height < -0.21875f ? BIOME_ISLANDS
                : BIOME_BARRENS;
    }
}
