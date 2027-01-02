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

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockBiomeTable;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockBiomeTree;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockBiomeVolume;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockClimateBoxes;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockSpline;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockTerrain;

/**
 * 🔧 Perlite 移植逐位对照（阶段 3）：生物群系侧——BiomeTree 查找链、BiomeVolume.Resolve/IdAt、
 * ResolvePoint、单列采样序列。参考：tmp/bedrock_ref/diag_bv.cpp → reference3.txt（279 条）。
 */
public class BedrockGenBiomeUnitTests {

    private static Queue<String[]> loadReference() throws Exception {
        final Queue<String[]> rows = new ArrayDeque<>();
        try (InputStream in = BedrockGenBiomeUnitTests.class.getResourceAsStream("/bedrockgen/reference3.txt")) {
            assertTrue(in != null, "reference3.txt missing on classpath");
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    final String t = line.trim();
                    if (!t.isEmpty()) {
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

    @Test
    public void biomeBitwiseAgainstPerliteReference() throws Exception {
        final Queue<String[]> ref = loadReference();
        // 资源表完整性
        assertEquals(7594, BedrockClimateBoxes.BOXES.length);
        assertEquals(89, BedrockBiomeTable.COUNT);
        assertEquals(66, net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockGeneratorBiomes.COUNT);

        final BedrockXoroshiro.BedrockPositionalFactory f = new BedrockXoroshiro.BedrockPositionalFactory(1, 2);
        final BedrockTerrain terrain = new BedrockTerrain(f);
        final BedrockBiomeTree tree = BedrockBiomeTree.overworld();
        final BedrockTerrain.DimensionDefinition def = terrain.definition();
        final int levels = BedrockBiomeVolume.sampleLevels(def.height);

        // SamplesAt 复刻（4x4 列，起点 cx*2-1 = -1）
        final int[] samples = new int[BedrockBiomeVolume.K_SAMPLE_COLUMNS * BedrockBiomeVolume.K_SAMPLE_COLUMNS * levels];
        for (int x = 0; x < BedrockBiomeVolume.K_SAMPLE_COLUMNS; x++) {
            for (int z = 0; z < BedrockBiomeVolume.K_SAMPLE_COLUMNS; z++) {
                final int x8 = (0 * 2 - 1) + x;
                final int z8 = (0 * 2 - 1) + z;
                final BedrockTerrain.ClimateColumn column = terrain.column(x8 * BedrockBiomeVolume.K_SAMPLE_SPACING, z8 * BedrockBiomeVolume.K_SAMPLE_SPACING);
                BedrockBiomeTree.Nearest nearest = null;
                for (int i = 0; i < levels; i++) {
                    final int y = def.minY + (i - 1) * BedrockBiomeVolume.K_SAMPLE_SPACING;
                    nearest = tree.find(colPoint(column, y), nearest);
                    samples[BedrockBiomeVolume.sampleIndex(x, z, i, levels)] = tree.biomeId(nearest);
                }
            }
        }

        // Resolve + IdAt（45 条）
        final BedrockBiomeVolume volume = BedrockBiomeVolume.resolve(samples, BedrockSeeds_levelSeed32(12345), 0, 0, def.minY, def.height);
        for (int y = -64; y <= 320; y += 16) {
            for (final int x : new int[] {0, 5, 15}) {
                for (final int z : new int[] {0, 7, 15}) {
                    checkLong(ref, "bv.id", volume.idAt(x, y, z));
                }
            }
        }

        // ResolvePoint（4 条，y 钳制照抄）
        final int levelSeed = 12345;
        final int[][] pts = {{0, 63, 0}, {5, 100, -7}, {-3, 200, 12}, {100, 71, -100}};
        final BedrockBiomeVolume.Sample sample = (sx, sy, sz) -> {
            final BedrockTerrain.ClimateColumn column = terrain.column((sx >> 3) * BedrockBiomeVolume.K_SAMPLE_SPACING, (sz >> 3) * BedrockBiomeVolume.K_SAMPLE_SPACING);
            BedrockBiomeTree.Nearest nearest = null;
            for (int i = 0; i < levels; i++) {
                final int yy = def.minY + (i - 1) * BedrockBiomeVolume.K_SAMPLE_SPACING;
                nearest = tree.find(colPoint(column, yy), nearest);
            }
            return tree.biomeId(nearest);
        };
        for (final int[] p : pts) {
            final int yy = Math.max(Math.min(p[1], def.minY), def.top() - 1);
            checkLong(ref, "rp", BedrockBiomeVolume.resolvePoint(levelSeed, p[0], yy, p[2], sample));
        }

        // 单列采样序列（50 条）
        final BedrockTerrain.ClimateColumn column = terrain.column(0, 0);
        BedrockBiomeTree.Nearest nearest = null;
        for (int i = 0; i < levels; i++) {
            final int yy = def.minY + (i - 1) * BedrockBiomeVolume.K_SAMPLE_SPACING;
            nearest = tree.find(colPoint(column, yy), nearest);
            checkLong(ref, "samp", tree.biomeId(nearest));
        }

        assertTrue(ref.isEmpty(), () -> "unconsumed reference rows, first = " + (ref.isEmpty() ? "-" : ref.peek()[0]));
    }

    private static long[] colPoint(final BedrockTerrain.ClimateColumn column, final int y) {
        return column.point(y);
    }

    private static int BedrockSeeds_levelSeed32(final long seed) {
        return (int) seed;
    }
}
