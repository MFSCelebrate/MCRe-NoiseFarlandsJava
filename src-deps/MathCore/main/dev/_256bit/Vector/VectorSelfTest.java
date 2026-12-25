package dev._256bit.Vector;

import java.util.Random;

import dev._256bit.FloatRefactor256;
import dev._256bit.IntRefactor256;

/** 🔧 V 类 vs 原类逐位对照自测（随机全运算）。 */
public final class VectorSelfTest {

    public static void main(final String[] args) {
        final Random random = new Random(20261225L);
        final int rounds = 10000;
        int failures = 0;

        // ═══ IntRefactor256V：add / subtract / negate / and / or / xor / multiply ═══
        for (int round = 0; round < rounds; round++) {
            final long a0 = random.nextLong(), a1 = random.nextLong(), a2 = random.nextLong(), a3 = random.nextLong();
            final long b0 = random.nextLong(), b1 = random.nextLong(), b2 = random.nextLong(), b3 = random.nextLong();
            final IntRefactor256 sa = IntRefactor256.of(a0, a1, a2, a3);
            final IntRefactor256 sb = IntRefactor256.of(b0, b1, b2, b3);
            final IntRefactor256V va = IntRefactor256V.of(a0, a1, a2, a3);
            final IntRefactor256V vb = IntRefactor256V.of(b0, b1, b2, b3);

            // 边界值注入（每 500 轮注入进位级联极端值）
            if (round % 500 == 0) {
                final IntRefactor256 extreme = round % 1000 == 0 ? IntRefactor256.MAX_VALUE : IntRefactor256.MIN_VALUE;
                final IntRefactor256 one = IntRefactor256.ONE;
                failures += checkInt("add(极值级联)", extreme.add(one), IntRefactor256V.of(extreme).add(IntRefactor256V.ONE));
                failures += checkInt("add(负极值)", extreme.subtract(one), IntRefactor256V.of(extreme).subtract(IntRefactor256V.ONE));
                continue;
            }

            failures += checkInt("add", sa.add(sb), va.add(vb));
            failures += checkInt("subtract", sa.subtract(sb), va.subtract(vb));
            failures += checkInt("negate", sa.negate(), va.negate());
            failures += checkInt("and", sa.and(sb), va.and(vb));
            failures += checkInt("or", sa.or(sb), va.or(vb));
            failures += checkInt("xor", sa.xor(sb), va.xor(vb));
            failures += checkInt("not", sa.not(), va.not());
            failures += checkInt("multiply", sa.multiply(sb), va.multiply(vb));
        }

        // ═══ FloatRefactor256V：negate / abs / add / subtract / multiply ═══
        for (int round = 0; round < rounds; round++) {
            final long a0 = random.nextLong(), a1 = random.nextLong(), a2 = random.nextLong(), a3 = random.nextLong();
            final long b0 = random.nextLong(), b1 = random.nextLong(), b2 = random.nextLong(), b3 = random.nextLong();
            final FloatRefactor256 sa = FloatRefactor256.fromRawBits(a0, a1, a2, a3);
            final FloatRefactor256 sb = FloatRefactor256.fromRawBits(b0, b1, b2, b3);
            final FloatRefactor256V va = FloatRefactor256V.fromRawBits(a0, a1, a2, a3);
            final FloatRefactor256V vb = FloatRefactor256V.fromRawBits(b0, b1, b2, b3);

            // 有效数值为主（NaN/Inf 位模式也穿插验证 negate/abs 的位语义）
            if (round % 100 == 99) {
                failures += checkFloat("negate(NaN位)", sa.negate(), va.negate());
                failures += checkFloat("abs(NaN位)", sa.abs(), va.abs());
                continue;
            }

            final FloatRefactor256 fa = isProbableFinite(sa) ? sa : FloatRefactor256.of(random.nextDouble() * 1.0E100);
            final FloatRefactor256 fb = isProbableFinite(sb) ? sb : FloatRefactor256.of(random.nextDouble() * 1.0E100);
            final FloatRefactor256V vfa = FloatRefactor256V.of(fa);
            final FloatRefactor256V vfb = FloatRefactor256V.of(fb);

            failures += checkFloat("negate", fa.negate(), vfa.negate());
            failures += checkFloat("abs", fa.abs(), vfa.abs());
            failures += checkFloat("add", fa.add(fb), vfa.add(vfb));
            failures += checkFloat("subtract", fa.subtract(fb), vfa.subtract(vfb));
            failures += checkFloat("multiply", fa.multiply(fb), vfa.multiply(vfb));
        }

        System.out.println(failures == 0 ? "== 全部 PASS（逐位一致）==" : "== FAILURES: " + failures + " ==");
        if (failures != 0) {
            System.exit(1);
        }
    }

    private static boolean isProbableFinite(final FloatRefactor256 value) {
        return !value.isNaN() && !value.isInfinite();
    }

    private static int checkInt(final String name, final IntRefactor256 expected, final IntRefactor256V actual) {
        final IntRefactor256 got = actual.toIntRefactor256();
        if (!got.equals(expected)) {
            System.out.println("FAIL Int " + name + ": 期望 " + expected + " 实得 " + got);
            return 1;
        }
        return 0;
    }

    private static int checkFloat(final String name, final FloatRefactor256 expected, final FloatRefactor256V actual) {
        final FloatRefactor256 got = actual.toFloatRefactor256();
        if (got.getRawLong(0) != expected.getRawLong(0)
            || got.getRawLong(1) != expected.getRawLong(1)
            || got.getRawLong(2) != expected.getRawLong(2)
            || got.getRawLong(3) != expected.getRawLong(3)) {
            System.out.println("FAIL Float " + name + ": 期望 " + expected + " 实得 " + got);
            return 1;
        }
        return 0;
    }

    private VectorSelfTest() {
    }
}
