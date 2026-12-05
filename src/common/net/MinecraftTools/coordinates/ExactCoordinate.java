package net.MinecraftTools.coordinates;

import net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256;
import net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256;
import net.MinecraftTools.Math._256bit_Refactoring.MathHelperRefactor;

/**
 * 🔧 MCRe「256bit 坐标」——<b>绝对方块坐标</b>：块坐标（{@link IntRefactor256}）+ 小数（{@link FloatRefactor256}）。
 *
 * <p>对应 1.18.1 BigInteger 版的 {@code ExactCoordinate(BigInteger block, BigDecimal fraction)}，
 * 但换成我们自研的定长 256 位类型：块坐标 256 位（±1.16×10⁷⁷ 格），小数 237 位尾数（永远 ∈ [0,1)，
 * 精度绰绰有余）。
 *
 * <p><b>为什么把「块」和「小数」分开存</b>：
 * <ul>
 *   <li><b>块坐标</b>要直接参与整数运算（区块键、数组下标、光照层键、存档路径）→ 必须是整数类型；</li>
 *   <li><b>小数</b>只在 [0,1) 内 → 用二进制浮点存即可，237 位尾数远超需要；</li>
 *   <li>分开后「floor 语义」天然正确：−1.25 的块是 −2、小数是 0.75（不是 −1 + −0.25）。</li>
 * </ul>
 *
 * <p><b>解析走十进制字符串直解</b>（{@link #parse(String)}）：不经过 double、也不经过 BigDecimal，
 * 因此 1e35 这类输入的<b>整数部分逐位精确</b>，小数部分保留 237 位尾数。
 *
 * <p><b>⚠ 溢出语义</b>：块坐标用 {@link IntRefactor256}（定长 256 位、<b>回绕</b>），
 * 与 {@code java.math.BigInteger} 的任意精度不同 —— 超出 2²⁵⁵ 格会绕回世界另一端。
 *
 * @author MCRe NoiseFarlandsJava
 * @since 2026-11-28
 */
public record ExactCoordinate(IntRefactor256 block, FloatRefactor256 fraction) {

    /** 原点坐标 */
    public static final ExactCoordinate ZERO = new ExactCoordinate(IntRefactor256.ZERO, FloatRefactor256.ZERO);

    /** 十的 256 位幂（解析用） */
    private static final IntRefactor256 TEN = IntRefactor256.of(10L);

    /** 允许的最大十进制指数（超出即拒绝，避免 1e100000 这类输入把 CPU 打满） */
    private static final int MAX_EXPONENT = 4096;

    public ExactCoordinate {
        if (block == null || fraction == null) {
            throw new IllegalArgumentException("coordinate components must not be null");
        }

        if (fraction.signum() < 0 || fraction.compareTo(FloatRefactor256.ONE) >= 0) {
            throw new IllegalArgumentException("fraction must be within [0, 1): " + fraction);
        }
    }

    /**
     * 由块坐标构造（无小数）。
     *
     * @param block 块坐标
     * @return 精确坐标
     */
    public static ExactCoordinate ofBlock(final IntRefactor256 block) {
        return new ExactCoordinate(block, FloatRefactor256.ZERO);
    }

    /**
     * 由块坐标构造（long 快路径，无小数）。
     *
     * @param block 块坐标
     * @return 精确坐标
     */
    public static ExactCoordinate of(final long block) {
        return new ExactCoordinate(IntRefactor256.of(block), FloatRefactor256.ZERO);
    }

    /**
     * 由 256 位浮点构造（floor + 小数）。
     *
     * @param value 坐标值
     * @return 精确坐标
     */
    public static ExactCoordinate fromFloat(final FloatRefactor256 value) {
        final FloatRefactor256 floored = MathHelperRefactor.floor(value);
        return new ExactCoordinate(floored.toIntRefactor256(), MathHelperRefactor.frac(value));
    }

    /**
     * 由 double 构造（floor + 小数）。
     *
     * @param value 坐标值
     * @return 精确坐标
     */
    public static ExactCoordinate fromDouble(final double value) {
        if (!Double.isFinite(value)) {
            throw new IllegalArgumentException("coordinate must be finite: " + value);
        }

        final FloatRefactor256 f = FloatRefactor256.of(value);
        final FloatRefactor256 floored = MathHelperRefactor.floor(f);
        return new ExactCoordinate(floored.toIntRefactor256(), MathHelperRefactor.frac(f));
    }

    /**
     * 十进制字符串直解（支持科学记数法），<b>不经过 double / BigDecimal</b>。
     *
     * <p>例如：{@code "1e35"} → 块 = 10³⁵；{@code "-1.25"} → 块 = −2、小数 = 0.75（floor 语义）。
     *
     * @param text 十进制文本
     * @return 精确坐标
     * @throws NumberFormatException 文本非法或指数过大
     */
    public static ExactCoordinate parse(final String text) {
        final String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) {
            throw new NumberFormatException("empty coordinate");
        }

        int index = 0;
        boolean negative = false;
        final char first = trimmed.charAt(0);
        if (first == '+' || first == '-') {
            negative = first == '-';
            index = 1;
        }

        final StringBuilder digits = new StringBuilder();
        int fractionDigits = 0;
        boolean seenDot = false;
        boolean seenDigit = false;
        int exponent = 0;

        for (; index < trimmed.length(); index++) {
            final char c = trimmed.charAt(index);
            if (c >= '0' && c <= '9') {
                digits.append(c);
                seenDigit = true;
                if (seenDot) {
                    fractionDigits++;
                }
            } else if (c == '.' && !seenDot) {
                seenDot = true;
            } else if ((c == 'e' || c == 'E') && seenDigit) {
                exponent = parseExponent(trimmed, index + 1);
                index = trimmed.length();
                break;
            } else {
                throw new NumberFormatException("invalid coordinate: " + text);
            }
        }

        if (!seenDigit) {
            throw new NumberFormatException("invalid coordinate: " + text);
        }

        final String digitString = digits.length() == 0 ? "0" : digits.toString();
        final IntRefactor256 magnitude = IntRefactor256.parseInt(digitString);
        final IntRefactor256 signed = negative ? magnitude.negate() : magnitude;
        final int scale = exponent - fractionDigits;

        if (scale >= 0) {
            IntRefactor256 block = signed;
            for (int i = 0; i < scale; i++) {
                block = block.multiply(TEN);
            }

            return new ExactCoordinate(block, FloatRefactor256.ZERO);
        }

        final IntRefactor256 divisor = pow10(-scale);
        final IntRefactor256 block = MathHelperRefactor.floorDiv(signed, divisor);
        final IntRefactor256 remainder = signed.subtract(block.multiply(divisor));
        final FloatRefactor256 fraction = FloatRefactor256.of(remainder).divide(FloatRefactor256.of(divisor));
        return new ExactCoordinate(block, fraction);
    }

    private static int parseExponent(final String text, final int start) {
        int index = start;
        boolean expNegative = false;
        if (index < text.length() && (text.charAt(index) == '+' || text.charAt(index) == '-')) {
            expNegative = text.charAt(index) == '-';
            index++;
        }

        if (index >= text.length()) {
            throw new NumberFormatException("invalid exponent: " + text);
        }

        int value = 0;
        for (; index < text.length(); index++) {
            final char c = text.charAt(index);
            if (c < '0' || c > '9') {
                throw new NumberFormatException("invalid exponent: " + text);
            }

            value = value * 10 + (c - '0');
            if (value > MAX_EXPONENT) {
                throw new NumberFormatException("exponent too large (max " + MAX_EXPONENT + "): " + text);
            }
        }

        return expNegative ? -value : value;
    }

    private static IntRefactor256 pow10(final int exponent) {
        IntRefactor256 result = IntRefactor256.ONE;
        for (int i = 0; i < exponent; i++) {
            result = result.multiply(TEN);
        }

        return result;
    }

    /**
     * 加上一个局部位移（小数）。
     *
     * @param delta 位移
     * @return 新的精确坐标
     */
    public ExactCoordinate add(final double delta) {
        return this.addFraction(FloatRefactor256.of(delta));
    }

    /**
     * 加上一个局部位移（小数）。
     *
     * @param delta 位移
     * @return 新的精确坐标
     */
    public ExactCoordinate addFraction(final FloatRefactor256 delta) {
        final FloatRefactor256 sum = this.fraction.add(delta);
        final FloatRefactor256 floored = MathHelperRefactor.floor(sum);
        final FloatRefactor256 frac = MathHelperRefactor.frac(sum);
        return new ExactCoordinate(this.block.add(floored.toIntRefactor256()), frac);
    }

    /** 是否为整数坐标（无小数） */
    public boolean isInteger() {
        return this.fraction.isZero();
    }

    /** 投影成 double（仅用于显示/旧接口；精度受 double 限制） */
    public double toDouble() {
        return this.block.toDouble() + this.fraction.toDouble();
    }

    /**
     * 相对锚点的<b>局部 double</b>（帧语义：热路径用）。
     *
     * @param originBlock 锚点块坐标（区块原点对齐）
     * @return 局部坐标（局部块 + 小数）
     */
    public double toLocalDouble(final IntRefactor256 originBlock) {
        final int localBlock = CoordinateFrame.exactInt(this.block.subtract(originBlock), "block");
        return localBlock + this.fraction.toDouble();
    }

    /**
     * 相对锚点的局部块坐标（int）。
     *
     * @param originBlock 锚点块坐标
     * @return 局部块坐标
     * @throws CoordinateFrame.LocalOverflowException 超出局部 int 范围
     */
    public int toLocalBlock(final IntRefactor256 originBlock) {
        return CoordinateFrame.exactInt(this.block.subtract(originBlock), "block");
    }

    /** 回显用文本（整数值不带小数；带小数时保留到 1e-12 量级） */
    public String formatForFeedback() {
        if (this.isInteger()) {
            return this.block.toString();
        }

        final double value = this.toDouble();
        return value == Math.floor(value) && !Double.isInfinite(value)
            ? this.block.toString()
            : this.block.toString() + "+" + this.fraction.toString();
    }

    @Override
    public String toString() {
        return "ExactCoordinate[" + this.block + (this.isInteger() ? "" : " + " + this.fraction) + "]";
    }
}
