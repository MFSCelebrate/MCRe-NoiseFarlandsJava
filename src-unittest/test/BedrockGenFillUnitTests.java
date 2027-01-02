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
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockGenBlocks;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockProtoChunk;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockSurfaceWindow;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockTerrainFill;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockBiomeVolume;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockTerrain;

/**
 * Perlite 移植逐位对照（阶段 3b 续）：Fill 全链——OverworldBackend::Build 的 Fill 部分
 * （Surfaces → Aquifer → NoiseChunk 四邻 → fill.Run）+ 全量 FNV 哈希 + tops/Aquifer/CornerColumns 抽样。
 * 参考：tmp/bedrock_ref/diag_build.cpp → reference3c.txt（50 条，seed=12345, chunk 0,0）。
 */
public class BedrockGenFillUnitTests {

    private static void checkFloat(final Queue<String[]> rows, final String tag, final float actual) {
        final String[] row = rows.poll();
        assertTrue(row != null, "reference exhausted at " + tag);
        assertEquals(tag, row[0], "tag mismatch");
        assertEquals("f", row[1], "type mismatch at " + tag);
        final int expectedBits = Integer.parseUnsignedInt(row[2], 16);
        final int actualBits = Float.floatToRawIntBits(actual);
        assertEquals(expectedBits, actualBits, () -> tag + " float bits differ: expected " + Integer.toHexString(expectedBits) + " got " + Integer.toHexString(actualBits) + " (" + actual + ")");
    }

    private static void checkLong(final Queue<String[]> rows, final String tag, final long actual) {
        final String[] row = rows.poll();
        assertTrue(row != null, "reference exhausted at " + tag);
        assertEquals(tag, row[0], "tag mismatch");
        assertEquals("l", row[1], "type mismatch at " + tag);
        assertEquals(Long.parseLong(row[2]), actual, tag);
    }

    private static Queue<String[]> loadReference() throws Exception {
        final Queue<String[]> rows = new ArrayDeque<>();
        try (InputStream in = BedrockGenFillUnitTests.class.getResourceAsStream("/bedrockgen/reference3c.txt")) {
            assertTrue(in != null, "reference3c.txt missing on classpath");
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

    @Test
    public void fillBitwiseAgainstPerliteReference() throws Exception {
        // Load reference and skip warmup lines
        final Queue<String[]> rawRef = loadReference();
        final Queue<String[]> ref = new ArrayDeque<>();
        boolean foundHash = false;
        for (String[] row : loadReference()) {
            if (!foundHash && row[0].equals("blocks.hash")) {
                foundHash = true;
            }
            if (foundHash) {
                ref.add(row);
            }
        }

        final long seed = 12345;
        final BedrockXoroshiro.BedrockPositionalFactory f = new BedrockXoroshiro(seed).forkPositional();
        final BedrockTerrain terrain = new BedrockTerrain(f);
        final BedrockCornerColumns.BufferNoises cornerNoises = new BedrockCornerColumns.BufferNoises(f);
        final BedrockAquiferSampler.AquiferNoises aquiferNoises = new BedrockAquiferSampler.AquiferNoises(f);
        final BedrockTerrainFill fill = new BedrockTerrainFill(f);
        final BedrockTerrain.DimensionDefinition def = terrain.definition();
        final int levels = BedrockBiomeVolume.sampleLevels(def.height);

        // Surfaces(0,0)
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
        final BedrockCornerColumns.NoiseChunk noise = new BedrockCornerColumns.NoiseChunk(col(f, terrain, cornerNoises, 0, 0), col(f, terrain, cornerNoises, 1, 0), col(f, terrain, cornerNoises, 0, 1), col(f, terrain, cornerNoises, 1, 1));
        final BedrockProtoChunk chunk = new BedrockProtoChunk(0, 0, def.minY, def.height);
        fill.run(terrain, noise, aquifer, chunk);

        // FNV-1a hash
        long h = 0xcbf29ce484222325L;
        for (final int b : chunk.blocks) {
            h = (h ^ b) * 0x100000001b3L;
        }
        checkLong(ref, "blocks.hash", h);

        // tops (i += 16)
        for (int i = 0; i < 256; i += 16) {
            checkLong(ref, "tops", chunk.tops[i]);
        }
        // block samples
        final int[] ys = {-60, 0, 63, 100};
        final int[][] pos = {{0, 0}, {5, 7}, {15, 15}};
        for (final int y : ys) {
            for (final int[] p : pos) {
                checkLong(ref, "block", chunk.get(p[0], y, p[1]));
            }
        }
        // Aquifer
        BedrockAquiferSampler.Substance s = aquifer.at(5, 20, 5);
        checkLong(ref, "aq.level", s.level);
        checkLong(ref, "aq.lava", s.lava ? 1 : 0);
        checkFloat(ref, "aq.barrier", s.barrier);
        s = aquifer.at(-10, -40, 12);
        checkLong(ref, "aq2.level", s.level);
        checkLong(ref, "aq2.lava", s.lava ? 1 : 0);
        checkFloat(ref, "aq2.barrier", s.barrier);
        // CornerColumns
        final BedrockCornerColumns.CornerColumns own = col(f, terrain, cornerNoises, 0, 0);
        for (int cy = 0; cy < own.levels; cy += 10) {
            checkFloat(ref, "cc.main", own.column(0, 0, cy).main);
            checkFloat(ref, "cc.noodle", own.column(0, 0, cy).noodle);
            checkFloat(ref, "cc.veinToggle", own.column(0, 0, cy).veinToggle);
        }
        assertTrue(ref.isEmpty(), () -> "unconsumed reference rows, first = " + (ref.isEmpty() ? "-" : ref.peek()[0]));
    }

    private static BedrockCornerColumns.CornerColumns col(final BedrockXoroshiro.BedrockPositionalFactory f, final BedrockTerrain terrain, final BedrockCornerColumns.BufferNoises noises, final int cx, final int cz) {
        return BedrockCornerColumns.makeCornerColumns(terrain, noises, cx, cz);
    }

}
