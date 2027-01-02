package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random;

/**
 * 🔧 Perlite 逐位转译：bedrock/Random.hpp 的包裹算术与饱和转换。
 *
 * <p>蓝本注释（Perlite bedrock/Random.hpp）：「Every arithmetic step wraps exactly as the game's
 * 32/64-bit integers do.」——Bedrock 生成器的每一步整数运算都按游戏的 32/64 位回绕。
 *
 * <p>本类是 {@code net.MinecraftTools.terrain.pipeline.bedrockgen.overworld}（Perlite 移植）的算术地基：
 * 全部静态、无状态。逐位一致契约：Java 的 int/long 运算本身即二补码回绕，与 C++ 的
 * static_cast&lt;uint64_t&gt; 回绕等价；float/double 遵循 IEEE 754（Java 17+ 默认 strict 语义）。
 */
public final class BedrockWrap {
    private BedrockWrap() {
    }

    /** kFloatUnit = 5.9604645E-8f（2^-24 的 float）——Xoroshiro/LegacyRandom 的 NextFloat 单位。 */
    public static final float K_FLOAT_UNIT = 5.9604645E-8f;
    /** kDoubleUnit = static_cast&lt;double&gt;(1.110223E-16f)——⚠️ Perlite 是先 float 量化再升 double（与 RouterDouble 的精确 2^-53 不同，两者并存）。 */
    public static final double K_DOUBLE_UNIT = 1.110223E-16f;
    /** kUnit32 = 2.3283064365386963e-10（2^-32 的 double）——MersenneTwister 的 word 单位。 */
    public static final double K_UNIT32 = 2.3283064365386963e-10;

    /** WrapMul(int64,int64)：uint64 乘法回绕。Java long 乘法本身回绕，逐位等价。 */
    public static long wrapMul(final long a, final long b) {
        return a * b;
    }

    /** WrapAdd(int64,int64)：uint64 加法回绕。 */
    public static long wrapAdd(final long a, final long b) {
        return a + b;
    }

    /** WrapMul32(int32,int32)：uint32 乘法回绕（低 32 位）。 */
    public static int wrapMul32(final int a, final int b) {
        return a * b;
    }
    /** 🔧 宽化：chunk 坐标 long 版 wrapMul32（低 32 位，同语义）。 */
    public static int wrapMul32(final long a, final int b) {
        return (int) (a * (long) b);
    }

    /** WrapAdd32(int32,int32)：uint32 加法回绕。 */
    public static int wrapAdd32(final int a, final int b) {
        return a + b;
    }

    /**
     * SatCast&lt;int32_t&gt;(float)：「Float to integer conversion as the game's generator code performs
     * it: saturating, NaN to 0.」——饱和转换，NaN 归零。边界用 float 化的 int 极值比较（照抄 C++）。
     */
    /**
     * 🔧 restoreMCBEFarlands 开关（WorldMainSettingScreen「恢复 基岩版边境之地」）：
     * 基岩原版噪声核用 float floor 余数（x - floorf(x)，恒在 [0,1)）抹平溢出；
     * 开启后余数改用 int 饱和 floor（x - (float)(int)floorf(x)，cave_floor 等价）→ 还原边境之地。
     * 由 MCBedrockGenPipeline 在生成入口从 config 同步（bedrockgen 保持纯 Java 无 Minecraft 依赖）。
     */
    public static volatile boolean restoreMCBEFarlands = false;

    /** 余数用的 floor 值：默认 float floor（基岩原版）；开关开启 → int 饱和 floor（经典溢出）。 */
    public static float remainderFloor(final float floor) {
        return restoreMCBEFarlands ? (float) satCast(floor) : floor;
    }

    public static int satCast(final float v) {
        if (v != v) {
            return 0;
        }
        final float lo = (float) Integer.MIN_VALUE;
        final float hi = (float) Integer.MAX_VALUE;
        if (v <= lo) {
            return Integer.MIN_VALUE;
        }
        if (v >= hi) {
            return Integer.MAX_VALUE;
        }
        return (int) v;
    }

    /** SatCast&lt;int64_t&gt;(double)：同款饱和语义的 long 版（ClimateColumn.Point 用）。 */
    public static long satCastLong(final double v) {
        if (v != v) {
            return 0;
        }
        final double lo = (double) Long.MIN_VALUE;
        final double hi = (double) Long.MAX_VALUE;
        if (v <= lo) {
            return Long.MIN_VALUE;
        }
        if (v >= hi) {
            return Long.MAX_VALUE;
        }
        return (long) v;
    }
}
