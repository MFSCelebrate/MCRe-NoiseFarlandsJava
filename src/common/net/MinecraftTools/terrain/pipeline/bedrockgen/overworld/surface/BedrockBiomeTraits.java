package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface;

/**
 * 🔧 Perlite 逐位转译：bedrock/BiomeTags.cpp 的 BiomeTraits（生物群系名字特征）。
 * 判定字符串照抄（snow/sand/cave/stone/forest 等）。
 */
public final class BedrockBiomeTraits {
    public final String name;
    public final boolean generated;
    public final boolean ocean;
    public final boolean river;
    public final boolean swamp;
    public final boolean badlands;
    public final boolean snow;
    public final boolean sand;
    public final boolean cave;
    public final boolean stone;
    public final boolean forest;

    public BedrockBiomeTraits(final String name, final boolean generated) {
        this.name = name;
        this.generated = generated;
        this.ocean = name.contains("ocean");
        this.river = name.contains("river");
        this.swamp = name.contains("swamp");
        this.badlands = name.contains("badlands");
        this.snow = name.contains("snowy") || name.contains("frozen") || name.equals("ice_spikes") || name.equals("grove") || name.equals("jagged_peaks");
        this.sand = name.equals("desert") || name.contains("beach") || name.equals("warm_ocean") || name.contains("lukewarm_ocean");
        this.cave = name.contains("caves") || name.equals("deep_dark");
        this.stone = name.equals("stony_peaks") || name.equals("stony_shore") || name.equals("windswept_gravelly_hills");
        this.forest = name.contains("forest") || name.contains("taiga") || name.contains("jungle") || name.equals("grove") || name.equals("cherry_grove") || name.equals("pale_garden");
    }
}
