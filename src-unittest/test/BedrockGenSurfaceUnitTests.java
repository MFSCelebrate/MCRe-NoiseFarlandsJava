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

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface.BedrockPerlinSimplex;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface.BedrockSurfaceBands;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface.BedrockSurfaceSimplex;

/**
 * 🔧 Perlite 移植逐位对照（阶段 3b）：Surface 噪声层——SurfaceSimplex（2D/3D simplex）、
 * PerlinSimplex 层叠（Seeded 与 HashOf 两种播种、newOrder 两态）、frozenMajor/Minor、
 * GenerateBands（MT19937 黏土带 192 格）。参考：tmp/bedrock_ref/extractor3b.cpp → reference3b.txt（301 条）。
 */
public class BedrockGenSurfaceUnitTests {

    private static Queue<String[]> loadReference() throws Exception {
        final Queue<String[]> rows = new ArrayDeque<>();
        try (InputStream in = BedrockGenSurfaceUnitTests.class.getResourceAsStream("/bedrockgen/reference3b.txt")) {
            assertTrue(in != null, "reference3b.txt missing on classpath");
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

    private static void checkFloat(final Queue<String[]> rows, final String tag, final float actual) {
        final String[] row = rows.poll();
        assertTrue(row != null, "reference exhausted at " + tag);
        assertEquals(tag, row[0], "tag mismatch");
        assertEquals("f", row[1], "type mismatch at " + tag);
        final int expectedBits = Integer.parseUnsignedInt(row[2], 16);
        final int actualBits = Float.floatToRawIntBits(actual);
        assertEquals(expectedBits, actualBits, () -> tag + " float bits differ: expected " + Integer.toHexString(expectedBits) + " got " + Integer.toHexString(actualBits) + " (" + actual + ")");
    }

    private static void checkInt(final Queue<String[]> rows, final String tag, final int actual) {
        final String[] row = rows.poll();
        assertTrue(row != null, "reference exhausted at " + tag);
        assertEquals(tag, row[0], "tag mismatch");
        assertEquals("i", row[1], "type mismatch at " + tag);
        assertEquals(Integer.parseInt(row[2]), actual, tag);
    }

    @Test
    public void surfaceBitwiseAgainstPerliteReference() throws Exception {
        final Queue<String[]> ref = loadReference();

        // ---- SurfaceSimplex（MT 5489，newOrder=false）----
        final BedrockSurfaceSimplex s = new BedrockSurfaceSimplex(new BedrockMersenneTwister(5489), false);
        final float[][] s2 = {{0.0f, 0.0f, 0.0f}, {0.5f, 0.25f, 0.0f}, {-3.75f, 8.25f, 0.0f}, {100.5f, -200.25f, 0.0f}};
        for (int i = 0; i < s2.length; i++) {
            checkFloat(ref, "sx2." + (char) ('a' + i), s.sample2d(s2[i][0], s2[i][1]));
        }
        final float[][] s3 = {{0.0f, 0.0f, 0.0f}, {0.5f, 0.25f, 0.75f}, {-3.75f, 8.25f, -12.5f}, {100.5f, -200.25f, 3000.75f}};
        for (int i = 0; i < s3.length; i++) {
            checkFloat(ref, "sx3." + (char) ('a' + i), s.sample3d(s3[i][0], s3[i][1], s3[i][2]));
        }

        // ---- PerlinSimplex（Seeded：MT 12345，2 层，false）----
        final BedrockPerlinSimplex ps = new BedrockPerlinSimplex(new BedrockMersenneTwister(12345), 2, false);
        checkFloat(ref, "ps.sum2d.a", ps.sum2d(0.0f, 0.0f));
        checkFloat(ref, "ps.sum2d.b", ps.sum2d(0.05f, -0.2f));
        checkFloat(ref, "ps.sum2d.c", ps.sum2d(1000.5f, -2000.25f));
        checkFloat(ref, "ps.sum3d.a", ps.sum3d(0.0f, 0.0f, 0.0f));
        checkFloat(ref, "ps.sum3d.b", ps.sum3d(0.05f, 0.1f, -0.15f));
        final float[] region = ps.region(3, -7);
        for (int i = 0; i < 256; i += 5) {
            checkFloat(ref, "ps.region", region[i]);
        }

        // ---- depth（HashOf("minecraft:surface")，4 层，newOrder=true）----
        final BedrockXoroshiro.BedrockPositionalFactory f = new BedrockXoroshiro.BedrockPositionalFactory(1, 2);
        final BedrockXoroshiro depthRandom = f.hashOf("minecraft:surface");
        final BedrockPerlinSimplex depth = new BedrockPerlinSimplex(depthRandom, 4, true);
        checkFloat(ref, "depth.sum2d.a", depth.sum2d(0.0f, 0.0f));
        checkFloat(ref, "depth.sum2d.b", depth.sum2d(0.05f, -0.2f));
        checkFloat(ref, "depth.sum3d.a", depth.sum3d(0.0f, 0.0f, 0.0f));
        final float[] depthRegion = depth.region(-11, 23);
        for (int i = 0; i < 256; i += 7) {
            checkFloat(ref, "depth.region", depthRegion[i]);
        }

        // ---- frozenMajor（3456，3 层）/ frozenMinor（2345，1 层）----
        final BedrockPerlinSimplex major = new BedrockPerlinSimplex(new BedrockMersenneTwister(3456), 3, false);
        checkFloat(ref, "frozen.major.a", major.sum2d(100.0f * 0.05f, -200.0f * 0.05f));
        checkFloat(ref, "frozen.major.b", major.sum2d(500.5f * 0.05f, 800.25f * 0.05f));
        final BedrockPerlinSimplex minor = new BedrockPerlinSimplex(new BedrockMersenneTwister(2345), 1, false);
        checkFloat(ref, "frozen.minor.a", minor.sum2d(100.0f * 0.2f, -200.0f * 0.2f));
        checkFloat(ref, "frozen.minor.b", minor.sum2d(500.5f * 0.09f, 800.25f * 0.09f));

        // ---- GenerateBands（777）----
        final byte[] bands = BedrockSurfaceBands.generateBands(777);
        for (int i = 0; i < 192; i++) {
            checkInt(ref, "band", bands[i]);
        }

        assertTrue(ref.isEmpty(), () -> "unconsumed reference rows, first = " + (ref.isEmpty() ? "-" : ref.peek()[0]));
    }
}
