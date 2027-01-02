package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random;

/**
 * 🔧 Perlite 逐位转译：bedrock/Random.hpp 的惰性 MT19937。
 *
 * <p>蓝本注释：「MT19937 that twists only the words it is about to hand out, so seeding one for a few
 * draws (as the generator does per chunk and per feature) costs a handful of words rather than the
 * whole state.」——只 twist 即将发出的 word（每区块/每特性的少量抽取不必建全状态）。
 *
 * <p>逐位契约：state 用 int[] 承载 uint32 位型；log/sqrt 走 double 正确舍入后降 float（等价 glibc
 * logf/sqrtf 的正确舍入）。
 */
public final class BedrockMersenneTwister {
    public static final int K_STATE_SIZE = 624;
    public static final int K_SHIFT = 397;

    private static final int K_LAZY_BLOCK = 4;
    private static final int K_SHIFTED = K_STATE_SIZE - K_SHIFT;

    private final int seed;
    private final int[] state = new int[K_STATE_SIZE];
    private int seeded = 1;
    private int ready = 0;
    private int index = 0;
    private boolean hasSpareGaussian;
    private float spareGaussian;

    public BedrockMersenneTwister(final int seed) {
        this.seed = seed;
        this.state[0] = seed;
    }

    public int seed() {
        return this.seed;
    }

    /** Temper：MT19937 输出淬火。 */
    private static int temper(int y) {
        y ^= y >>> 11;
        y ^= (y << 7) & 0x9D2C5680;
        y ^= (y << 15) & 0xEFC60000;
        return y ^ (y >>> 18);
    }

    private void seedTo(final int count) {
        for (int i = this.seeded; i < count; i++) {
            final int previous = this.state[i - 1];
            this.state[i] = 1812433253 * (previous ^ (previous >>> 30)) + i;
        }
        if (count > this.seeded) {
            this.seeded = count;
        }
    }

    private void twistWord(final int k) {
        final int y = (this.state[k] & 0x80000000) | (this.state[(k + 1) % K_STATE_SIZE] & 0x7FFFFFFF);
        final int mag = (y & 1) != 0 ? 0x9908B0DF : 0;
        this.state[k] = this.state[(k + K_SHIFT) % K_STATE_SIZE] ^ (y >>> 1) ^ mag;
    }

    private void twistPartial() {
        final int end = Math.min(this.ready + K_LAZY_BLOCK, K_STATE_SIZE);
        int needed = this.ready < K_SHIFTED ? Math.min(end, K_SHIFTED) + K_SHIFT : 0;
        if (end > K_SHIFTED) {
            needed = Math.max(needed, end + 1);
        }
        this.seedTo(Math.min(needed, K_STATE_SIZE));
        for (int k = this.ready; k < end; k++) {
            this.twistWord(k);
        }
        this.ready = end;
    }

    private void refill() {
        if (this.ready < K_STATE_SIZE) {
            this.twistPartial();
        } else {
            for (int k = 0; k < K_STATE_SIZE; k++) {
                this.twistWord(k);
            }
            this.index = 0;
        }
    }

    public int nextU32() {
        if (this.index >= this.ready) {
            this.refill();
        }
        return temper(this.state[this.index++]);
    }

    /** Skip：只推进生成位置，不做淬火。 */
    public void skip(int count) {
        while (count > 0) {
            if (this.index >= this.ready) {
                this.refill();
            }
            final int step = Math.min(count, this.ready - this.index);
            this.index += step;
            count -= step;
        }
    }

    public int nextInt() {
        return this.nextU32() >>> 1;
    }

    public int nextInt(final int bound) {
        return bound == 0 ? 0 : Integer.remainderUnsigned(this.nextU32(), bound);
    }

    public boolean nextBoolean() {
        return ((this.nextU32() >>> 27) & 1) != 0;
    }

    /** FloatFromWord：word * 2^-32（double 乘后转 float，照抄 C++）。 */
    public static float floatFromWord(final int word) {
        return (float) ((double) (word & 0xFFFFFFFFL) * BedrockWrap.K_UNIT32);
    }

    public float nextFloat() {
        return floatFromWord(this.nextU32());
    }

    public double nextDouble() {
        return (double) (this.nextU32() & 0xFFFFFFFFL) * BedrockWrap.K_UNIT32;
    }

    /** NextGaussian：float 域 Box-Muller（second²+first² 的加法顺序照抄）。 */
    public float nextGaussian() {
        if (this.hasSpareGaussian) {
            this.hasSpareGaussian = false;
            return this.spareGaussian;
        }
        for (; ; ) {
            final float first = this.nextFloat() * 2.0f - 1.0f;
            final float second = this.nextFloat() * 2.0f - 1.0f;
            final float square = second * second + first * first;
            if (square >= 1.0f || square == 0.0f) {
                continue;
            }
            // ⚠️ 逐位：C++ 是 logf → float 乘 -2.0f → float 除 square → sqrtf 的【分步 float 域】，
            //    不能合并成 double 域连续运算（中间舍入不同 → 差 ULP，实测 bec80f24 vs bec80f26）。
            //    log/sqrt 本体用 double 正确舍入后降 float（等价 glibc logf/sqrtf）。
            final float logV = (float) Math.log((double) square);
            final float quotient = logV * -2.0f / square;
            final float multiplier = (float) Math.sqrt((double) quotient);
            this.spareGaussian = second * multiplier;
            this.hasSpareGaussian = true;
            return first * multiplier;
        }
    }

    /** LeadingWords：种子前 COUNT 个输出，不建全状态（照抄 C++ 模板）。 */
    public static int[] leadingWords(final int count, final int seed) {
        final int total = K_SHIFT + count;
        final int[] st = new int[total];
        st[0] = seed;
        for (int i = 1; i < total; i++) {
            st[i] = 1812433253 * (st[i - 1] ^ (st[i - 1] >>> 30)) + i;
        }
        final int[] out = new int[count];
        for (int k = 0; k < count; k++) {
            final int y = (st[k] & 0x80000000) | (st[k + 1] & 0x7FFFFFFF);
            final int mag = (y & 1) != 0 ? 0x9908B0DF : 0;
            out[k] = temper(st[k + K_SHIFT] ^ (y >>> 1) ^ mag);
        }
        return out;
    }
}
