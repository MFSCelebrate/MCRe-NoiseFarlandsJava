package dev._256bit.Vector;

import java.util.Objects;

import dev._256bit.FloatRefactor256;
import dev._256bit.IntRefactor256;

import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/**
 * 🔧 FloatRefactor256V——256-bit 自定义浮点（18 位指数 + 237 位尾数）的<b>向量化载体</b>
 * （大佬 2026-12-25 派活）。
 *
 * <p><b>向量化实现</b>（{@code LongVector.SPECIES_256}，4 lane = 符号+指数+237 位尾数的 4 组 long）：
 * <ul>
 *   <li><b>negate / abs</b>：符号位翻转（lane 独立 XOR / ANDN 向量运算，单次 lanewise）。</li>
 *   <li><b>isNaN / isInfinite / isFinite / signBit</b>：位检查（lane 独立）。</li>
 *   <li><b>add / subtract / multiply / divide</b>：委托标量最优实现（{@link FloatRefactor256} 的
 *       SoftFloat 对齐移位 + 规格化——指数差驱动的<b>变长移位</b>是数据依赖，
 *       Vector API 无 per-lane 变长移位原语；尾数 237 位乘法 = 大数卷积同样无原语。
 *       强向量化会引入正确性风险，保留标量 SoftFloat 最优实现）。</li>
 * </ul>
 *
 * <p><b>与标量版的关系</b>：全部运算与 {@link FloatRefactor256} <b>逐位一致</b>（同位模式、
 * 同舍入语义）——可无缝互转（{@link #toFloatRefactor256()} / {@link #of(FloatRefactor256)}）。
 */
public final class FloatRefactor256V {

    // ═══════════ 字段与常量 ═══════════

    private final long l0;
    private final long l1;
    private final long l2;
    private final long l3;

    private static final VectorSpecies<Long> SPECIES = LongVector.SPECIES_256;

    /** 符号位掩码（lane0 最高位）。 */
    private static final long SIGN_BIT = Long.MIN_VALUE;

    /** 指数与尾数掩码（lane0 低 63 位 = 指数 + 尾数高段）。 */
    private static final long EXP_FRACTION_MASK = Long.MAX_VALUE;

    private FloatRefactor256V(final long l0, final long l1, final long l2, final long l3) {
        this.l0 = l0;
        this.l1 = l1;
        this.l2 = l2;
        this.l3 = l3;
    }

    public static final FloatRefactor256V ZERO = new FloatRefactor256V(0, 0, 0, 0);
    public static final FloatRefactor256V ONE = new FloatRefactor256V(0x3fff_f000_0000_0000L, 0, 0, 0);

    // ═══════════ 工厂与转换 ═══════════

    /** 按原始位模式构造（与 {@link FloatRefactor256#fromRawBits(long, long, long, long)} 同布局）。 */
    public static FloatRefactor256V fromRawBits(final long l0, final long l1, final long l2, final long l3) {
        return new FloatRefactor256V(l0, l1, l2, l3);
    }

    public static FloatRefactor256V of(final double value) {
        return of(FloatRefactor256.of(value));
    }

    public static FloatRefactor256V of(final long value) {
        return of(FloatRefactor256.of(value));
    }

    /** 从标量版转换（零成本：同位模式）。 */
    public static FloatRefactor256V of(final FloatRefactor256 value) {
        Objects.requireNonNull(value);
        return fromRawBits(
            value.getRawLong(0), value.getRawLong(1), value.getRawLong(2), value.getRawLong(3));
    }

    /** 从标量版 IntRefactor256 转换（of(IntRefactor256) 的浮点语义）。 */
    public static FloatRefactor256V of(final IntRefactor256 value) {
        Objects.requireNonNull(value);
        return of(FloatRefactor256.of(value));
    }

    /** 从另一 V 类转换（零成本：同位模式）。 */
    public static FloatRefactor256V of(final FloatRefactor256V value) {
        Objects.requireNonNull(value);
        return fromRawBits(value.l0, value.l1, value.l2, value.l3);
    }

    /** 从 JDK BigInteger 转换（委托标量 of(BigInteger)）。 */
    public static FloatRefactor256V of(final java.math.BigInteger value) {
        Objects.requireNonNull(value);
        return of(FloatRefactor256.of(value));
    }

    /** 转标量版（零成本：同位模式）。 */
    public FloatRefactor256 toFloatRefactor256() {
        return FloatRefactor256.fromRawBits(l0, l1, l2, l3);
    }

    public double toDouble() {
        return toFloatRefactor256().toDouble();
    }

    // ═══════════ 向量内核 ═══════════

    private LongVector toVector() {
        return LongVector.fromArray(SPECIES, new long[] {l0, l1, l2, l3}, 0);
    }

    private static FloatRefactor256V fromVector(final LongVector v) {
        final long[] lanes = v.toArray();
        return new FloatRefactor256V(lanes[0], lanes[1], lanes[2], lanes[3]);
    }

    // ═══════════ 向量化位操作（lane 独立） ═══════════

    /** 取负：仅翻转符号位（lane0 XOR 符号掩码——lane 独立向量运算）。 */
    public FloatRefactor256V negate() {
        return fromVector(toVector().lanewise(VectorOperators.XOR,
            LongVector.fromArray(SPECIES, new long[] {SIGN_BIT, 0, 0, 0}, 0)));
    }

    /** 绝对值：清符号位（lane 独立 AND 向量运算）。 */
    public FloatRefactor256V abs() {
        return fromVector(toVector().lanewise(VectorOperators.AND,
            LongVector.fromArray(SPECIES, new long[] {EXP_FRACTION_MASK, -1L, -1L, -1L}, 0)));
    }

    /** NaN 判定：指数全一且尾数非零（位检查）。 */
    public boolean isNaN() {
        return (l0 & ~SIGN_BIT) > 0x7fff_f000_0000_0000L;
    }

    /** 无穷判定：指数全一且尾数为零。 */
    public boolean isInfinite() {
        return (l0 & ~SIGN_BIT) == 0x7fff_f000_0000_0000L;
    }

    /** 有限判定（非 NaN 非 Inf）。 */
    public boolean isFinite() {
        return (l0 & ~SIGN_BIT) <= 0x7fff_f000_0000_0000L;
    }

    /** 符号位。 */
    public boolean signBit() {
        return l0 < 0L;
    }

    // ═══════════ 算术（委托标量 SoftFloat 最优实现——变长移位/规格化/大数卷积无向量原语） ═══════════

    public FloatRefactor256V add(final FloatRefactor256V other) {
        Objects.requireNonNull(other);
        return of(toFloatRefactor256().add(other.toFloatRefactor256()));
    }

    public FloatRefactor256V subtract(final FloatRefactor256V other) {
        Objects.requireNonNull(other);
        return of(toFloatRefactor256().subtract(other.toFloatRefactor256()));
    }

    public FloatRefactor256V multiply(final FloatRefactor256V other) {
        Objects.requireNonNull(other);
        return of(toFloatRefactor256().multiply(other.toFloatRefactor256()));
    }

    public FloatRefactor256V divide(final FloatRefactor256V other) {
        Objects.requireNonNull(other);
        return of(toFloatRefactor256().divide(other.toFloatRefactor256()));
    }

    /** 平方根（委托标量 FloatRefactor256.sqrt——Vector API 无 237 位尾数开方原语）。 */
    public FloatRefactor256V sqrt() {
        return of(toFloatRefactor256().sqrt());
    }

    /** 转 256bit 整数（截断向零——委托标量）。 */
    public IntRefactor256 toIntRefactor256() {
        return toFloatRefactor256().toIntRefactor256();
    }

    /** 有符号比较（委托标量）。 */
    public int compareTo(final FloatRefactor256V other) {
        return toFloatRefactor256().compareTo(other.toFloatRefactor256());
    }

    // ═══════════ 谓词与比较 ═══════════

    public boolean isZero() {
        return (l0 & ~SIGN_BIT) == 0L && l1 == 0L && l2 == 0L && l3 == 0L;
    }

    @Override
    public boolean equals(final Object obj) {
        return obj instanceof FloatRefactor256V other
            && l0 == other.l0 && l1 == other.l1 && l2 == other.l2 && l3 == other.l3;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(l0 ^ (l1 >>> 21) ^ (l2 >>> 42) ^ l3);
    }

    @Override
    public String toString() {
        return toFloatRefactor256().toString();
    }
}
