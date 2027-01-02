package net.MinecraftTools.terrain.pipeline.bedrockgen.nether;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockLegacyRandom;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockSeeds;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockWrap;

/**
 * 🔧 Perlite 逐位转译：levelgen/nether/NetherPlants（基岩版下界植被：巨型菌、藤蔓、玄武岩柱、
 * 9 条小植物规则）。
 *
 * <p>逐位照抄 Perlite：PlaceFungi 的 x/z/y 抽取顺序与规则种子 FeatureRuleSeed(DecorationSeed,
 * FeatureRuleHash(name))；PlaceVines 先 16 次 NextInt(16) 占位，再 6×64 次三角偏移与 10 条垂泪藤
 * （长度每块重抽）；PlaceBasaltColumns 4 根；PlaceRule 的 triangle 顺序 pz→py→px、Near 外 skip
 * 7×tries。
 */
public final class NetherPlants {
    private NetherPlants() {
    }

    private record PlantRule(String name, int biome, int count, int tries, int minY, int block) {
    }

    /** 64 位装饰种子（藤蔓与玄武岩柱）：LegacyRandom(seed) 抽两长 |1 → minX*a + minZ*b ^ seed。 */
    private static long legacyDecorationSeed(final long seed, final long minX, final long minZ) {
        final BedrockLegacyRandom r = new BedrockLegacyRandom(seed);
        final long a = r.nextLong() | 1L;
        final long b = r.nextLong() | 1L;
        return BedrockWrap.wrapAdd(BedrockWrap.wrapMul(minX, a), BedrockWrap.wrapMul(minZ, b)) ^ seed;
    }

    private static void placeFungi(final NetherView.View v, final long seed, final long cx, final long cz,
                                   final boolean warped) {
        final int level = (int) seed;
        final int ruleSeed = BedrockSeeds.featureRuleSeed(
                BedrockSeeds.decorationSeed(level, BedrockSeeds.largeFeatureMultipliers(level), cx, cz),
                BedrockSeeds.featureRuleHash(warped ? "minecraft:huge_warped_fungus_feature"
                        : "minecraft:huge_crimson_fungus_feature"));
        final BedrockMersenneTwister scatter = new BedrockMersenneTwister(ruleSeed);
        final BedrockMersenneTwister shape = new BedrockMersenneTwister(ruleSeed);
        for (int n = 0; n < 8; ++n) {
            final long x = cx * 16 + scatter.nextInt(16);
            final long z = cz * 16 + scatter.nextInt(16);
            final int y = scatter.nextInt(120);
            if (v.biomeAt(x, z) == (warped ? NetherView.K_WARPED_FOREST_ID : NetherView.K_CRIMSON_FOREST_ID)) {
                NetherHugeFungus.growHugeFungus(v, shape, x, y, z, warped);
            }
        }
    }

    private static int difference(final BedrockLegacyRandom r, final int bound) {
        final int first = r.nextInt(bound);
        return first - r.nextInt(bound);
    }

    private static void placeVines(final NetherView.View v, final BedrockLegacyRandom r, final long minX,
                                   final long minZ, final boolean warped) {
        final NetherView.FeatureBlocks id = v.blocks;
        final int nylium = warped ? id.warpedNylium : id.crimsonNylium;
        for (int n = 0; n < 16; ++n) {
            r.nextInt(16);
        }
        // Vines follow the draws of the plant patches that once shared their stream.
        for (int n = 0; n < 6; ++n) {
            final long x = minX + r.nextInt(16);
            final long z = minZ + r.nextInt(16);
            final int y = r.nextInt(128);
            for (int i = 0; i < 64; ++i) {
                final int dx = difference(r, 8);
                final int dy = difference(r, 4);
                final int dz = difference(r, 8);
                if (v.air(x + dx, y + dy, z + dz) && v.get(x + dx, y + dy - 1, z + dz) == nylium) {
                    r.nextInt(warped ? 3 : 4);
                }
            }
        }
        for (int n = 0; n < 10; ++n) {
            final long x = minX + r.nextInt(16);
            final long z = minZ + r.nextInt(16);
            final int y = r.nextInt(128);
            if (!v.air(x, y, z)
                    || (warped ? v.get(x, y - 1, z) != nylium : v.get(x, y + 1, z) != id.netherrack)) {
                continue;
            }
            // The length is drawn again for every block.
            for (int k = 0; k < 1 + r.nextInt(8) && v.air(x, warped ? y + k : y - k, z); ++k) {
                v.set(x, warped ? y + k : y - k, z, warped ? id.twistingVines : id.weepingVines);
            }
        }
    }

    private static void placeBasaltColumns(final NetherView.View v, final BedrockLegacyRandom r, final long minX,
                                           final long minZ) {
        for (int n = 0; n < 4; ++n) {
            final long x = minX + r.nextInt(16);
            final long z = minZ + r.nextInt(16);
            for (int y = 32; y < 110; ++y) {
                if (!v.air(x, y, z) || v.air(x, y - 1, z)) {
                    continue;
                }
                final int height = 1 + r.nextInt(5);
                final int reach = r.nextInt(3);
                for (int dx = -reach; dx <= reach; ++dx) {
                    for (int dz = -reach; dz <= reach; ++dz) {
                        for (int k = 0; k < height - Math.abs(dx) - Math.abs(dz); ++k) {
                            if (v.air(x + dx, y + k, z + dz)) {
                                v.set(x + dx, y + k, z + dz, v.blocks.basalt);
                            }
                        }
                    }
                }
                break;
            }
        }
    }

    private static PlantRule[] plantRules(final NetherView.FeatureBlocks id) {
        return new PlantRule[] {
                new PlantRule("minecraft:crimson_feature", NetherView.K_CRIMSON_FOREST_ID, 24, 24, 33, id.crimsonFungus),
                new PlantRule("minecraft:crimson_fungus_warped_feature", NetherView.K_WARPED_FOREST_ID, 1, 24, 33, id.crimsonFungus),
                new PlantRule("minecraft:crimson_roots_feature", NetherView.K_CRIMSON_FOREST_ID, 80, 64, 0, id.crimsonRoots),
                new PlantRule("minecraft:crimson_roots_soul_sand_valley_feature", NetherView.K_SOUL_SAND_VALLEY_ID, 1, 64, 0, id.crimsonRoots),
                new PlantRule("minecraft:crimson_roots_warped_feature", NetherView.K_WARPED_FOREST_ID, 1, 64, 0, id.crimsonRoots),
                new PlantRule("minecraft:nether_sprouts_feature_rules", NetherView.K_WARPED_FOREST_ID, 128, 64, 0, id.sprouts),
                new PlantRule("minecraft:warped_fungus_crimson_feature", NetherView.K_CRIMSON_FOREST_ID, 2, 24, 33, id.warpedFungus),
                new PlantRule("minecraft:warped_fungus_feature", NetherView.K_WARPED_FOREST_ID, 20, 24, 33, id.warpedFungus),
                new PlantRule("minecraft:warped_roots_feature", NetherView.K_WARPED_FOREST_ID, 32, 64, 0, id.warpedRoots)
        };
    }

    private static int triangle(final BedrockMersenneTwister shape, final int radius) {
        return shape.nextInt(radius + 1) + shape.nextInt(radius + 1) - radius;
    }

    private static void placeRule(final NetherView.View v, final PlantRule rule, final int ruleSeed,
                                  final long cx, final long cz) {
        final NetherView.FeatureBlocks id = v.blocks;
        final int plant = rule.block();
        final BedrockMersenneTwister scatter = new BedrockMersenneTwister(ruleSeed);
        final BedrockMersenneTwister shape = new BedrockMersenneTwister(ruleSeed);
        for (int n = 0; n < rule.count(); ++n) {
            final long x = cx * 16 + scatter.nextInt(16);
            final long z = cz * 16 + scatter.nextInt(16);
            final int y = rule.minY() + scatter.nextInt(120 - rule.minY());
            if (v.biomeAt(x, z) != rule.biome()) {
                continue;
            }
            if (!v.near(x, z, 8)) {
                shape.skip(7 * rule.tries());
                continue;
            }
            for (int k = 0; k < rule.tries(); ++k) {
                final long pz = z + triangle(shape, 8);
                final int py = y + triangle(shape, 4);
                final long px = x + triangle(shape, 8);
                shape.skip(1);
                if (!v.near(px, pz, 0) || !v.air(px, py, pz)) {
                    continue;
                }
                final int below = v.get(px, py - 1, pz);
                if (below == id.warpedNylium || below == id.crimsonNylium
                        || (plant != id.sprouts && below == id.soulSoil)) {
                    v.set(px, py, pz, plant);
                }
            }
        }
    }

    public static void placeFungiAndBasalt(final NetherView.View view, final long seed) {
        for (int oz = -1; oz <= 1; ++oz) {
            for (int ox = -1; ox <= 1; ++ox) {
                final long cx = view.chunkX + ox;
                final long cz = view.chunkZ + oz;
                final long minX = cx * 16L;
                final long minZ = cz * 16L;
                final int biome = view.biomeAt(minX + 8, minZ + 8);
                final long decorationSeed = legacyDecorationSeed(seed, minX, minZ);
                if (biome == NetherView.K_CRIMSON_FOREST_ID || biome == NetherView.K_WARPED_FOREST_ID) {
                    final boolean warped = biome == NetherView.K_WARPED_FOREST_ID;
                    placeFungi(view, seed, cx, cz, warped);
                    placeVines(view, new BedrockLegacyRandom(decorationSeed + 4 + 10000L * 9), minX, minZ, warped);
                } else if (biome == NetherView.K_BASALT_DELTAS_ID) {
                    placeBasaltColumns(view, new BedrockLegacyRandom(decorationSeed + 4 + 10000L * 2), minX, minZ);
                }
            }
        }
    }

    public static void placeSmallPlants(final NetherView.View view, final long seed) {
        final int level = (int) seed;
        final long[] multipliers = BedrockSeeds.largeFeatureMultipliers(level);
        final PlantRule[] rules = plantRules(view.blocks);
        for (int oz = -1; oz <= 1; ++oz) {
            for (int ox = -1; ox <= 1; ++ox) {
                final long cx = view.chunkX + ox;
                final long cz = view.chunkZ + oz;
                final int base = BedrockSeeds.decorationSeed(level, multipliers, cx, cz);
                for (final PlantRule rule : rules) {
                    if (view.hasBiome(cx, cz, rule.biome())) {
                        placeRule(view, rule,
                                BedrockSeeds.featureRuleSeed(base, BedrockSeeds.featureRuleHash(rule.name())),
                                cx, cz);
                    }
                }
            }
        }
    }
}
