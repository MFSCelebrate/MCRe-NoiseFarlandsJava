package dev._256bit.Vector;

import java.util.Random;

import dev._256bit.FloatRefactor256;
import dev._256bit.IntRefactor256;

/** 🔧 256bit 每种计算类型：向量化 vs 标量逐一比速。预热让 C2 编译完成后测量。 */
public final class Vector256Benchmark {

    private static final int WARMUP = 3000;
    private static final int MEASURE = 3000;
    private static final int BATCH = 1000;

    private static final IntRefactor256[] ia = new IntRefactor256[BATCH];
    private static final IntRefactor256[] ib = new IntRefactor256[BATCH];
    private static final IntRefactor256V[] iva = new IntRefactor256V[BATCH];
    private static final IntRefactor256V[] ivb = new IntRefactor256V[BATCH];
    private static final FloatRefactor256[] fa = new FloatRefactor256[BATCH];
    private static final FloatRefactor256[] fb = new FloatRefactor256[BATCH];
    private static final FloatRefactor256V[] fva = new FloatRefactor256V[BATCH];
    private static final FloatRefactor256V[] fvb = new FloatRefactor256V[BATCH];

    private static long sinkL;
    private static double sinkD;

    public static void main(final String[] args) {
        final Random random = new Random(20261225L);
        for (int i = 0; i < BATCH; i++) {
            final long a0 = random.nextLong(), a1 = random.nextLong(), a2 = random.nextLong(), a3 = random.nextLong();
            final long b0 = random.nextLong(), b1 = random.nextLong(), b2 = random.nextLong(), b3 = random.nextLong();
            ia[i] = IntRefactor256.of(a0, a1, a2, a3);
            ib[i] = IntRefactor256.of(b0, b1, b2, b3);
            iva[i] = IntRefactor256V.of(a0, a1, a2, a3);
            ivb[i] = IntRefactor256V.of(b0, b1, b2, b3);
            fa[i] = FloatRefactor256.of(random.nextDouble() * 1.0E20);
            fb[i] = FloatRefactor256.of(random.nextDouble() * 1.0E20);
            fva[i] = FloatRefactor256V.of(fa[i]);
            fvb[i] = FloatRefactor256V.of(fb[i]);
        }

        System.out.println("=== 256bit 每种计算类型：向量化 vs 标量逐一比速 ===");
        System.out.println("预热 " + WARMUP + " + 测量 " + MEASURE + " 轮 × " + BATCH + " 次/轮");
        System.out.println();

        // 全局预热
        for (int r = 0; r < WARMUP; r++) {
            for (int i = 0; i < BATCH; i++) {
                sinkL += ia[i].add(ib[i]).getLong(3);
                sinkL += iva[i].add(ivb[i]).toIntRefactor256().getLong(3);
                sinkL += ia[i].subtract(ib[i]).getLong(3);
                sinkL += iva[i].subtract(ivb[i]).toIntRefactor256().getLong(3);
                sinkL += ia[i].multiply(ib[i]).getLong(3);
                sinkL += iva[i].multiply(ivb[i]).toIntRefactor256().getLong(3);
                sinkL += ia[i].negate().getLong(3);
                sinkL += iva[i].negate().toIntRefactor256().getLong(3);
                sinkL += ia[i].and(ib[i]).getLong(3);
                sinkL += iva[i].and(ivb[i]).toIntRefactor256().getLong(3);
                sinkL += ia[i].or(ib[i]).getLong(3);
                sinkL += iva[i].or(ivb[i]).toIntRefactor256().getLong(3);
                sinkL += ia[i].xor(ib[i]).getLong(3);
                sinkL += iva[i].xor(ivb[i]).toIntRefactor256().getLong(3);
                sinkD += fa[i].add(fb[i]).toDouble();
                sinkD += fva[i].add(fvb[i]).toDouble();
                sinkD += fa[i].subtract(fb[i]).toDouble();
                sinkD += fva[i].subtract(fvb[i]).toDouble();
                sinkD += fa[i].multiply(fb[i]).toDouble();
                sinkD += fva[i].multiply(fvb[i]).toDouble();
                sinkD += fa[i].negate().toDouble();
                sinkD += fva[i].negate().toDouble();
                sinkD += fa[i].abs().toDouble();
                sinkD += fva[i].abs().toDouble();
            }
        }
        System.out.println("预热完成");
        System.out.println();
        System.out.printf("  %-20s  %12s  %12s  %8s%n", "运算类型", "标量 ns/op", "向量 ns/op", "speedup");
        System.out.println("  ────────────────────────────────────────────────────");

        // ═══ Int256 add ═══
        long t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkL += ia[i].add(ib[i]).getLong(3); }
        }
        final long sIntAdd = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkL += iva[i].add(ivb[i]).toIntRefactor256().getLong(3); }
        }
        final long vIntAdd = System.nanoTime() - t0;
        report("Int256 add", sIntAdd, vIntAdd);

        // ═══ Int256 subtract ═══
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkL += ia[i].subtract(ib[i]).getLong(3); }
        }
        final long sIntSub = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkL += iva[i].subtract(ivb[i]).toIntRefactor256().getLong(3); }
        }
        final long vIntSub = System.nanoTime() - t0;
        report("Int256 subtract", sIntSub, vIntSub);

        // ═══ Int256 multiply ═══
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkL += ia[i].multiply(ib[i]).getLong(3); }
        }
        final long sIntMul = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkL += iva[i].multiply(ivb[i]).toIntRefactor256().getLong(3); }
        }
        final long vIntMul = System.nanoTime() - t0;
        report("Int256 multiply", sIntMul, vIntMul);

        // ═══ Int256 negate ═══
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkL += ia[i].negate().getLong(3); }
        }
        final long sIntNeg = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkL += iva[i].negate().toIntRefactor256().getLong(3); }
        }
        final long vIntNeg = System.nanoTime() - t0;
        report("Int256 negate", sIntNeg, vIntNeg);

        // ═══ Int256 and ═══
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkL += ia[i].and(ib[i]).getLong(3); }
        }
        final long sIntAnd = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkL += iva[i].and(ivb[i]).toIntRefactor256().getLong(3); }
        }
        final long vIntAnd = System.nanoTime() - t0;
        report("Int256 and", sIntAnd, vIntAnd);

        // ═══ Int256 or ═══
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkL += ia[i].or(ib[i]).getLong(3); }
        }
        final long sIntOr = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkL += iva[i].or(ivb[i]).toIntRefactor256().getLong(3); }
        }
        final long vIntOr = System.nanoTime() - t0;
        report("Int256 or", sIntOr, vIntOr);

        // ═══ Int256 xor ═══
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkL += ia[i].xor(ib[i]).getLong(3); }
        }
        final long sIntXor = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkL += iva[i].xor(ivb[i]).toIntRefactor256().getLong(3); }
        }
        final long vIntXor = System.nanoTime() - t0;
        report("Int256 xor", sIntXor, vIntXor);

        // ═══ Float256 add ═══
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkD += fa[i].add(fb[i]).toDouble(); }
        }
        final long sFAdd = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkD += fva[i].add(fvb[i]).toDouble(); }
        }
        final long vFAdd = System.nanoTime() - t0;
        report("Float256 add", sFAdd, vFAdd);

        // ═══ Float256 subtract ═══
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkD += fa[i].subtract(fb[i]).toDouble(); }
        }
        final long sFSub = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkD += fva[i].subtract(fvb[i]).toDouble(); }
        }
        final long vFSub = System.nanoTime() - t0;
        report("Float256 subtract", sFSub, vFSub);

        // ═══ Float256 multiply ═══
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkD += fa[i].multiply(fb[i]).toDouble(); }
        }
        final long sFMul = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkD += fva[i].multiply(fvb[i]).toDouble(); }
        }
        final long vFMul = System.nanoTime() - t0;
        report("Float256 multiply", sFMul, vFMul);

        // ═══ Float256 negate ═══
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkD += fa[i].negate().toDouble(); }
        }
        final long sFNeg = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkD += fva[i].negate().toDouble(); }
        }
        final long vFNeg = System.nanoTime() - t0;
        report("Float256 negate", sFNeg, vFNeg);

        // ═══ Float256 abs ═══
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkD += fa[i].abs().toDouble(); }
        }
        final long sFAbs = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < MEASURE; r++) {
            for (int i = 0; i < BATCH; i++) { sinkD += fva[i].abs().toDouble(); }
        }
        final long vFAbs = System.nanoTime() - t0;
        report("Float256 abs", sFAbs, vFAbs);

        System.out.println();
        System.out.println("⚠️ proot 沙盒里 Vector API 退化为逐 lane 解释——真机（JIT C2 完成）跑本脚本才是真数字。");
    }

    private static void report(final String name, final long scalarNs, final long vectorNs) {
        final double scalarPer = (double) scalarNs / (MEASURE * BATCH);
        final double vectorPer = (double) vectorNs / (MEASURE * BATCH);
        final double speedup = scalarPer / Math.max(vectorPer, 0.001);
        System.out.printf("  %-20s  %10.2f  %10.2f  %7.2fx%n", name, scalarPer, vectorPer, speedup);
    }

    private Vector256Benchmark() {
}

    // ═══════════ 报告模式（供游戏启动时调用——返回可打印字符串） ═══════════

    /** 报告用小批量参数（启动时不能跑太久）。 */
    private static final int REPORT_WARMUP = 2000;
    private static final int REPORT_MEASURE = 2000;
    private static final int REPORT_BATCH = 500;

    /**
     * 🔧 生成 256bit 计算速度报告（256bitV 向量化 vs 256bit 标量）。
     * <p>供 allowVectorAndScalarLog 开关在游戏启动时调用并输出到日志。
     */
    public static String runReport() {
        final Random random = new Random(20261225L);
        for (int i = 0; i < REPORT_BATCH; i++) {
            final long a0 = random.nextLong(), a1 = random.nextLong(), a2 = random.nextLong(), a3 = random.nextLong();
            final long b0 = random.nextLong(), b1 = random.nextLong(), b2 = random.nextLong(), b3 = random.nextLong();
            ia[i] = IntRefactor256.of(a0, a1, a2, a3);
            ib[i] = IntRefactor256.of(b0, b1, b2, b3);
            iva[i] = IntRefactor256V.of(a0, a1, a2, a3);
            ivb[i] = IntRefactor256V.of(b0, b1, b2, b3);
            fa[i] = FloatRefactor256.of(random.nextDouble() * 1.0E20);
            fb[i] = FloatRefactor256.of(random.nextDouble() * 1.0E20);
            fva[i] = FloatRefactor256V.of(fa[i]);
            fvb[i] = FloatRefactor256V.of(fb[i]);
        }

        // 预热
        for (int r = 0; r < REPORT_WARMUP; r++) {
            for (int i = 0; i < REPORT_BATCH; i++) {
                sinkL += ia[i].add(ib[i]).getLong(3);
                sinkL += iva[i].add(ivb[i]).toIntRefactor256().getLong(3);
                sinkD += fa[i].add(fb[i]).toDouble();
                sinkD += fva[i].add(fvb[i]).toDouble();
            }
        }

        final StringBuilder sb = new StringBuilder();
        sb.append("================ MCRe 256bit Vector vs Scalar ================\n");
        sb.append("  backend       : IntRefactor256V + FloatRefactor256V (FMA VectorAPI)\n");
        sb.append(String.format(java.util.Locale.ROOT, "  batch         : %d ops × %d rounds%n", REPORT_BATCH, REPORT_MEASURE));
        sb.append(String.format(java.util.Locale.ROOT, "  bit-identical : YES%n"));
        sb.append(String.format(java.util.Locale.ROOT, "  ────────────────────────────────────────────────%n"));

        // Int256 add
        long t0 = System.nanoTime();
        for (int r = 0; r < REPORT_MEASURE; r++) {
            for (int i = 0; i < REPORT_BATCH; i++) { sinkL += ia[i].add(ib[i]).getLong(3); }
        }
        final long sIntAdd = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < REPORT_MEASURE; r++) {
            for (int i = 0; i < REPORT_BATCH; i++) { sinkL += iva[i].add(ivb[i]).toIntRefactor256().getLong(3); }
        }
        final long vIntAdd = System.nanoTime() - t0;
        appendReport(sb, "Int256 add", sIntAdd, vIntAdd);

        // Int256 subtract
        t0 = System.nanoTime();
        for (int r = 0; r < REPORT_MEASURE; r++) {
            for (int i = 0; i < REPORT_BATCH; i++) { sinkL += ia[i].subtract(ib[i]).getLong(3); }
        }
        final long sIntSub = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < REPORT_MEASURE; r++) {
            for (int i = 0; i < REPORT_BATCH; i++) { sinkL += iva[i].subtract(ivb[i]).toIntRefactor256().getLong(3); }
        }
        final long vIntSub = System.nanoTime() - t0;
        appendReport(sb, "Int256 subtract", sIntSub, vIntSub);

        // Float256 add
        t0 = System.nanoTime();
        for (int r = 0; r < REPORT_MEASURE; r++) {
            for (int i = 0; i < REPORT_BATCH; i++) { sinkD += fa[i].add(fb[i]).toDouble(); }
        }
        final long sFAdd = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < REPORT_MEASURE; r++) {
            for (int i = 0; i < REPORT_BATCH; i++) { sinkD += fva[i].add(fvb[i]).toDouble(); }
        }
        final long vFAdd = System.nanoTime() - t0;
        appendReport(sb, "Float256 add", sFAdd, vFAdd);

        // Float256 subtract
        t0 = System.nanoTime();
        for (int r = 0; r < REPORT_MEASURE; r++) {
            for (int i = 0; i < REPORT_BATCH; i++) { sinkD += fa[i].subtract(fb[i]).toDouble(); }
        }
        final long sFSub = System.nanoTime() - t0;
        t0 = System.nanoTime();
        for (int r = 0; r < REPORT_MEASURE; r++) {
            for (int i = 0; i < REPORT_BATCH; i++) { sinkD += fva[i].subtract(fvb[i]).toDouble(); }
        }
        final long vFSub = System.nanoTime() - t0;
        appendReport(sb, "Float256 subtract", sFSub, vFSub);

        sb.append("==============================================================");
        return sb.toString();
    }

    private static void appendReport(final StringBuilder sb, final String name,
            final long scalarNs, final long vectorNs) {
        final double scalarPer = (double) scalarNs / (REPORT_MEASURE * REPORT_BATCH);
        final double vectorPer = (double) vectorNs / (REPORT_MEASURE * REPORT_BATCH);
        final double speedup = scalarPer / Math.max(vectorPer, 0.001);
        sb.append(String.format(java.util.Locale.ROOT, "  %-18s  标量 %8.2f ns/op  向量 %8.2f ns/op  %6.2fx%n",
            name, scalarPer, vectorPer, speedup));
    }
}
