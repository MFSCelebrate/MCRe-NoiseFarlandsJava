package net.MinecraftTools.terrain.pipeline.bedrockgen.nether;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockBlocks;

/**
 * 🔧 Perlite 逐位转译：levelgen/nether/NetherView.hpp（下界装饰的视图、方块表、源 chunk 写入重放）。
 *
 * <p>逐位要点（照抄 Perlite）：
 * <ul>
 * <li>网络群系 id：Wastes 8、SoulSandValley 178、CrimsonForest 179、WarpedForest 180、BasaltDeltas 181</li>
 * <li>View：y 越界读 bedrock；本 chunk 读 out、周围 5x5 读 region、缺列回落 netherrack；Set 只写本
 *     chunk 且 y 1..126；Place 按 old 值匹配重放 SourceBlocks（9 槽，Slot=(dz+1)*3+dx+1）</li>
 * <li>SourceView：以源 chunk 视角记录 changes（key = Column*128+y）与 changedColumns；Set 要求
 *     y 1..126 且源 chunk 在 region 内；写 ±1 chunk 的写入记录进 written</li>
 * </ul>
 */
public final class NetherView {
    public static final int K_WASTES_ID = 8;
    public static final int K_SOUL_SAND_VALLEY_ID = 178;
    public static final int K_CRIMSON_FOREST_ID = 179;
    public static final int K_WARPED_FOREST_ID = 180;
    public static final int K_BASALT_DELTAS_ID = 181;

    public static final int K_DECORATION_REACH = 2;
    public static final int K_DECORATION_SIDE = 5;
    public static final int K_HEIGHT = 128;
    public static final int K_SIDE = K_DECORATION_SIDE * 16;

    private NetherView() {
    }

    public static int decorationSlot(final int dx, final int dz) {
        return (dz + K_DECORATION_REACH) * K_DECORATION_SIDE + dx + K_DECORATION_REACH;
    }

    public static int netBiomeId(final NetherClimate.Biome biome) {
        return switch (biome) {
            case WASTES -> K_WASTES_ID;
            case SOUL_SAND_VALLEY -> K_SOUL_SAND_VALLEY_ID;
            case CRIMSON_FOREST -> K_CRIMSON_FOREST_ID;
            case WARPED_FOREST -> K_WARPED_FOREST_ID;
            case BASALT_DELTAS -> K_BASALT_DELTAS_ID;
        };
    }

    /** 下界列（128 高，blocks 布局 (x*16 + z)*128 + y；netBiomes 存网络群系 id）。 */
    public static final class Column implements net.MinecraftTools.terrain.pipeline.bedrockgen.structure.StructureColumn {
        public final int[] blocks;
        public final int[] netBiomes = new int[256];

        public Column(final int[] blocks) {
            this.blocks = blocks;
        }

        @Override
        public int get(final int x, final int y, final int z) {
            if (y < 0 || y >= K_HEIGHT) {
                return 0;
            }
            return this.blocks[(x * 16 + z) * K_HEIGHT + y];
        }

        public void set(final int x, final int y, final int z, final int b) {
            if (y < 0 || y >= K_HEIGHT) {
                return;
            }
            this.blocks[(x * 16 + z) * K_HEIGHT + y] = b;
        }

        public int netBiome(final int x, final int z) {
            return this.netBiomes[x * 16 + z];
        }
    }

    /** FeatureBlocks：装饰用方块 id（与 Perlite NetherView.hpp 同名同序）。 */
    public static final class FeatureBlocks {
        public static final FeatureBlocks INSTANCE = new FeatureBlocks();

        public final int netherrack;
        public final int glowstone;
        public final int fire;
        public final int soulFire;
        public final int quartz;
        public final int gold;
        public final int magma;
        public final int debris;
        public final int gravel;
        public final int blackstone;
        public final int soulSand;
        public final int soulSoil;
        public final int lava;
        public final int brownMushroom;
        public final int redMushroom;
        public final int crimsonNylium;
        public final int warpedNylium;
        public final int crimsonStem;
        public final int warpedStem;
        public final int wartBlock;
        public final int warpedWart;
        public final int shroomlight;
        public final int crimsonRoots;
        public final int warpedRoots;
        public final int sprouts;
        public final int crimsonFungus;
        public final int warpedFungus;
        public final int weepingVines;
        public final int twistingVines;
        public final int basalt;
        public final int bedrock;

        private FeatureBlocks() {
            this.netherrack = BedrockBlocks.id("netherrack");
            this.glowstone = BedrockBlocks.id("glowstone");
            this.fire = BedrockBlocks.id("fire");
            this.soulFire = BedrockBlocks.id("soul_fire");
            this.quartz = BedrockBlocks.id("quartz_ore");
            this.gold = BedrockBlocks.id("nether_gold_ore");
            this.magma = BedrockBlocks.id("magma");
            this.debris = BedrockBlocks.id("ancient_debris");
            this.gravel = BedrockBlocks.id("gravel");
            this.blackstone = BedrockBlocks.id("blackstone");
            this.soulSand = BedrockBlocks.id("soul_sand");
            this.soulSoil = BedrockBlocks.id("soul_soil");
            this.lava = BedrockBlocks.id("lava");
            this.brownMushroom = BedrockBlocks.id("brown_mushroom");
            this.redMushroom = BedrockBlocks.id("red_mushroom");
            this.crimsonNylium = BedrockBlocks.id("crimson_nylium");
            this.warpedNylium = BedrockBlocks.id("warped_nylium");
            this.crimsonStem = BedrockBlocks.id("crimson_stem");
            this.warpedStem = BedrockBlocks.id("warped_stem");
            this.wartBlock = BedrockBlocks.id("nether_wart_block");
            this.warpedWart = BedrockBlocks.id("warped_wart_block");
            this.shroomlight = BedrockBlocks.id("shroomlight");
            this.crimsonRoots = BedrockBlocks.id("crimson_roots");
            this.warpedRoots = BedrockBlocks.id("warped_roots");
            this.sprouts = BedrockBlocks.id("nether_sprouts");
            this.crimsonFungus = BedrockBlocks.id("crimson_fungus");
            this.warpedFungus = BedrockBlocks.id("warped_fungus");
            this.weepingVines = BedrockBlocks.id("weeping_vines");
            this.twistingVines = BedrockBlocks.id("twisting_vines");
            this.basalt = BedrockBlocks.id("basalt");
            this.bedrock = BedrockBlocks.id("bedrock");
        }
    }

    /** SourceBlocks：9 槽写入记录（Slot(dx,dz) = (dz+1)*3 + dx+1）。 */
    public static final class SourceBlocks {
        public static final class Write {
            public final int x;
            public final int y;
            public final int z;
            public final int old;
            public final int block;

            public Write(final int x, final int y, final int z, final int old, final int block) {
                this.x = x;
                this.y = y;
                this.z = z;
                this.old = old;
                this.block = block;
            }
        }

        @SuppressWarnings("unchecked")
        public final List<Write>[] chunks = new List[9];

        public SourceBlocks() {
            for (int i = 0; i < 9; i++) {
                this.chunks[i] = new ArrayList<>();
            }
        }

        public static int slot(final int dx, final int dz) {
            return (dz + 1) * 3 + dx + 1;
        }
    }

    /** 装饰中的目标 chunk 视图。 */
    public static final class View {
        public final long chunkX;
        public final long chunkZ;
        public final Column[] region;
        public final Column out;
        public final FeatureBlocks blocks = FeatureBlocks.INSTANCE;

        public View(final long chunkX, final long chunkZ, final Column[] region, final Column out) {
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.region = region;
            this.out = out;
        }

        /** Whether a block at most `reach` away can fall in the chunk. */
        public boolean near(final long x, final long z, final int reach) {
            final long dx = x - this.chunkX * 16;
            final long dz = z - this.chunkZ * 16;
            return dx >= -reach && dx < 16 + reach && dz >= -reach && dz < 16 + reach;
        }

        public Column raw(final long cx, final long cz) {
            final long dx = cx - this.chunkX;
            final long dz = cz - this.chunkZ;
            return Math.abs(dx) <= K_DECORATION_REACH && Math.abs(dz) <= K_DECORATION_REACH
                    ? this.region[decorationSlot((int) dx, (int) dz)] : null;
        }

        public int get(final long x, final int y, final long z) {
            if (y < 0 || y > 127) {
                return this.blocks.bedrock;
            }
            final long cx = x >> 4;
            final long cz = z >> 4;
            final Column column = cx == this.chunkX && cz == this.chunkZ ? this.out : this.raw(cx, cz);
            return column != null ? column.get((int) (x & 15), y, (int) (z & 15)) : this.blocks.netherrack;
        }

        public void set(final long x, final int y, final long z, final int block) {
            if ((x >> 4) == this.chunkX && (z >> 4) == this.chunkZ && y > 0 && y < 127) {
                this.out.set((int) (x & 15), y, (int) (z & 15), block);
            }
        }

        /** Structures and the features of other source chunks stay. */
        public void place(final SourceBlocks from, final long sourceX, final long sourceZ) {
            for (final SourceBlocks.Write w
                    : from.chunks[SourceBlocks.slot((int) (this.chunkX - sourceX), (int) (this.chunkZ - sourceZ))]) {
                if (this.out.get(w.x, w.y, w.z) == w.old) {
                    this.out.set(w.x, w.y, w.z, w.block);
                }
            }
        }

        public boolean air(final long x, final int y, final long z) {
            return this.get(x, y, z) == 0;
        }

        /** The same at every height; 0 outside the region. */
        public int biomeAt(final long x, final long z) {
            final Column column = this.raw(x >> 4, z >> 4);
            return column != null ? column.netBiome((int) (x & 15), (int) (z & 15)) : 0;
        }

        public boolean hasBiome(final long cx, final long cz, final int biome) {
            for (int x = 0; x < 16; x += 4) {
                for (int z = 0; z < 16; z += 4) {
                    if (this.biomeAt(cx * 16 + x, cz * 16 + z) == biome) {
                        return true;
                    }
                }
            }
            return false;
        }
    }

    /** 以源 chunk 视角记录写入，供目标 chunk 重放。 */
    public static final class SourceView {
        public final FeatureBlocks blocks;
        public final SourceBlocks written = new SourceBlocks();
        private final View view;
        private final long sourceX;
        private final long sourceZ;
        private final Map<Integer, Integer> changes = new HashMap<>();
        private final BitSet changedColumns = new BitSet(K_SIDE * K_SIDE);

        public SourceView(final View destination, final long chunkX, final long chunkZ) {
            this.blocks = destination.blocks;
            this.view = destination;
            this.sourceX = chunkX;
            this.sourceZ = chunkZ;
        }

        private int column(final long x, final long z) {
            final int reach = K_DECORATION_REACH * 16;
            return (int) ((x - this.view.chunkX * 16 + reach) * K_SIDE
                    + (z - this.view.chunkZ * 16 + reach));
        }

        private int key(final long x, final int y, final long z) {
            return this.column(x, z) * 128 + y;
        }

        public int get(final long x, final int y, final long z) {
            if (y < 0 || y >= 128) {
                return this.blocks.bedrock;
            }
            final Column column = this.view.raw(x >> 4, z >> 4);
            if (column == null) {
                return this.blocks.netherrack;
            }
            if (this.changedColumns.get(this.column(x, z))) {
                final Integer v = this.changes.get(this.key(x, y, z));
                if (v != null) {
                    return v;
                }
            }
            return column.get((int) (x & 15), y, (int) (z & 15));
        }

        public boolean air(final long x, final int y, final long z) {
            return this.get(x, y, z) == 0;
        }

        public void set(final long x, final int y, final long z, final int block) {
            if (y <= 0 || y >= 127 || this.view.raw(x >> 4, z >> 4) == null) {
                return;
            }
            final int old = this.get(x, y, z);
            if (old == block) {
                return;
            }
            this.changes.put(this.key(x, y, z), block);
            this.changedColumns.set(this.column(x, z));
            final long dx = (x >> 4) - this.sourceX;
            final long dz = (z >> 4) - this.sourceZ;
            if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1) {
                this.written.chunks[SourceBlocks.slot((int) dx, (int) dz)].add(new SourceBlocks.Write(
                        (int) (x & 15), y, (int) (z & 15), old, block));
            }
        }
    }
}
