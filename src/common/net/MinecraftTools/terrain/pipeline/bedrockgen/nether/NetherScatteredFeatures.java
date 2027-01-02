package net.MinecraftTools.terrain.pipeline.bedrockgen.nether;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.ChunkKey;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockOreVein;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockSeeds;

/**
 * 🔧 Perlite 逐位转译：levelgen/nether/ScatteredFeatures（基岩版下界散布特征：泉水、火、萤石、
 * 蘑菇、金/石英/岩浆块/砾石/黑石矿脉、远古残骸、灵魂沙）。
 *
 * <p>逐位照抄 Perlite 的 ScatterSchedule 抽取顺序与 r.Skip；DebrisSchedule 的 5 簇随机游走；
 * PlaceSoulSand 的 z→y→x 抽取顺序；OreVein 形状消费同一个 MersenneTwister 流。
 */
public final class NetherScatteredFeatures {
    private static final int CACHE_LIMIT = 256;

    private NetherScatteredFeatures() {
    }

    public enum ScatterKind {
        OPEN_SPRING, FIRE, GLOWSTONE, BROWN_MUSHROOM, RED_MUSHROOM, GOLD, QUARTZ, CLOSED_SPRING, MAGMA, GRAVEL,
        BLACKSTONE
    }

    public interface ScatterVisitor {
        void visit(ScatterKind kind, long x, int y, long z, int size, BedrockMersenneTwister random);
    }

    public static BedrockMersenneTwister decorationRandom(final long seed, final long cx, final long cz) {
        final int level = (int) seed;
        return new BedrockMersenneTwister(
                BedrockSeeds.decorationSeed(level, BedrockSeeds.largeFeatureMultipliers(level), cx, cz));
    }

    private static void scatter(final BedrockMersenneTwister r, final ScatterVisitor visit, final long cx,
                                final long cz, final ScatterKind kind, final int count, final int offset,
                                final int bottom, final int range, final int size) {
        for (int i = 0; i < count; ++i) {
            final long x = cx * 16 + offset + r.nextInt(16);
            final int y = bottom + r.nextInt(range);
            final long z = cz * 16 + offset + r.nextInt(16);
            visit.visit(kind, x, y, z, size, r);
        }
    }

    public static void scatterSchedule(final long seed, final long cx, final long cz, final ScatterVisitor visit) {
        final BedrockMersenneTwister r = decorationRandom(seed, cx, cz);
        scatter(r, visit, cx, cz, ScatterKind.OPEN_SPRING, 8, 8, 4, 120, 0);
        final int fire = r.nextInt(r.nextInt(10) + 1) + 1;
        scatter(r, visit, cx, cz, ScatterKind.FIRE, fire, 8, 4, 120, 0);
        final int glow = r.nextInt(r.nextInt(10) + 1);
        scatter(r, visit, cx, cz, ScatterKind.GLOWSTONE, glow, 8, 4, 120, 0);
        scatter(r, visit, cx, cz, ScatterKind.GLOWSTONE, 10, 8, 0, 128, 0);
        r.skip(1);
        scatter(r, visit, cx, cz, ScatterKind.BROWN_MUSHROOM, 1, 8, 0, 128, 0);
        r.skip(1);
        scatter(r, visit, cx, cz, ScatterKind.RED_MUSHROOM, 1, 8, 0, 128, 0);
        scatter(r, visit, cx, cz, ScatterKind.GOLD, 10, 0, 10, 108, 10);
        scatter(r, visit, cx, cz, ScatterKind.QUARTZ, 16, 0, 10, 108, 14);
        scatter(r, visit, cx, cz, ScatterKind.CLOSED_SPRING, 16, 0, 10, 108, 0);
        scatter(r, visit, cx, cz, ScatterKind.MAGMA, 9, 0, 23, 14, 28);
        scatter(r, visit, cx, cz, ScatterKind.GRAVEL, 2, 0, 5, 32, 33);
        scatter(r, visit, cx, cz, ScatterKind.BLACKSTONE, 2, 0, 5, 32, 33);
    }

    private static int difference(final BedrockMersenneTwister r, final int bound) {
        final int first = r.nextInt(bound);
        return first - r.nextInt(bound);
    }

    /** A lava source in rock with one open side, or with none when closed. */
    private static void placeSpring(final NetherView.SourceView v, final long x, final int y, final long z,
                                    final boolean closed) {
        final int rock = v.blocks.netherrack;
        if (v.get(x, y + 1, z) != rock || (v.get(x, y, z) != rock && !v.air(x, y, z))) {
            return;
        }
        int solid = 0;
        int open = 0;
        final int[][] sides = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, -1, 0}};
        for (final int[] d : sides) {
            final int n = v.get(x + d[0], y + d[1], z + d[2]);
            if (n == rock) {
                solid++;
            }
            if (n == 0) {
                open++;
            }
        }
        if (closed ? solid == 5 : solid == 4 && open == 1) {
            v.set(x, y, z, v.blocks.lava);
        }
    }

    private static void growGlowstone(final NetherView.SourceView v, final BedrockMersenneTwister r,
                                      final long x, final int y, final long z) {
        final NetherView.FeatureBlocks id = v.blocks;
        final int above = v.get(x, y + 1, z);
        if (!v.air(x, y, z) || (above != id.netherrack && above != id.basalt && above != id.blackstone)) {
            return;
        }
        v.set(x, y, z, id.glowstone);
        final int[][] neighbours = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
        for (int i = 0; i < 1500; ++i) {
            final long pz = z + difference(r, 8);
            final int py = y - r.nextInt(12);
            final long px = x + difference(r, 8);
            if (!v.air(px, py, pz)) {
                continue;
            }
            int touching = 0;
            for (final int[] d : neighbours) {
                if (v.get(px + d[0], py + d[1], pz + d[2]) == id.glowstone) {
                    touching++;
                }
            }
            if (touching == 1) {
                v.set(px, py, pz, id.glowstone);
            }
        }
    }

    private static void placePatch(final NetherView.SourceView v, final BedrockMersenneTwister r,
                                   final ScatterKind kind, final long x, final int y, final long z) {
        final NetherView.FeatureBlocks id = v.blocks;
        for (int i = 0; i < 64; ++i) {
            final long pz = z + difference(r, 8);
            final int py = y + difference(r, 4);
            final long px = x + difference(r, 8);
            if (!v.air(px, py, pz)) {
                continue;
            }
            final int below = v.get(px, py - 1, pz);
            if (kind == ScatterKind.FIRE) {
                if (below == id.netherrack) {
                    v.set(px, py, pz, id.fire);
                } else if (below == id.soulSoil || below == id.soulSand) {
                    v.set(px, py, pz, id.soulFire);
                }
            } else if (below == id.netherrack || below == id.crimsonNylium || below == id.warpedNylium
                    || below == id.soulSoil) {
                v.set(px, py, pz, kind == ScatterKind.BROWN_MUSHROOM ? id.brownMushroom : id.redMushroom);
            }
        }
    }

    private static int oreOf(final ScatterKind kind, final NetherView.FeatureBlocks id) {
        return switch (kind) {
            case GOLD -> id.gold;
            case QUARTZ -> id.quartz;
            case MAGMA -> id.magma;
            case GRAVEL -> id.gravel;
            default -> id.blackstone;
        };
    }

    private static NetherView.SourceBlocks scatteredBlocks(final NetherView.View view, final long seed,
                                                          final long cx, final long cz) {
        final NetherView.SourceView v = new NetherView.SourceView(view, cx, cz);
        scatterSchedule(seed, cx, cz, (kind, x, y, z, size, random) -> {
            switch (kind) {
                case OPEN_SPRING, CLOSED_SPRING -> placeSpring(v, x, y, z, kind == ScatterKind.CLOSED_SPRING);
                case GLOWSTONE -> growGlowstone(v, random, x, y, z);
                case FIRE, BROWN_MUSHROOM, RED_MUSHROOM -> placePatch(v, random, kind, x, y, z);
                default -> {
                    final int ore = oreOf(kind, v.blocks);
                    new BedrockOreVein(random, x, y, z, size).forEach((bx, by, bz) -> {
                        if (v.get(bx, by, bz) == v.blocks.netherrack) {
                            v.set(bx, by, bz, ore);
                        }
                    });
                }
            }
        });
        return v.written;
    }

    public static void placeScattered(final NetherView.View view, final long seed,
                                      final Map<ChunkKey, NetherView.SourceBlocks> sources) {
        // Every shape stays within its source chunk and that chunk's east and south neighbours.
        for (int oz = -1; oz <= 0; ++oz) {
            for (int ox = -1; ox <= 0; ++ox) {
                final long cx = view.chunkX + ox;
                final long cz = view.chunkZ + oz;
                final ChunkKey key = new ChunkKey(cx, cz);
                NetherView.SourceBlocks placed = sources.get(key);
                if (placed == null) {
                    placed = scatteredBlocks(view, seed, cx, cz);
                    if (sources.size() > CACHE_LIMIT) {
                        sources.clear();
                    }
                    sources.put(key, placed);
                }
                view.place(placed, cx, cz);
            }
        }
    }

    public static final class DebrisCluster {
        public final int[] origin = new int[3];
        public final int[][] candidates = new int[3][3];
        public int count = 0;
    }

    public interface DebrisVisitor {
        void visit(DebrisCluster cluster);
    }

    /**
     * Ancient debris: up to three candidates by origin, each found by a longer random walk. The biome's
     * own decoration uses the first `biomeDraws` words of the stream.
     */
    public static void debrisSchedule(final long seed, final long cx, final long cz, final int biomeDraws,
                                      final DebrisVisitor visit) {
        final BedrockMersenneTwister r = decorationRandom(seed, cx, cz);
        r.skip(biomeDraws);
        final int[][] directions = {{0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};
        for (int i = 0; i < 5; ++i) {
            final DebrisCluster c = new DebrisCluster();
            c.origin[0] = (int) (cx * 16 + r.nextInt(16));
            c.origin[1] = 8 + r.nextInt(i < 2 ? 16 : 112);
            c.origin[2] = (int) (cz * 16 + r.nextInt(16));
            c.count = r.nextInt(i < 2 ? 4 : 3);
            for (int j = 0; j < c.count; ++j) {
                final int[] pos = c.origin.clone();
                for (int step = 0; step < 2 * j; ++step) {
                    final int[] d = directions[r.nextInt(6)];
                    for (int axis = 0; axis < 3; ++axis) {
                        pos[axis] += d[axis];
                    }
                }
                c.candidates[j] = pos;
            }
            visit.visit(c);
        }
    }

    public static void placeAncientDebris(final NetherView.View view, final long seed) {
        final int[][] sides = {{0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};
        final NetherView.FeatureBlocks id = view.blocks;
        for (int oz = -1; oz <= 1; ++oz) {
            for (int ox = -1; ox <= 1; ++ox) {
                final long cx = view.chunkX + ox;
                final long cz = view.chunkZ + oz;
                final NetherView.SourceView v = new NetherView.SourceView(view, cx, cz);
                final int draws = view.biomeAt(cx * 16 + 8, cz * 16 + 8) == NetherView.K_SOUL_SAND_VALLEY_ID ? 2 : 1;
                debrisSchedule(seed, cx, cz, draws, cluster -> {
                    for (int i = 0; i < cluster.count; ++i) {
                        final int[] c = cluster.candidates[i];
                        final long x = c[0];
                        final int y = c[1];
                        final long z = c[2];
                        final int old = v.get(x, y, z);
                        if (old != id.netherrack && old != id.basalt && old != id.blackstone) {
                            continue;
                        }
                        boolean exposed = false;
                        for (final int[] d : sides) {
                            exposed |= v.air(x + d[0], y + d[1], z + d[2]);
                        }
                        if (!exposed) {
                            v.set(x, y, z, id.debris);
                        }
                    }
                });
                view.place(v.written, cx, cz);
            }
        }
    }

    public static void placeSoulSand(final NetherView.View view, final long seed) {
        final int count = 12;
        final int size = 12;
        final int level = (int) seed;
        final long[] multipliers = BedrockSeeds.largeFeatureMultipliers(level);
        final int rule = BedrockSeeds.featureRuleHash("minecraft:nether_soul_sand_underground_feature_rules");
        final NetherView.FeatureBlocks id = view.blocks;
        for (int oz = -2; oz <= 1; ++oz) {
            for (int ox = -2; ox <= 1; ++ox) {
                final long cx = view.chunkX + ox;
                final long cz = view.chunkZ + oz;
                if (!view.hasBiome(cx, cz, NetherView.K_SOUL_SAND_VALLEY_ID)) {
                    continue;
                }
                final int ruleSeed = BedrockSeeds.featureRuleSeed(
                        BedrockSeeds.decorationSeed(level, multipliers, cx, cz), rule);
                final BedrockMersenneTwister scatter = new BedrockMersenneTwister(ruleSeed);
                final BedrockMersenneTwister shape = new BedrockMersenneTwister(ruleSeed);
                for (int n = 0; n < count; ++n) {
                    final long z = cz * 16 + scatter.nextInt(16);
                    final int y = scatter.nextInt(32);
                    final long x = cx * 16 + scatter.nextInt(16);
                    if (view.biomeAt(x, z) != NetherView.K_SOUL_SAND_VALLEY_ID) {
                        continue;
                    }
                    new BedrockOreVein(shape, x, y, z, size).forEach((bx, by, bz) -> {
                        if ((bx >> 4) == view.chunkX && (bz >> 4) == view.chunkZ
                                && view.get(bx, by, bz) == id.netherrack) {
                            view.set(bx, by, bz, id.soulSand);
                        }
                    });
                }
            }
        }
    }

    /** 装饰缓存（源 chunk → SourceBlocks；每 NetherBackend 一份，跨 chunk 并发安全）。 */
    public static Map<ChunkKey, NetherView.SourceBlocks> newSourceCache() {
        return new ConcurrentHashMap<>();
    }
}
