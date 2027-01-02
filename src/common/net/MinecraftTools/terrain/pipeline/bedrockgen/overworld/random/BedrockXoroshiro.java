package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random;

/**
 * 🔧 Perlite 逐位转译：bedrock/Random.hpp 的 Xoroshiro128++ 与 PositionalFactory。
 *
 * <p>噪声 router 的随机源（seeded and forked as positional factories）。零种子走固定替代
 * （-7046029254386353131, 7640891576956012809）。
 *
 * <p>⚠️ 逐位细节：{@link #nextDouble()} 用 kDoubleUnit（float 量化的 1.110223E-16f 升 double），
 * 而 {@link #routerDouble(BedrockXoroshiro)} 用精确 2^-53（1.1102230246251565e-16）——两个单位并存，
 * 各有用途（照抄 Perlite）。
 */
public final class BedrockXoroshiro {
    private long lo;
    private long hi;

    public BedrockXoroshiro(final long seed) {
        final long[] s = BedrockSeeds.upgradeSeedTo128(seed);
        this.set(s[0], s[1]);
    }

    private BedrockXoroshiro(final long lo, final long hi, final boolean unused) {
        this.set(lo, hi);
    }

    public static BedrockXoroshiro fromParts(final long lo, final long hi) {
        return new BedrockXoroshiro(lo, hi, false);
    }

    private void set(final long l, final long h) {
        if ((l | h) == 0) {
            this.lo = -7046029254386353131L;
            this.hi = 7640891576956012809L;
        } else {
            this.lo = l;
            this.hi = h;
        }
    }

    public long nextLong() {
        final long s0 = this.lo;
        long s1 = this.hi;
        final long result = Long.rotateLeft(s0 + s1, 17) + s0;
        s1 ^= s0;
        this.lo = Long.rotateLeft(s0, 49) ^ s1 ^ (s1 << 21);
        this.hi = Long.rotateLeft(s1, 28);
        return result;
    }

    public int nextInt() {
        return (int) this.nextLong();
    }

    /** NextInt(bound)：fraction 拒绝采样（uint32 乘法 + threshold 重摇，照抄 C++）。 */
    public int nextInt(final int bound) {
        final long bound64 = bound;
        long bits = this.nextInt() & 0xFFFFFFFFL;
        long multiplied = bits * bound64;
        long fractional = multiplied & 0xFFFFFFFFL;
        if (fractional < bound64) {
            final long threshold = Integer.remainderUnsigned(-bound, bound) & 0xFFFFFFFFL;
            while (fractional < threshold) {
                bits = this.nextInt() & 0xFFFFFFFFL;
                multiplied = bits * bound64;
                fractional = multiplied & 0xFFFFFFFFL;
            }
        }
        return (int) (multiplied >>> 32);
    }

    public float nextFloat() {
        return (float) (this.rawBits(24)) * BedrockWrap.K_FLOAT_UNIT;
    }

    public double nextDouble() {
        return (double) (this.rawBits(53)) * BedrockWrap.K_DOUBLE_UNIT;
    }

    public int nextBits(final int bits) {
        return (int) (this.nextLong() >>> (64 - bits));
    }

    private long rawBits(final int bits) {
        return this.nextLong() >>> (64 - bits);
    }

    /** ForkPositional：连续两个 NextLong 作为 positional factory 的 (lo, hi)。 */
    public BedrockPositionalFactory forkPositional() {
        final long a = this.nextLong();
        final long b = this.nextLong();
        return new BedrockPositionalFactory(a, b);
    }

    /** RouterDouble：「Xoroshiro's top 53 bits as a double, at the overworld router's exact unit」——精确 2^-53。 */
    public static double routerDouble(final BedrockXoroshiro random) {
        return (double) (random.nextLong() >>> 11) * 1.1102230246251565e-16;
    }

    /** PositionalFactory：坐标/名称 → 新 Xoroshiro（只有 lo 参与 XOR，hi 原样——照抄 Perlite）。 */
    public static final class BedrockPositionalFactory {
        private final long lo;
        private final long hi;

        public BedrockPositionalFactory() {
            this.lo = 0;
            this.hi = 0;
        }

        public BedrockPositionalFactory(final long lo, final long hi) {
            this.lo = lo;
            this.hi = hi;
        }

        public BedrockXoroshiro at(final int x, final int y, final int z) {
            return BedrockXoroshiro.fromParts(BedrockSeeds.blockSeed(x, y, z) ^ this.lo, this.hi);
        }

        /** 🔧 宽化：x/z long 版 at（64 位乘——大坐标不折叠）。 */
        public BedrockXoroshiro at(final long x, final int y, final long z) {
            return BedrockXoroshiro.fromParts(BedrockSeeds.blockSeed(x, y, z) ^ this.lo, this.hi);
        }

        public BedrockXoroshiro atWide(final int x, final int y, final int z) {
            return BedrockXoroshiro.fromParts(BedrockSeeds.wideBlockSeed(x, y, z) ^ this.lo, this.hi);
        }

        /** 🔧 宽化：x/z long 版 atWide。 */
        public BedrockXoroshiro atWide(final long x, final int y, final long z) {
            return BedrockXoroshiro.fromParts(BedrockSeeds.wideBlockSeed(x, y, z) ^ this.lo, this.hi);
        }

        public BedrockXoroshiro hashOf(final String name) {
            final long[] h = BedrockSeeds.seedHashOf(name);
            return BedrockXoroshiro.fromParts(h[0] ^ this.lo, h[1] ^ this.hi);
        }
    }
}
