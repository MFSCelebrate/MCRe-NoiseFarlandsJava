package dev._256bit.Vector;

import java.util.Random;

import dev._256bit.FloatRefactor256;
import dev._256bit.IntRefactor256;
import dev._256bit.MathHelperRefactor;

/** 🔧 VMathHelperRefactor vs MathHelperRefactor 逐位对照自测。 */
public final class VMathHelperSelfTest {

    public static void main(final String[] args) {
        final Random random = new Random(20261225L);
        final int rounds = 5000;
        int failures = 0;

        for (int round = 0; round < rounds; round++) {
            final double da = random.nextDouble() * 2.0E6 - 1.0E6;
            final double db = random.nextDouble() * 2.0E6 - 1.0E6;
            final double dc = random.nextDouble() * 100.0 - 50.0;

            final FloatRefactor256 fa = FloatRefactor256.of(da);
            final FloatRefactor256 fb = FloatRefactor256.of(db);
            final FloatRefactor256 fc = FloatRefactor256.of(dc);
            final FloatRefactor256V va = FloatRefactor256V.of(fa);
            final FloatRefactor256V vb = FloatRefactor256V.of(fb);
            final FloatRefactor256V vc = FloatRefactor256V.of(fc);

            final IntRefactor256 ia = IntRefactor256.of(da > 0 ? (long) da : (long) da - 1);
            final IntRefactor256 ib = IntRefactor256.of(db > 0 ? (long) db : (long) db - 1);
            final IntRefactor256V via = IntRefactor256V.of(ia);
            final IntRefactor256V vib = IntRefactor256V.of(ib);

            // abs
            failures += checkF("abs", MathHelperRefactor.abs(fa), VMathHelperRefactor.abs(va));
            failures += checkI("abs(int)", MathHelperRefactor.abs(ia), VMathHelperRefactor.abs(via));

            // clamp
            failures += checkF("clamp", MathHelperRefactor.clamp(fa, fb, fc), VMathHelperRefactor.clamp(va, vb, vc));
            failures += checkI("clamp(int)", MathHelperRefactor.clamp(ia, ib, IntRefactor256.ZERO),
                VMathHelperRefactor.clamp(via, vib, IntRefactor256V.ZERO));

            // square / cube
            failures += checkF("square", MathHelperRefactor.square(fa), VMathHelperRefactor.square(va));
            failures += checkF("cube", MathHelperRefactor.cube(fa), VMathHelperRefactor.cube(va));
            failures += checkI("square(int)", MathHelperRefactor.square(ia), VMathHelperRefactor.square(via));

            // floor / ceil / frac
            failures += checkF("floor", MathHelperRefactor.floor(fa), VMathHelperRefactor.floor(va));
            failures += checkF("ceil", MathHelperRefactor.ceil(fa), VMathHelperRefactor.ceil(va));
            failures += checkF("frac", MathHelperRefactor.frac(fa), VMathHelperRefactor.frac(va));

            // lerp
            failures += checkF("lerp", MathHelperRefactor.lerp(fa, fb, fc), VMathHelperRefactor.lerp(va, vb, vc));
            failures += checkF("clampedLerp", MathHelperRefactor.clampedLerp(fa, fb, fc), VMathHelperRefactor.clampedLerp(va, vb, vc));

            // lerp2 / lerp3
            failures += checkF("lerp2", MathHelperRefactor.lerp2(fa, fb, fa, fb, fc, fa),
                VMathHelperRefactor.lerp2(va, vb, va, vb, vc, va));

            // smoothstep
            failures += checkF("smoothstep", MathHelperRefactor.smoothstep(fc), VMathHelperRefactor.smoothstep(vc));

            // wrapDegrees
            failures += checkF("wrapDegrees", MathHelperRefactor.wrapDegrees(fa), VMathHelperRefactor.wrapDegrees(va));

            // sqrt
            failures += checkF("sqrt", MathHelperRefactor.sqrt(fa.abs()), VMathHelperRefactor.sqrt(va.abs()));

            // add / subtract（向量核心）
            failures += checkF("add", fa.add(fb), va.add(vb));
            failures += checkF("subtract", fa.subtract(fb), va.subtract(vb));
            failures += checkI("add(int)", ia.add(ib), via.add(vib));
            failures += checkI("subtract(int)", ia.subtract(ib), via.subtract(vib));

            // negate
            failures += checkF("negate", fa.negate(), va.negate());
            failures += checkI("negate(int)", ia.negate(), via.negate());
        }

        System.out.println(failures == 0 ? "== 全部 PASS（逐位一致）==" : "== FAILURES: " + failures + " ==");
        if (failures != 0) {
            System.exit(1);
        }
    }

    private static int checkF(final String name, final FloatRefactor256 expected, final FloatRefactor256V actual) {
        final FloatRefactor256 got = actual.toFloatRefactor256();
        if (got.getRawLong(0) != expected.getRawLong(0)
            || got.getRawLong(1) != expected.getRawLong(1)
            || got.getRawLong(2) != expected.getRawLong(2)
            || got.getRawLong(3) != expected.getRawLong(3)) {
            System.out.println("FAIL " + name + ": 期望 " + expected + " 实得 " + got);
            return 1;
        }
        return 0;
    }

    private static int checkI(final String name, final IntRefactor256 expected, final IntRefactor256V actual) {
        final IntRefactor256 got = actual.toIntRefactor256();
        if (!got.equals(expected)) {
            System.out.println("FAIL " + name + ": 期望 " + expected + " 实得 " + got);
            return 1;
        }
        return 0;
    }

    private VMathHelperSelfTest() {
    }
}
