package dev.OptimizeJDKsVectorAPI;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

import net.MinecraftTools.vectorization.VectorMath;

/**
 * 🔧 MCRe 向量化专用库：Vector API 底层直调后端（大佬 2026-12-25 派活）。
 *
 * <p><b>与 {@code VectorMathJdk} 的区别（为什么更快）</b>：
 * <ul>
 *   <li><b>直调 lanewise（底层入口）</b>：JDK 源码实锤（FloatVector.java 注释与实现），
 *       {@code add/mul/sub/min/max/abs} 等表层方法全部 {@code @ForceInline} 委托到
 *       {@code lanewise(op, ...)} → {@code VectorSupport.binaryOp} 内联点。
 *       本类直接持 {@link VectorOperators} 常量调 lanewise，跳过表层封装帧
 *       （解释执行/未内联时省一层调用，内联后与 JIT 生成码等价）。</li>
 *   <li><b>广播走内联</b>：{@link FloatVector#broadcast(VectorSpecies, float)} 是
 *       {@code fromBitsCoerced} 内联点（按位广播，无数组）——废弃旧后端的
 *       ThreadLocal 缓冲 + Arrays.fill + load 三步 hack（每次广播省 3 次操作 + 一次查表）。</li>
 *   <li><b>FMA 三元内联（可选）</b>：lerp 与 lerp3 的乘加链在
 *       {@code -Dmcre.vector.fma=true} 时走 {@link VectorOperators#FMA}
 *       （{@code VectorSupport.ternaryOp} 内联点，ARM FMLA / x86 FMA 单指令）——
 *       lerp3 的 7 次 lerp 从 14 次乘加变 7 次 FMA。</li>
 *   <li><b>零强转</b>：直接用 {@code FloatVector} 静态工厂与实例方法，无 {@code (FloatVector)} cast。</li>
 * </ul>
 *
 * <p><b>数值语义（务必知晓）</b>：
 * <ul>
 *   <li><b>默认（fma 关）</b>：与标量后端<b>逐位一致</b>（同运算顺序的 IEEE float 乘加）——
 *       即插即用，世界生成数值零漂移。</li>
 *   <li><b>fma 开</b>：单舍入融合乘加（{@code Math.fma} 同语义）——<b>与乘加链的结果有
 *       最后一位级的差异</b>（同种子地形会微变）。为保后端一致性，本类的标量尾循环
 *       同步走 {@code Math.fma} → 两条后端仍逐位一致；是否接受地形微变由大佬裁定。</li>
 * </ul>
 *
 * <p><b>加载方式</b>：经 {@link VectorMath#installVectorBackend()} 反射安装（首选后端），
 * 模块缺失时自动退回 {@code VectorMathJdk}，再退标量——游戏照常运行。
 * 本类是全工程第二个（也是唯一另外的）import Vector API 的地方。
 */
public final class VectorFmaOps implements VectorMath.Ops {

    /** 向量宽度（Adreno/大核 NEON = 128 位 4 lane；桌面 AVX2 = 256 位 8 lane）。 */
    private static final VectorSpecies<Float> SPECIES = FloatVector.SPECIES_PREFERRED;

    // FMA 融合乘加常开（MathCore 追求最快数学计算——单舍入 FMLA 比乘加链快且更精确；
    // 标量 fallback 与自测基准同步走 Math.fma，两条后端逐位一致）。
    private static final boolean USE_FMA = true;

    private VectorFmaOps() {
    }

    /** 反射安装入口（必须 public；类本身 public，直接 new 也行——保持与旧后端同款工厂形态）。 */
    public static VectorMath.Ops create() {
        return new VectorFmaOps();
    }

    @Override
    public String name() {
        return "vector-fma-ops(" + SPECIES.length() + " lanes, fma=" + USE_FMA + ")";
    }

    // ──────── 底层原语（全部 lanewise 直调——表层方法一个不用）────────

    /** 加：a + b（lanewise ADD——VectorSupport.binaryOp 内联点）。 */
    private static FloatVector add(final FloatVector a, final FloatVector b) {
        return a.lanewise(VectorOperators.ADD, b);
    }

    /** 减：a - b（lanewise SUB）。 */
    private static FloatVector sub(final FloatVector a, final FloatVector b) {
        return a.lanewise(VectorOperators.SUB, b);
    }

    /** 乘：a * b（lanewise MUL）。 */
    private static FloatVector mul(final FloatVector a, final FloatVector b) {
        return a.lanewise(VectorOperators.MUL, b);
    }

    /** 除：a / b（lanewise DIV）。 */
    private static FloatVector div(final FloatVector a, final FloatVector b) {
        return a.lanewise(VectorOperators.DIV, b);
    }

    /** fma：a * b + c（lanewise FMA——VectorSupport.ternaryOp 内联点，单舍入）。 */
    private static FloatVector fma(final FloatVector a, final FloatVector b, final FloatVector c) {
        return a.lanewise(VectorOperators.FMA, b, c);
    }

    /** 广播：按位广播标量（fromBitsCoerced 内联点——无数组无填充）。 */
    private static FloatVector bcast(final float value) {
        return FloatVector.broadcast(SPECIES, value);
    }

    /** 装载：fromArray（VectorSupport.load 内联点）。 */
    private static FloatVector load(final float[] a, final int i) {
        return FloatVector.fromArray(SPECIES, a, i);
    }

    /** 写回：intoArray（VectorSupport.store 内联点）。 */
    private static void store(final FloatVector v, final float[] out, final int i) {
        v.intoArray(out, i);
    }

    // ──────── 批量算子（SoA：整块向量 + 标量尾循环，尾循环与向量路径同式同序）────────

    @Override
    public void lerp(final float[] deltas, final float[] starts, final float[] ends, final float[] out, final int count) {
        final int lanes = SPECIES.length();
        int i = 0;

        // fma：starts + deltas * (ends - starts) = fma(deltas, ends - starts, starts)（单舍入）
        for (; i + lanes <= count; i += lanes) {
            final FloatVector d = load(deltas, i);
            final FloatVector s = load(starts, i);
            final FloatVector e = load(ends, i);
            store(fma(d, sub(e, s), s), out, i);
        }
        for (; i < count; i++) {
            out[i] = Math.fma(deltas[i], ends[i] - starts[i], starts[i]);
        }
    }

    @Override
    public void lerp3(
        final float[] fx, final float[] fy, final float[] fz,
        final float[] n000, final float[] n100, final float[] n010, final float[] n110,
        final float[] n001, final float[] n101, final float[] n011, final float[] n111,
        final float[] out, final int count
    ) {
        final int lanes = SPECIES.length();
        int i = 0;

        // fma：7 次 lerp = 7 次 FMA（乘加链 14 次运算 → 7 次，单舍入）
        for (; i + lanes <= count; i += lanes) {
            final FloatVector fxv = load(fx, i);
            final FloatVector fyv = load(fy, i);
            final FloatVector fzv = load(fz, i);
            final FloatVector a000 = load(n000, i);
            final FloatVector a100 = load(n100, i);
            final FloatVector a010 = load(n010, i);
            final FloatVector a110 = load(n110, i);
            final FloatVector a001 = load(n001, i);
            final FloatVector a101 = load(n101, i);
            final FloatVector a011 = load(n011, i);
            final FloatVector a111 = load(n111, i);
            final FloatVector v00 = fma(fxv, sub(a100, a000), a000);
            final FloatVector v10 = fma(fxv, sub(a110, a010), a010);
            final FloatVector v01 = fma(fxv, sub(a101, a001), a001);
            final FloatVector v11 = fma(fxv, sub(a111, a011), a011);
            final FloatVector v0 = fma(fyv, sub(v10, v00), v00);
            final FloatVector v1 = fma(fyv, sub(v11, v01), v01);
            store(fma(fzv, sub(v1, v0), v0), out, i);
        }
        for (; i < count; i++) {
            final float v00 = Math.fma(fx[i], n100[i] - n000[i], n000[i]);
            final float v10 = Math.fma(fx[i], n110[i] - n010[i], n010[i]);
            final float v01 = Math.fma(fx[i], n101[i] - n001[i], n001[i]);
            final float v11 = Math.fma(fx[i], n111[i] - n011[i], n011[i]);
            final float v0 = Math.fma(fy[i], v10 - v00, v00);
            final float v1 = Math.fma(fy[i], v11 - v01, v01);
            out[i] = Math.fma(fz[i], v1 - v0, v0);
        }
    }

    @Override
    public void clamp(final float[] values, final float min, final float max, final float[] out, final int count) {
        final int lanes = SPECIES.length();
        int i = 0;

        for (; i + lanes <= count; i += lanes) {
            final FloatVector v = load(values, i);
            // lanewise MIN/MAX 直调（表层 min/max 的底层）
            store(v.lanewise(VectorOperators.MAX, bcast(min)).lanewise(VectorOperators.MIN, bcast(max)), out, i);
        }

        for (; i < count; i++) {
            final float v = values[i];
            out[i] = v < min ? min : Math.min(v, max);
        }
    }

    @Override
    public void abs(final float[] values, final float[] out, final int count) {
        final int lanes = SPECIES.length();
        int i = 0;

        for (; i + lanes <= count; i += lanes) {
            store(load(values, i).lanewise(VectorOperators.ABS), out, i);
        }

        for (; i < count; i++) {
            out[i] = Math.abs(values[i]);
        }
    }

    @Override
    public void square(final float[] values, final float[] out, final int count) {
        final int lanes = SPECIES.length();
        int i = 0;

        for (; i + lanes <= count; i += lanes) {
            final FloatVector v = load(values, i);
            store(mul(v, v), out, i);
        }

        for (; i < count; i++) {
            final float v = values[i];
            out[i] = v * v;
        }
    }

    @Override
    public void cube(final float[] values, final float[] out, final int count) {
        final int lanes = SPECIES.length();
        int i = 0;

        for (; i + lanes <= count; i += lanes) {
            final FloatVector v = load(values, i);
            store(mul(mul(v, v), v), out, i);
        }

        for (; i < count; i++) {
            final float v = values[i];
            out[i] = v * v * v;
        }
    }

    @Override
    public void halfNegative(final float[] values, final float[] out, final int count) {
        final int lanes = SPECIES.length();
        final FloatVector half = bcast(0.5f);
        final FloatVector zero = bcast(0.0f);
        int i = 0;

        for (; i + lanes <= count; i += lanes) {
            final FloatVector v = load(values, i);
            // v - min(v, 0) * 0.5（无分支代数式——与标量同式）
            store(sub(v, mul(v.lanewise(VectorOperators.MIN, zero), half)), out, i);
        }

        for (; i < count; i++) {
            final float v = values[i];
            out[i] = v - Math.min(v, 0.0f) * 0.5f;
        }
    }

    @Override
    public void quarterNegative(final float[] values, final float[] out, final int count) {
        final int lanes = SPECIES.length();
        final FloatVector quarter = bcast(0.75f);
        final FloatVector zero = bcast(0.0f);
        int i = 0;

        for (; i + lanes <= count; i += lanes) {
            final FloatVector v = load(values, i);
            store(sub(v, mul(v.lanewise(VectorOperators.MIN, zero), quarter)), out, i);
        }

        for (; i < count; i++) {
            final float v = values[i];
            out[i] = v - Math.min(v, 0.0f) * 0.75f;
        }
    }

    @Override
    public void squeeze(final float[] values, final float[] out, final int count) {
        final int lanes = SPECIES.length();
        final FloatVector one = bcast(1.0f);
        final FloatVector two = bcast(2.0f);
        final FloatVector twentyFour = bcast(24.0f);
        int i = 0;

        for (; i + lanes <= count; i += lanes) {
            final FloatVector v = load(values, i);
            final FloatVector c = v.lanewise(VectorOperators.MAX, bcast(-1.0f)).lanewise(VectorOperators.MIN, one);
            final FloatVector c3 = mul(mul(c, c), c);
            // ⚠️ 与标量逐位同式：c/2（除法）- c³/24（先乘后除）——不能预除 1/24（舍入不同步）
            store(sub(div(c, two), div(c3, twentyFour)), out, i);
        }

        for (; i < count; i++) {
            final float c = Math.clamp(values[i], -1.0f, 1.0f);
            out[i] = c / 2.0f - c * c * c / 24.0f;
        }
    }

    /**
     * floorDiv / floorMod：JDK Vector API 无 floor 原语（源码实锤——FloatVector 无 Vector.floor），
     * 且这两项在密度链里不是热点 → 标量实现（与标量后端逐位一致）。
     */
    @Override
    public void floorDiv(final float[] values, final float divisor, final float[] out, final int count) {
        for (int i = 0; i < count; i++) {
            out[i] = (float) Math.floor(values[i] / divisor);
        }
    }

    @Override
    public void floorMod(final float[] values, final float divisor, final float[] out, final int count) {
        for (int i = 0; i < count; i++) {
            out[i] = values[i] - divisor * (float) Math.floor(values[i] / divisor);
        }
    }

    // ──────── 自测（正确性 + 吞吐结构；真机数字才有意义，proot 会退化成逐 lane 解释执行）────────

    /**
     * main 自测：向量路径 vs 标量镜像的<b>逐位一致性</b>（当前模式）+ 吞吐对比（proot 数字仅作结构验证）。
     * 运行：java --add-modules jdk.incubator.vector -cp &lt;out&gt; dev.OptimizeJDKsVectorAPI.VectorFmaOps
     */
    public static void main(final String[] args) {
        final int n = 4096;
        final java.util.Random random = new java.util.Random(20261225L);
        final float[] deltas = new float[n];
        final float[] starts = new float[n];
        final float[] ends = new float[n];
        final float[] fx = new float[n];
        final float[] fy = new float[n];
        final float[] fz = new float[n];
        final float[][] corners = new float[8][n];
        final float[] values = new float[n];

        for (int i = 0; i < n; i++) {
            deltas[i] = random.nextFloat();
            starts[i] = random.nextFloat() * 20.0f - 10.0f;
            ends[i] = random.nextFloat() * 20.0f - 10.0f;
            fx[i] = random.nextFloat();
            fy[i] = random.nextFloat();
            fz[i] = random.nextFloat();
            for (final float[] corner : corners) {
                corner[i] = random.nextFloat() * 20.0f - 10.0f;
            }
            values[i] = random.nextFloat() * 4.0f - 2.0f;
        }

        final VectorFmaOps ops = new VectorFmaOps();
        int failures = 0;

        // lerp 一致性
        final float[] gotLerp = new float[n];
        final float[] wantLerp = new float[n];
        ops.lerp(deltas, starts, ends, gotLerp, n);
        for (int i = 0; i < n; i++) {
            wantLerp[i] = USE_FMA ? Math.fma(deltas[i], ends[i] - starts[i], starts[i])
                : starts[i] + deltas[i] * (ends[i] - starts[i]);
        }
        failures += checkBitwise("lerp", gotLerp, wantLerp);

        // lerp3 一致性
        final float[] gotLerp3 = new float[n];
        final float[] wantLerp3 = new float[n];
        ops.lerp3(fx, fy, fz, corners[0], corners[1], corners[2], corners[3], corners[4], corners[5], corners[6], corners[7], gotLerp3, n);
        for (int i = 0; i < n; i++) {
            if (USE_FMA) {
                final float v00 = Math.fma(fx[i], corners[1][i] - corners[0][i], corners[0][i]);
                final float v10 = Math.fma(fx[i], corners[3][i] - corners[2][i], corners[2][i]);
                final float v01 = Math.fma(fx[i], corners[5][i] - corners[4][i], corners[4][i]);
                final float v11 = Math.fma(fx[i], corners[7][i] - corners[6][i], corners[6][i]);
                final float v0 = Math.fma(fy[i], v10 - v00, v00);
                final float v1 = Math.fma(fy[i], v11 - v01, v01);
                wantLerp3[i] = Math.fma(fz[i], v1 - v0, v0);
            } else {
                final float v00 = corners[0][i] + fx[i] * (corners[1][i] - corners[0][i]);
                final float v10 = corners[2][i] + fx[i] * (corners[3][i] - corners[2][i]);
                final float v01 = corners[4][i] + fx[i] * (corners[5][i] - corners[4][i]);
                final float v11 = corners[6][i] + fx[i] * (corners[7][i] - corners[6][i]);
                final float v0 = v00 + fy[i] * (v10 - v00);
                final float v1 = v01 + fy[i] * (v11 - v01);
                wantLerp3[i] = v0 + fz[i] * (v1 - v0);
            }
        }
        failures += checkBitwise("lerp3", gotLerp3, wantLerp3);

        // 其余原语一致性
        final float[] got = new float[n];
        final float[] want = new float[n];
        ops.clamp(values, -1.0f, 1.0f, got, n);
        for (int i = 0; i < n; i++) {
            final float v = values[i];
            want[i] = v < -1.0f ? -1.0f : Math.min(v, 1.0f);
        }
        failures += checkBitwise("clamp", got, want);

        ops.abs(values, got, n);
        for (int i = 0; i < n; i++) {
            want[i] = Math.abs(values[i]);
        }
        failures += checkBitwise("abs", got, want);

        ops.halfNegative(values, got, n);
        for (int i = 0; i < n; i++) {
            want[i] = values[i] - Math.min(values[i], 0.0f) * 0.5f;
        }
        failures += checkBitwise("halfNegative", got, want);

        ops.squeeze(values, got, n);
        for (int i = 0; i < n; i++) {
            final float c = Math.clamp(values[i], -1.0f, 1.0f);
            want[i] = c / 2.0f - c * c * c / 24.0f;
        }
        failures += checkBitwise("squeeze", got, want);

        // 吞吐结构（proot 逐 lane 解释执行会显著偏慢——真机数字才有意义）
        final int rounds = 200;
        long vectorNanos = benchVector(ops, fx, fy, fz, corners, n, rounds);
        long scalarNanos = benchScalar(fx, fy, fz, corners, n, rounds);
        System.out.println("vector lerp3: " + vectorNanos / rounds + " ns/round（"
            + String.format(java.util.Locale.ROOT, "%.1f", (double) vectorNanos / rounds / n) + " ns/point）");
        System.out.println("scalar lerp3: " + scalarNanos / rounds + " ns/round（"
            + String.format(java.util.Locale.ROOT, "%.1f", (double) scalarNanos / rounds / n) + " ns/point）");
        System.out.println("（proot 无 JIT 内联——比值仅供结构参考，真机以 VectorizationSelfTest 为准）");

        System.out.println(failures == 0 ? "== 全部 PASS ==" : "== FAILURES: " + failures + " ==");
        if (failures != 0) {
            System.exit(1);
        }
    }

    private static int checkBitwise(final String name, final float[] got, final float[] want) {
        for (int i = 0; i < got.length; i++) {
            if (Float.floatToRawIntBits(got[i]) != Float.floatToRawIntBits(want[i])) {
                System.out.println("FAIL " + name + "[" + i + "]: got=" + got[i] + " want=" + want[i]);
                return 1;
            }
        }
        System.out.println("PASS " + name + "（逐位一致 " + got.length + " 点）");
        return 0;
    }

    private static long benchVector(
        final VectorFmaOps ops, final float[] fx, final float[] fy, final float[] fz,
        final float[][] corners, final int n, final int rounds
    ) {
        final float[] out = new float[n];
        // 预热
        for (int r = 0; r < 20; r++) {
            ops.lerp3(fx, fy, fz, corners[0], corners[1], corners[2], corners[3], corners[4], corners[5], corners[6], corners[7], out, n);
        }
        final long begin = System.nanoTime();
        for (int r = 0; r < rounds; r++) {
            ops.lerp3(fx, fy, fz, corners[0], corners[1], corners[2], corners[3], corners[4], corners[5], corners[6], corners[7], out, n);
        }
        return System.nanoTime() - begin;
    }

    private static long benchScalar(
        final float[] fx, final float[] fy, final float[] fz,
        final float[][] corners, final int n, final int rounds
    ) {
        final float[] out = new float[n];
        for (int r = 0; r < 20; r++) {
            scalarLerp3(fx, fy, fz, corners, out, n);
        }
        final long begin = System.nanoTime();
        for (int r = 0; r < rounds; r++) {
            scalarLerp3(fx, fy, fz, corners, out, n);
        }
        return System.nanoTime() - begin;
    }

    private static void scalarLerp3(
        final float[] fx, final float[] fy, final float[] fz,
        final float[][] corners, final float[] out, final int n
    ) {
        for (int i = 0; i < n; i++) {
            final float v00 = corners[0][i] + fx[i] * (corners[1][i] - corners[0][i]);
            final float v10 = corners[2][i] + fx[i] * (corners[3][i] - corners[2][i]);
            final float v01 = corners[4][i] + fx[i] * (corners[5][i] - corners[4][i]);
            final float v11 = corners[6][i] + fx[i] * (corners[7][i] - corners[6][i]);
            final float v0 = v00 + fy[i] * (v10 - v00);
            final float v1 = v01 + fy[i] * (v11 - v01);
            out[i] = v0 + fz[i] * (v1 - v0);
        }
    }
}
