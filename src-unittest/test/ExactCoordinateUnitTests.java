package test;

import net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256;
import net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256;
import net.MinecraftTools.coordinates.ExactCoordinate;
import org.junit.jupiter.api.Test;

/**
 * 🔧 MCRe「256bit 坐标」——{@link ExactCoordinate} 单元测试（纯数学，不依赖 Minecraft 运行时）。
 *
 * <p>钉住：十进制直解的<b>整数部分逐位精确</b>、<b>floor 语义</b>（负数向下取整）、
 * 科学记数法、局部（帧）换算，以及越界必须抛异常。
 */
public class ExactCoordinateUnitTests {

    private static void assertFraction(final ExactCoordinate coordinate, final double expected, final double delta) {
        final double actual = coordinate.fraction().toDouble();
        if (Math.abs(actual - expected) > delta) {
            throw new AssertionError("小数部分不符：期望 " + expected + " 实际 " + actual);
        }
    }

    @Test
    public void parsePlainInteger() {
        final ExactCoordinate c = ExactCoordinate.parse("123");
        if (!c.block().equals(IntRefactor256.of(123L)) || !c.isInteger()) {
            throw new AssertionError("整数解析失败：" + c);
        }
    }

    @Test
    public void parseNegativeInteger() {
        final ExactCoordinate c = ExactCoordinate.parse("-123");
        if (!c.block().equals(IntRefactor256.of(-123L))) {
            throw new AssertionError("负整数解析失败：" + c);
        }
    }

    @Test
    public void parseDecimal() {
        final ExactCoordinate c = ExactCoordinate.parse("1.25");
        if (!c.block().equals(IntRefactor256.of(1L))) {
            throw new AssertionError("小数解析的块部分失败：" + c);
        }
        assertFraction(c, 0.25, 1.0E-15);
    }

    @Test
    public void parseNegativeDecimalUsesFloorSemantics() {
        // ★ floor 语义：−1.25 的块是 −2、小数是 0.75（不是 −1 + −0.25）
        final ExactCoordinate c = ExactCoordinate.parse("-1.25");
        if (!c.block().equals(IntRefactor256.of(-2L))) {
            throw new AssertionError("负小数的 floor 语义失败：" + c);
        }
        assertFraction(c, 0.75, 1.0E-15);
    }

    @Test
    public void parseScientificNotationKeepsAllDigits() {
        final ExactCoordinate c = ExactCoordinate.parse("1e35");
        final IntRefactor256 expected = IntRefactor256.of(1L).shiftLeft(0);
        // 10^35 = 2^35 × 5^35，这里用逐次乘 10 复算
        IntRefactor256 power = IntRefactor256.ONE;
        for (int i = 0; i < 35; i++) {
            power = power.multiply(IntRefactor256.of(10L));
        }
        if (!c.block().equals(power)) {
            throw new AssertionError("1e35 解析不精确：" + c.block() + " vs " + power);
        }
        if (expected == null) {
            throw new AssertionError("unreachable");
        }
    }

    @Test
    public void parseScientificWithMantissa() {
        final ExactCoordinate c = ExactCoordinate.parse("1.5e3");
        if (!c.block().equals(IntRefactor256.of(1500L))) {
            throw new AssertionError("1.5e3 解析失败：" + c);
        }
    }

    @Test
    public void parseTinyFraction() {
        final ExactCoordinate c = ExactCoordinate.parse("0.0000001");
        if (!c.block().equals(IntRefactor256.ZERO)) {
            throw new AssertionError("极小数的块部分应为 0：" + c);
        }
        assertFraction(c, 1.0E-7, 1.0E-20);
    }

    @Test
    public void hugeDecimalKeepsEveryDigit() {
        final String digits = "123456789012345678901234567890";
        final ExactCoordinate c = ExactCoordinate.parse(digits);
        if (!c.block().equals(IntRefactor256.parseInt(digits))) {
            throw new AssertionError("超长整数逐位不一致：" + c.block());
        }
    }

    @Test
    public void invalidTextIsRejected() {
        final String[] bad = {"", "abc", "1.2.3", "1e", "--1", "1e999999"};
        for (final String text : bad) {
            boolean thrown = false;
            try {
                ExactCoordinate.parse(text);
            } catch (NumberFormatException expected) {
                thrown = true;
            }
            if (!thrown) {
                throw new AssertionError("非法输入应被拒绝：" + text);
            }
        }
    }

    @Test
    public void localDoubleIsRelativeToOrigin() {
        final IntRefactor256 origin = IntRefactor256.of(1L).shiftLeft(100); // 2^100 格外
        final ExactCoordinate absolute = ExactCoordinate.parse("1267650600228229401496703205376.5"); // 2^100 + 0.5
        final double local = absolute.toLocalDouble(origin);
        if (Math.abs(local - 0.5) > 1.0E-9) {
            throw new AssertionError("局部 double 不符：期望 0.5 实际 " + local);
        }
    }

    @Test
    public void localOverflowIsRejected() {
        final ExactCoordinate absolute = ExactCoordinate.parse("2147483648"); // 2^31 块 → 超出局部 int
        boolean thrown = false;
        try {
            absolute.toLocalBlock(IntRefactor256.ZERO);
        } catch (net.MinecraftTools.coordinates.CoordinateFrame.LocalOverflowException expected) {
            thrown = true;
        }
        if (!thrown) {
            throw new AssertionError("局部块越界必须抛异常");
        }
    }

    @Test
    public void addingFractionCarriesIntoBlock() {
        final ExactCoordinate c = ExactCoordinate.parse("1.75").add(0.5);
        if (!c.block().equals(IntRefactor256.of(2L))) {
            throw new AssertionError("进位失败：" + c);
        }
        assertFraction(c, 0.25, 1.0E-15);
    }

    @Test
    public void fromDoubleKeepsFloorSemantics() {
        final ExactCoordinate c = ExactCoordinate.fromDouble(-1.25);
        if (!c.block().equals(IntRefactor256.of(-2L))) {
            throw new AssertionError("fromDouble 的 floor 语义失败：" + c);
        }
        assertFraction(c, 0.75, 1.0E-15);
    }

    @Test
    public void fractionMustStayWithinUnitRange() {
        boolean thrown = false;
        try {
            new ExactCoordinate(IntRefactor256.ZERO, FloatRefactor256.of(1.5));
        } catch (IllegalArgumentException expected) {
            thrown = true;
        }
        if (!thrown) {
            throw new AssertionError("小数必须在 [0,1) 内");
        }
    }
}
