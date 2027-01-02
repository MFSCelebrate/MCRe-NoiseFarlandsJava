package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Queue;

import org.junit.jupiter.api.Test;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockAquiferSampler;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockCornerColumns;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockProtoChunk;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockSurfaceWindow;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockTerrainFill;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface.BedrockCarvers;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface.BedrockSurfacePass;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockBiomeTree;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockBiomeVolume;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockTerrain;

/**
 * 🔧 Perlite 移植逐位对照（阶段 3b 续 2）：端到端 Build 全链（Biomes → Surfaces → Aquifer →
 * NoiseChunk → fill.Run → surface.Build → carvers.Carve），三阶段 FNV 哈希 + tops/方块抽样。
 * 参考：tmp/bedrock_ref/diag_full.cpp → reference3d.txt（seed=12345, chunk 0,0）。
 */
public class BedrockGenSurfacePassUnitTests {

    private static Queue<String[]> loadReference() throws Exception {
        final Queue<String[]> rows = new ArrayDeque<>();
        try (InputStream in = BedrockGenSurfacePassUnitTests.class.getResourceAsStream("/bedrockgen/reference3d.txt")) {
            assertTrue(in != null, "reference3d.txt missing on classpath");
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    final String t = line.trim();
                    if (!t.isEmpty() && t.startsWith("full.")) {
                        rows.add(t.split(" "));
                    }
                }
            }
        }
        return rows;
    }

    private static void checkLong(final Queue<String[]> rows, final String tag, final long actual) {
        final String[] row = rows.poll();
        assertTrue(row != null, "reference exhausted at " + tag);
        assertEquals(tag, row[0], "tag mismatch");
        assertEquals("l", row[1], "type mismatch at " + tag);
        assertEquals(Long.parseLong(row[2]), actual, tag);
    }

    private static long hashBlocks(final BedrockProtoChunk chunk) {
        long h = 0xcbf29ce484222325L;
        for (final int b : chunk.blocks) {
            h = (h ^ b) * 0x100000001b3L;
        }
        return h;
    }

    @Test
    public void fullBuildBitwiseAgainstPerliteReference() throws Exception {
        final Queue<String[]> ref = loadReference();
        final long seed = 12345;
        final BedrockXoroshiro.BedrockPositionalFactory f = new BedrockXoroshiro(seed).forkPositional();
        final BedrockTerrain terrain = new BedrockTerrain(f);
        final BedrockCornerColumns.BufferNoises cornerNoises = new BedrockCornerColumns.BufferNoises(f);
        final BedrockAquiferSampler.AquiferNoises aquiferNoises = new BedrockAquiferSampler.AquiferNoises(f);
        final BedrockTerrainFill fill = new BedrockTerrainFill(f);
        final BedrockSurfacePass surface = new BedrockSurfacePass(seed, f);
        final BedrockCarvers carvers = new BedrockCarvers((int) seed);
        final BedrockTerrain.DimensionDefinition def = terrain.definition();
        final int levels = BedrockBiomeVolume.sampleLevels(def.height);
        final BedrockBiomeTree tree = BedrockBiomeTree.overworld();
        // Biomes(0,0)：4x4 采样列
        final int[] samples = new int[BedrockBiomeVolume.K_SAMPLE_COLUMNS * BedrockBiomeVolume.K_SAMPLE_COLUMNS * levels];
        for (int x = 0; x < BedrockBiomeVolume.K_SAMPLE_COLUMNS; x++) {
            for (int z = 0; z < BedrockBiomeVolume.K_SAMPLE_COLUMNS; z++) {
                final int x8 = (0 * 2 - 1) + x;
                final int z8 = (0 * 2 - 1) + z;
                final BedrockTerrain.ClimateColumn column = terrain.column(x8 * BedrockBiomeVolume.K_SAMPLE_SPACING, z8 * BedrockBiomeVolume.K_SAMPLE_SPACING);
                BedrockBiomeTree.Nearest nearest = null;
                for (int i = 0; i < levels; i++) {
                    final int y = def.minY + (i - 1) * BedrockBiomeVolume.K_SAMPLE_SPACING;
                    nearest = tree.find(column.point(y), nearest);
                    samples[BedrockBiomeVolume.sampleIndex(x, z, i, levels)] = tree.biomeId(nearest);
                }
            }
        }
        final BedrockBiomeVolume biomes = BedrockBiomeVolume.resolve(samples, (int) seed, 0, 0, def.minY, def.height);
        final BedrockSurfaceWindow heights = new BedrockSurfaceWindow(0, 0, (cx, cz) -> {
            final int[] tile = new int[16];
            for (int x = 0; x < 4; x++) {
                for (int z = 0; z < 4; z++) {
                    tile[x * 4 + z] = terrain.preliminarySurface(cx * 4 + x, cz * 4 + z);
                }
            }
            return tile;
        });
        final BedrockAquiferSampler aquifer = new BedrockAquiferSampler(aquiferNoises, terrain, heights, 0, 0);
        final BedrockCornerColumns.NoiseChunk noise = new BedrockCornerColumns.NoiseChunk(
            BedrockCornerColumns.makeCornerColumns(terrain, cornerNoises, 0, 0),
            BedrockCornerColumns.makeCornerColumns(terrain, cornerNoises, 1, 0),
            BedrockCornerColumns.makeCornerColumns(terrain, cornerNoises, 0, 1),
            BedrockCornerColumns.makeCornerColumns(terrain, cornerNoises, 1, 1));
        final BedrockProtoChunk chunk = new BedrockProtoChunk(0, 0, def.minY, def.height);
        fill.run(terrain, noise, aquifer, chunk);
        checkLong(ref, "full.hashFill", hashBlocks(chunk));
        surface.build(terrain, chunk, biomes, heights);
        checkLong(ref, "full.hashSurface", hashBlocks(chunk));
        carvers.carve(aquifer, chunk);
        checkLong(ref, "full.hashCarve", hashBlocks(chunk));
        for (int i = 0; i < 256; i += 16) {
            checkLong(ref, "full.tops", chunk.tops[i]);
        }
        final int[] ys = {-60, 0, 63, 100};
        final int[][] pos = {{0, 0}, {5, 7}, {15, 15}};
        for (final int y : ys) {
            for (final int[] p : pos) {
                checkLong(ref, "full.block", chunk.get(p[0], y, p[1]));
            }
        }
        assertTrue(ref.isEmpty(), () -> "unconsumed reference rows, first = " + (ref.isEmpty() ? "-" : ref.peek()[0]));
    }
}
