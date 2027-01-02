package net.MinecraftTools.terrain.pipeline.bedrockgen.nether;

import java.util.Map;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.ChunkKey;

/**
 * 🔧 Perlite 逐位转译：levelgen/nether/NetherFeatures 的 DecorateNether（下界装饰 5 步顺序：
 * PlaceScattered → PlaceAncientDebris → PlaceFungiAndBasalt → PlaceSmallPlants → PlaceSoulSand）。
 */
public final class NetherDecorate {
    private NetherDecorate() {
    }

    public static void decorateNether(final long seed, final long chunkX, final long chunkZ,
                                      final NetherView.Column[] region, final NetherView.Column out,
                                      final Map<ChunkKey, NetherView.SourceBlocks> sources) {
        final NetherView.View view = new NetherView.View(chunkX, chunkZ, region, out);
        NetherScatteredFeatures.placeScattered(view, seed, sources);
        NetherScatteredFeatures.placeAncientDebris(view, seed);
        NetherPlants.placeFungiAndBasalt(view, seed);
        NetherPlants.placeSmallPlants(view, seed);
        NetherScatteredFeatures.placeSoulSand(view, seed);
    }
}
