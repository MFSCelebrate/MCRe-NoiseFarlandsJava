package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface;

/**
 * 🔧 Perlite 逐位转译：bedrock/Surface.hpp 的 SurfacePalette 方块 id。
 *
 * <p>id 来自提取器 stub BlockCatalog 的注册顺序（diag_ids2.cpp 实测）：GenBlocks 先注册 1-11，
 * 随后 SurfacePalette 注册 12-49（sand 起）。Carvers 的 mark 列表只引用已注册名（无新增）。
 */
public final class BedrockSurfacePalette {
    public static final int AIR = 0;
    public static final int STONE = 1;
    public static final int DEEPSLATE = 2;
    public static final int WATER = 3;
    public static final int LAVA = 4;
    public static final int BEDROCK = 5;
    public static final int SAND = 12;
    public static final int RED_SAND = 13;
    public static final int SUSPICIOUS_SAND = 14;
    public static final int SANDSTONE = 15;
    public static final int RED_SANDSTONE = 16;
    public static final int GRAVEL = 17;
    public static final int ICE = 18;
    public static final int PACKED_ICE = 19;
    public static final int BLUE_ICE = 20;
    public static final int SNOW_BLOCK = 21;
    public static final int COARSE_DIRT = 22;
    public static final int GRASS_BLOCK = 23;
    public static final int HARDENED_CLAY = 24;
    /** 16 色 terracotta：white=25 orange=26 magenta=27 light_blue=28 yellow=29 lime=30 pink=31 gray=32 light_gray=33 cyan=34 purple=35 blue=36 brown=37 green=38 red=39 black=40。 */
    public static final int[] TERRACOTTA = {25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39, 40};
    /** 7 个 foundation：stone/granite/polished_granite/diorite/polished_diorite/andesite/polished_andesite。 */
    public static final int[] FOUNDATION = {1, 8, 41, 42, 43, 44, 45};
    public static final int MUD = 46;
    public static final int DIRT = 47;
    public static final int MYCELIUM = 48;
    public static final int PODZOL = 49;

    private BedrockSurfacePalette() {
    }

    public static boolean isFoundation(final int b) {
        for (final int f : FOUNDATION) {
            if (f == b) {
                return true;
            }
        }
        return false;
    }

    public static boolean isLiquid(final int b) {
        return b == WATER || b == LAVA;
    }

    public static boolean isSand(final int b) {
        return b == SAND || b == RED_SAND || b == SUSPICIOUS_SAND;
    }
}
