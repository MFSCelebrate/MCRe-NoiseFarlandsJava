package test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockOreVein;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;

/**
 * 🔧 Perlite 移植逐位对照（阶段 4 part 2）：OreVein（矿脉球体链）的 ForEach 方块序列
 * （count + 坐标序列 FNV 哈希）。参考：tmp/bedrock_ref/diag_orevein.cpp。
 */
public class BedrockGenOreVeinUnitTests {

    private static long fnv(final long h, final long v) {
        return (h ^ (v & 0xFFFFFFFFL)) * 0x100000001b3L;
    }

    @Test
    public void oreVeinBitwiseAgainstPerliteReference() {
        // seed 5489, vein(100,20,-50,9) → count=16, hash=-7237868377350101996
        run(5489, 100, 20, -50, 9, 16, -7237868377350101996L);
        // seed 12345, vein(100,20,-50,9) → count=18, hash=-8733058490971986592
        run(12345, 100, 20, -50, 9, 18, -8733058490971986592L);
        // seed 777, vein(-300,5,400,17) → count=89, hash=2330525821669468184
        run(777, -300, 5, 400, 17, 89, 2330525821669468184L);
    }

    private static void run(final int seed, final int x, final int y, final int z, final int size, final int expectCount, final long expectHash) {
        final BedrockMersenneTwister r = new BedrockMersenneTwister(seed);
        final BedrockOreVein vein = new BedrockOreVein(r, x, y, z, size);
        final long[] h = {0xcbf29ce484222325L};
        final int[] count = {0};
        vein.forEach((vx, vy, vz) -> {
            h[0] = fnv(h[0], vx);
            h[0] = fnv(h[0], vy);
            h[0] = fnv(h[0], vz);
            count[0]++;
        });
        assertEquals(expectCount, count[0], "vein count");
        assertEquals(expectHash, h[0], "vein hash");
    }
}
