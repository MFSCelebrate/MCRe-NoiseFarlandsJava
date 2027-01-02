package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockWrap;

/**
 * 🔧 Perlite 逐位转译：bedrock/Spawn.cpp 的 SpawnColumn（出生列搜索：气候适应度 + 双环搜索）。
 *
 * <p>逐位照抄：kFull={-10000,10000}、kInland={-1099,10000}、kTargets={{-10000,-1599},{1599,10000}}；
 * Requantised = SatCast&lt;long&gt;(double(float(v/10000.0))*10000.0)（float 量化往返）；
 * Fitness 的 parts 顺序 {p0, p1, p2( inland), p3, p5} 与 Σd²；Score = (Fitness<<22) + x*x + z*z（long 域）；
 * Ring 的 sin/cos float 参数（C++ 选 sinf 重载）与 angle 累加 6.2831855f 阈值。
 */
public final class BedrockSpawnColumn {
    private static final long K_FULL_LOW = -10000;
    private static final long K_FULL_HIGH = 10000;
    private static final long K_INLAND_LOW = -1099;
    private static final long K_INLAND_HIGH = 10000;
    private static final long[][] K_TARGETS = {{-10000, -1599}, {1599, 10000}};

    private BedrockSpawnColumn() {
    }

    private static long distance(final long v, final long low, final long high) {
        return v < low ? low - v : v > high ? v - high : 0;
    }

    /** Requantised：double(v)/10000.0 → (float) → *10000.0（double）→ SatCast&lt;long&gt;。 */
    private static long requantised(final long v) {
        return BedrockWrap.satCastLong((double) (float) ((double) v / 10000.0) * 10000.0);
    }

    /** Fitness：两个 target 的平方距离和取最小。 */
    private static long fitness(final BedrockTerrain terrain, final int x, final int z) {
        final long[] p = terrain.column(x, z).point(0);
        for (int i = 0; i < 6; i++) {
            p[i] = requantised(p[i]);
        }
        long best = Long.MAX_VALUE;
        for (final long[] target : K_TARGETS) {
            final long[] parts = {distance(p[0], K_FULL_LOW, K_FULL_HIGH), distance(p[1], K_FULL_LOW, K_FULL_HIGH), distance(p[2], K_INLAND_LOW, K_INLAND_HIGH), distance(p[3], K_FULL_LOW, K_FULL_HIGH), distance(p[5], target[0], target[1])};
            long sum = 0;
            for (final long d : parts) {
                sum += d * d;
            }
            best = Math.min(best, sum);
        }
        return best;
    }

    private static long score(final BedrockTerrain terrain, final int x, final int z) {
        return (fitness(terrain, x, z) << 22) + ((long) x * x + (long) z * z);
    }

    /** best 结果容器（best.x, best.z, best.score）。 */
    private static final class Best {
        int x;
        int z;
        long score;
    }

    private static void ring(final BedrockTerrain terrain, final int centreX, final int centreZ, final int step, final int limit, final Best best) {
        int radius = step;
        float angle = 0.0f;
        while (radius <= limit) {
            final float reach = (float) radius;
            final int x = BedrockWrap.satCast((float) Math.sin((double) angle) * reach) + centreX;
            final int z = BedrockWrap.satCast((float) Math.cos((double) angle) * reach) + centreZ;
            final long score = score(terrain, x, z);
            if (score < best.score) {
                best.x = x;
                best.z = z;
                best.score = score;
            }
            final float next = (float) step / reach + angle;
            if (next <= 6.2831855f) {
                angle = next;
            } else {
                angle = 0.0f;
                radius += step;
            }
        }
    }

    /** SpawnColumn：粗环（512/2048）→ 细环（32/512）。 */
    public static int[] spawnColumn(final BedrockTerrain terrain) {
        final Best best = new Best();
        best.x = 0;
        best.z = 0;
        best.score = fitness(terrain, 0, 0) << 22;
        ring(terrain, 0, 0, 512, 2048, best);
        final int coarseX = best.x;
        final int coarseZ = best.z;
        ring(terrain, coarseX, coarseZ, 32, 512, best);
        return new int[] {best.x, best.z};
    }
}
