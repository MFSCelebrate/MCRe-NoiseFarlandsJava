package net.MinecraftTools.terrain.pipeline.bedrockgen.the_end;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockBlocks;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockLegacyRandom;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockSeeds;

/**
 * 🔧 Perlite 逐位转译：world/level/end/EndGen（基岩版末地装饰：小岛、紫颂、黑曜石柱、gateway 槽位）。
 *
 * <p>逐位要点（照抄 Perlite）：
 * <ul>
 * <li>Decorate：扫描源 chunk (chunkX-2..chunkX+1, chunkZ-2..chunkZ+1)；主岛半径 64 chunk 跳过；
 *     每源 chunk 种子 DecorationSeed(levelSeed, multipliers, cx, cz) 并 Skip(1)；h&lt;-20 且 1/14 概率
 *     放小岛（size 4+NextInt(3)，逐层 0.5+NextInt(2) 收缩，1/4 概率再来一个）；h&gt;40 时
 *     count=NextInt(5) 个紫颂（Top 定位，下面须是 end_stone，GrowChorus 递归深度 4、reach 8）</li>
 * <li>ChorusBlocks：chorus_plant 64 个连接态（down/east/north/south/up/west 位掩码）、
 *     chorus_flower age=5（死亡花）、iron_bars 四向连接态</li>
 * <li>Spikes：10 根，MersenneTwister(seed 低 32 位) Fisher-Yates 洗牌尺寸 0..9，半径 42 圆周，
 *     radius = 2 + size/3，height = 76 + size*3，guarded = size 1/2（铁栏笼）</li>
 * <li>Gateways：20 个，LegacyRandom(seed) 洗牌，半径 96 圆周、y 75</li>
 * </ul>
 */
public final class EndGen {
    public static final int K_DECORATION_REACH = 2;
    public static final int K_DECORATION_SIDE = 5;
    public static final int K_DECORATION_AREA = 25;
    public static final int K_HEIGHT = 128;

    private static final int[][] K_HORIZONTAL = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}}; // north east south west

    private EndGen() {
    }

    public static int decorationSlot(final int dx, final int dz) {
        return (dz + K_DECORATION_REACH) * K_DECORATION_SIDE + dx + K_DECORATION_REACH;
    }

    /** 128 高列（blocks 布局 (x*16 + z)*128 + y）。 */
    public static final class Column {
        public final int[] blocks;
        public final int[] biomes = new int[256];

        public Column(final int[] blocks) {
            this.blocks = blocks;
        }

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
    }

    private static final class ChorusBlocks {
        static final int[][] K_SIDES = {{0, -1, 0}, {1, 0, 0}, {0, 0, -1}, {0, 0, 1}, {0, 1, 0}, {-1, 0, 0}};
        static final String[] NAMES = {"down", "east", "north", "south", "up", "west"};
        static final ChorusBlocks INSTANCE = new ChorusBlocks();

        final int plant;
        final int flower;
        final int[] connected = new int[64];

        ChorusBlocks() {
            this.plant = BedrockBlocks.id("chorus_plant");
            this.flower = BedrockBlocks.intern("chorus_flower", "age=5");
            for (int mask = 0; mask < 64; mask++) {
                final StringBuilder sb = new StringBuilder();
                for (int side = 0; side < 6; side++) {
                    if (side > 0) {
                        sb.append(';');
                    }
                    sb.append("connection_").append(NAMES[side]).append('=').append(((mask >> side) & 1) != 0);
                }
                this.connected[mask] = BedrockBlocks.intern("chorus_plant", sb.toString());
            }
        }
    }

    /** 装饰视图：读中心 chunk 当前写入 + 周围 5x5 未装饰 region；写中心 chunk 与 around。 */
    private static final class View {
        final long chunkX;
        final long chunkZ;
        final Column[] region;
        final Column out;
        final ChorusBlocks chorus = ChorusBlocks.INSTANCE;
        final Map<Integer, Integer> around = new HashMap<>();
        final List<long[]> chorusPositions = new ArrayList<>();

        View(final long chunkX, final long chunkZ, final Column[] region, final Column out) {
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.region = region;
            this.out = out;
        }

        boolean inside(final long x, final long z) {
            return (x >> 4) == this.chunkX && (z >> 4) == this.chunkZ;
        }

        int key(final long x, final int y, final long z) {
            final int reach = K_DECORATION_REACH * 16;
            final int side = K_DECORATION_SIDE * 16;
            return (int) (((x - this.chunkX * 16 + reach) * side + (z - this.chunkZ * 16 + reach)) * 256 + y);
        }

        int get(final long x, final int y, final long z) {
            if (y < 0 || y >= 256) {
                return 0;
            }
            if (this.inside(x, z)) {
                return this.out.get((int) (x & 15), y, (int) (z & 15));
            }
            final long dx = (x >> 4) - this.chunkX;
            final long dz = (z >> 4) - this.chunkZ;
            if (Math.abs(dx) > K_DECORATION_REACH || Math.abs(dz) > K_DECORATION_REACH) {
                return 0;
            }
            final Integer v = this.around.get(this.key(x, y, z));
            if (v != null) {
                return v;
            }
            final Column c = this.region[decorationSlot((int) dx, (int) dz)];
            return c != null ? c.get((int) (x & 15), y, (int) (z & 15)) : 0;
        }

        void set(final long x, final int y, final long z, final int block) {
            if (y < 0 || y >= 256) {
                return;
            }
            if (this.inside(x, z)) {
                this.out.set((int) (x & 15), y, (int) (z & 15), block);
            } else if (Math.abs((x >> 4) - this.chunkX) <= K_DECORATION_REACH
                    && Math.abs((z >> 4) - this.chunkZ) <= K_DECORATION_REACH) {
                this.around.put(this.key(x, y, z), block);
            }
        }

        boolean empty(final long x, final int y, final long z) {
            return this.get(x, y, z) == 0;
        }

        void setChorus(final long x, final int y, final long z) {
            this.set(x, y, z, this.chorus.plant);
            if (this.inside(x, z) && y >= 0 && y < 256) {
                this.chorusPositions.add(new long[] {x, y, z});
            }
        }

        /** Gives every stem of the chunk the arms that reach its neighbours. */
        void connectChorus() {
            final int[] shapes = new int[this.chorusPositions.size()];
            for (int i = 0; i < this.chorusPositions.size(); i++) {
                final long[] p = this.chorusPositions.get(i);
                int mask = 0;
                for (int side = 0; side < 6; side++) {
                    final int[] d = ChorusBlocks.K_SIDES[side];
                    final int id = this.get(p[0] + d[0], (int) p[1] + d[1], p[2] + d[2]);
                    if (id == this.chorus.plant || id == this.chorus.flower) {
                        mask |= 1 << side;
                    }
                }
                final int here = this.get(p[0], (int) p[1], p[2]);
                shapes[i] = here == this.chorus.plant ? this.chorus.connected[mask] : here;
            }
            for (int i = 0; i < shapes.length; i++) {
                final long[] p = this.chorusPositions.get(i);
                this.set(p[0], (int) p[1], p[2], shapes[i]);
            }
        }

        /** One above the highest block. */
        int top(final long x, final long z) {
            for (int y = K_HEIGHT - 1; y >= 0; y--) {
                if (this.get(x, y, z) != 0) {
                    return y + 1;
                }
            }
            return 0;
        }
    }

    private static boolean allNeighboursEmpty(final View v, final long x, final int y, final long z, final int skip) {
        for (int d = 0; d < 4; d++) {
            if (d != skip && !v.empty(x + K_HORIZONTAL[d][0], y, z + K_HORIZONTAL[d][1])) {
                return false;
            }
        }
        return true;
    }

    /** ChorusFlowerBlock.growTreeRecursive. */
    private static void growChorus(final View v, final long bx, final int by, final long bz,
                                   final BedrockMersenneTwister random, final long ox, final long oz,
                                   final int reach, final int depth) {
        int height = random.nextInt(4) + 1;
        if (depth == 0) {
            height++;
        }
        for (int j = 0; j < height; j++) {
            if (!allNeighboursEmpty(v, bx, by + j + 1, bz, -1)) {
                return;
            }
            v.setChorus(bx, by + j + 1, bz);
        }
        boolean branched = false;
        if (depth < 4) {
            int branches = random.nextInt(4);
            if (depth == 0) {
                branches++;
            }
            for (int k = 0; k < branches; k++) {
                final int d = random.nextInt(4);
                final long nx = bx + K_HORIZONTAL[d][0];
                final int ny = by + height;
                final long nz = bz + K_HORIZONTAL[d][1];
                if (Math.abs(nx - ox) < reach && Math.abs(nz - oz) < reach && v.empty(nx, ny, nz)
                        && v.empty(nx, ny - 1, nz) && allNeighboursEmpty(v, nx, ny, nz, (d + 2) % 4)) {
                    branched = true;
                    v.setChorus(nx, ny, nz);
                    growChorus(v, nx, ny, nz, random, ox, oz, reach, depth + 1);
                }
            }
        }
        if (!branched) {
            v.set(bx, by + height, bz, v.chorus.flower);
        }
    }

    public record Spike(int x, int z, int radius, int height, boolean guarded) {
    }

    public record GatewaySlot(int x, int y, int z) {
    }

    public interface Setter {
        void set(long x, int y, long z, int block);
    }

    public static Spike[] spikes(final long seed) {
        // The shuffle uses the world's low 32 bits; coordinates truncate toward zero.
        final BedrockMersenneTwister order = new BedrockMersenneTwister((int) seed);
        final int[] sizes = {0, 1, 2, 3, 4, 5, 6, 7, 8, 9};
        for (int i = 1; i < 10; ++i) {
            final int j = order.nextInt(i + 1);
            final int tmp = sizes[i];
            sizes[i] = sizes[j];
            sizes[j] = tmp;
        }
        final Spike[] spikes = new Spike[10];
        for (int j = 0; j < 10; j++) {
            final double angle = Math.PI / 5.0 * j;
            final int size = sizes[j];
            spikes[j] = new Spike((int) (42.0 * Math.cos(angle)), (int) (42.0 * Math.sin(angle)),
                    2 + size / 3, 76 + size * 3, size == 1 || size == 2);
        }
        return spikes;
    }

    public static GatewaySlot[] gateways(final long seed) {
        final BedrockLegacyRandom random = new BedrockLegacyRandom(seed);
        final int[] order = new int[20];
        for (int i = 0; i < 20; i++) {
            order[i] = i;
        }
        for (int i = 20; i > 1; i--) {
            final int j = random.nextInt(i);
            final int tmp = order[i - 1];
            order[i - 1] = order[j];
            order[j] = tmp;
        }
        final GatewaySlot[] slots = new GatewaySlot[20];
        for (int i = 0; i < 20; i++) {
            final double angle = 2.0 * (-Math.PI + 0.15707963267948966 * order[i]);
            slots[i] = new GatewaySlot(floor(96.0 * Math.cos(angle)), 75, floor(96.0 * Math.sin(angle)));
        }
        return slots;
    }

    private static int floor(final double v) {
        return (int) Math.floor(v);
    }

    private static boolean cageHasBar(final int dx, final int dz, final int layer) {
        return Math.abs(dx) <= 2 && Math.abs(dz) <= 2
                && (Math.abs(dx) == 2 || Math.abs(dz) == 2 || layer == 3);
    }

    public static void placeSpike(final Spike s, final Setter set) {
        final int obsidian = BedrockBlocks.id("obsidian");
        final int bedrock = BedrockBlocks.id("bedrock");
        final int r = s.radius();
        for (long x = s.x() - r; x <= s.x() + r; x++) {
            for (long z = s.z() - r; z <= s.z() + r; z++) {
                final long dx = x - s.x();
                final long dz = z - s.z();
                final boolean inside = dx * dx + dz * dz <= r * r + 1;
                for (int y = 0; y <= s.height() + 10; y++) {
                    if (inside && y < s.height()) {
                        set.set(x, y, z, obsidian);
                    } else if (y > 65) {
                        set.set(x, y, z, 0);
                    }
                }
            }
        }
        if (s.guarded()) {
            for (int k = -2; k <= 2; k++) {
                for (int l = -2; l <= 2; l++) {
                    for (int h = 0; h <= 3; h++) {
                        if (cageHasBar(k, l, h)) {
                            final String state = "connection_east=" + cageHasBar(k + 1, l, h)
                                    + ";connection_north=" + cageHasBar(k, l - 1, h)
                                    + ";connection_south=" + cageHasBar(k, l + 1, h)
                                    + ";connection_west=" + cageHasBar(k - 1, l, h);
                            set.set(s.x() + k, s.height() + h, s.z() + l, BedrockBlocks.intern("iron_bars", state));
                        }
                    }
                }
            }
        }
        set.set(s.x(), s.height(), s.z(), bedrock);
    }

    private static void spikeInto(final Spike s, final long chunkX, final long chunkZ, final Column out) {
        final int r = s.radius() + 2;
        if (s.x() + r < chunkX * 16 || s.x() - r > chunkX * 16 + 15 || s.z() + r < chunkZ * 16
                || s.z() - r > chunkZ * 16 + 15) {
            return;
        }
        placeSpike(s, (x, y, z, block) -> {
            if ((x >> 4) == chunkX && (z >> 4) == chunkZ) {
                out.set((int) (x & 15), y, (int) (z & 15), block);
            }
        });
    }

    public static void placeSpikes(final long seed, final long chunkX, final long chunkZ, final Column out) {
        for (final Spike s : spikes(seed)) {
            spikeInto(s, chunkX, chunkZ, out);
        }
    }

    private static void placeIsland(final View view, final BedrockMersenneTwister r, final long x, final int y,
                                    final long z, final int endStone) {
        float size = 4.0f + r.nextInt(3);
        for (int dy = 0; size > 0.5f; --dy) {
            for (int dx = (int) Math.floor(-size); dx <= (int) Math.ceil(size); ++dx) {
                for (int dz = (int) Math.floor(-size); dz <= (int) Math.ceil(size); ++dz) {
                    if ((float) (dx * dx + dz * dz) <= (size + 1.0f) * (size + 1.0f)) {
                        view.set(x + dx, y + dy, z + dz, endStone);
                    }
                }
            }
            size -= 0.5f + r.nextInt(2);
        }
    }

    /**
     * Decorate：region = 5x5 未装饰列（decorationSlot(dx,dz)），out = 中心 chunk 的列（会被改写）。
     */
    public static void decorate(final long seed, final long chunkX, final long chunkZ, final Column[] region,
                                final Column out, final EndDensity.Density density) {
        final View view = new View(chunkX, chunkZ, region, out);
        final int endStone = BedrockBlocks.id("end_stone");
        final int levelSeed = (int) seed;
        final long[] multipliers = BedrockSeeds.largeFeatureMultipliers(levelSeed);
        final EndDensity.IslandField field = density.islands(chunkX - 2, chunkZ - 2, chunkX + 1, chunkZ + 1);
        // Origins lie 8 to 23 blocks into each source chunk.
        for (int oz = -2; oz <= 1; ++oz) {
            for (int ox = -2; ox <= 1; ++ox) {
                final long cx = chunkX + ox;
                final long cz = chunkZ + oz;
                if (cx * cx + cz * cz <= 4096L) {
                    continue;
                }
                final float h = field.height(cx * 2 + 1, cz * 2 + 1);
                final BedrockMersenneTwister r =
                        new BedrockMersenneTwister(BedrockSeeds.decorationSeed(levelSeed, multipliers, cx, cz));
                r.skip(1);
                final long minX = cx * 16L;
                final long minZ = cz * 16L;
                if (h < -20.0f && r.nextInt(14) == 0) {
                    final long x = minX + 8 + r.nextInt(16);
                    final int y = 55 + r.nextInt(16);
                    final long z = minZ + 8 + r.nextInt(16);
                    placeIsland(view, r, x, y, z, endStone);
                    if (r.nextInt(4) == 0) {
                        placeIsland(view, r, x, y, z, endStone);
                    }
                }
                if (h > 40.0f) {
                    final int count = r.nextInt(5);
                    for (int i = 0; i < count; ++i) {
                        final long x = minX + 8 + r.nextInt(16);
                        final long z = minZ + 8 + r.nextInt(16);
                        final int y = view.top(x, z);
                        if (y <= 0 || !view.empty(x, y, z) || view.get(x, y - 1, z) != endStone) {
                            continue;
                        }
                        view.setChorus(x, y, z);
                        growChorus(view, x, y, z, r, x, z, 8, 0);
                    }
                }
            }
        }
        view.connectChorus();
        // The pillars are fixed shapes: whatever part of them falls in this chunk.
        if (Math.abs(chunkX) <= 4 && Math.abs(chunkZ) <= 4) {
            placeSpikes(seed, chunkX, chunkZ, out);
        }
    }
}
