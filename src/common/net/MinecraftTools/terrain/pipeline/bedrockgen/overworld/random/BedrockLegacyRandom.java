package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random;

/**
 * 🔧 Perlite 逐位转译：bedrock/Random.hpp 的 LegacyRandom（java.util.Random 的 48 位 LCG）。
 *
 * <p>「the 48-bit LCG some legacy placements still use」。种子初始化 (seed ^ 25214903917) &amp;
 * (2^48 - 1)；NextInt(bound) 的 2 次幂快捷路径与拒绝循环均与 java.util.Random 一致。
 */
public final class BedrockLegacyRandom {
    private static final long K_MULTIPLIER = 25214903917L;
    private static final long K_MASK = (1L << 48) - 1;

    private long seed;

    public BedrockLegacyRandom(final long seed) {
        this.seed = (seed ^ K_MULTIPLIER) & K_MASK;
    }

    public int nextBits(final int bits) {
        this.seed = BedrockWrap.wrapAdd(BedrockWrap.wrapMul(this.seed, K_MULTIPLIER), 11) & K_MASK;
        return (int) (this.seed >>> (48 - bits));
    }

    public long nextLong() {
        final int upper = this.nextBits(32);
        final int lower = this.nextBits(32);
        return BedrockWrap.wrapAdd(((long) upper) << 32, lower);
    }

    public int nextInt() {
        return this.nextBits(32);
    }

    public int nextInt(final int bound) {
        if ((bound & (bound - 1)) == 0) {
            return (int) (((long) bound * this.nextBits(31)) >> 31);
        }
        for (; ; ) {
            final int sample = this.nextBits(31);
            final int modulo = sample % bound;
            if (BedrockWrap.wrapAdd32(BedrockWrap.wrapAdd32(sample, -modulo), bound - 1) >= 0) {
                return modulo;
            }
        }
    }

    public float nextFloat() {
        return (float) (this.nextBits(24)) * BedrockWrap.K_FLOAT_UNIT;
    }

    public double nextDouble() {
        final long upper = this.nextBits(26);
        final long lower = this.nextBits(27);
        return (double) ((upper << 27) + lower) * BedrockWrap.K_DOUBLE_UNIT;
    }
}
