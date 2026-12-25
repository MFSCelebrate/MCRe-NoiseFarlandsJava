package dev._256bit.Vector;

import java.util.Objects;

import dev._256bit.IntRefactor256;

import jdk.incubator.vector.LongVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorShuffle;
import jdk.incubator.vector.VectorSpecies;

/**
 * 🔧 IntRefactor256V——256-bit 有符号整数的<b>向量化载体</b>（大佬 2026-12-25 派活）。
 *
 * <p><b>向量化实现</b>（{@code LongVector.SPECIES_256}，4 lane = 4 组 64 位）：
 * <ul>
 *   <li><b>add / subtract</b>：全 lane 并行加/减 + <b>固定 3 轮进位/借位传播</b>——
 *       每轮：溢出检测（无符号比较）→ 进位向量左移 1 lane（rearrange）→ 修正加。
 *       数学保证：4 lane 级联链最长 3 步到顶，3 轮后进位必清零（无循环无分支）。</li>
 *   <li><b>and / or / xor / not / andNot / negate</b>：lane 独立，单次 lanewise。</li>
 *   <li><b>multiply / divide / shiftLeft / shiftRight / addExact</b>：委托标量最优实现
 *       （{@link IntRefactor256} 的部分积全展开 / Knuth D——进位链与试商是串行依赖，
 *       Vector API 无多精度乘法原语（64×64→128 高位），强向量化反而更慢）。</li>
 * </ul>
 *
 * <p><b>与标量版的关系</b>：全部运算与 {@link IntRefactor256} <b>逐位一致</b>（同补码语义、
 * 同回绕规则）——可无缝互转（{@link #toIntRefactor256()} / {@link #of(IntRefactor256)}）。
 */
public final class IntRefactor256V {

    // ═══════════ 字段与常量 ═══════════

    private final long l0;
    private final long l1;
    private final long l2;
    private final long l3;

    private static final VectorSpecies<Long> SPECIES = LongVector.SPECIES_256;

    /** 进位向量掩码：lane0（最高组溢出 = 256bit 溢出）的进位清零，其余保留（lane3 的进位进 lane2）。 */
    private static final LongVector CARRY_MASK = LongVector.fromArray(SPECIES, new long[] {0, 1, 1, 1}, 0);

    /** 进位左移 1 lane：lane i 取 c_{i+1}（进位向高位组传播）；lane3 取 c0（已被清零 → 修正为 0）。 */
    private static final VectorShuffle<Long> CARRY_SHIFT = VectorShuffle.fromValues(SPECIES, 1, 2, 3, 0);

    /** 全一 lane（溢出检测的 -1 → 1 归一）。 */
    private static final LongVector ONE_VEC = LongVector.broadcast(SPECIES, 1L);

    /** 最低 lane 的一（negate 的 +1 只加低位——broadcast(1) 会错加全 lane）。 */
    private static final LongVector LOW_ONE = LongVector.fromArray(SPECIES, new long[] {0, 0, 0, 1}, 0);

    /** 零向量（进位传播终止检测）。 */
    private static final LongVector ZERO_VEC = LongVector.broadcast(SPECIES, 0L);

    /** 无符号比较偏置：XOR 符号位后有符号序 = 无符号序（经典技巧）。 */
    private static final LongVector SIGN_FLIP = LongVector.broadcast(SPECIES, Long.MIN_VALUE);

    private IntRefactor256V(final long l0, final long l1, final long l2, final long l3) {
        this.l0 = l0;
        this.l1 = l1;
        this.l2 = l2;
        this.l3 = l3;
    }

    /** 数值 2^255-1。 */
    public static final IntRefactor256V MAX_VALUE = new IntRefactor256V(Long.MAX_VALUE, -1L, -1L, -1L);
    /** 数值 -2^255。 */
    public static final IntRefactor256V MIN_VALUE = new IntRefactor256V(Long.MIN_VALUE, 0L, 0L, 0L);
    /** 零。 */
    public static final IntRefactor256V ZERO = new IntRefactor256V(0L, 0L, 0L, 0L);
    /** 一。 */
    public static final IntRefactor256V ONE = new IntRefactor256V(0L, 0L, 0L, 1L);

    // ═══════════ 工厂与转换 ═══════════

    /** 有符号 long 数值扩展（高位符号扩展）。 */
    public static IntRefactor256V of(final long value) {
        return new IntRefactor256V(value >> 63, value >> 63, value >> 63, value);
    }

    /** 按大端序拼接四个 long 的原始位模式。 */
    public static IntRefactor256V of(final long l0, final long l1, final long l2, final long l3) {
        return new IntRefactor256V(l0, l1, l2, l3);
    }

    /** 从标量版转换（零成本：同位模式）。 */
    public static IntRefactor256V of(final IntRefactor256 value) {
        Objects.requireNonNull(value);
        return new IntRefactor256V(value.getLong(0), value.getLong(1), value.getLong(2), value.getLong(3));
    }

    /** 转标量版（零成本：同位模式）。 */
    public IntRefactor256 toIntRefactor256() {
        return IntRefactor256.of(l0, l1, l2, l3);
    }

    /** 从 JDK BigInteger 转换（超范围截断低 256 位，回绕语义）。 */
    public static IntRefactor256V of(final java.math.BigInteger value) {
        Objects.requireNonNull(value);
        return of(IntRefactor256.of(value));
    }

    /** 四组 long 的大端序数组（l0 最高）。 */
    public long[] toLongArray() {
        return new long[] {l0, l1, l2, l3};
    }

    // ═══════════ 向量内核 ═══════════

    private LongVector toVector() {
        return LongVector.fromArray(SPECIES, new long[] {l0, l1, l2, l3}, 0);
    }

    private static IntRefactor256V fromVector(final LongVector v) {
        final long[] lanes = v.toArray();
        return new IntRefactor256V(lanes[0], lanes[1], lanes[2], lanes[3]);
    }

    /**
     * 向量化加法核心：全 lane 并行加 + 固定 3 轮进位传播。
     *
     * <p>每轮：溢出检测（无符号加法溢出当且仅当结果无符号小于任一非零加数；
     * VectorOperators 无无符号比较 → XOR 符号位偏置后有符号比较，经典技巧）
     * → 进位向量（-1 → 1 归一，lane0/lane3 清零）→ 左移 1 lane（rearrange）→ 修正加。
     * 3 轮后进位必清零（4 lane 级联最长 3 步）。
     */
    private static LongVector vectorAdd(final LongVector a, final LongVector b) {
        LongVector sum = a.lanewise(VectorOperators.ADD, b);
        LongVector prev = a;
        LongVector carry = ZERO_VEC;
        for (int round = 0; round < 3; round++) {
            carry = (LongVector) sum.lanewise(VectorOperators.XOR, SIGN_FLIP)
                .compare(VectorOperators.LT, prev.lanewise(VectorOperators.XOR, SIGN_FLIP))
                .toVector()
                .lanewise(VectorOperators.AND, ONE_VEC)
                .lanewise(VectorOperators.AND, CARRY_MASK)
                .rearrange(CARRY_SHIFT);
            prev = sum;
            sum = sum.lanewise(VectorOperators.ADD, carry);
        }
        return sum;
    }

    /** 向量化减法核心：全 lane 并行减 + 固定 3 轮借位传播（借位向高位组传播，同加法结构）。 */
    private static LongVector vectorSub(final LongVector a, final LongVector b) {
        LongVector diff = a.lanewise(VectorOperators.SUB, b);
        LongVector prev = a;
        LongVector borrow = ZERO_VEC;
        for (int round = 0; round < 3; round++) {
            borrow = (LongVector) prev.lanewise(VectorOperators.XOR, SIGN_FLIP)
                .compare(VectorOperators.LT, diff.lanewise(VectorOperators.XOR, SIGN_FLIP))
                .toVector()
                .lanewise(VectorOperators.AND, ONE_VEC)
                .lanewise(VectorOperators.AND, CARRY_MASK)
                .rearrange(CARRY_SHIFT);
            prev = diff;
            diff = diff.lanewise(VectorOperators.SUB, borrow);
        }
        return diff;
    }

    // ═══════════ 算术（向量化） ═══════════

    /** 加法（低 256 位回绕）——LongVector 并行 + 进位传播。 */
    public IntRefactor256V add(final IntRefactor256V other) {
        Objects.requireNonNull(other);
        return fromVector(vectorAdd(toVector(), other.toVector()));
    }

    /** 减法（低 256 位回绕）——LongVector 并行 + 借位传播。 */
    public IntRefactor256V subtract(final IntRefactor256V other) {
        Objects.requireNonNull(other);
        return fromVector(vectorSub(toVector(), other.toVector()));
    }

    /** 取负：按位取反 + 一（+1 只加最低 lane——broadcast(1) 会错加全 lane；进位经 vectorAdd 跨 lane 传播）。 */
    public IntRefactor256V negate() {
        return fromVector(vectorAdd(toVector().lanewise(VectorOperators.NOT), LOW_ONE));
    }

    /** 绝对值（负数取负）。 */
    public IntRefactor256V abs() {
        return isNegative() ? negate() : this;
    }

    // ═══════════ 位运算（lane 独立，单次 lanewise） ═══════════

    public IntRefactor256V and(final IntRefactor256V other) {
        Objects.requireNonNull(other);
        return fromVector(toVector().lanewise(VectorOperators.AND, other.toVector()));
    }

    public IntRefactor256V or(final IntRefactor256V other) {
        Objects.requireNonNull(other);
        return fromVector(toVector().lanewise(VectorOperators.OR, other.toVector()));
    }

    public IntRefactor256V xor(final IntRefactor256V other) {
        Objects.requireNonNull(other);
        return fromVector(toVector().lanewise(VectorOperators.XOR, other.toVector()));
    }

    public IntRefactor256V not() {
        return fromVector(toVector().lanewise(VectorOperators.NOT));
    }

    public IntRefactor256V andNot(final IntRefactor256V other) {
        Objects.requireNonNull(other);
        return and(other.not());
    }

    // ═══════════ 算术（委托标量最优实现——进位链/试商为串行依赖） ═══════════

    /** 乘法（部分积全展开——标量最优实现，Vector API 无多精度乘法原语）。 */
    public IntRefactor256V multiply(final IntRefactor256V other) {
        Objects.requireNonNull(other);
        return of(toIntRefactor256().multiply(other.toIntRefactor256()));
    }

    /** 除法（Knuth Algorithm D——试商串行依赖，保留标量最优实现）。 */
    public IntRefactor256V divide(final IntRefactor256V other) {
        Objects.requireNonNull(other);
        return of(toIntRefactor256().divide(other.toIntRefactor256()));
    }

    /** 余数（补码语义，符号同被除数——委托标量）。 */
    public IntRefactor256V remainder(final IntRefactor256V other) {
        Objects.requireNonNull(other);
        return of(toIntRefactor256().remainder(other.toIntRefactor256()));
    }

    /** 转 JDK BigInteger（低 256 位）。 */
    public java.math.BigInteger toBigInteger() {
        return toIntRefactor256().toBigInteger();
    }

    /** 有符号比较（委托标量 BigInteger.compareTo）。 */
    public int compareTo(final IntRefactor256V other) {
        return toIntRefactor256().compareTo(other.toIntRefactor256());
    }

    public IntRefactor256V addExact(final long offset) {
        return of(toIntRefactor256().addExact(offset));
    }

    public IntRefactor256V addExact(final IntRefactor256V offset) {
        Objects.requireNonNull(offset);
        return of(toIntRefactor256().addExact(offset.toIntRefactor256()));
    }

    public IntRefactor256V shiftLeft(final int count) {
        return of(toIntRefactor256().shiftLeft(count));
    }

    public IntRefactor256V shiftRight(final int count) {
        return of(toIntRefactor256().shiftRight(count));
    }

    // ═══════════ 谓词与比较 ═══════════

    public boolean isZero() {
        return (l0 | l1 | l2 | l3) == 0L;
    }

    public boolean isNegative() {
        return l0 < 0L;
    }

    public int signum() {
        return isZero() ? 0 : isNegative() ? -1 : 1;
    }

    public boolean equalsToIntRefactor256(final IntRefactor256 value) {
        return toIntRefactor256().equals(value);
    }

    @Override
    public boolean equals(final Object obj) {
        return obj instanceof IntRefactor256V other
            && l0 == other.l0 && l1 == other.l1 && l2 == other.l2 && l3 == other.l3;
    }

    @Override
    public int hashCode() {
        return Long.hashCode(l0 ^ (l1 >>> 21) ^ (l2 >>> 42) ^ l3);
    }

    @Override
    public String toString() {
        return toIntRefactor256().toString();
    }
}
