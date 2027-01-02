package test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockOverworldFeatures;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockRegionView.Column;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockProtoChunk;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockBiomeVolume;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockOverworldBackend;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockTerrain;

/**
 * 🔧 Perlite 移植逐位对照（阶段 4 part 2）：OverworldFeatures.Decorate 端到端——
 * 5x5 Build 转 ChunkColumn → Decorate(pos=(6,-2)) → 全量 FNV 哈希 + 非零计数。
 * 参考：tmp/bedrock_ref/diag_decorate.cpp（seed=12345）：hash=592133183312555935, nonzero=50116。
 */
public class BedrockGenDecorateUnitTests {

    @Test
    public void decorateBitwiseAgainstPerliteReference() {
        final BedrockOverworldBackend backend = new BedrockOverworldBackend(12345);
        final Column[] region = new Column[25];
        final int centerX = 6;
        final int centerZ = -2;
        final int minY = -64;
        final int height = 384;
        for (int dz = -2; dz <= 2; dz++) {
            for (int dx = -2; dx <= 2; dx++) {
                final int cx = centerX + dx;
                final int cz = centerZ + dz;
                final BedrockOverworldBackend.Built built = backend.build(cx, cz);
                final BedrockProtoChunk chunk = built.blocks();
                final BedrockBiomeVolume biomes = built.biomes();
                final Column col = new Column();
                System.arraycopy(chunk.blocks, 0, col.blocks, 0, chunk.blocks.length);
                for (int section = 0; section < 24; section++) {
                    final int bottom = minY + section * 16;
                    final byte[] ids = biomes.mixedAt(bottom);
                    if (ids != null) {
                        for (int i = 0; i < 4096; i++) {
                            col.blockBiomes[section * 4096 + i] = ids[i] & 0xFF;
                        }
                        col.hasBlockBiomes = true;
                    } else {
                        final int id = biomes.idAt(0, bottom, 0);
                        for (int i = 0; i < 4096; i++) {
                            col.blockBiomes[section * 4096 + i] = id;
                        }
                        col.hasBlockBiomes = true;
                    }
                }
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        final int top = Math.max(chunk.tops[(z << 4) | x], BedrockTerrain.K_SEA_LEVEL);
                        final int id = biomes.idAt(x, top, z);
                        col.netBiomes[x * 16 + z] = id;
                    }
                }
                region[(dz + 2) * 5 + (dx + 2)] = col;
            }
        }
        final Column out = new Column();
        final Column mid = region[2 * 5 + 2];
        System.arraycopy(mid.blocks, 0, out.blocks, 0, mid.blocks.length);
        System.arraycopy(mid.blockBiomes, 0, out.blockBiomes, 0, mid.blockBiomes.length);
        System.arraycopy(mid.netBiomes, 0, out.netBiomes, 0, mid.netBiomes.length);
        final BedrockOverworldFeatures features = new BedrockOverworldFeatures(12345);
        features.decorate(centerX, centerZ, region, out);
        long h = 0xcbf29ce484222325L;
        int nz = 0;
        for (final int b : out.blocks) {
            h = (h ^ b) * 0x100000001b3L;
            if (b != 0) {
                nz++;
            }
        }
        assertEquals(50116, nz, "decorate nonzero");
        assertEquals(592133183312555935L, h, "decorate hash");
    }
}
