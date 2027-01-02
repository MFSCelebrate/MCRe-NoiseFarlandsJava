package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise;

import dev.ARMv7.ARMv7_MathHelper;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockWrap;

/**
 * 🔧 BedrockNoiseMath —— MCBedrockGenPipeline 噪声层的「ARMv7 逐位一致计算」开关与算术封装。
 *
 * <p>开关 {@link #useARMv7}（由 {@code WorldMainSettingScreen.FarLandsConfigData.useARMv7MathCalculate}
 * 经 {@code MCBedrockGenPipeline.syncConfig} 同步，静态 volatile——bedrockgen 保持纯 Java 无 MC 依赖）：
 * <ul>
 *   <li>关闭：走原 Java 语义（{@code a + b}、{@code (int) v}、{@code Math.floor} 等，逐位不变）；</li>
 *   <li>开启：全部委托 {@link ARMv7_MathHelper} 的 ARMv7 路径与链条——
 *       float/double 走 VFP（FADD/FSUB/FMUL/FDIV/DPOW/FFLOOR/DFLOOR/FMOD），
 *       转换走 VCVT/FTOSIZ（饱和 + NaN→0），int 走 ADDS/SUBS/MULS（NZCV 路径），
 *       long 走 ADDS64/SUBS64/MUL64（ADDS→ADC 进位链、UMULL→MLA 乘法链）。</li>
 * </ul>
 *
 * <p>⚠ 所有运算方法都是「值语义等价」的：Java 的 int/long 回绕、float 的 IEEE 754 单精度、
 * 浮点→整数饱和（NaN→0）与 ARMv7 硬件逐位一致——开启开关走的是同一结果的不同（ARMv7）计算路径。
 */
public final class BedrockNoiseMath {

    private BedrockNoiseMath() {
    }

    /** 是否启用 ARMv7 逐位一致计算（MCBedrockGenPipeline.syncConfig 同步）。 */
    public static volatile boolean useARMv7 = false;

    // ═══════════ float 域（VFP 单精度） ═══════════

    public static float add(final float a, final float b) {
        return useARMv7 ? ARMv7_MathHelper.FADD(a, b) : a + b;
    }

    public static float sub(final float a, final float b) {
        return useARMv7 ? ARMv7_MathHelper.FSUB(a, b) : a - b;
    }

    public static float mul(final float a, final float b) {
        return useARMv7 ? ARMv7_MathHelper.FMUL(a, b) : a * b;
    }

    public static float div(final float a, final float b) {
        return useARMv7 ? ARMv7_MathHelper.FDIV(a, b) : a / b;
    }

    public static float rem(final float a, final float b) {
        return useARMv7 ? ARMv7_MathHelper.FMOD(a, b) : a % b;
    }

    public static float floor(final float v) {
        return useARMv7 ? ARMv7_MathHelper.FFLOOR(v) : (float) Math.floor(v);
    }

    public static float sqrt(final float v) {
        return useARMv7 ? ARMv7_MathHelper.FSQRT(v) : (float) Math.sqrt(v);
    }

    public static float fabs(final float v) {
        return useARMv7 ? ARMv7_MathHelper.FABS(v) : Math.abs(v);
    }

    // ═══════════ double 域（VFP 双精度） ═══════════

    public static double dadd(final double a, final double b) {
        return useARMv7 ? ARMv7_MathHelper.DADD(a, b) : a + b;
    }

    public static double dsub(final double a, final double b) {
        return useARMv7 ? ARMv7_MathHelper.DSUB(a, b) : a - b;
    }

    public static double dmul(final double a, final double b) {
        return useARMv7 ? ARMv7_MathHelper.DMUL(a, b) : a * b;
    }

    public static double ddiv(final double a, final double b) {
        return useARMv7 ? ARMv7_MathHelper.DDIV(a, b) : a / b;
    }

    public static double dpow(final double a, final double b) {
        return useARMv7 ? ARMv7_MathHelper.DPOW(a, b) : Math.pow(a, b);
    }

    public static double dsqrt(final double v) {
        return useARMv7 ? ARMv7_MathHelper.DSQRT(v) : Math.sqrt(v);
    }

    /** double abs（ARMv7 VABS 清符号位）。 */
    public static double dabs(final double v) {
        return useARMv7
                ? Double.longBitsToDouble(Double.doubleToRawLongBits(v) & 0x7FFFFFFFFFFFFFFFL)
                : Math.abs(v);
    }

    public static double dfloor(final double v) {
        return useARMv7 ? ARMv7_MathHelper.DFLOOR(v) : Math.floor(v);
    }

    // ═══════════ 类型转换（VCVT / FTOSIZ） ═══════════

    /** double → float（VCVT.F32.F64）。 */
    public static float d2f(final double v) {
        return useARMv7 ? ARMv7_MathHelper.D2F(v) : (float) v;
    }

    /** float → double（精确扩展）。 */
    public static double f2d(final float v) {
        return useARMv7 ? ARMv7_MathHelper.F2D(v) : (double) v;
    }

    /** int → float（VCVT.F32.S32）。 */
    public static float i2f(final int v) {
        return useARMv7 ? ARMv7_MathHelper.VCVT_F32_S32(v) : (float) v;
    }

    /** long → float（ARMv7 走运行时库，RN-even）。 */
    public static float l2f(final long v) {
        return useARMv7 ? ARMv7_MathHelper.L2F(v) : (float) v;
    }

    /** float → int（FTOSIZ：向零截断 + 饱和 + NaN→0）。 */
    public static int f2i(final float v) {
        return useARMv7 ? ARMv7_MathHelper.FTOSIZ(v) : (int) v;
    }

    /** float → int 饱和转换（等价 BedrockWrap.satCast；开启走 ARMv7 FTOSIZ）。 */
    public static int satCast(final float v) {
        return useARMv7 ? ARMv7_MathHelper.FTOSIZ(v) : BedrockWrap.satCast(v);
    }

    /** int → long（符号扩展）。 */
    public static long i2l(final int v) {
        return (long) v;
    }

    /** int → double（精确）。 */
    public static double i2d(final int v) {
        return (double) v;
    }

    /** long → double（ARMv7 L2D）。 */
    public static double l2d(final long v) {
        return useARMv7 ? ARMv7_MathHelper.L2D(v) : (double) v;
    }

    /** 余数用 floor 值：restoreMCBEFarlands 开启时用 satCast 版（cave_floor 等价），否则原 float floor。 */
    public static float remainderFloor(final float floor) {
        return BedrockWrap.restoreMCBEFarlands ? (float) satCast(floor) : floor;
    }

    // ═══════════ int 域（ADDS/SUBS/MULS 溢出路径） ═══════════

    public static int iadd(final int a, final int b) {
        return useARMv7 ? ARMv7_MathHelper.ADDS(a, b, 0).value() : a + b;
    }

    public static int isub(final int a, final int b) {
        return useARMv7 ? ARMv7_MathHelper.SUBS(a, b, 0).value() : a - b;
    }

    public static int imul(final int a, final int b) {
        return useARMv7 ? ARMv7_MathHelper.MULS(a, b, 0).value() : a * b;
    }

    // ═══════════ long 域（ADDS→ADC 进位链 / UMULL→MLA 乘法链） ═══════════

    public static long ladd(final long a, final long b) {
        return useARMv7 ? ARMv7_MathHelper.ADDS64(a, b, 0).value() : a + b;
    }

    public static long lsub(final long a, final long b) {
        return useARMv7 ? ARMv7_MathHelper.SUBS64(a, b, 0).value() : a - b;
    }

    public static long lmul(final long a, final long b) {
        return useARMv7 ? ARMv7_MathHelper.MUL64(a, b) : a * b;
    }

    /** long 左移（移位量 < 64；ARMv7 LSL 与 Java 同值）。 */
    public static long lshl(final long a, final int n) {
        return a << n;
    }
}
