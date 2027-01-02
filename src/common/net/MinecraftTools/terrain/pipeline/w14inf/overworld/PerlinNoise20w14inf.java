package net.MinecraftTools.terrain.pipeline.w14inf.overworld;

import java.util.List;
import java.util.Random;
import java.util.TreeSet;

import net.minecraft.util.Mth;
import org.jspecify.annotations.Nullable;

/** 🔧 消耗随机数（原版 WorldgenRandom.consumeCount——跳过 N 个 int 保持随机流对齐）。 */
final class W14infRandomHelper {
    static void consumeCount(final Random random, final int count) {
        for (int i = 0; i < count; i++) {
            random.nextInt();
        }
    }
}

/**
 * 🔧 20w14inf 管线：老版 PerlinNoise（逐字移植——含负 octave 的完整索引方案）。
 * <p>索引方案（20w14inf 原版）：
 * <ul>
 *   <li>i = −firstInt（最低 octave 的绝对值），j = lastInt（最高 octave），k = i + j + 1（数组大小）</li>
 *   <li>根 octave：仅在 j ≥ 0 且 contains(0) 时放 noiseLevels[j]</li>
 *   <li>正方向循环 m = j+1 → k−1：contains(j − m) 时放（注意 j 可能负）</li>
 *   <li>负方向循环（仅 j > 0）：o = j−1 → 0，contains(j − o) 时放</li>
 * </ul>
 * <p>octave 全负（−8..−1）时：j = −1，i = 8，k = 8；根不放；正方向 m = 0..7 检查 contains(−1 − m)
 * → m=0 → −1 ✓, m=1 → −2 ✓ ... m=7 → −8 ✓（全部命中）。
 */
public final class PerlinNoise20w14inf {
    private final ImprovedNoise20w14inf[] noiseLevels;
    private final double highestFreqValueFactor;
    private final double highestFreqInputFactor;
    private final List<Integer> octaves;

    public PerlinNoise20w14inf(final Random random, final List<Integer> octaveList) {
        final TreeSet<Integer> sorted = new TreeSet<>(octaveList);
        if (sorted.isEmpty()) {
            throw new IllegalArgumentException("Need some octaves!");
        }

        this.octaves = List.copyOf(sorted);
        final int i = -sorted.first();
        final int j = sorted.last();
        final int k = i + j + 1;
        if (k < 1) {
            throw new IllegalArgumentException("Total number of octaves needs to be >= 1");
        }

        final ImprovedNoise20w14inf root = new ImprovedNoise20w14inf(random);
        final int l = j;
        this.noiseLevels = new ImprovedNoise20w14inf[k];
        if (l >= 0 && l < k && sorted.contains(0)) {
            this.noiseLevels[l] = root;
        }

        // 正方向循环（逐字移植 20w14inf 原版）
        for (int m = l + 1; m < k; m++) {
            if (m >= 0 && sorted.contains(l - m)) {
                this.noiseLevels[m] = new ImprovedNoise20w14inf(random);
            } else {
                W14infRandomHelper.consumeCount(random, 262);
            }
        }

        // 负方向循环（仅 j > 0 时——octave 全负时跳过）
        if (j > 0) {
            final long n = (long) (root.noise(0.0, 0.0, 0.0, 0.0, 0.0) * 9.223372E18F);
            final Random random2 = new Random(n);

            for (int o = l - 1; o >= 0; o--) {
                if (o < k && sorted.contains(l - o)) {
                    this.noiseLevels[o] = new ImprovedNoise20w14inf(random2);
                } else {
                    W14infRandomHelper.consumeCount(random2, 262);
                }
            }
        }

        this.highestFreqInputFactor = Math.pow(2.0, j);
        this.highestFreqValueFactor = 1.0 / (Math.pow(2.0, k) - 1.0);
    }

    public double getValue(final double x, final double y, final double z) {
        return this.getValue(x, y, z, 0.0, 0.0);
    }

    public double getValue(final double x, final double y, final double z, final double yScale, final double yMax) {
        double d = 0.0;
        double freq = this.highestFreqInputFactor;
        double amp = this.highestFreqValueFactor;

        for (final ImprovedNoise20w14inf level : this.noiseLevels) {
            if (level != null) {
                d += level.noise(
                    wrap(x * freq),
                    yScale == 0.0 ? wrap(y * freq) : -level.yo,
                    wrap(z * freq),
                    yScale * freq, yMax * freq) * amp;
            }
            freq /= 2.0;
            amp *= 2.0;
        }

        return d;
    }

    @Nullable
    public ImprovedNoise20w14inf getOctaveNoise(final int octave) {
        return this.noiseLevels[octave];
    }

    /** 🔧 原版 PerlinNoise 坐标 wrap（2^25 周期性——20w14inf 语义，无 MCRe 魔改）。 */
    public static double wrap(final double d) {
        return d;
    }

    public List<Integer> getOctaves() {
        return this.octaves;
    }
}
