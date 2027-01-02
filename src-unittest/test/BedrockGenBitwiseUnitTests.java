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

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockImprovedNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockLegacyBlendedNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockLegacyOctave;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockMultiOctaveNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNoiseColumn;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNormalNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockLegacyRandom;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockSeeds;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;

/**
 * 🔧 Perlite 移植逐位对照测试：Java 转译 vs C++ 提取器（tmp/bedrock_ref/extractor.cpp）的
 * IEEE 位型级参考值（src-unittest/resources/bedrockgen/reference.txt，287 条）。
 *
 * <p>覆盖：Xoroshiro/MT19937/LegacyRandom 三随机流、种子派生工具、ImprovedNoise（含 Cell 分解）、
 * MultiOctaveNoise/NormalNoise（含 0 振幅跳过）、NoiseColumn（列式缓存）、LegacyBlendedNoise、
 * LegacyOctave（Sample + Add 列缓存）。float/double 按 rawBits 全等——任何 1 ULP 漂移即 FAIL。
 */
public class BedrockGenBitwiseUnitTests {

    private static Queue<String[]> loadReference() throws Exception {
        final Queue<String[]> rows = new ArrayDeque<>();
        try (InputStream in = BedrockGenBitwiseUnitTests.class.getResourceAsStream("/bedrockgen/reference.txt")) {
            assertTrue(in != null, "reference.txt missing on classpath");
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
        // NaN 归一化：NaN 的 raw bits 平台相关（x64 SSE 产生 0xFFC00000，ARM64 产生 0x7FC00000）——
        // 只比 isNaN（NaN 语义等值），非 NaN 仍逐位比较。
        if (Float.isNaN(Float.intBitsToFloat(expectedBits)) && Float.isNaN(actual)) {
            return;
        }
        final int actualBits = Float.floatToRawIntBits(actual);
        assertEquals(expectedBits, actualBits, () -> tag + " float bits differ: expected " + Integer.toHexString(expectedBits) + " got " + Integer.toHexString(actualBits) + " (" + actual + ")");
    }

    private static void checkDouble(final Queue<String[]> rows, final String tag, final double actual) {
        final String[] row = rows.poll();
        assertTrue(row != null, "reference exhausted at " + tag);
        assertEquals(tag, row[0], "tag mismatch");
        assertEquals("d", row[1], "type mismatch at " + tag);
        final long expectedBits = Long.parseUnsignedLong(row[2], 16);
        if (Double.isNaN(Double.longBitsToDouble(expectedBits)) && Double.isNaN(actual)) {
            return;
        }
        final long actualBits = Double.doubleToRawLongBits(actual);
        assertEquals(expectedBits, actualBits, () -> tag + " double bits differ: expected " + Long.toHexString(expectedBits) + " got " + Long.toHexString(actualBits) + " (" + actual + ")");
    }

    private static void checkInt(final Queue<String[]> rows, final String tag, final int actual) {
        final String[] row = rows.poll();
        assertTrue(row != null, "reference exhausted at " + tag);
        assertEquals(tag, row[0], "tag mismatch");
        assertEquals("i", row[1], "type mismatch at " + tag);
        assertEquals(Integer.parseInt(row[2]), actual, tag);
    }

    private static void checkLong(final Queue<String[]> rows, final String tag, final long actual) {
        final String[] row = rows.poll();
        assertTrue(row != null, "reference exhausted at " + tag);
        assertEquals(tag, row[0], "tag mismatch");
        assertEquals("l", row[1], "type mismatch at " + tag);
        assertEquals(Long.parseLong(row[2]), actual, tag);
    }

    @Test
    public void bitwiseAgainstPerliteReference() throws Exception {
        final Queue<String[]> ref = loadReference();

        // ---- 1. Xoroshiro ----
        BedrockXoroshiro r = new BedrockXoroshiro(42);
        for (int i = 0; i < 8; i++) {
            checkLong(ref, "xoro.nextLong", r.nextLong());
        }
        BedrockXoroshiro r2 = new BedrockXoroshiro(42);
        for (int i = 0; i < 6; i++) {
            checkFloat(ref, "xoro.nextFloat", r2.nextFloat());
        }
        BedrockXoroshiro r3 = new BedrockXoroshiro(42);
        for (int i = 0; i < 6; i++) {
            checkDouble(ref, "xoro.nextDouble", r3.nextDouble());
        }
        BedrockXoroshiro r4 = new BedrockXoroshiro(42);
        for (int i = 0; i < 6; i++) {
            checkInt(ref, "xoro.nextInt100", r4.nextInt(100));
        }
        BedrockXoroshiro r5 = new BedrockXoroshiro(0);
        checkLong(ref, "xoro.zeroSeed.first", r5.nextLong());
        BedrockXoroshiro r6 = new BedrockXoroshiro(42);
        for (int i = 0; i < 4; i++) {
            checkInt(ref, "xoro.nextBits16", r6.nextBits(16));
        }

        // ---- 2. MT19937 ----
        BedrockMersenneTwister m = new BedrockMersenneTwister(5489);
        for (int i = 0; i < 10; i++) {
            checkLong(ref, "mt.nextU32", m.nextU32() & 0xFFFFFFFFL);
        }
        BedrockMersenneTwister m2 = new BedrockMersenneTwister(5489);
        for (int i = 0; i < 5; i++) {
            checkFloat(ref, "mt.nextFloat", m2.nextFloat());
        }
        BedrockMersenneTwister m3 = new BedrockMersenneTwister(5489);
        for (int i = 0; i < 5; i++) {
            checkInt(ref, "mt.nextInt100", m3.nextInt(100));
        }
        BedrockMersenneTwister m4 = new BedrockMersenneTwister(12345);
        checkFloat(ref, "mt.nextGaussian", m4.nextGaussian());
        checkFloat(ref, "mt.nextGaussian2", m4.nextGaussian());
        final int[] lw = BedrockMersenneTwister.leadingWords(4, 777);
        for (int i = 0; i < 4; i++) {
            checkLong(ref, "mt.leadingWords", lw[i] & 0xFFFFFFFFL);
        }

        // ---- 3. LegacyRandom ----
        BedrockLegacyRandom l = new BedrockLegacyRandom(12345);
        for (int i = 0; i < 5; i++) {
            checkLong(ref, "legacy.nextLong", l.nextLong());
        }
        BedrockLegacyRandom l2 = new BedrockLegacyRandom(12345);
        for (int i = 0; i < 5; i++) {
            checkInt(ref, "legacy.nextInt100", l2.nextInt(100));
        }
        BedrockLegacyRandom l3 = new BedrockLegacyRandom(12345);
        for (int i = 0; i < 4; i++) {
            checkFloat(ref, "legacy.nextFloat", l3.nextFloat());
        }
        BedrockLegacyRandom l4 = new BedrockLegacyRandom(12345);
        for (int i = 0; i < 4; i++) {
            checkDouble(ref, "legacy.nextDouble", l4.nextDouble());
        }

        // ---- 4. 种子工具 ----
        final long[] up = BedrockSeeds.upgradeSeedTo128(42);
        checkLong(ref, "seed.up128.lo", up[0]);
        checkLong(ref, "seed.up128.hi", up[1]);
        checkLong(ref, "seed.blockSeed", BedrockSeeds.blockSeed(100, 64, -200));
        checkLong(ref, "seed.wideBlockSeed", BedrockSeeds.wideBlockSeed(100, 64, -200));
        checkLong(ref, "seed.chunkSeed", BedrockSeeds.chunkSeed(-38, -18) & 0xFFFFFFFFL);
        checkLong(ref, "seed.regionSeed", BedrockSeeds.regionSeed(777, 3, -5, 42) & 0xFFFFFFFFL);
        final long[] mult = BedrockSeeds.largeFeatureMultipliers(777);
        checkLong(ref, "seed.largeFeat.m1", mult[0]);
        checkLong(ref, "seed.largeFeat.m2", mult[1]);
        checkLong(ref, "seed.decoration", BedrockSeeds.decorationSeed(777, mult, 10, -20) & 0xFFFFFFFFL);
        checkLong(ref, "seed.featureRuleHash", BedrockSeeds.featureRuleHash("trees_warm") & 0xFFFFFFFFL);
        checkLong(ref, "seed.featureRuleSeed", BedrockSeeds.featureRuleSeed(123, 456) & 0xFFFFFFFFL);
        checkLong(ref, "seed.hashOf", BedrockSeeds.seedHashOf("minecraft:offset")[0]);

        // ---- 5. ImprovedNoise ----
        BedrockXoroshiro nr = new BedrockXoroshiro(42);
        final BedrockImprovedNoise noise = new BedrockImprovedNoise(nr);
        for (int i = 0; i < 3; i++) {
            checkFloat(ref, "imp.origin", noise.origin[i]);
        }
        final float[][] impSamples = {
            {0.0f, 0.0f, 0.0f}, {0.5f, 0.25f, 0.75f}, {-1.25f, 3.5f, -7.75f},
            {100.75f, -50.5f, 2000.25f}, {1e6f, 1e6f, 1e6f}, {-12345.678f, 0.001f, 999.999f},
        };
        for (int i = 0; i < impSamples.length; i++) {
            final float[] s = impSamples[i];
            final float v = noise.sampleCell(s[0], s[1], s[2], BedrockImprovedNoise.satCast((float) Math.floor(s[0])), BedrockImprovedNoise.satCast((float) Math.floor(s[1])), BedrockImprovedNoise.satCast((float) Math.floor(s[2])));
            checkFloat(ref, "imp.s" + i, v);
        }
        final BedrockImprovedNoise.Cell cell = noise.cellAt(0.25f, 0.75f, 10, 5, -3);
        for (int i = 0; i < 4; i++) {
            checkFloat(ref, "imp.cell.west.along", cell.west.along[i]);
            checkFloat(ref, "imp.cell.west.slope", cell.west.slope[i]);
            checkFloat(ref, "imp.cell.west.across", cell.west.across[i]);
        }

        // ---- 6. MultiOctave / Normal / Column ----
        final double[] amps = {1.0, 1.0, 1.0, 0.0, 1.0};
        final float[][] moSamples = {
            {0.0f, 0.0f, 0.0f}, {1.5f, -2.5f, 3.5f}, {1e5f, -1e5f, 1e5f},
        };
        BedrockXoroshiro moRandom = new BedrockXoroshiro(42);
        final BedrockMultiOctaveNoise mo = new BedrockMultiOctaveNoise(moRandom, -5, amps);
        for (int i = 0; i < moSamples.length; i++) {
            checkFloat(ref, "mo.s" + i, mo.sample(moSamples[i][0], moSamples[i][1], moSamples[i][2]));
        }
        BedrockXoroshiro nnRandom = new BedrockXoroshiro(42);
        final BedrockNormalNoise nn = new BedrockNormalNoise(nnRandom, -5, amps);
        for (int i = 0; i < moSamples.length; i++) {
            checkFloat(ref, "nn.s" + i, nn.value(moSamples[i][0], moSamples[i][1], moSamples[i][2]));
        }
        BedrockXoroshiro colRandom = new BedrockXoroshiro(42);
        final BedrockNormalNoise nn2 = new BedrockNormalNoise(colRandom, -5, amps);
        final BedrockNoiseColumn col = new BedrockNoiseColumn(nn2);
        col.moveTo(10.5f, -20.25f);
        for (int y = -64; y <= 320; y += 64) {
            checkFloat(ref, "col.value", col.value((float) y));
        }

        // ---- 7. LegacyBlendedNoise ----
        final BedrockLegacyBlendedNoise blended = new BedrockLegacyBlendedNoise(new BedrockXoroshiro.BedrockPositionalFactory(1, 2));
        final BedrockLegacyBlendedNoise.TerrainBuffers buffers = new BedrockLegacyBlendedNoise.TerrainBuffers();
        blended.fill(buffers, new float[] {0.0f, 0.0f, 0.0f}, 9);
        for (int i = 0; i < 12 && i < buffers.main.length; i++) {
            checkFloat(ref, "blended.min", buffers.minLimit[i]);
            checkFloat(ref, "blended.max", buffers.maxLimit[i]);
            checkFloat(ref, "blended.main", buffers.main[i]);
        }
        blended.fill(buffers, new float[] {3.25f, -1.5f, 7.75f}, 9);
        for (int i = 0; i < 6 && i < buffers.main.length; i++) {
            checkFloat(ref, "blended2.min", buffers.minLimit[i]);
            checkFloat(ref, "blended2.max", buffers.maxLimit[i]);
            checkFloat(ref, "blended2.main", buffers.main[i]);
        }

        // ---- 8. LegacyOctave ----
        BedrockMersenneTwister loctRandom = new BedrockMersenneTwister(5489);
        final BedrockLegacyOctave oct = new BedrockLegacyOctave(loctRandom);
        final float[][] loctSamples = {
            {0.0f, 0.0f, 0.0f}, {0.5f, 0.25f, 0.75f}, {-1.25f, 300.5f, -700.75f}, {1e6f, 1e6f, 1e6f},
        };
        for (int i = 0; i < loctSamples.length; i++) {
            checkFloat(ref, "loct.s" + i, oct.sample(loctSamples[i][0], loctSamples[i][1], loctSamples[i][2]));
        }
        final float[] out = new float[4 * 4 * 4];
        oct.add(out, 4, 4, 100, -200, 1.0f, 1.0f, 1.0f);
        for (int i = 0; i < out.length; i++) {
            checkFloat(ref, "loct.add", out[i]);
        }
        final float[] out2 = new float[6 * 6 * 6];
        oct.add(out2, 6, 6, -5000, 8000, 8.55515f, 4.277575f, 0.5f);
        for (int i = 0; i < out2.length; i += 5) {
            checkFloat(ref, "loct.add2", out2[i]);
        }

        assertTrue(ref.isEmpty(), () -> "unconsumed reference rows, first = " + (ref.isEmpty() ? "-" : ref.peek()[0]));
    }
}
