package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise;

import dev.ARMv7.ARMv7_MathHelper;
import dev.X86.X86_MathHelper;
import dev.X86_64.X86_64MathHelper;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockWrap;

/**
 * 🔧 BedrockNoiseMath —— MCBedrockGenPipeline 噪声层的「模拟架构逐位一致计算」开关与算术封装。
 *
 * <p>模式 {@link #architectureMode}（由 {@code WorldMainSettingScreen.FarLandsConfigData.useDArchitectureMathCalculate}
 * 经 {@code MCBedrockGenPipeline.syncConfig} 同步，静态 volatile——bedrockgen 保持纯 Java 无 MC 依赖）：
 * <ul>
 *   <li>{@link #ARCH_JAVA}（ARMv8 (Java)）：走原 Java 语义（{@code a + b}、{@code (int) v}、
 *       {@code Math.floor} 等，逐位不变）——ARMv8/AArch64 的 Java 语义与标量指令一一对应；</li>
 *   <li>{@link #ARCH_ARMV7}：全部委托 {@link ARMv7_MathHelper} 的 ARMv7 路径与链条——
 *       float/double 走 VFP（FADD/FSUB/FMUL/FDIV/DPOW/FFLOOR/DFLOOR/FMOD），
 *       转换走 VCVT/FTOSIZ（饱和 + NaN→0），int 走 ADDS/SUBS/MULS（NZCV 路径），
 *       long 走 ADDS64/SUBS64/MUL64（ADDS→ADC 进位链、UMULL→MLA 乘法链）；</li>
 *   <li>{@link #ARCH_X86}：委托 {@link X86_MathHelper} 的 x86-64 路径与链条——
 *       float/double 走 SSE（ADDSS/DIVSS 等，MXCSR 掩码响应），转换走 CVTT（截断 + 不定值 0x80000000），
 *       int/long 走 ADD32/ADD64 等全标志路径；除零语义（#DE 建模，算术上仍回绕）；</li>
 *   <li>{@link #ARCH_X86_64}：委托 {@link X86_64MathHelper}（同 x86-64 路径 + 8/16 位宽度 +
 *       canonical 地址检查；噪声层标量算术与 x86 相同）。</li>
 * </ul>
 *
 * <p>⚠ 值语义等价性：Java 的 int/long 回绕、float 的 IEEE 754 单精度与 ARMv7/x86 硬件逐位一致——
 * 各架构模式的算术结果与 Java 相同；差异只出现在「溢出路径」（标志位）与「转换截断/饱和/不定值」
 * 语义上（f2i/satCast 等转换入口）。
 */
public final class BedrockNoiseMath {

    private BedrockNoiseMath() {
    }

    /** 模拟架构模式：Java（默认）。 */
    public static final String ARCH_JAVA = "ARMv8 (Java)";
    /** 模拟架构模式：ARMv7。 */
    public static final String ARCH_ARMV7 = "ARMv7";
    /** 模拟架构模式：X86。 */
    public static final String ARCH_X86 = "X86";
    /** 模拟架构模式：X86_64。 */
    public static final String ARCH_X86_64 = "X86_64";

    /**
     * 当前模拟架构模式（由 MCBedrockGenPipeline.syncConfig 从 config.useDArchitectureMathCalculate 同步）。
     * 兼容旧字段：{@link #useARMv7} 为 true 时等价于 ARCH_ARMV7。
     */
    public static volatile String architectureMode = ARCH_JAVA;

    /** 兼容旧开关（true = 强制 ARMv7；syncConfig 会把两者合并成 architectureMode）。 */
    public static volatile boolean useARMv7 = false;

    private static boolean is(final String mode) {
        // 🔧 用 equals 不用 ==：architectureMode 来自 farlands_config.json（Gson 反序列化是新 String 实例，
        //    非 intern）→ == 永远 false → 重启后 X86/X86_64 模式静默回落 Java。
        if (useARMv7) {
            return ARCH_ARMV7.equals(mode);
        }
        return mode.equals(architectureMode);
    }

    public static boolean isARMv7() {
        return is(ARCH_ARMV7);
    }

    public static boolean isX86() {
        return is(ARCH_X86);
    }

    public static boolean isX8664() {
        return is(ARCH_X86_64);
    }

    public static boolean isJava() {
        return !isARMv7() && !isX86() && !isX8664();
    }

    // ═══════════ float 域（VFP 单精度 / SSE ADDSS 等） ═══════════

    public static float add(final float a, final float b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.FADD(a, b);
        }
        if (isX86()) {
            return X86_MathHelper.ADDSS(a, b, X86_MathHelper.MXCSR_DEFAULT).value();
        }
        if (isX8664()) {
            return X86_64MathHelper.ADDSS(a, b, X86_64MathHelper.MXCSR_DEFAULT).value();
        }
        return a + b;
    }

    public static float sub(final float a, final float b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.FSUB(a, b);
        }
        if (isX86()) {
            return X86_MathHelper.SUBSS(a, b, X86_MathHelper.MXCSR_DEFAULT).value();
        }
        if (isX8664()) {
            return X86_64MathHelper.SUBSS(a, b, X86_64MathHelper.MXCSR_DEFAULT).value();
        }
        return a - b;
    }

    public static float mul(final float a, final float b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.FMUL(a, b);
        }
        if (isX86()) {
            return X86_MathHelper.MULSS(a, b, X86_MathHelper.MXCSR_DEFAULT).value();
        }
        if (isX8664()) {
            return X86_64MathHelper.MULSS(a, b, X86_64MathHelper.MXCSR_DEFAULT).value();
        }
        return a * b;
    }

    public static float div(final float a, final float b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.FDIV(a, b);
        }
        if (isX86()) {
            return X86_MathHelper.DIVSS(a, b, X86_MathHelper.MXCSR_DEFAULT).value();
        }
        if (isX8664()) {
            return X86_64MathHelper.DIVSS(a, b, X86_64MathHelper.MXCSR_DEFAULT).value();
        }
        return a / b;
    }

    public static float rem(final float a, final float b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.FMOD(a, b);
        }
        return a % b;
    }

    public static float floor(final float v) {
        if (isARMv7()) {
            return ARMv7_MathHelper.FFLOOR(v);
        }
        return (float) Math.floor(v);
    }

    public static float sqrt(final float v) {
        if (isARMv7()) {
            return ARMv7_MathHelper.FSQRT(v);
        }
        if (isX86()) {
            return X86_MathHelper.SQRTSS(v, X86_MathHelper.MXCSR_DEFAULT).value();
        }
        if (isX8664()) {
            return X86_64MathHelper.SQRTSS(v, X86_64MathHelper.MXCSR_DEFAULT).value();
        }
        return (float) Math.sqrt(v);
    }

    public static float fabs(final float v) {
        if (isARMv7()) {
            return ARMv7_MathHelper.FABS(v);
        }
        return Math.abs(v);
    }

    // ═══════════ double 域（VFP 双精度 / SSE ADDSD 等） ═══════════

    public static double dadd(final double a, final double b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.DADD(a, b);
        }
        if (isX86()) {
            return X86_MathHelper.ADDSD(a, b, X86_MathHelper.MXCSR_DEFAULT).value();
        }
        if (isX8664()) {
            return X86_64MathHelper.ADDSD(a, b, X86_64MathHelper.MXCSR_DEFAULT).value();
        }
        return a + b;
    }

    public static double dsub(final double a, final double b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.DSUB(a, b);
        }
        if (isX86()) {
            return X86_MathHelper.SUBSD(a, b, X86_MathHelper.MXCSR_DEFAULT).value();
        }
        if (isX8664()) {
            return X86_64MathHelper.SUBSD(a, b, X86_64MathHelper.MXCSR_DEFAULT).value();
        }
        return a - b;
    }

    public static double dmul(final double a, final double b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.DMUL(a, b);
        }
        if (isX86()) {
            return X86_MathHelper.MULSD(a, b, X86_MathHelper.MXCSR_DEFAULT).value();
        }
        if (isX8664()) {
            return X86_64MathHelper.MULSD(a, b, X86_64MathHelper.MXCSR_DEFAULT).value();
        }
        return a * b;
    }

    public static double ddiv(final double a, final double b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.DDIV(a, b);
        }
        if (isX86()) {
            return X86_MathHelper.DIVSD(a, b, X86_MathHelper.MXCSR_DEFAULT).value();
        }
        if (isX8664()) {
            return X86_64MathHelper.DIVSD(a, b, X86_64MathHelper.MXCSR_DEFAULT).value();
        }
        return a / b;
    }

    public static double dpow(final double a, final double b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.DPOW(a, b);
        }
        return Math.pow(a, b);
    }

    public static double dsqrt(final double v) {
        if (isARMv7()) {
            return ARMv7_MathHelper.DSQRT(v);
        }
        if (isX86()) {
            return X86_MathHelper.SQRTSD(v, X86_MathHelper.MXCSR_DEFAULT).value();
        }
        if (isX8664()) {
            return X86_64MathHelper.SQRTSD(v, X86_64MathHelper.MXCSR_DEFAULT).value();
        }
        return Math.sqrt(v);
    }

    /** double abs（ARMv7 VABS 清符号位）。 */
    public static double dabs(final double v) {
        if (isARMv7()) {
            return Double.longBitsToDouble(Double.doubleToRawLongBits(v) & 0x7FFFFFFFFFFFFFFFL);
        }
        return Math.abs(v);
    }

    public static double dfloor(final double v) {
        if (isARMv7()) {
            return ARMv7_MathHelper.DFLOOR(v);
        }
        return Math.floor(v);
    }

    // ═══════════ 类型转换（VCVT / FTOSIZ vs CVTT 截断 + 不定值） ═══════════

    /** double → float（VCVT.F32.F64 / CVTSD2SS 按 MXCSR.RC）。 */
    public static float d2f(final double v) {
        if (isARMv7()) {
            return ARMv7_MathHelper.D2F(v);
        }
        if (isX86()) {
            return X86_MathHelper.CVTSD2SS(v, X86_MathHelper.MXCSR_DEFAULT).value();
        }
        if (isX8664()) {
            return X86_64MathHelper.CVTSD2SS(v, X86_64MathHelper.MXCSR_DEFAULT).value();
        }
        return (float) v;
    }

    /** float → double（精确扩展）。 */
    public static double f2d(final float v) {
        if (isARMv7()) {
            return ARMv7_MathHelper.F2D(v);
        }
        return (double) v;
    }

    /** int → float（VCVT.F32.S32）。 */
    public static float i2f(final int v) {
        if (isARMv7()) {
            return ARMv7_MathHelper.VCVT_F32_S32(v);
        }
        return (float) v;
    }

    /** long → float（ARMv7 走运行时库，RN-even）。 */
    public static float l2f(final long v) {
        if (isARMv7()) {
            return ARMv7_MathHelper.L2F(v);
        }
        return (float) v;
    }

    /**
     * float → int：ARMv7 FTOSIZ（向零截断 + 饱和 + NaN→0）vs x86 CVTTSS2SI（向零截断 +
     * 超范围/NaN → 不定值 0x80000000）。
     */
    public static int f2i(final float v) {
        if (isARMv7()) {
            return ARMv7_MathHelper.FTOSIZ(v);
        }
        if (isX86()) {
            return X86_MathHelper.CVTTSS2SI32(v, X86_MathHelper.MXCSR_DEFAULT).value();
        }
        if (isX8664()) {
            return X86_64MathHelper.CVTTSS2SI32(v, X86_64MathHelper.MXCSR_DEFAULT).value();
        }
        return (int) v;
    }

    /** float → int 饱和转换（等价 BedrockWrap.satCast；ARMv7 走 FTOSIZ）。 */
    public static int satCast(final float v) {
        if (isARMv7()) {
            return ARMv7_MathHelper.FTOSIZ(v);
        }
        return BedrockWrap.satCast(v);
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
        if (isARMv7()) {
            return ARMv7_MathHelper.L2D(v);
        }
        return (double) v;
    }

    /** 余数用 floor 值：restoreMCBEFarlands 开启时用 satCast 版（cave_floor 等价），否则原 float floor。 */
    public static float remainderFloor(final float floor) {
        return BedrockWrap.restoreMCBEFarlands ? (float) satCast(floor) : floor;
    }

    // ═══════════ int 域（ADDS/SUBS/MULS vs ADD32 全标志路径） ═══════════

    public static int iadd(final int a, final int b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.ADDS(a, b, 0).value();
        }
        return a + b;
    }

    public static int isub(final int a, final int b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.SUBS(a, b, 0).value();
        }
        return a - b;
    }

    public static int imul(final int a, final int b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.MULS(a, b, 0).value();
        }
        return a * b;
    }

    // ═══════════ long 域（ADDS→ADC 进位链 / UMULL→MLA 乘法链 vs ADD64 全标志路径） ═══════════

    public static long ladd(final long a, final long b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.ADDS64(a, b, 0).value();
        }
        return a + b;
    }

    public static long lsub(final long a, final long b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.SUBS64(a, b, 0).value();
        }
        return a - b;
    }

    public static long lmul(final long a, final long b) {
        if (isARMv7()) {
            return ARMv7_MathHelper.MUL64(a, b);
        }
        return a * b;
    }

    /** long 左移（移位量 < 64；ARMv7 LSL 与 Java 同值）。 */
    public static long lshl(final long a, final int n) {
        return a << n;
    }
}
