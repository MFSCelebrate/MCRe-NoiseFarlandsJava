package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain;

/** 🔧 Perlite 数据表逐位转译：bedrock/BiomeTable.cpp 的 kBiomeTable（脚本机械生成，勿手改）。 */
public final class BedrockBiomeTable {
    private BedrockBiomeTable() {
    }

    public static final int COUNT = 89;
    /** 每行 {name, pack, id(Integer), generated(Boolean)}。 */
    public static final Object[][] TABLE = {
        {"ocean", "ocean", 0, true},
        {"deep_ocean", "deep_ocean", 24, true},
        {"frozen_ocean", "frozen_ocean", 46, true},
        {"deep_frozen_ocean", "deep_frozen_ocean", 47, true},
        {"cold_ocean", "cold_ocean", 44, true},
        {"deep_cold_ocean", "deep_cold_ocean", 45, true},
        {"lukewarm_ocean", "lukewarm_ocean", 42, true},
        {"deep_lukewarm_ocean", "deep_lukewarm_ocean", 43, true},
        {"warm_ocean", "warm_ocean", 40, true},
        {"mushroom_fields", "mushroom_island", 14, true},
        {"plains", "plains", 1, true},
        {"sunflower_plains", "sunflower_plains", 129, true},
        {"snowy_plains", "ice_plains", 12, true},
        {"ice_spikes", "ice_plains_spikes", 140, true},
        {"desert", "desert", 2, true},
        {"swamp", "swampland", 6, true},
        {"mangrove_swamp", "mangrove_swamp", 191, true},
        {"forest", "forest", 4, true},
        {"flower_forest", "flower_forest", 132, true},
        {"birch_forest", "birch_forest", 27, true},
        {"dark_forest", "roofed_forest", 29, true},
        {"pale_garden", "pale_garden", 193, true},
        {"old_growth_birch_forest", "birch_forest_mutated", 155, true},
        {"old_growth_pine_taiga", "mega_taiga", 32, true},
        {"old_growth_spruce_taiga", "redwood_taiga_mutated", 160, true},
        {"taiga", "taiga", 5, true},
        {"snowy_taiga", "cold_taiga", 30, true},
        {"savanna", "savanna", 35, true},
        {"savanna_plateau", "savanna_plateau", 36, true},
        {"windswept_hills", "extreme_hills", 3, true},
        {"windswept_gravelly_hills", "extreme_hills_mutated", 131, true},
        {"windswept_forest", "extreme_hills_plus_trees", 34, true},
        {"windswept_savanna", "savanna_mutated", 163, true},
        {"jungle", "jungle", 21, true},
        {"sparse_jungle", "jungle_edge", 23, true},
        {"bamboo_jungle", "bamboo_jungle", 48, true},
        {"badlands", "mesa", 37, true},
        {"eroded_badlands", "mesa_bryce", 165, true},
        {"wooded_badlands", "mesa_plateau_stone", 38, true},
        {"meadow", "meadow", 186, true},
        {"cherry_grove", "cherry_grove", 192, true},
        {"grove", "grove", 185, true},
        {"snowy_slopes", "snowy_slopes", 184, true},
        {"frozen_peaks", "frozen_peaks", 183, true},
        {"jagged_peaks", "jagged_peaks", 182, true},
        {"stony_peaks", "stony_peaks", 189, true},
        {"river", "river", 7, true},
        {"frozen_river", "frozen_river", 11, true},
        {"beach", "beach", 16, true},
        {"snowy_beach", "cold_beach", 26, true},
        {"stony_shore", "stone_beach", 25, true},
        {"dripstone_caves", "dripstone_caves", 188, true},
        {"lush_caves", "lush_caves", 187, true},
        {"deep_dark", "deep_dark", 190, true},
        {"dappled_forest", "dappled_forest", 195, true},
        {"sulfur_caves", "sulfur_caves", 194, true},
        {"hell", "hell", 8, false},
        {"the_end", "the_end", 9, false},
        {"legacy_frozen_ocean", "legacy_frozen_ocean", 10, false},
        {"ice_mountains", "ice_mountains", 13, false},
        {"mushroom_island_shore", "mushroom_island_shore", 15, false},
        {"desert_hills", "desert_hills", 17, false},
        {"forest_hills", "forest_hills", 18, false},
        {"taiga_hills", "taiga_hills", 19, false},
        {"extreme_hills_edge", "extreme_hills_edge", 20, false},
        {"jungle_hills", "jungle_hills", 22, false},
        {"birch_forest_hills", "birch_forest_hills", 28, false},
        {"cold_taiga_hills", "cold_taiga_hills", 31, false},
        {"mega_taiga_hills", "mega_taiga_hills", 33, false},
        {"mesa_plateau", "mesa_plateau", 39, false},
        {"deep_warm_ocean", "deep_warm_ocean", 41, false},
        {"bamboo_jungle_hills", "bamboo_jungle_hills", 49, false},
        {"desert_mutated", "desert_mutated", 130, false},
        {"taiga_mutated", "taiga_mutated", 133, false},
        {"swampland_mutated", "swampland_mutated", 134, false},
        {"jungle_mutated", "jungle_mutated", 149, false},
        {"jungle_edge_mutated", "jungle_edge_mutated", 151, false},
        {"birch_forest_hills_mutated", "birch_forest_hills_mutated", 156, false},
        {"roofed_forest_mutated", "roofed_forest_mutated", 157, false},
        {"cold_taiga_mutated", "cold_taiga_mutated", 158, false},
        {"redwood_taiga_hills_mutated", "redwood_taiga_hills_mutated", 161, false},
        {"extreme_hills_plus_trees_mutated", "extreme_hills_plus_trees_mutated", 162, false},
        {"savanna_plateau_mutated", "savanna_plateau_mutated", 164, false},
        {"mesa_plateau_stone_mutated", "mesa_plateau_stone_mutated", 166, false},
        {"mesa_plateau_mutated", "mesa_plateau_mutated", 167, false},
        {"soulsand_valley", "soulsand_valley", 178, false},
        {"crimson_forest", "crimson_forest", 179, false},
        {"warped_forest", "warped_forest", 180, false},
        {"basalt_deltas", "basalt_deltas", 181, false},
    };

    public static String name(final int index) {
        return (String) TABLE[index][0];
    }

    public static int id(final int index) {
        return ((Integer) TABLE[index][2]).intValue();
    }

    public static boolean generated(final int index) {
        return ((Boolean) TABLE[index][3]).booleanValue();
    }

    /** BiomeByName：去 minecraft: 前缀后按 name 或 pack 匹配。 */
    public static int byName(String n) {
        if (n.startsWith("minecraft:")) {
            n = n.substring(10);
        }
        for (int i = 0; i < COUNT; i++) {
            if (n.equals(TABLE[i][0]) || n.equals(TABLE[i][1])) {
                return i;
            }
        }
        return -1;
    }

    /** BiomeById。 */
    public static int byId(final int id) {
        for (int i = 0; i < COUNT; i++) {
            if (((Integer) TABLE[i][2]).intValue() == id) {
                return i;
            }
        }
        return -1;
    }
}
