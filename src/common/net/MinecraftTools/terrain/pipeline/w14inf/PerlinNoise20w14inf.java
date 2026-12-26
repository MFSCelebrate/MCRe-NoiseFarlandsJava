package net.MinecraftTools.terrain.pipeline.w14inf;

import java.util.List;
import java.util.Random;
import java.util.TreeSet;

import net.minecraft.util.Mth;

/**
 * 🔧 20w14inf 管线：老版 PerlinNoise（octave int 流包装——逐字移植）。
 * <p>与 26.2 的 PerlinNoise 差异：随机流（java.util.Random vs RandomSource）+
 * octave 管理方式（IntRBTreeSet + noiseLevels 数组 vs 26.2 的 firstOctave/amplitudes）。
 */
public final class PerlinNoise20w14inf {
    private final ImprovedNoise20w14inf[] noiseLevels;
    private final double highestFreqValueFactor;
    private final double highestFreqInputFactor;

    public PerlinNoise20w14inf(final Random random, final List<Integer> octaves) {
        final TreeSet<Integer> sorted = new TreeSet<>(octaves);
        if (sorted.isEmpty()) {
            throw new IllegalArgumentException("Need some octaves!");
        }
        final int lowest = -sorted.first();
        final int highest = sorted.last();
        final int total = lowest + highest + 1;
        if (total < 1) {
            throw new IllegalArgumentException("Total number of octaves needs to be >= 1");
        }

        final ImprovedNoise20w14inf root = new ImprovedNoise20w14inf(random);
        this.noiseLevels = new ImprovedNoise20w14inf[total];
        if (highest >= 0 && highest < total && sorted.contains(0)) {
            this.noiseLevels[highest] = root;
        }

        for (int i = 1; i < total; i++) {
            if (sorted.contains(i)) {
                this.noiseLevels[highest - i] = new ImprovedNoise20w14inf(random);
            } else {
                this.noiseLevels[highest - i] = null;
            }
        }

        this.highestFreqInputFactor = Math.pow(2.0, -highest);
        this.highestFreqValueFactor = Math.pow(2.0, total) / (Math.pow(2.0, total) - 1.0);
    }

    /** 🔧 原版 PerlinNoise 坐标 wrap（2^25 周期性——20w14inf 语义，无 MCRe 魔改）。 */
    public static double wrap(final double d) {
        return d;
    }

    public ImprovedNoise20w14inf getOctaveNoise(final int octave) {
        return this.noiseLevels[octave];
    }

    public List<Integer> getOctaves() {
        return java.util.stream.IntStream.range(0, this.noiseLevels.length)
            .mapToObj(Integer::valueOf).toList();
    }

    public double getValue(final double x, final double y, final double z) {
        return this.getValue(x, y, z, 0.0, 0.0);
    }

    public double getValue(final double x, final double y, final double z, final double yScale, final double yMax) {
        double d = 0.0;
        double e = this.highestFreqInputFactor;
        double f = this.highestFreqValueFactor;

        for (final ImprovedNoise20w14inf level : this.noiseLevels) {
            if (level != null) {
                d += level.noise(x * e, y * e, z * e, yScale * e, yMax * e) * f;
            }
            e /= 2.0;
            f /= 2.0;
        }

        return d;
    }
}
