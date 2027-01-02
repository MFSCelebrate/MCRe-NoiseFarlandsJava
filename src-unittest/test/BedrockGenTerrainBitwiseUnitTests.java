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

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockLegacyBlendedNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockSpline;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockTerrain;

/**
 * 🔧 Perlite 移植逐位对照（阶段 2）：Terrain router——三条样条直接采样、ErosionAndOffset、
 * ClimateColumn（含 int64 量化点）、PreliminarySurface、DensityCorners（含远区块）。
 * 参考：tmp/bedrock_ref/extractor2.cpp（-ffp-contract=off）→ reference2.txt（1529 条）。
 */
public class BedrockGenTerrainBitwiseUnitTests {

    private static Queue<String[]> loadReference() throws Exception {
        final Queue<String[]> rows = new ArrayDeque<>();
        try (InputStream in = BedrockGenTerrainBitwiseUnitTests.class.getResourceAsStream("/bedrockgen/reference2.txt")) {
            assertTrue(in != null, "reference2.txt missing on classpath");
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    final String trimmed = line.trim();
                    if (!trimmed.isEmpty()) {
                        rows.add(trimmed.split(" "));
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

    private static void checkLong(final Queue<String[]> rows, final String tag, final long actual) {
        final String[] row = rows.poll();
        assertTrue(row != null, "reference exhausted at " + tag);
        assertEquals(tag, row[0], "tag mismatch");
        assertEquals("l", row[1], "type mismatch at " + tag);
        assertEquals(Long.parseLong(row[2]), actual, tag);
    }

    private static void checkInt(final Queue<String[]> rows, final String tag, final int actual) {
        final String[] row = rows.poll();
        assertTrue(row != null, "reference exhausted at " + tag);
        assertEquals(tag, row[0], "tag mismatch");
        assertEquals("i", row[1], "type mismatch at " + tag);
        assertEquals(Integer.parseInt(row[2]), actual, tag);
    }

    @Test
    public void terrainBitwiseAgainstPerliteReference() throws Exception {
        final Queue<String[]> ref = loadReference();
        final BedrockTerrain terrain = new BedrockTerrain(new BedrockXoroshiro.BedrockPositionalFactory(1, 2));

        // ---- 样条直接采样（与提取器相同的 7×7×5 网格）----
        final BedrockSpline splineOff = BedrockSpline.overworldOffset();
        final BedrockSpline splineFac = BedrockSpline.overworldFactor();
        final BedrockSpline splineJag = BedrockSpline.overworldJaggedness();
        final float[] pts = {-1.0f, -0.7f, -0.35f, 0.0f, 0.25f, 0.6f, 1.0f};
        final float[] wpts = {-1.0f, -0.5f, 0.0f, 0.5f, 1.0f};
        for (final float c : pts) {
            for (final float e : pts) {
                for (final float w : wpts) {
                    final float ridges = -(Math.abs(Math.abs(w) - 0.6666667f) - 0.33333334f) * 3.0f;
                    final BedrockSpline.SplineInput in = new BedrockSpline.SplineInput(c, e, w, ridges);
                    checkFloat(ref, "spline.offset", splineOff.sample(in));
                    checkFloat(ref, "spline.factor", splineFac.sample(in));
                    checkFloat(ref, "spline.jagged", splineJag.sample(in));
                }
            }
        }

        // ---- ErosionAndOffset / Column / PreliminarySurface ----
        final int[][] coords = {{0, 0}, {100, -200}, {-5000, 8000}, {30000, -30000}};
        for (final int[] c : coords) {
            final float[] eo = terrain.erosionAndOffset(c[0], c[1]);
            checkFloat(ref, "terrain.erosion", eo[0]);
            checkFloat(ref, "terrain.offset", eo[1]);
        }
        for (final int[] c : coords) {
            final BedrockTerrain.ClimateColumn col = terrain.column(c[0] * 16, c[1] * 16);
            checkFloat(ref, "col.temperature", col.temperature);
            checkFloat(ref, "col.humidity", col.humidity);
            checkFloat(ref, "col.continents", col.continents);
            checkFloat(ref, "col.erosion", col.erosion);
            checkFloat(ref, "col.weirdness", col.weirdness);
            checkFloat(ref, "col.offset", col.offset);
            final long[] p = col.point(c[0]);
            for (int i = 0; i < 6; i++) {
                checkLong(ref, "col.point", p[i]);
            }
        }
        for (final int[] c : coords) {
            checkInt(ref, "terrain.prelim", terrain.preliminarySurface(c[0], c[1]));
        }

        // ---- DensityCorners ----
        final BedrockLegacyBlendedNoise.TerrainBuffers buffers = new BedrockLegacyBlendedNoise.TerrainBuffers();
        final float[] out = new float[terrain.densityCornerCount()];
        terrain.densityCorners(0, 0, buffers, out);
        for (final float v : out) {
            checkFloat(ref, "dens", v);
        }
        terrain.densityCorners(7, -3, buffers, out);
        for (int i = 0; i < out.length; i += 17) {
            checkFloat(ref, "dens2", out[i]);
        }
        terrain.densityCorners(-100000, 100000, buffers, out);
        for (int i = 0; i < out.length; i += 17) {
            checkFloat(ref, "dens3", out[i]);
        }

        assertTrue(ref.isEmpty(), () -> "unconsumed reference rows, first = " + (ref.isEmpty() ? "-" : ref.peek()[0]));
    }
}
