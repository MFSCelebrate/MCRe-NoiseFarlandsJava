package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 🔧 Perlite 逐位转译：feature/RegionView.cpp（RawSurface + SourceBlocks + RegionView + BlockKinds + CanSurvive）。
 *
 * <p>照抄：RawSurface 的 kSide=80 高度缓存 + IsGround 判定；SourceBlocks 9 槽（Slot(dx,dz)=(dz+1)*3+dx+1）；
 * RegionView 的 changed map + changedTop + Get/Set/Surface（kReach=24 kSide=64）；BlockKinds 按 kind
 * （kind 一名字一 kind → 名字集合比较）；CanSurvive 全分支。
 */
public final class BedrockRegionView {
    public static final int K_REACH = 24;
    public static final int K_SIDE = 16 + 2 * K_REACH;
    private static final int K_UNKNOWN = Integer.MIN_VALUE;
    private static final int K_MIN_Y = -64;
    private static final int K_HEIGHT = 384;

    /** IVec3（🔧 宽化：x/z long——world 坐标 2^31 域；y 保持 int——高度域）。 */
    public record Vec3i(long x, int y, long z) {
        public Vec3i up(final int n) {
            return new Vec3i(this.x, this.y + n, this.z);
        }

        public Vec3i down(final int n) {
            return new Vec3i(this.x, this.y - n, this.z);
        }

        public Vec3i offset(final int dx, final int dy, final int dz) {
            return new Vec3i(this.x + dx, this.y + dy, this.z + dz);
        }
    }

    /** 方向偏移（照 C++ Offset）：Down(0,-1,0) Up(0,1,0) North(0,0,-1) South(0,0,1) West(-1,0,0) East(1,0,0)。 */
    public static final int[][] K_OFFSETS = {{0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};

    /** 装饰用 ChunkColumn（blocks + netBiomes + blockBiomes）。 */
    public static final class Column {
        public final int[] blocks = new int[K_HEIGHT * 256];
        public final int[] netBiomes = new int[256];
        public final int[] blockBiomes = new int[K_HEIGHT * 256];
        public boolean hasBlockBiomes;

        public Column() {
            java.util.Arrays.fill(this.netBiomes, 1);
        }

        public int get(final int x, final int y, final int z) {
            if (y < K_MIN_Y || y >= K_MIN_Y + K_HEIGHT) {
                return 0;
            }
            return this.blocks[(y - K_MIN_Y) * 256 + ((z << 4) | x)];
        }

        public void set(final int x, final int y, final int z, final int b) {
            if (y < K_MIN_Y || y >= K_MIN_Y + K_HEIGHT) {
                return;
            }
            this.blocks[(y - K_MIN_Y) * 256 + ((z << 4) | x)] = b;
        }

        public int netBiome(final int x, final int z) {
            return this.netBiomes[x * 16 + z];
        }

        public int blockNetBiome(final int x, final int y, final int z) {
            if (y < K_MIN_Y || y >= K_MIN_Y + K_HEIGHT) {
                return 1;
            }
            return this.blockBiomes[(y - K_MIN_Y) * 256 + ((z << 4) | x)];
        }

        public int[] decorationBiomes() {
            return this.netBiomes.clone();
        }
    }

    /** RawSurface：中心 chunk 周围 ±32 的最高 ground 缓存。 */
    public static final class RawSurface {
        private static final int K_SIDE_RAW = 80;
        private final long centerX;
        private final long centerZ;
        private final Column[] region;
        private final int[] heights = new int[K_SIDE_RAW * K_SIDE_RAW];

        public RawSurface(final long centerX, final long centerZ, final Column[] region) {
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.region = region;
            java.util.Arrays.fill(this.heights, K_UNKNOWN);
        }

        private static boolean isGround(final int block) {
            final int[] e = BedrockBlocks.entry(block);
            return e[0] != 0 && e[3] == 0 && !BedrockBlocks.isAir(block);
        }

        private static Column columnAt(final long centerX, final long centerZ, final Column[] region, final long x, final long z) {
            final int dx = (int) ((x >> 4) - centerX);
            final int dz = (int) ((z >> 4) - centerZ);
            return region[(dz + 2) * 5 + dx + 2];
        }

        public int at(final long x, final long z) {
            // 🔧 宽化越界防护：chunk 与 center 差超 ±2（float 量化偏出 5x5 region）→ 返回最低（无 ground）
            final long cdx = (x >> 4) - this.centerX;
            final long cdz = (z >> 4) - this.centerZ;
            if (cdx < -2 || cdx > 2 || cdz < -2 || cdz > 2) {
                return K_MIN_Y;
            }
            final int reach = 2 * 16;
            final int idx = (int) (z - this.centerZ * 16L + reach) * K_SIDE_RAW + (int) (x - this.centerX * 16L + reach);
            if (this.heights[idx] != K_UNKNOWN) {
                return this.heights[idx];
            }
            final Column column = columnAt(this.centerX, this.centerZ, this.region, x, z);
            int y = K_MIN_Y + K_HEIGHT - 1;
            while (y >= K_MIN_Y) {
                if (isGround(column.get((int) (x & 15), y, (int) (z & 15)))) {
                    break;
                }
                y--;
            }
            return this.heights[idx] = y + 1;
        }
    }

    /** SourceBlocks：9 槽写入记录（Slot(dx,dz) = (dz+1)*3 + dx + 1）。 */
    public static final class SourceBlocks {
        public static final class Write {
            public final int y;
            public final int x;
            public final int z;
            public final int block;

            Write(final int y, final int x, final int z, final int block) {
                this.y = y;
                this.x = x;
                this.z = z;
                this.block = block;
            }
        }

        public final List<List<Write>> chunks = new ArrayList<>();

        public SourceBlocks() {
            for (int i = 0; i < 9; i++) {
                this.chunks.add(new ArrayList<>());
            }
        }

        public static int slot(final int dx, final int dz) {
            return (dz + 1) * 3 + dx + 1;
        }

        public void placeIn(final Column chunk, final int dx, final int dz) {
            for (final Write w : this.chunks.get(slot(dx, dz))) {
                chunk.set(w.x, w.y, w.z, BedrockBlocks.runtime(w.block));
            }
        }
    }

    /** RegionView：以 source chunk 为中心的装饰视图。 */
    public static final class View {
        private final long centerX;
        private final long centerZ;
        private final long sourceX;
        private final long sourceZ;
        private final Column[] region;
        private final RawSurface rawSurface;
        private final SourceBlocks written = new SourceBlocks();
        private final Map<Long, Integer> changed = new HashMap<>();
        private final int[] changedTop = new int[K_SIDE * K_SIDE];
        private final int bedrock;

        public View(final long centerX, final long centerZ, final long sourceX, final long sourceZ, final Column[] region, final RawSurface rawSurface) {
            this.centerX = centerX;
            this.centerZ = centerZ;
            this.sourceX = sourceX;
            this.sourceZ = sourceZ;
            this.region = region;
            this.rawSurface = rawSurface;
            this.bedrock = BedrockBlocks.id("minecraft:bedrock");
            java.util.Arrays.fill(this.changedTop, K_UNKNOWN);
        }

        /** 🔧 宽化越界防护：raw 的 region（center ±2 chunk）与 column（source ±K_REACH 格）两范围取交集。 */
        private boolean inBounds(final long x, final long z) {
            final long cdx = (x >> 4) - this.centerX;
            final long cdz = (z >> 4) - this.centerZ;
            if (cdx < -2 || cdx > 2 || cdz < -2 || cdz > 2) {
                return false;
            }
            final long sdx = x - this.sourceX * 16L;
            final long sdz = z - this.sourceZ * 16L;
            return sdx >= -K_REACH && sdx < 16 + K_REACH && sdz >= -K_REACH && sdz < 16 + K_REACH;
        }

        private int column(final long x, final long z) {
            return (int) (z - this.sourceZ * 16L + K_REACH) * K_SIDE + (int) (x - this.sourceX * 16L + K_REACH);
        }

        private long key(final long x, final int y, final long z) {
            return (long) this.column(x, z) * K_HEIGHT + (y - K_MIN_Y);
        }

        public static boolean contains(final Vec3i p) {
            return p.y >= K_MIN_Y && p.y < K_MIN_Y + K_HEIGHT;
        }

        public Column raw(final long x, final long z) {
            final int dx = (int) ((x >> 4) - this.centerX);
            final int dz = (int) ((z >> 4) - this.centerZ);
            return this.region[(dz + 2) * 5 + dx + 2];
        }

        public int get(final Vec3i p) {
            if (!contains(p)) {
                return p.y < K_MIN_Y ? this.bedrock : 0;
            }
            if (!this.inBounds(p.x, p.z)) {
                return 0;
            }
            if (p.y < this.changedTop[this.column(p.x, p.z)]) {
                final Integer v = this.changed.get(this.key(p.x, p.y, p.z));
                if (v != null) {
                    return v;
                }
            }
            final Column col = this.raw(p.x, p.z);
            return col.get((int) (p.x & 15), p.y, (int) (p.z & 15));
        }

        public void set(final Vec3i p, final int block) {
            if (!contains(p) || !this.inBounds(p.x, p.z)) {
                return;
            }
            this.changed.put(this.key(p.x, p.y, p.z), block);
            final int c = this.column(p.x, p.z);
            this.changedTop[c] = Math.max(this.changedTop[c], p.y + 1);
            final int dx = (int) ((p.x >> 4) - this.sourceX);
            final int dz = (int) ((p.z >> 4) - this.sourceZ);
            if (Math.abs(dx) <= 1 && Math.abs(dz) <= 1) {
                this.written.chunks.get(SourceBlocks.slot(dx, dz)).add(new SourceBlocks.Write(p.y, (int) (p.x & 15), (int) (p.z & 15), block));
            }
        }

        public SourceBlocks takeBlocks() {
            return this.written;
        }

        public int surface(final long x, final long z) {
            if (!this.inBounds(x, z)) {
                return this.rawSurface.at(x, z);
            }
            final int top = this.changedTop[this.column(x, z)];
            final int raw = this.rawSurface.at(x, z);
            if (top == K_UNKNOWN) {
                return raw;
            }
            int y = Math.max(top, raw) - 1;
            while (y >= K_MIN_Y) {
                final int[] e = BedrockBlocks.entry(this.get(new Vec3i(x, y, z)));
                if (e[0] != 0 && e[3] == 0 && !BedrockBlocks.isAir(this.get(new Vec3i(x, y, z)))) {
                    break;
                }
                y--;
            }
            return y + 1;
        }

        public boolean air(final Vec3i p) {
            return BedrockBlocks.isAir(this.get(p));
        }

        public boolean water(final Vec3i p) {
            final int[] e = BedrockBlocks.entry(this.get(p));
            return e[3] != 0 && e[4] == 1;
        }

        public boolean solid(final Vec3i p) {
            return BedrockBlocks.entry(this.get(p))[0] != 0;
        }
    }

    /** BlockKinds：名字集合（kind 一名字一 kind → 名字比较）。 */
    public static final class BlockKinds {
        private final List<String> names = new ArrayList<>();

        public BlockKinds(final String... names) {
            for (final String n : names) {
                this.names.add(BedrockBlocks.qualify(n));
            }
        }

        public boolean contains(final int block) {
            return this.names.contains(BedrockBlocks.nameOf(BedrockBlocks.runtime(block)));
        }
    }

    /** Spread：NextInt(bound) - NextInt(bound)。 */
    public static int spread(final net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister random, final int bound) {
        final int first = random.nextInt(bound);
        return first - random.nextInt(bound);
    }

    /** Sturdy：Entry(view.Get(pos)).full。 */
    public static boolean sturdy(final View view, final Vec3i pos) {
        return BedrockBlocks.entry(view.get(pos))[1] != 0;
    }

    /** CanSurvive（照 C++ BlockTraits.cpp 全分支）。 */
    public static boolean canSurvive(final View view, final int block, final Vec3i pos) {
        final int[] entry = BedrockBlocks.entry(block);
        final int support = entry[2];
        final int below = view.get(pos.down(1));
        if (entry[6] == 1) {
            return BedrockBlocks.sameKind(below, block) && BedrockBlocks.entry(below)[6] != 1;
        }
        switch (support) {
            case BedrockBlocks.SUPPORT_SUGAR_CANE: {
                if (BedrockBlocks.sameKind(below, block)) {
                    return true;
                }
                if (!BedrockBlocks.placedOn(block, below, 2)) {
                    return false;
                }
                for (final int[] d : new int[][] {{0, 0, -1}, {1, 0, 0}, {0, 0, 1}, {-1, 0, 0}}) {
                    final int n = view.get(pos.down(1).offset(d[0], d[1], d[2]));
                    if (BedrockBlocks.entry(n)[4] == 1 || BedrockBlocks.isTag(n, BedrockBlockTags.TAG_SUPPORTS_SUGAR_CANE_ADJACENTLY)) {
                        return true;
                    }
                }
                return false;
            }
            case BedrockBlocks.SUPPORT_CACTUS: {
                for (final int[] d : new int[][] {{0, 0, -1}, {1, 0, 0}, {0, 0, 1}, {-1, 0, 0}}) {
                    final int n = view.get(pos.offset(d[0], d[1], d[2]));
                    if (BedrockBlocks.entry(n)[0] != 0 || BedrockBlocks.entry(n)[4] == 2) {
                        return false;
                    }
                }
                return (BedrockBlocks.sameKind(below, block) || BedrockBlocks.placedOn(block, below, 2)) && BedrockBlocks.entry(view.get(pos.up(1)))[4] == 0;
            }
            case BedrockBlocks.SUPPORT_CACTUS_FLOWER: {
                final String n = BedrockBlocks.nameOf(BedrockBlocks.runtime(below));
                return n.equals("minecraft:cactus") || n.equals("minecraft:farmland") || BedrockBlocks.entry(below)[1] != 0;
            }
            case BedrockBlocks.SUPPORT_MUSHROOM: {
                final String n = BedrockBlocks.nameOf(BedrockBlocks.runtime(below));
                return BedrockBlocks.isTag(below, BedrockBlockTags.TAG_MUD) || n.equals("minecraft:mycelium") || n.equals("minecraft:podzol") || (BedrockBlocks.entry(below)[1] != 0 && !BedrockBlocks.isTag(below, BedrockBlockTags.TAG_LEAVES));
            }
            case BedrockBlocks.SUPPORT_STURDY_FLOOR:
                return sturdy(view, pos.down(1));
            case BedrockBlocks.SUPPORT_SEAGRASS:
                return sturdy(view, pos.down(1)) && !BedrockBlocks.deniedOn(block, below);
            case BedrockBlocks.SUPPORT_SOLID_FLOOR:
                return BedrockBlocks.entry(below)[0] != 0;
            case BedrockBlocks.SUPPORT_KELP:
                return (sturdy(view, pos.down(1)) || BedrockBlocks.nameOf(BedrockBlocks.runtime(below)).equals("minecraft:kelp")) && !BedrockBlocks.deniedOn(block, below);
            case BedrockBlocks.SUPPORT_PROPAGULE:
                return BedrockBlocks.placedOn(block, view.get(pos.up(1)), 1);
            case BedrockBlocks.SUPPORT_SNOW_LAYER:
                if (BedrockBlocks.deniedOn(block, below)) {
                    return false;
                }
                return BedrockBlocks.placedOn(block, below, 2) || BedrockBlocks.entry(below)[1] != 0;
            case BedrockBlocks.SUPPORT_ANY_FLOOR:
                return !BedrockBlocks.isAir(below);
            case BedrockBlocks.SUPPORT_SPORE_BLOSSOM:
                return sturdy(view, pos.up(1)) && BedrockBlocks.entry(view.get(pos))[4] == 0;
            case BedrockBlocks.SUPPORT_STURDY_CEILING:
                return sturdy(view, pos.up(1));
            case BedrockBlocks.SUPPORT_PALE_HANGING_MOSS:
                return sturdy(view, pos.up(1)) || BedrockBlocks.sameKind(view.get(pos.up(1)), block);
            case BedrockBlocks.SUPPORT_WATERLILY:
                return BedrockBlocks.placedOn(block, below, 2) && BedrockBlocks.entry(view.get(pos))[4] == 0;
            case BedrockBlocks.SUPPORT_BIG_DRIPLEAF:
                return BedrockBlocks.placedOn(block, below, 2) || BedrockBlocks.nameOf(BedrockBlocks.runtime(below)).equals("minecraft:big_dripleaf");
            case BedrockBlocks.SUPPORT_WALL_CORAL:
                return sturdy(view, pos.down(1));
            case BedrockBlocks.SUPPORT_CORAL:
                return sturdy(view, pos.down(1));
            case BedrockBlocks.SUPPORT_PLACED:
                return BedrockBlocks.placedOn(block, below, 2);
            default:
                return true;
        }
    }
}
