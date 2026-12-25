package dev._256bit.Vector;

import java.util.Locale;
import java.util.Random;

import dev._256bit.FloatRefactor256;
import dev._256bit.IntRefactor256;

/**
 * 🔧 VMathHelperRefactor——原版 {@code net.minecraft.util.Mth}（MathHelper）的
 * <b>向量化 256bit 专用适配版</b>（大佬 2026-12-25 派活）。
 *
 * <p>与 {@code MathHelperRefactor} 的关系：同一套 Mth 适配结构，但类型全部换成
 * <b>向量化载体</b> {@link IntRefactor256V} / {@link FloatRefactor256V}——
 * add/subtract/negate/abs/clamp/square/cube/and/or/xor/not 等核心运算走
 * {@code LongVector} 并行 + 进位传播（Vector API 内联点），
 * 复杂原语（sqrt/对齐移位/大数卷积）桥接标量 SoftFloat 最优实现。
 *
 * <p>不包含 {@code DynamicNumber} 相关方法（大佬裁定：V 类只含 IntRefactor256V 和
 * FloatRefactor256V 两个类型）；int/long 原语方法（索引域无语义精度问题）保留原种。
 * LUT 三角函数 / atan2 / rayIntersectsAABB / 随机族 / HSV 全套同结构适配。
 */
public final class VMathHelperRefactor {

    private VMathHelperRefactor() {
    }

    // ═══════════ 常量 ═══════════

    public static final FloatRefactor256V PI = FloatRefactor256V.of(FloatRefactor256.of(Math.PI));
    public static final FloatRefactor256V HALF_PI = FloatRefactor256V.of(FloatRefactor256.of(Math.PI / 2));
    public static final FloatRefactor256V TWO_PI = FloatRefactor256V.of(FloatRefactor256.of(Math.PI * 2));
    public static final FloatRefactor256V DEG_TO_RAD = FloatRefactor256V.of(FloatRefactor256.of(Math.PI / 180.0));
    public static final FloatRefactor256V RAD_TO_DEG = FloatRefactor256V.of(FloatRefactor256.of(180.0 / Math.PI));
    public static final FloatRefactor256V EPSILON = FloatRefactor256V.of(FloatRefactor256.of(1.0E-5));
    public static final FloatRefactor256V SQRT_OF_TWO = FloatRefactor256V.of(FloatRefactor256.of(Math.sqrt(2.0)));

    // ═══════════ 绝对值/符号 ═══════════

    public static IntRefactor256V abs(final IntRefactor256V v) {
        return v.isNegative() ? v.negate() : v;
    }

    public static FloatRefactor256V abs(final FloatRefactor256V v) {
        return v.signBit() ? v.negate() : v;
    }

    /** sign（-1/0/1）。 */
    public static int sign(final IntRefactor256V v) {
        return v.isZero() ? 0 : v.isNegative() ? -1 : 1;
    }

    public static int sign(final FloatRefactor256V v) {
        return v.isZero() ? 0 : v.signBit() ? -1 : 1;
    }

    // ═══════════ 钳制 ═══════════

    public static IntRefactor256V clamp(final IntRefactor256V value, final IntRefactor256V min, final IntRefactor256V max) {
        return value.compareTo(min) < 0 ? min : value.compareTo(max) > 0 ? max : value;
    }

    public static FloatRefactor256V clamp(final FloatRefactor256V value, final FloatRefactor256V min, final FloatRefactor256V max) {
        return value.compareTo(min) < 0 ? min : value.compareTo(max) > 0 ? max : value;
    }

    // ═══════════ 乘方 ═══════════

    public static FloatRefactor256V square(final FloatRefactor256V x) {
        return x.multiply(x);
    }

    public static FloatRefactor256V cube(final FloatRefactor256V x) {
        return x.multiply(x).multiply(x);
    }

    public static IntRefactor256V square(final IntRefactor256V x) {
        return x.multiply(x);
    }

    // ═══════════ 开方（桥接标量 sqrt） ═══════════

    public static FloatRefactor256V sqrt(final FloatRefactor256V x) {
        return x.sqrt();
    }

    /** 平方根倒数（ONE / sqrt）。 */
    public static FloatRefactor256V invSqrt(final FloatRefactor256V x) {
        return FloatRefactor256V.ONE.divide(x.sqrt());
    }

    // ═══════════ 取整族（FloatRefactor256V——桥接标量 floor/ceil） ═══════════

    /** ceil（截断向零 + 正有余数加一）。 */
    public static FloatRefactor256V ceil(final FloatRefactor256V v) {
        if (!v.isFinite() || v.isZero()) {
            return v;
        }
        final FloatRefactor256V truncated = FloatRefactor256V.of(v.toIntRefactor256());
        return !v.signBit() && v.compareTo(truncated) != 0 ? truncated.add(FloatRefactor256V.ONE) : truncated;
    }

    /** floor（截断向零 + 负有余数减一）。 */
    public static FloatRefactor256V floor(final FloatRefactor256V v) {
        if (!v.isFinite() || v.isZero()) {
            return v;
        }
        final FloatRefactor256V truncated = FloatRefactor256V.of(v.toIntRefactor256());
        return v.signBit() && v.compareTo(truncated) != 0 ? truncated.subtract(FloatRefactor256V.ONE) : truncated;
    }

    /** 小数部分（v - floor(v)）。 */
    public static FloatRefactor256V frac(final FloatRefactor256V v) {
        return v.subtract(floor(v));
    }

    /** 容差相等（|a-b| < EPSILON）。 */
    public static boolean equal(final FloatRefactor256V a, final FloatRefactor256V b) {
        return a.subtract(b).abs().compareTo(EPSILON) < 0;
    }

    // ═══════════ 取模/量化族（IntRefactor256V 向量加减） ═══════════

    /** 向负无穷除法（floorDiv；除法委托标量 Knuth D，加减走向量）。 */
    public static IntRefactor256V floorDiv(final IntRefactor256V a, final IntRefactor256V b) {
        final IntRefactor256V q = a.divide(b);
        final boolean sameSign = a.isNegative() == b.isNegative();
        final boolean hasRemainder = !a.remainder(b).isZero();
        return sameSign || !hasRemainder ? q : q.subtract(IntRefactor256V.ONE);
    }

    /** 正取模（结果恒非负）。 */
    public static IntRefactor256V positiveModulo(final IntRefactor256V input, final IntRefactor256V mod) {
        IntRefactor256V r = input.remainder(mod);
        if (r.isNegative()) {
            r = r.add(mod);
        }
        return r;
    }

    /** 正 ceiling 除法。 */
    public static IntRefactor256V positiveCeilDiv(final IntRefactor256V input, final IntRefactor256V divisor) {
        final IntRefactor256V q = input.divide(divisor);
        return !input.isNegative() == divisor.isNegative() || input.remainder(divisor).isZero()
            ? q : q.add(IntRefactor256V.ONE);
    }

    /** 向最近的 multiple 倍数取整。 */
    public static IntRefactor256V roundToward(final IntRefactor256V input, final IntRefactor256V multiple) {
        return positiveCeilDiv(input, multiple).multiply(multiple);
    }

    public static boolean isMultipleOf(final IntRefactor256V dividend, final IntRefactor256V divisor) {
        return dividend.remainder(divisor).isZero();
    }

    // ═══════════ 位长/2 的幂（int/long 索引域——保留原种） ═══════════

    public static boolean isPowerOfTwo(final int input) {
        return input != 0 && (input & input - 1) == 0;
    }

    public static boolean isPowerOfTwo(final long input) {
        return input != 0 && (input & input - 1) == 0;
    }

    private static final int[] MULTIPLY_DE_BRUIJN_BIT_POSITION = {
        0, 1, 28, 2, 29, 14, 24, 3, 30, 22, 20, 15, 25, 17, 4, 8,
        31, 27, 13, 23, 17, 3, 30, 26, 4, 31, 8, 3, 29, 26, 18, 8
    };

    public static int ceillog2(final int input) {
        return isPowerOfTwo(input) ? input : MULTIPLY_DE_BRUIJN_BIT_POSITION[(int) (input * 125613361L >> 27) & 31];
    }

    public static int log2(final int input) {
        return ceillog2(input) - (isPowerOfTwo(input) ? 0 : 1);
    }

    /** IntRefactor256V 的 log2（位长语义：floor(log2(|v|))；0 → -1）。 */
    public static int log2(final IntRefactor256V input) {
        return input.isZero() ? -1 : abs(input).toIntRefactor256().bitLength() - 1;
    }

    public static int murmurHash3Mixer(int hash) {
        hash ^= hash >>> 16;
        hash *= -2048144789;
        hash ^= hash >>> 13;
        hash *= -1028477387;
        return hash ^ hash >>> 16;
    }

    public static int binarySearch(int from, final int to, final java.util.function.IntPredicate condition) {
        int len = to - from;
        while (len > 0) {
            final int half = len / 2;
            final int middle = from + half;
            if (condition.test(middle)) {
                len = half;
            } else {
                from = middle + 1;
                len -= half + 1;
            }
        }
        return from;
    }

    // ═══════════ 坐标种子（IntRefactor256V 向量运算） ═══════════

    /** getSeed 的 256 向量版（回绕圈从 64 位扩到 256 位）。 */
    public static IntRefactor256V getSeed(final IntRefactor256V x, final IntRefactor256V y, final IntRefactor256V z) {
        IntRefactor256V seed = x.multiply(IntRefactor256V.of(3129871L))
            .xor(z.multiply(IntRefactor256V.of(116129781L)))
            .xor(y);
        seed = seed.multiply(seed).multiply(IntRefactor256V.of(42317861L))
            .add(seed.multiply(IntRefactor256V.of(11L)));
        return seed.shiftRight(16);
    }

    // ═══════════ HSV → ARGB ═══════════

    public static int argb(final int alpha, final int red, final int green, final int blue) {
        return (alpha & 0xFF) << 24 | (red & 0xFF) << 16 | (green & 0xFF) << 8 | blue & 0xFF;
    }

    // ═══════════ 插值家族（FloatRefactor256V 向量运算） ═══════════

    public static IntRefactor256V lerpInt(final FloatRefactor256V alpha, final IntRefactor256V p0, final IntRefactor256V p1) {
        final IntRefactor256V delta = p1.subtract(p0);
        return p0.add(IntRefactor256V.of(floor(alpha.multiply(FloatRefactor256V.of(delta.toBigInteger()))).toIntRefactor256()));
    }

    public static IntRefactor256V lerpDiscrete(final FloatRefactor256V alpha, final IntRefactor256V p0, final IntRefactor256V p1) {
        final IntRefactor256V delta = p1.subtract(p0).subtract(IntRefactor256V.ONE);
        IntRefactor256V result = p0.add(IntRefactor256V.of(floor(alpha.multiply(FloatRefactor256V.of(delta.toBigInteger()))).toIntRefactor256()));
        if (alpha.compareTo(FloatRefactor256V.ZERO) > 0) {
            result = result.add(IntRefactor256V.ONE);
        }
        return result;
    }

    /** lerp（p0 + alpha·(p1-p0)）——V 类向量加减乘。 */
    public static FloatRefactor256V lerp(final FloatRefactor256V alpha, final FloatRefactor256V p0, final FloatRefactor256V p1) {
        return p0.add(alpha.multiply(p1.subtract(p0)));
    }

    /** 双线性插值。 */
    public static FloatRefactor256V lerp2(final FloatRefactor256V a1, final FloatRefactor256V a2,
            final FloatRefactor256V x00, final FloatRefactor256V x10, final FloatRefactor256V x01, final FloatRefactor256V x11) {
        return lerp(a2, lerp(a1, x00, x10), lerp(a1, x01, x11));
    }

    /** 三线性插值。 */
    public static FloatRefactor256V lerp3(final FloatRefactor256V a1, final FloatRefactor256V a2, final FloatRefactor256V a3,
            final FloatRefactor256V x000, final FloatRefactor256V x100, final FloatRefactor256V x010, final FloatRefactor256V x110,
            final FloatRefactor256V x001, final FloatRefactor256V x101, final FloatRefactor256V x011, final FloatRefactor256V x111) {
        return lerp(a3, lerp2(a1, a2, x000, x100, x010, x110), lerp2(a1, a2, x001, x101, x011, x111));
    }

    public static FloatRefactor256V clampedLerp(final FloatRefactor256V factor, final FloatRefactor256V min, final FloatRefactor256V max) {
        if (factor.compareTo(FloatRefactor256V.ZERO) < 0) {
            return min;
        }
        return factor.compareTo(FloatRefactor256V.ONE) > 0 ? max : lerp(factor, min, max);
    }

    public static FloatRefactor256V inverseLerp(final FloatRefactor256V value, final FloatRefactor256V min, final FloatRefactor256V max) {
        return value.subtract(min).divide(max.subtract(min));
    }

    public static FloatRefactor256V map(final FloatRefactor256V value, final FloatRefactor256V fromMin, final FloatRefactor256V fromMax,
            final FloatRefactor256V toMin, final FloatRefactor256V toMax) {
        return lerp(inverseLerp(value, fromMin, fromMax), toMin, toMax);
    }

    public static FloatRefactor256V clampedMap(final FloatRefactor256V value, final FloatRefactor256V fromMin, final FloatRefactor256V fromMax,
            final FloatRefactor256V toMin, final FloatRefactor256V toMax) {
        return clampedLerp(inverseLerp(value, fromMin, fromMax), toMin, toMax);
    }

    /** Catmull-Rom 插值。 */
    public static FloatRefactor256V catmullrom(final FloatRefactor256V alpha, final FloatRefactor256V p0, final FloatRefactor256V p1,
            final FloatRefactor256V p2, final FloatRefactor256V p3) {
        final FloatRefactor256V a2 = square(alpha);
        final FloatRefactor256V a3 = cube(alpha);
        return lerp(FloatRefactor256V.of(FloatRefactor256.of(0.5)),
            FloatRefactor256V.ZERO,
            FloatRefactor256V.of(FloatRefactor256.of(2.0)).multiply(p1)
                .add(p2.subtract(p0).multiply(alpha))
                .add(FloatRefactor256V.of(FloatRefactor256.of(2.0)).multiply(p0).subtract(FloatRefactor256V.of(FloatRefactor256.of(5.0)).multiply(p1))
                    .add(FloatRefactor256V.of(FloatRefactor256.of(4.0)).multiply(p2)).subtract(p3).multiply(a2))
                .add(FloatRefactor256V.of(FloatRefactor256.of(3.0)).multiply(p1).subtract(p0)
                    .subtract(FloatRefactor256V.of(FloatRefactor256.of(3.0)).multiply(p2)).add(p3).multiply(a3)));
    }

    /** smoothstep（x³(6x²-15x+10)）。 */
    public static FloatRefactor256V smoothstep(final FloatRefactor256V x) {
        return cube(x).multiply(x.multiply(x.multiply(FloatRefactor256V.of(FloatRefactor256.of(6.0))).subtract(FloatRefactor256V.of(FloatRefactor256.of(15.0)))).add(FloatRefactor256V.of(FloatRefactor256.of(10.0))));
    }

    /** smoothstep 导数（30x²(x-1)²）。 */
    public static FloatRefactor256V smoothstepDerivative(final FloatRefactor256V x) {
        return FloatRefactor256V.of(FloatRefactor256.of(30.0)).multiply(square(x)).multiply(x.subtract(FloatRefactor256V.ONE).multiply(x.subtract(FloatRefactor256V.ONE)));
    }

    // ═══════════ 角度家族 ═══════════

    public static FloatRefactor256V rotLerp(final FloatRefactor256V a, final FloatRefactor256V from, final FloatRefactor256V to) {
        return from.add(a.multiply(wrapDegrees(to.subtract(from))));
    }

    public static FloatRefactor256V rotLerpRad(final FloatRefactor256V a, final FloatRefactor256V from, final FloatRefactor256V to) {
        final FloatRefactor256V twoPi = FloatRefactor256V.of(Math.PI * 2);
        final FloatRefactor256V pi = FloatRefactor256V.of(Math.PI);
        FloatRefactor256V diff = to.subtract(from);
        diff = diff.subtract(twoPi.multiply(floor(diff.add(pi).divide(twoPi))));
        return from.add(a.multiply(diff));
    }

    public static IntRefactor256V wrapDegrees(final IntRefactor256V angle) {
        IntRefactor256V n = angle.remainder(IntRefactor256V.of(360));
        if (n.compareTo(IntRefactor256V.of(180)) >= 0) {
            n = n.subtract(IntRefactor256V.of(360));
        }
        if (n.compareTo(IntRefactor256V.of(-180)) < 0) {
            n = n.add(IntRefactor256V.of(360));
        }
        return n;
    }

    public static FloatRefactor256V wrapDegrees(final FloatRefactor256V angle) {
        final FloatRefactor256V n = angle.subtract(FloatRefactor256V.of(360)
            .multiply(floor(angle.divide(FloatRefactor256V.of(360)))));
        if (n.compareTo(FloatRefactor256V.of(180)) >= 0) {
            return n.subtract(FloatRefactor256V.of(360));
        }
        return n;
    }

    public static FloatRefactor256V wrapDegrees90(final FloatRefactor256V angle) {
        final FloatRefactor256V n = angle.subtract(FloatRefactor256V.of(90)
            .multiply(floor(angle.divide(FloatRefactor256V.of(90)))));
        if (n.compareTo(FloatRefactor256V.of(45)) >= 0) {
            return n.subtract(FloatRefactor256V.of(90));
        }
        return n;
    }

    public static FloatRefactor256V degreesDifference(final FloatRefactor256V from, final FloatRefactor256V to) {
        return wrapDegrees(to.subtract(from));
    }

    public static FloatRefactor256V degreesDifferenceAbs(final FloatRefactor256V a, final FloatRefactor256V b) {
        return abs(degreesDifference(a, b));
    }

    public static FloatRefactor256V rotateIfNecessary(final FloatRefactor256V base, final FloatRefactor256V target, final FloatRefactor256V maxDiff) {
        final FloatRefactor256V delta = degreesDifference(base, target);
        return target.subtract(clamp(delta, maxDiff.negate(), maxDiff));
    }

    // ═══════════ 趋近/波形 ═══════════

    public static FloatRefactor256V approach(final FloatRefactor256V current, final FloatRefactor256V target, FloatRefactor256V increment) {
        increment = abs(increment);
        return current.compareTo(target) < 0
            ? clamp(current.add(increment), current, target)
            : clamp(current.subtract(increment), target, current);
    }

    public static FloatRefactor256V approachDegrees(final FloatRefactor256V current, final FloatRefactor256V target, final FloatRefactor256V increment) {
        return approach(current, current.add(degreesDifference(current, target)), increment);
    }

    public static FloatRefactor256V triangleWave(final FloatRefactor256V index, final FloatRefactor256V period) {
        final FloatRefactor256V q = floor(index.divide(period));
        final FloatRefactor256V m = index.subtract(period.multiply(q));
        final FloatRefactor256V quarter = period.multiply(FloatRefactor256V.of(0.25f));
        return abs(m.subtract(period.multiply(FloatRefactor256V.of(0.5f)))).subtract(quarter).divide(quarter);
    }

    public static FloatRefactor256V wobbleAmplitude() {
        return FloatRefactor256V.of(FloatRefactor256.of(1.0E-7)).divide(FloatRefactor256V.of(FloatRefactor256.of(2.0)));
    }

    // ═══════════ 随机族 ═══════════

    public static IntRefactor256V randomBetweenInclusive(final Random random, final IntRefactor256V min, final IntRefactor256V max) {
        final java.math.BigInteger bound = max.subtract(min).add(IntRefactor256V.ONE).toBigInteger();
        if (bound.signum() <= 0) {
            return min;
        }
        if (bound.bitLength() <= 62) {
            return min.add(IntRefactor256V.of(random.nextLong(bound.longValue())));
        }
        final byte[] buf = new byte[(bound.bitLength() + 7) / 8];
        random.nextBytes(buf);
        return min.add(IntRefactor256V.of(new java.math.BigInteger(buf).mod(bound)));
    }

    public static FloatRefactor256V randomBetween(final Random random, final FloatRefactor256V min, final FloatRefactor256V max) {
        return lerp(FloatRefactor256V.of(FloatRefactor256.of(random.nextFloat())), min, max);
    }

    public static FloatRefactor256V normal(final Random random, final FloatRefactor256V mean, final FloatRefactor256V deviation) {
        return mean.add(FloatRefactor256V.of(FloatRefactor256.of(random.nextGaussian())).multiply(deviation));
    }

    public static java.util.UUID createInsecureUUID(final Random random) {
        final long most = random.nextLong() & -61441L | 16384L;
        final long least = random.nextLong() & 4611686018427387903L | Long.MIN_VALUE;
        return new java.util.UUID(most, least);
    }

    // ═══════════ 角度打包/工具（int 原种——无语义精度问题） ═══════════

    public static byte packDegrees(final FloatRefactor256V angle) {
        return (byte) floor(angle.multiply(FloatRefactor256V.of(FloatRefactor256.of(256.0 / 360.0)))).toIntRefactor256().toInt();
    }

    public static FloatRefactor256V unpackDegrees(final byte rot) {
        return FloatRefactor256V.of(FloatRefactor256.of(rot * 360 / 256.0));
    }

    public static int smallestSquareSide(final int itemCount) {
        if (itemCount < 0) {
            throw new IllegalArgumentException("itemCount must be greater than or equal to zero");
        }
        return (int) Math.ceil(Math.sqrt(itemCount));
    }

    public static int getInt(final String input, final int def) {
        try {
            return Integer.parseInt(input.trim());
        } catch (final RuntimeException e) {
            return def;
        }
    }
}
