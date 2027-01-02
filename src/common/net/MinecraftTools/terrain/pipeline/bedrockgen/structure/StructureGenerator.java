package net.MinecraftTools.terrain.pipeline.bedrockgen.structure;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockBlocks;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockLegacyRandom;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockWrap;

/**
 * 🔧 Perlite 逐位转译：world/level/structure/Structures（结构生成器：网格起始点、Start/Piece、
 * 5x5 放置、ChunkWriter）。只实现下界用到的网格（Legacy 与 NetherComplex）与下界 sets。
 *
 * <p>宽化：chunk 坐标 long；世界 x/z long；y int。Perlite 的 int 运算（RegionSeed/LargeFeature/
 * NetherComplex 的 region*30）在 Java 用 long 回绕等价（低 32 位进 MersenneTwister 种子）。
 *
 * <p>逐位照抄 Perlite：Start.random = LargeFeature(seed, chunkX, chunkZ)；NetherComplex 的
 * MersenneTwister(RegionSeed(uint32 seed, regionX, regionZ, 30084232)) → NextInt(26) x/z →
 * NextInt(6) < 2 决定 fortress；Legacy 的 LegacyRandom(RegionSeed(seed, rx, rz, salt)) →
 * NextInt(range) x/z；Place 的 MeasureGround/PlaceSupports/PlaceBlocks。
 */
public final class StructureGenerator {
    public static final int K_OVERWORLD = 0;
    public static final int K_NETHER = 1;
    public static final int K_END = 2;

    public enum Grid {
        LEGACY, NETHER_COMPLEX
    }

    public record StructurePos(long x, long z) {
    }

    /** 生成器对世界的只读探测（宽化：x/z long）。 */
    public static final class WorldProbe {
        public long seed;
        public int dimension;
        public int minY = 0;
        public int maxY = 127;
        /** One above the highest block of the terrain, water included. */
        public LongToInt surface = (x, z) -> 64;
        /** One above the highest solid block. */
        public LongToInt ground = (x, z) -> 64;
        /** The biome at a block (name such as "nether_wastes"). */
        public BiomeLookup biome = (x, y, z) -> "";

        public boolean biomeIn(final long x, final int y, final long z, final String... names) {
            final String here = this.biome.biome(x, y, z);
            for (final String name : names) {
                if (name.equals(here)) {
                    return true;
                }
            }
            return false;
        }
    }

    @FunctionalInterface
    public interface LongToInt {
        int at(long x, long z);
    }

    @FunctionalInterface
    public interface BiomeLookup {
        String biome(long x, int y, long z);
    }

    public record StructureKind(String type, Consumer<Start> build, boolean levelsGround) {
    }

    public record StructureSet(Grid grid, int spacing, int separation, int salt, int reach,
                               StructureKind[] kinds) {
    }

    public static final class Piece {
        public final Blueprint blueprint;
        public final int[] blocks;
        public final int turns;
        public final boolean mirrorZ;
        public final long x;
        public final int y;
        public final long z;
        public final StructureBox box;
        public Integer sandstoneFrom;

        public Piece(final Blueprint blueprint, final int turns, final long x, final int y, final long z,
                     final boolean mirrorZ) {
            this.blueprint = blueprint;
            this.blocks = blueprint.blocks(turns, mirrorZ);
            this.turns = turns;
            this.mirrorZ = mirrorZ;
            this.x = x;
            this.y = y;
            this.z = z;
            final long[] a = this.worldXZ(0, 0);
            final long[] b = this.worldXZ(blueprint.sizeX - 1, blueprint.sizeZ - 1);
            this.box = new StructureBox(Math.min(a[0], b[0]), y, Math.min(a[1], b[1]),
                    Math.max(a[0], b[0]), y + blueprint.sizeY - 1, Math.max(a[1], b[1]));
        }

        public long[] worldXZ(final int localX, final int localZ) {
            final long[] d = Blueprint.turned(this.turns, localX, this.mirrorZ ? -localZ : localZ);
            return new long[] {this.x + d[0], this.z + d[1]};
        }
    }

    public static final class Start {
        public final WorldProbe world;
        public final long chunkX;
        public final long chunkZ;
        public final BedrockLegacyRandom random;
        public String type = "";
        public boolean levelsGround;
        public final List<Piece> pieces = new ArrayList<>();
        public StructureBox box;

        public Start(final WorldProbe world, final long chunkX, final long chunkZ) {
            this.world = world;
            this.chunkX = chunkX;
            this.chunkZ = chunkZ;
            this.random = largeFeature(world.seed, chunkX, chunkZ);
        }

        public void add(final Blueprint blueprint, final int turns, final long x, final int y, final long z) {
            this.add(blueprint, turns, x, y, z, false);
        }

        public void add(final Blueprint blueprint, final int turns, final long x, final int y, final long z,
                        final boolean mirrorZ) {
            if (y < this.world.minY || y + blueprint.sizeY - 1 > this.world.maxY) {
                return;
            }
            final Piece piece = new Piece(blueprint, turns, x, y, z, mirrorZ);
            this.pieces.add(piece);
            if (this.pieces.size() == 1) {
                this.box = piece.box.copy();
            }
            this.box.encapsulate(piece.box);
        }

        public boolean clashes(final StructureBox other) {
            for (final Piece piece : this.pieces) {
                if (piece.box.intersects(other)) {
                    return true;
                }
            }
            return false;
        }

        public long centerX() {
            return this.chunkX * 16 + 8;
        }

        public long centerZ() {
            return this.chunkZ * 16 + 8;
        }

        public boolean centerIn(final String... biomes) {
            final long x = this.centerX();
            final long z = this.centerZ();
            return this.world.biomeIn(x, this.world.ground.at(x, z) - 1, z, biomes);
        }
    }

    private record StartKey(int set, long x, long z) {
    }

    private final WorldProbe probe;
    private final List<StructureSet> sets = new ArrayList<>();
    private final Map<StartKey, Optional<Start>> startsCache = new ConcurrentHashMap<>();

    public StructureGenerator(final WorldProbe worldProbe, final StructureSet... structureSets) {
        this.probe = worldProbe;
        this.sets.addAll(Arrays.asList(structureSets));
    }

    /** 下界结构集（与 Perlite kNetherSets 一致；complex = {bastion_remnant, fortress}）。 */
    public static StructureGenerator nether(final WorldProbe probe, final StructureKind portal,
                                            final StructureKind bastion, final StructureKind fortress,
                                            final StructureKind fossil) {
        return new StructureGenerator(probe,
                new StructureSet(Grid.LEGACY, 40, 15, 34222645, 1, new StructureKind[] {portal}),
                new StructureSet(Grid.NETHER_COMPLEX, 30, 4, 30084232, 8,
                        new StructureKind[] {bastion, fortress}),
                new StructureSet(Grid.LEGACY, 2, 1, 14357921, 1, new StructureKind[] {fossil}));
    }

    // ═════════════ 种子（宽化 long） ═════════════

    /** Perlite RegionSeed：WrapMul(rx, 341873128712) + WrapMul(rz, 132897987541) + seed + salt。 */
    public static long regionSeed(final long levelSeedUint32, final long regionX, final long regionZ,
                                  final int salt) {
        final long region = BedrockWrap.wrapAdd(BedrockWrap.wrapMul(regionX, 341873128712L),
                BedrockWrap.wrapMul(regionZ, 132897987541L));
        return BedrockWrap.wrapAdd(BedrockWrap.wrapAdd(region, levelSeedUint32), salt);
    }

    /** Perlite LargeFeature：LegacyRandom(seed) 抽两长 → LegacyRandom(WrapMul(cx,a) ^ WrapMul(cz,b) ^ seed)。 */
    public static BedrockLegacyRandom largeFeature(final long seed, final long chunkX, final long chunkZ) {
        final BedrockLegacyRandom r = new BedrockLegacyRandom(seed);
        final long a = r.nextLong();
        final long b = r.nextLong();
        return new BedrockLegacyRandom(
                BedrockWrap.wrapMul(chunkX, a) ^ BedrockWrap.wrapMul(chunkZ, b) ^ seed);
    }

    public record NetherComplexCandidate(long chunkX, long chunkZ, boolean fortress) {
    }

    public static NetherComplexCandidate netherComplexInRegion(final long seed, final long regionX,
                                                               final long regionZ) {
        final BedrockMersenneTwister random = new BedrockMersenneTwister(
                (int) regionSeed(Integer.toUnsignedLong((int) seed), regionX, regionZ, 30084232));
        final int x = random.nextInt(26);
        final int z = random.nextInt(26);
        return new NetherComplexCandidate(regionX * 30 + x, regionZ * 30 + z, random.nextInt(6) < 2);
    }

    // ═════════════ 网格 ═════════════

    private StructurePos startIn(final StructureSet set, final long regionX, final long regionZ) {
        switch (set.grid()) {
            case NETHER_COMPLEX: {
                final NetherComplexCandidate candidate =
                        netherComplexInRegion(this.probe.seed, regionX, regionZ);
                return new StructurePos(candidate.chunkX(), candidate.chunkZ());
            }
            case LEGACY: {
                final int range = set.spacing() - set.separation();
                final BedrockLegacyRandom random = new BedrockLegacyRandom(
                        regionSeed(Integer.toUnsignedLong((int) this.probe.seed), regionX, regionZ, set.salt()));
                final int x = random.nextInt(range);
                final int z = random.nextInt(range);
                return new StructurePos(regionX * set.spacing() + x, regionZ * set.spacing() + z);
            }
            default:
                return null;
        }
    }

    private Start build(final StructureKind kind, final StructurePos at) {
        final Start start = new Start(this.probe, at.x(), at.z());
        start.type = kind.type();
        start.levelsGround = kind.levelsGround();
        kind.build().accept(start);
        return start.pieces.isEmpty() ? null : start;
    }

    private Start choose(final StructureSet set, final StructurePos at) {
        if (set.grid() == Grid.NETHER_COMPLEX) {
            final NetherComplexCandidate candidate = netherComplexInRegion(this.probe.seed,
                    Math.floorDiv(at.x(), set.spacing()), Math.floorDiv(at.z(), set.spacing()));
            return this.build(set.kinds()[candidate.fortress() ? 1 : 0], at);
        }
        final List<StructureKind> kinds = new ArrayList<>(Arrays.asList(set.kinds()));
        final BedrockLegacyRandom random = largeFeature(this.probe.seed, at.x(), at.z());
        while (!kinds.isEmpty()) {
            final int chosen = kinds.size() > 1 ? random.nextInt(kinds.size()) : 0;
            final Start start = this.build(kinds.get(chosen), at);
            if (start != null) {
                return start;
            }
            kinds.remove(chosen);
        }
        return null;
    }

    private Start startOf(final int setIndex, final StructurePos at) {
        final StartKey key = new StartKey(setIndex, at.x(), at.z());
        final Optional<Start> cached = this.startsCache.get(key);
        if (cached != null) {
            return cached.orElse(null);
        }
        final Start start = this.choose(this.sets.get(setIndex), at);
        if (this.startsCache.size() > 16384) {
            this.startsCache.clear();
        }
        this.startsCache.put(key, Optional.ofNullable(start));
        return start;
    }

    public List<Start> startsNear(final long chunkX, final long chunkZ) {
        final StructureBox chunk = new StructureBox(chunkX * 16, this.probe.minY, chunkZ * 16,
                chunkX * 16 + 15, this.probe.maxY, chunkZ * 16 + 15);
        final List<Start> found = new ArrayList<>();
        for (int i = 0; i < this.sets.size(); ++i) {
            final StructureSet set = this.sets.get(i);
            for (long rx = Math.floorDiv(chunkX - set.reach(), set.spacing());
                 rx <= Math.floorDiv(chunkX + set.reach(), set.spacing()); ++rx) {
                for (long rz = Math.floorDiv(chunkZ - set.reach(), set.spacing());
                     rz <= Math.floorDiv(chunkZ + set.reach(), set.spacing()); ++rz) {
                    final StructurePos at = this.startIn(set, rx, rz);
                    if (at == null) {
                        continue;
                    }
                    if (Math.abs(at.x() - chunkX) > set.reach() || Math.abs(at.z() - chunkZ) > set.reach()) {
                        continue;
                    }
                    final Start start = this.startOf(i, at);
                    if (start != null && start.box.intersects(chunk)) {
                        found.add(start);
                    }
                }
            }
        }
        return found;
    }

    // ═════════════ 写入 ═════════════

    private static boolean nameHas(final int block, final String... parts) {
        final String name = BedrockBlocks.nameOf(BedrockBlocks.runtime(block));
        for (final String part : parts) {
            if (name.contains(part)) {
                return true;
            }
        }
        return false;
    }

    /** Writes pieces into one chunk. */
    private final class ChunkWriter {
        final StructureColumn out;
        final long baseX;
        final long baseZ;
        final int[] ground = new int[256];

        ChunkWriter(final long chunkX, final long chunkZ, final StructureColumn out) {
            this.out = out;
            this.baseX = chunkX * 16;
            this.baseZ = chunkZ * 16;
        }

        StructureBox chunk() {
            return new StructureBox(this.baseX, StructureGenerator.this.probe.minY, this.baseZ,
                    this.baseX + 15, StructureGenerator.this.probe.maxY, this.baseZ + 15);
        }

        /** The ground before any piece stands on it, one above its highest block. */
        void measureGround() {
            for (int x = 0; x < 16; ++x) {
                for (int z = 0; z < 16; ++z) {
                    int y = StructureGenerator.this.probe.maxY;
                    while (y > StructureGenerator.this.probe.minY && this.out.get(x, y, z) == 0) {
                        --y;
                    }
                    this.ground[x * 16 + z] = y + 1;
                }
            }
        }

        void write(final Piece piece, final boolean levelsGround) {
            if (levelsGround) {
                this.levelGround(piece);
            }
            if (piece.sandstoneFrom != null) {
                this.propOnSandstone(piece);
            }
            this.placeSupports(piece);
            this.placeBlocks(piece);
            this.placeExtras(piece);
        }

        @FunctionalInterface
        interface ColumnVisit {
            void visit(int x, int z);
        }

        void forColumns(final StructureBox box, final ColumnVisit visit) {
            for (long x = Math.max(box.x0, this.baseX); x <= Math.min(box.x1, this.baseX + 15); ++x) {
                for (long z = Math.max(box.z0, this.baseZ); z <= Math.min(box.z1, this.baseZ + 15); ++z) {
                    visit.visit((int) (x - this.baseX), (int) (z - this.baseZ));
                }
            }
        }

        void set(final int x, final int y, final int z, final int block) {
            this.out.set(x, y, z, block);
        }

        /** Cuts the ground away above the piece's floor and builds it up below. */
        void levelGround(final Piece piece) {
            final int dirt = BedrockBlocks.id("dirt");
            final int grass = BedrockBlocks.id("grass_block");
            this.forColumns(piece.box, (x, z) -> {
                final int topY = this.ground[x * 16 + z] - 1;
                final int top = this.out.get(x, topY, z);
                final int under = top == grass ? dirt : top;
                for (int y = piece.box.y0 + 1; y <= Math.min(piece.box.y1, StructureGenerator.this.probe.maxY); ++y) {
                    final int here = this.out.get(x, y, z);
                    if (here != 0 && !nameHas(here, "water")) {
                        this.set(x, y, z, 0);
                    }
                }
                for (int depth = 0; depth < 12; ++depth) {
                    final int y = piece.box.y0 - depth;
                    final int here = y > StructureGenerator.this.probe.minY ? this.out.get(x, y, z) : dirt;
                    if (here != 0 && !nameHas(here, "water")) {
                        break;
                    }
                    this.set(x, y, z, depth > 0 ? under : top == dirt ? grass : top);
                }
            });
        }

        void propOnSandstone(final Piece piece) {
            final int sandstone = BedrockBlocks.id("sandstone");
            this.forColumns(piece.box, (x, z) -> {
                for (int y = piece.sandstoneFrom; y > StructureGenerator.this.probe.minY; --y) {
                    final int here = this.out.get(x, y, z);
                    if (here != 0 && !nameHas(here, "water", "lava", "short_grass", "tall_grass", "deadbush",
                            "cactus", "snow_layer", "fern", "bush")) {
                        break;
                    }
                    this.set(x, y, z, sandstone);
                }
            });
        }

        void placeSupports(final Piece piece) {
            final int brick = BedrockBlocks.id("nether_brick");
            for (final int[] support : piece.blueprint.supports()) {
                final long[] world = piece.worldXZ(support[0], support[1]);
                final long x = world[0] - this.baseX;
                final long z = world[1] - this.baseZ;
                if (x < 0 || x > 15 || z < 0 || z > 15) {
                    continue;
                }
                for (int y = piece.y - 1; y > StructureGenerator.this.probe.minY; --y) {
                    final int here = this.out.get((int) x, y, (int) z);
                    if (here != 0 && !nameHas(here, "lava")) {
                        break;
                    }
                    this.set((int) x, y, (int) z, brick);
                }
            }
        }

        void placeBlocks(final Piece piece) {
            final Blueprint blueprint = piece.blueprint;
            this.forColumns(piece.box, (x, z) -> {
                final long[] local = Blueprint.turned(-piece.turns, this.baseX + x - piece.x,
                        this.baseZ + z - piece.z);
                final int localX = (int) local[0];
                final int mirroredZ = (int) local[1];
                final int localZ = piece.mirrorZ ? -mirroredZ : mirroredZ;
                for (int y = 0; y < blueprint.sizeY; ++y) {
                    final int state = blueprint.at(localX, y, localZ);
                    if (state != 0) {
                        this.set(x, piece.y + y, z, piece.blocks[state - 1]);
                    }
                }
            });
        }

        void placeExtras(final Piece piece) {
            // Chests are already written as blocks (the loot table would need block entity data).
            // Mobs clear their cell (Perlite then records the entity for the server).
            for (final Blueprint.Extra mob : piece.blueprint.mobs()) {
                final long[] world = piece.worldXZ(mob.x(), mob.z());
                if (world[0] >= this.baseX && world[0] <= this.baseX + 15 && world[1] >= this.baseZ
                        && world[1] <= this.baseZ + 15) {
                    this.set((int) (world[0] - this.baseX), piece.y + mob.y(), (int) (world[1] - this.baseZ), 0);
                }
            }
        }
    }

    /** Writes what falls in the chunk (下界：只做结构，不做主世界的 dungeon/desert well/geode)。 */
    public void place(final long chunkX, final long chunkZ, final StructureColumn out) {
        final ChunkWriter writer = new ChunkWriter(chunkX, chunkZ, out);
        final StructureBox chunk = writer.chunk();
        final List<Start> starts = this.startsNear(chunkX, chunkZ);
        for (final Start start : starts) {
            if (start.levelsGround) {
                writer.measureGround();
                break;
            }
        }
        for (final Start start : starts) {
            for (final Piece piece : start.pieces) {
                if (piece.box.intersects(chunk)) {
                    writer.write(piece, start.levelsGround);
                }
            }
        }
    }

    /** 供测试与调试：最近的结构起始点（Perlite Locate 的简化版）。 */
    public StructurePos locate(final String type, final long blockX, final long blockZ, final int radius) {
        final long cx = blockX >> 4;
        final long cz = blockZ >> 4;
        for (int i = 0; i < this.sets.size(); ++i) {
            final StructureSet set = this.sets.get(i);
            boolean matches = false;
            for (final StructureKind kind : set.kinds()) {
                if (kind.type().equals(type)) {
                    matches = true;
                    break;
                }
            }
            if (!matches) {
                continue;
            }
            double best = Double.MAX_VALUE;
            StructurePos bestPos = null;
            for (long rx = Math.floorDiv(cx - radius, set.spacing());
                 rx <= Math.floorDiv(cx + radius, set.spacing()); ++rx) {
                for (long rz = Math.floorDiv(cz - radius, set.spacing());
                     rz <= Math.floorDiv(cz + radius, set.spacing()); ++rz) {
                    final StructurePos at = this.startIn(set, rx, rz);
                    if (at == null) {
                        continue;
                    }
                    final double d = Math.hypot(at.x() - cx, at.z() - cz);
                    if (d >= best) {
                        continue;
                    }
                    final Start start = this.startOf(i, at);
                    if (start != null && start.type.equals(type)) {
                        best = d;
                        bestPos = new StructurePos((start.box.x0 + start.box.x1) / 2,
                                (start.box.z0 + start.box.z1) / 2);
                    }
                }
            }
            if (bestPos != null) {
                return bestPos;
            }
        }
        return null;
    }
}
