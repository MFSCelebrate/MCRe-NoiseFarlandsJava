package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.ChunkKey;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockFeatures.Feature;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockRegionView.Column;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockRegionView.RawSurface;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockRegionView.SourceBlocks;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockRegionView.Vec3i;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockRegionView.View;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockSeeds;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface.BedrockBiomeTraits;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockBiomeTable;

/**
 * 🔧 Perlite 逐位转译：feature/OverworldFeatures.cpp（规则表 49 条 + SourcePass + BlocksOf + Decorate）。
 *
 * <p>照抄：规则表的构造顺序（id 分配顺序一致）；Underground/Surface/Flower 三组 passEnds；
 * SourcePass 的 FeatureRuleSeed/scatter/chance/坐标（x,z 先、y 后）/BiomeAt；Decorate 的 3x3 source
 * 循环与 PlaceIn(out, -dx, -dz)；sources 缓存（HashMap）。
 */
public final class BedrockOverworldFeatures {
    /** Rule。 */
    public static final class Rule {
        final int salt;
        final boolean[] biomes; // 按网络 id（256）
        final int count;
        final double chance;
        final int[] heights; // null = surface
        final Feature feature;

        Rule(final int salt, final boolean[] biomes, final int count, final double chance, final int[] heights, final Feature feature) {
            this.salt = salt;
            this.biomes = biomes;
            this.count = count;
            this.chance = chance;
            this.heights = heights;
            this.feature = feature;
        }
    }

    private final int seed;
    private final long[] multipliers;
    private final List<Rule> rules = new ArrayList<>();
    private final int[] passEnds = new int[3];
    private final Map<ChunkKey, SourceBlocks> sources = new java.util.concurrent.ConcurrentHashMap<>();

    public BedrockOverworldFeatures(final long worldSeed) {
        this.seed = (int) worldSeed;
        this.multipliers = BedrockSeeds.largeFeatureMultipliers(this.seed);
        this.rules.addAll(undergroundRules());
        this.passEnds[0] = this.rules.size();
        this.rules.addAll(surfaceRules());
        this.passEnds[1] = this.rules.size();
        this.rules.addAll(flowerRules());
        this.passEnds[2] = this.rules.size();
    }

    private static Rule underground(final String name, final String biomes, final int count, final int low, final int high, final Feature feature) {
        return new Rule(BedrockSeeds.featureRuleHash(name), biomesTagged(biomes), count, 1.0, new int[] {low, high}, feature);
    }

    private static Rule onSurface(final String name, final String biomes, final int count, final Feature feature, final double chance) {
        return new Rule(BedrockSeeds.featureRuleHash(name), biomesTagged(biomes), count, chance, null, feature);
    }

    private static List<Rule> undergroundRules() {
        final List<Rule> out = new ArrayList<>();
        final BedrockFeatures.Ore gold = new BedrockFeatures.Ore("gold_ore", 9, 0.5f);
        out.add(underground("perlite:badlands_extra_gold", "badlands", 20, 32, 128, gold));
        out.add(underground("perlite:coal_ore_overworld_rule", "overworld", 20, 0, 256, new BedrockFeatures.Ore("coal_ore", 17, 0.0f)));
        out.add(underground("perlite:copper_ore_overworld_rule", "overworld", 12, -16, 112, new BedrockFeatures.Ore("copper_ore", 10, 0.0f)));
        out.add(underground("perlite:diamond_ore_overworld_rule", "overworld", 6, -64, 16, new BedrockFeatures.Ore("diamond_ore", 7, 0.5f)));
        out.add(underground("perlite:dripstone", "dripstone_caves", 64, -48, 48, new BedrockFeatures.PointedDripstone()));
        out.add(underground("perlite:emerald_ore_mountain_rule", "mountain", 5, -16, 256, new BedrockFeatures.Ore("emerald_ore", 3, 0.0f)));
        out.add(underground("perlite:gold_ore_overworld_rule", "overworld", 4, -64, 32, gold));
        out.add(underground("perlite:iron_ore_overworld_rule", "overworld", 14, -64, 72, new BedrockFeatures.Ore("iron_ore", 9, 0.0f)));
        out.add(underground("perlite:lapis_ore_overworld_rule", "overworld", 4, -64, 64, new BedrockFeatures.Ore("lapis_ore", 7, 0.0f)));
        out.add(underground("perlite:moss", "lush_caves", 48, -48, 48, new BedrockFeatures.MossVegetation()));
        out.add(underground("perlite:redstone_ore_overworld_rule", "overworld", 8, -64, 16, new BedrockFeatures.Ore("redstone_ore", 8, 0.0f)));
        return out;
    }

    private static List<Rule> surfaceRules() {
        final List<Rule> out = new ArrayList<>();
        final BedrockFeatures.Tree oak = new BedrockFeatures.Tree("oak", 4, 7, false);
        final BedrockFeatures.StackedPlant reeds = new BedrockFeatures.StackedPlant("reeds", 12, 1, 3, false);
        final int ripeBerries = BedrockBlocks.with(BedrockBlocks.id("sweet_berry_bush"), "growth", "3");
        out.add(onSurface("perlite:gravel_ocean", "ocean", 2, new BedrockFeatures.SedimentDisk("gravel", 6, 2), 1.0));
        out.add(onSurface("perlite:clay_river", "river", 2, new BedrockFeatures.SedimentDisk("clay", 4, 1), 1.0));
        out.add(onSurface("perlite:sand_ocean", "ocean", 2, new BedrockFeatures.SedimentDisk("sand", 7, 2), 1.0));
        out.add(onSurface("perlite:acacia_tree_savanna", "savanna", 2, new BedrockFeatures.Tree("acacia", 5, 8, false), 1.0));
        out.add(onSurface("perlite:bamboo_bamboo_jungle", "bamboo_jungle", 18, new BedrockFeatures.StackedPlant("bamboo", 1, 3, 9, true), 1.0));
        out.add(onSurface("perlite:birch_tree_birch", "birch", 6, new BedrockFeatures.Tree("birch", 5, 7, false), 1.0));
        out.add(onSurface("perlite:brown_mushroom_conifer", "conifer", 3, new BedrockFeatures.PlantPatch(BedrockBlocks.id("brown_mushroom"), 1, BedrockFeatures.PlantPatch.SOIL_ANY), 0.3));
        out.add(onSurface("perlite:cactus_desert", "desert", 7, new BedrockFeatures.StackedPlant("cactus", 8, 1, 3, false), 1.0));
        out.add(onSurface("perlite:cherry_tree_cherry_grove", "cherry_grove", 5, new BedrockFeatures.Tree("cherry", 5, 8, false), 1.0));
        out.add(onSurface("perlite:dark_oak_tree_dark_forest", "dark_forest", 7, new BedrockFeatures.Tree("dark_oak", 5, 8, false), 1.0));
        out.add(onSurface("perlite:dead_bush_desert", "desert", 5, new BedrockFeatures.PlantPatch(BedrockBlocks.id("deadbush"), 1, BedrockFeatures.PlantPatch.SOIL_DRY), 1.0));
        out.add(onSurface("perlite:firefly_bush_cluster_swamp", "swamp", 4, new BedrockFeatures.PlantPatch(BedrockBlocks.id("firefly_bush"), 12, BedrockFeatures.PlantPatch.SOIL_FERTILE), 0.4));
        out.add(onSurface("perlite:huge_mushroom_mushroom_fields", "mushroom_fields", 8, new BedrockFeatures.HugeMushroom(), 1.0));
        out.add(onSurface("perlite:jungle_tree_jungle", "jungle", 8, new BedrockFeatures.Tree("jungle", 7, 13, false), 1.0));
        out.add(onSurface("perlite:kelp_ocean", "ocean", 12, new BedrockFeatures.Kelp(), 1.0));
        out.add(onSurface("perlite:leaf_litter_oak_woods", "oak_woods", 12, new BedrockFeatures.LeafLitter(), 1.0));
        out.add(onSurface("perlite:melon_jungle", "jungle", 3, new BedrockFeatures.PlantPatch(BedrockBlocks.id("melon_block"), 32, BedrockFeatures.PlantPatch.SOIL_FERTILE), 0.25));
        out.add(onSurface("perlite:oak_grassland", "grassland", 1, oak, 0.12));
        out.add(onSurface("perlite:oak_tree_oak_woods", "oak_woods", 5, oak, 1.0));
        out.add(onSurface("perlite:pickle_warm_ocean", "warm_ocean", 8, new BedrockFeatures.SeaPickles(), 1.0));
        out.add(onSurface("perlite:pumpkin_grassland", "grassland", 3, new BedrockFeatures.PlantPatch(BedrockBlocks.id("pumpkin"), 32, BedrockFeatures.PlantPatch.SOIL_FERTILE), 0.08));
        out.add(onSurface("perlite:red_mushroom_dark_forest", "dark_forest", 3, new BedrockFeatures.PlantPatch(BedrockBlocks.id("red_mushroom"), 1, BedrockFeatures.PlantPatch.SOIL_ANY), 0.25));
        out.add(onSurface("perlite:reeds_river", "river", 6, reeds, 1.0));
        out.add(onSurface("perlite:reeds_swamp", "swamp", 6, reeds, 1.0));
        out.add(onSurface("perlite:seagrass_ocean", "ocean", 30, new BedrockFeatures.Seagrass(), 1.0));
        out.add(onSurface("perlite:seagrass_river", "river", 10, new BedrockFeatures.Seagrass(), 1.0));
        out.add(onSurface("perlite:spruce_tree_conifer", "conifer", 8, new BedrockFeatures.Tree("spruce", 6, 12, true), 1.0));
        out.add(onSurface("perlite:sweet_berry_bush_conifer", "conifer", 6, new BedrockFeatures.PlantPatch(ripeBerries, 1, BedrockFeatures.PlantPatch.SOIL_FERTILE), 0.3));
        return out;
    }

    private static List<Rule> flowerRules() {
        final List<Rule> out = new ArrayList<>();
        out.add(onSurface("perlite:allium_flower_forest", "flower_forest", 4, new BedrockFeatures.Flower("allium"), 1.0));
        out.add(onSurface("perlite:azure_bluet_flowers", "flowers", 4, new BedrockFeatures.Flower("azure_bluet"), 1.0));
        out.add(onSurface("perlite:blue_orchid_swamp", "swamp", 5, new BedrockFeatures.Flower("blue_orchid"), 1.0));
        out.add(onSurface("perlite:cornflower_flowers", "flowers", 3, new BedrockFeatures.Flower("cornflower"), 1.0));
        out.add(onSurface("perlite:dandelion_grassland", "grassland", 4, new BedrockFeatures.Flower("dandelion"), 1.0));
        out.add(onSurface("perlite:fern_conifer", "conifer", 8, new BedrockFeatures.Flower("fern"), 1.0));
        out.add(onSurface("perlite:lily_of_the_valley_forest", "forest", 2, new BedrockFeatures.Flower("lily_of_the_valley"), 1.0));
        out.add(onSurface("perlite:oxeye_daisy_flowers", "flowers", 4, new BedrockFeatures.Flower("oxeye_daisy"), 1.0));
        out.add(onSurface("perlite:poppy_temperate_land", "temperate_land", 3, new BedrockFeatures.Flower("poppy"), 1.0));
        out.add(onSurface("perlite:short_grass_temperate_land", "temperate_land", 22, new BedrockFeatures.Flower("short_grass"), 1.0));
        return out;
    }

    /** BiomesTagged(tag)：按 BiomeTags.cpp 的 kTags 判定（BiomeTraits + 名字/pack 匹配）。 */
    public static boolean[] biomesTagged(final String tag) {
        final boolean[] out = new boolean[256];
        for (int i = 0; i < BedrockBiomeTable.COUNT; i++) {
            final String name = BedrockBiomeTable.name(i);
            final String pack = (String) BedrockBiomeTable.TABLE[i][1];
            final int id = BedrockBiomeTable.id(i);
            if (tag.equals(name) || tag.equals(pack) || matchesTag(tag, name)) {
                out[id] = true;
            }
        }
        return out;
    }

    private static boolean matchesTag(final String tag, final String name) {
        final BedrockBiomeTraits t = new BedrockBiomeTraits(name, BedrockBiomeTable.generated(BedrockBiomeTable.byName(name)));
        return switch (tag) {
            case "overworld" -> t.generated;
            case "ocean" -> t.ocean;
            case "river" -> t.river;
            case "forest" -> t.forest;
            case "cold" -> t.snow;
            case "grassland" -> name.equals("plains") || name.equals("sunflower_plains") || name.equals("meadow");
            case "jungle" -> name.contains("jungle");
            case "conifer" -> name.contains("taiga") || name.equals("grove");
            case "birch" -> name.contains("birch");
            case "savanna" -> name.contains("savanna");
            case "swamp" -> t.swamp;
            case "badlands" -> t.badlands;
            case "temperate_land" -> t.generated && !t.snow && !t.sand && !t.badlands && !t.ocean && !t.river && !t.cave && !t.stone && !name.equals("mushroom_fields") && !name.equals("pale_garden");
            case "hostile_overworld" -> t.generated && !name.equals("mushroom_fields") && !name.equals("deep_dark");
            case "horse_land" -> name.equals("plains") || name.equals("sunflower_plains") || name.contains("savanna");
            case "mountain" -> name.contains("peaks") || name.contains("windswept") || name.equals("snowy_slopes") || name.equals("grove");
            case "tropical_water" -> name.equals("warm_ocean") || name.contains("lukewarm_ocean");
            case "cod_water" -> name.equals("ocean") || name.equals("deep_ocean") || name.contains("cold_ocean") || name.contains("lukewarm_ocean");
            case "salmon_water" -> t.river || name.contains("cold_ocean") || name.contains("frozen_ocean");
            case "oak_woods" -> name.equals("forest") || name.equals("flower_forest") || name.equals("windswept_forest") || name.equals("dappled_forest") || name.equals("sparse_jungle");
            case "flowers" -> name.equals("plains") || name.equals("sunflower_plains") || name.equals("flower_forest") || name.equals("meadow") || name.equals("cherry_grove");
            default -> false;
        };
    }

    /** SourcePass（匿名结构体的 Java 化）。 */
    private final class SourcePass {
        final View view;
        final long sourceX;
        final long sourceZ;
        final int seed;

        SourcePass(final View view, final long sourceX, final long sourceZ, final int seed) {
            this.view = view;
            this.sourceX = sourceX;
            this.sourceZ = sourceZ;
            this.seed = seed;
        }

        int biomeAt(final Rule rule, final Vec3i p) {
            final Column column = this.view.raw(p.x(), p.z());
            return rule.heights != null ? column.blockNetBiome((int) (p.x() & 15), p.y(), (int) (p.z() & 15)) : column.netBiome((int) (p.x() & 15), (int) (p.z() & 15));
        }

        void run(final Rule rule, final int biome) {
            final int ruleSeed = BedrockSeeds.featureRuleSeed(this.seed, rule.salt);
            final BedrockMersenneTwister scatter = new BedrockMersenneTwister(ruleSeed);
            if (rule.chance < 1.0 && scatter.nextFloat() >= rule.chance) {
                return;
            }
            BedrockMersenneTwister shape = null;
            for (int i = 0; i < rule.count; ++i) {
                final long px = this.sourceX * 16L + scatter.nextInt(16);
                final long pz = this.sourceZ * 16L + scatter.nextInt(16);
                final int py = rule.heights != null ? rule.heights[0] + scatter.nextInt(rule.heights[1] - rule.heights[0]) : this.view.surface(px, pz);
                final Vec3i p = new Vec3i(px, py, pz);
                if (this.biomeAt(rule, p) != biome) {
                    continue;
                }
                if (shape == null) {
                    shape = new BedrockMersenneTwister(ruleSeed);
                }
                rule.feature.place(this.view, p, shape);
            }
        }
    }

    /** BlocksOf：一个 source chunk 的装饰写入。 */
    private SourceBlocks blocksOf(final long sourceX, final long sourceZ, final long centerX, final long centerZ, final Column[] region, final RawSurface surface) {
        final View view = new View(centerX, centerZ, sourceX, sourceZ, region, surface);
        final SourcePass pass = new SourcePass(view, sourceX, sourceZ, BedrockSeeds.decorationSeed(this.seed, this.multipliers, sourceX, sourceZ));
        final int[] biomes = region[(int) ((sourceZ - centerZ + 2) * 5 + (sourceX - centerX) + 2)].decorationBiomes();
        int first = 0;
        for (final int end : this.passEnds) {
            for (final int biome : biomes) {
                for (int i = first; i < end; ++i) {
                    if (this.rules.get(i).biomes[biome]) {
                        pass.run(this.rules.get(i), biome);
                    }
                }
            }
            first = end;
        }
        return view.takeBlocks();
    }

    /** Decorate：3x3 source 循环 + PlaceIn(out, -dx, -dz)。 */
    public void decorate(final long posX, final long posZ, final Column[] region, final Column out) {
        final RawSurface surface = new RawSurface(posX, posZ, region);
        for (int dz = -1; dz <= 1; ++dz) {
            for (int dx = -1; dx <= 1; ++dx) {
                final long sx = posX + dx;
                final long sz = posZ + dz;
                final ChunkKey key = new ChunkKey(sx, sz);
                SourceBlocks written = this.sources.get(key);
                if (written == null) {
                    written = this.blocksOf(sx, sz, posX, posZ, region, surface);
                    this.sources.put(key, written);
                }
                written.placeIn(out, -dx, -dz);
            }
        }
    }
}
