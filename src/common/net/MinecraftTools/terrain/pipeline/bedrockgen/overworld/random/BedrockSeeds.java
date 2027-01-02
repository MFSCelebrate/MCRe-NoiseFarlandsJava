package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 🔧 Perlite 逐位转译：bedrock/Random.hpp 的种子派生体系（逐行对照 C++）。
 *
 * <p>蓝本注释：「Bedrock keeps three: Xoroshiro128++ for the noise router (seeded and forked as
 * positional factories), a lazily tempered MT19937 for chunk, region and feature randomness, and the
 * 48-bit LCG some legacy placements still use.」
 *
 * <p>全部运算经 {@link BedrockWrap} 的回绕语义；MD5（SeedHashOf）与 OpenSSL EVP_md5 逐位一致
 * （标准算法）；字符串按 ASCII 字节参与摘要（与 std::string_view 的字节一致）。
 */
public final class BedrockSeeds {
    private BedrockSeeds() {
    }

    /** MixStafford13（Xoroshiro 种子升级的雪崩函数）。 */
    public static long mixStafford13(final long z) {
        long u = z;
        u = (u ^ (u >>> 30)) * -4658895280553007687L;
        u = (u ^ (u >>> 27)) * -7723592293110705685L;
        return u ^ (u >>> 31);
    }

    /** UpgradeSeedTo128：64 位世界种子 → (lo, hi) 128 位 Xoroshiro 状态。 */
    public static long[] upgradeSeedTo128(final long seed) {
        final long lo = seed ^ 7640891576956012809L;
        final long hi = BedrockWrap.wrapAdd(lo, -7046029254386353131L);
        return new long[] {mixStafford13(lo), mixStafford13(hi)};
    }

    /** SeedHashOf：名称的 MD5，取前 16 字节为两个大端 64 位半。 */
    public static long[] seedHashOf(final String name) {
        final MessageDigest md5;
        try {
            md5 = MessageDigest.getInstance("MD5");
        } catch (final Exception e) {
            throw new IllegalStateException("MD5 unavailable", e);
        }

        final byte[] digest = md5.digest(name.getBytes(StandardCharsets.US_ASCII));
        long lo = 0;
        long hi = 0;
        for (int i = 0; i < 8; i++) {
            lo = (lo << 8) | (digest[i] & 0xFFL);
            hi = (hi << 8) | (digest[8 + i] & 0xFFL);
        }
        return new long[] {lo, hi};
    }

    /** BlockSeed：BlockSeed(int32,int32,int32)——x 用 32 位乘（与 Java 的 getSeed 同源）。 */
    public static long blockSeed(final int x, final int y, final int z) {
        long seed = BedrockWrap.wrapMul32(x, 3129871) ^ BedrockWrap.wrapMul(z, 116129781) ^ (long) y;
        seed = BedrockWrap.wrapAdd(BedrockWrap.wrapMul(BedrockWrap.wrapMul(seed, seed), 42317861), BedrockWrap.wrapMul(seed, 11));
        return seed >> 16;
    }

    /** 🔧 宽化：x/z long 版（64 位乘——大坐标不折叠，= WideBlockSeed 语义）。 */
    public static long blockSeed(final long x, final int y, final long z) {
        long seed = BedrockWrap.wrapMul(x, 3129871) ^ BedrockWrap.wrapMul(z, 116129781) ^ (long) y;
        seed = BedrockWrap.wrapAdd(BedrockWrap.wrapMul(BedrockWrap.wrapMul(seed, seed), 42317861), BedrockWrap.wrapMul(seed, 11));
        return seed >> 16;
    }

    /** WideBlockSeed：同款但 x/z 用 64 位乘（不先截 32 位）——大区块坐标不折叠。 */
    public static long wideBlockSeed(final int x, final int y, final int z) {
        long seed = BedrockWrap.wrapMul(x, 3129871) ^ BedrockWrap.wrapMul(z, 116129781) ^ (long) y;
        seed = BedrockWrap.wrapAdd(BedrockWrap.wrapMul(BedrockWrap.wrapMul(seed, seed), 42317861), BedrockWrap.wrapMul(seed, 11));
        return seed >> 16;
    }

    /** 🔧 宽化：x/z long 版 WideBlockSeed（同 blockSeed(long)）。 */
    public static long wideBlockSeed(final long x, final int y, final long z) {
        return blockSeed(x, y, z);
    }

    /** LevelSeed32：世界种子的低 32 位。 */
    public static int levelSeed32(final long seed) {
        return (int) seed;
    }

    /** ChunkSeed：区块坐标 → uint32 种子。 */
    public static int chunkSeed(final long chunkX, final long chunkZ) {
        return BedrockWrap.wrapAdd32(BedrockWrap.wrapMul32(chunkX, 341872712), BedrockWrap.wrapMul32(chunkZ, 132899541));
    }

    /** RegionSeed：区域坐标 + salt → uint32 种子。 */
    public static int regionSeed(final int levelSeed, final int regionX, final int regionZ, final int salt) {
        return BedrockWrap.wrapAdd32(BedrockWrap.wrapAdd32(BedrockWrap.wrapAdd32(BedrockWrap.wrapMul32(regionZ, -245998635), BedrockWrap.wrapMul32(regionX, -1724254968)), levelSeed), salt);
    }

    /** MaterialAdjustmentRandom 的种子准备：MT19937(LevelSeed32) + Skip(20202) 由调用方组合。 */
    public static BedrockMersenneTwister materialAdjustmentRandom(final long levelSeed) {
        final BedrockMersenneTwister r = new BedrockMersenneTwister(BedrockSeeds.levelSeed32(levelSeed));
        r.skip(20202);
        return r;
    }

    /** LargeFeatureMultipliers：把区块坐标散布进大特性/装饰种子的 per-world 乘数（LeadingWords&lt;2&gt;）。 */
    public static long[] largeFeatureMultipliers(final int levelSeed) {
        final int[] w = BedrockMersenneTwister.leadingWords(2, levelSeed);
        return new long[] {(w[0] >>> 1) | 1L, (w[1] >>> 1) | 1L};
    }

    /** DecorationSeed：levelSeed ^ (chunkZ * m2 + chunkX * m1)（uint32 回绕）。 */
    public static int decorationSeed(final int levelSeed, final long[] multipliers, final long chunkX, final long chunkZ) {
        return levelSeed ^ (int) (chunkZ * multipliers[1] + chunkX * multipliers[0]);
    }

    /** FeatureRuleHash：特性规则名的 FNV-1（先乘后异或），只取低 32 位。 */
    public static int featureRuleHash(final String name) {
        long h = 0xcbf29ce484222325L;
        for (final byte c : name.getBytes(StandardCharsets.US_ASCII)) {
            h = (h * 0x100000001b3L) ^ (c & 0xFFL);
        }
        return (int) h;
    }

    /** FeatureRuleSeed：base ^ (ruleHash + (base &lt;&lt; 6) + (base &gt;&gt;&gt; 2) + 0x9e3779b9)（uint32 回绕；>>> 逻辑右移照抄 C++ uint32）。 */
    public static int featureRuleSeed(final int base, final int ruleHash) {
        return base ^ (ruleHash + (base << 6) + (base >>> 2) + 0x9e3779b9);
    }

    /** kFnvOffsetBasis 与 kFnvPrime 的 64 位 FNV 混合。 */
    public static long fnvMix(final long hash, final long value) {
        return (hash ^ value) * 0x00000100000001b3L;
    }
}
