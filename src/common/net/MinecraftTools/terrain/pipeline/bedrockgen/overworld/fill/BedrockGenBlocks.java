package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill;

/**
 * 🔧 Perlite 逐位转译：bedrock/Fill.hpp 的 GenBlocks——方块 id 来自提取器 stub BlockCatalog
 * 的注册顺序（tmp/bedrock_ref/diag_ids.cpp 实测打印）：air=0、stone=1、deepslate=2、water=3、
 * lava=4、bedrock=5、copper_ore=6、raw_copper_block=7、granite=8、deepslate_iron_ore=9、
 * raw_iron_block=10、tuff=11。Java 端照抄同一映射（对照测试的方块 id 语义）。
 */
public final class BedrockGenBlocks {
    public static final int AIR = 0;
    public static final int STONE = 1;
    public static final int DEEPSLATE = 2;
    public static final int WATER = 3;
    public static final int LAVA = 4;
    public static final int BEDROCK = 5;
    public static final int COPPER_ORE = 6;
    public static final int RAW_COPPER = 7;
    public static final int GRANITE = 8;
    public static final int DEEPSLATE_IRON_ORE = 9;
    public static final int RAW_IRON = 10;
    public static final int TUFF = 11;

    private BedrockGenBlocks() {
    }
}
