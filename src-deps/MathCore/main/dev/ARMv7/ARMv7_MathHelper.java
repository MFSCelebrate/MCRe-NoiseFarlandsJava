package dev.ARMv7;

/**
 * ARMv7_MathHelper —— ARMv7（AArch32）数学运算的 Java 还原：全部走 ARMv7 的溢出路径与链条。
 *
 * <p>「路径」= 溢出在哪条指令路径上产生（NZCV 标志怎么算、C 进位怎么出、V 怎么判）；
 * 「链条」= 溢出怎么沿链条传播（ADDS→ADC 多字进位链、UMULL→MLA 乘法链、
 * Q 标志 sticky 累积链、GE 位→SEL 选择链、条件码→条件执行链）。
 *
 * <p>语义来源：ARM Architecture Reference Manual（ARMv7-A/R）伪代码：
 * <ul>
 *   <li>{@code AddWithCarry(x, y, carry_in)}：unsigned_sum / signed_sum 双算，carry = unsigned 溢出、overflow = signed 溢出；</li>
 *   <li>{@code Shift_C(value, type, amount, carry_in)}：移位量 0 时 C 不变；LSL/LSR/ASR/ROR 的 32 边界行为；</li>
 *   <li>乘法：MUL/MLA/MLS 只留低 32 位且 MULS 只更新 N/Z（**不设 C/V**）；64 位结果靠 UMULL/SMULL（S 版设 N/Z=bit63）；
 *       溢出检测链 = UMULL 高位!=0 / SMULL 高位!=(低位 ASR 31)；</li>
 *   <li>除法：SDIV/UDIV 除零返回 0、INT_MIN/-1 返回 INT_MIN、向零截断、**不设任何标志**（ARMv7-A profile 不 trap）；</li>
 *   <li>饱和：QADD/QSUB/QDADD/QDSUB/SSAT/USAT 饱和到极值并置 **Q 标志（sticky，只置不清，不影响 NZCV）**；
 *       并行饱和（QADD8/16 等）**不置 Q**；并行加减（SADD8 等）设 GE[3:0]；</li>
 *   <li>VFP：浮点→整数为饱和语义（NaN→0、超界饱和到极值）；整数→浮点为 round-to-nearest-even。</li>
 * </ul>
 *
 * <p>范围：ARMv7-A 核心整数指令集（数据处理/移位/乘/除/位操作/条件码/饱和/DSP 扩展/并行 SIMD 整数部分）
 * + VFP 浮点转换与比较；NEON（Advanced SIMD，可选扩展）向量运算未含。
 *
 * <p>命名约定：方法名 = ARM 指令助记符（全大写）。带 S 后缀的指令返回 {@link Result32}/{@link Result64}（值 + 新 APSR）；
 * 不带 S 的返回裸值（不改标志）。flags 参数 = 进入指令前的 APSR（int 位掩码，位布局见 FLAG_*）。
 *
 * <p>⚠ 与 Java 语义的关系：Java 的 int/long 溢出是 JLS 规定的模 2^n 回绕（与平台无关）；
 * 本类不改变 Java 语义，只是把 ARMv7 硬件实际走过的「路径与链条」（进位/标志/饱和/Q/GE）显式还原出来，
 * 供 256bit/宽化数学库在 32 位 ARM 上做「逐指令级」对照与验证（例如：Java 的 long 加法在 ARMv7 上就是
 * ADDS 低位 + ADC 高位链；Java 的 long 乘法就是 UMULL + MLA 链）。
 */
public final class ARMv7_MathHelper {

    private ARMv7_MathHelper() {
    }

    // ══════════════════════════════════════════════════════════════════
    // 一、APSR 标志位（ARMv7 ARM：N=31 Z=30 C=29 V=28 Q=27 GE=19:16）
    // ══════════════════════════════════════════════════════════════════

    /** Negative：结果 bit31。 */
    public static final int FLAG_N = 1 << 31;
    /** Zero：结果全 0。 */
    public static final int FLAG_Z = 1 << 30;
    /** Carry：无符号进位（加法进位出 / 减法无借位）。 */
    public static final int FLAG_C = 1 << 29;
    /** Overflow：有符号溢出（bit30 进位 XOR bit31 进位）。 */
    public static final int FLAG_V = 1 << 28;
    /** Q：sticky 饱和/溢出标志（只置不清，MSR 才能清）。 */
    public static final int FLAG_Q = 1 << 27;
    /** GE[3:0]：并行 SIMD 的「大于等于」位（bit19..16）。 */
    public static final int GE_MASK = 0xF << 16;

    /** 条件码（ARMv7 cond 字段 0..15）。 */
    public static final int COND_EQ = 0;
    public static final int COND_NE = 1;
    public static final int COND_CS = 2; // HS
    public static final int COND_CC = 3; // LO
    public static final int COND_MI = 4;
    public static final int COND_PL = 5;
    public static final int COND_VS = 6;
    public static final int COND_VC = 7;
    public static final int COND_HI = 8;
    public static final int COND_LS = 9;
    public static final int COND_GE = 10;
    public static final int COND_LT = 11;
    public static final int COND_GT = 12;
    public static final int COND_LE = 13;
    public static final int COND_AL = 14;
    /** ARM 状态 cond=1111（NV）：永不成立。 */
    public static final int COND_NV = 15;

    // ══════════════════════════════════════════════════════════════════
    // 二、结果载体
    // ══════════════════════════════════════════════════════════════════

    /** 32 位结果 + APSR（带 S 指令的返回）。 */
    public record Result32(int value, int flags) {
        public boolean n() { return (flags & FLAG_N) != 0; }
        public boolean z() { return (flags & FLAG_Z) != 0; }
        public boolean c() { return (flags & FLAG_C) != 0; }
        public boolean v() { return (flags & FLAG_V) != 0; }
        public boolean q() { return (flags & FLAG_Q) != 0; }
    }

    /** 64 位结果（寄存器对 RdLo:RdHi）+ APSR。 */
    public record Result64(long value, int flags) {
        public boolean n() { return (flags & FLAG_N) != 0; }
        public boolean z() { return (flags & FLAG_Z) != 0; }
        public boolean c() { return (flags & FLAG_C) != 0; }
        public boolean v() { return (flags & FLAG_V) != 0; }
        public boolean q() { return (flags & FLAG_Q) != 0; }
    }

    /** 移位结果（值 + 移出的最后一位）。 */
    public record ShiftResult(int value, boolean carryOut) {
    }

    /** AddWithCarry 结果（值 + 进位出 + 有符号溢出）。 */
    public record AddWithCarryResult(int value, boolean carryOut, boolean overflow) {
    }

    // ══════════════════════════════════════════════════════════════════
    // 三、标志访问器与条件码（条件执行链）
    // ══════════════════════════════════════════════════════════════════

    public static boolean n(final int flags) { return (flags & FLAG_N) != 0; }
    public static boolean z(final int flags) { return (flags & FLAG_Z) != 0; }
    public static boolean c(final int flags) { return (flags & FLAG_C) != 0; }
    public static boolean v(final int flags) { return (flags & FLAG_V) != 0; }
    public static boolean q(final int flags) { return (flags & FLAG_Q) != 0; }
    /** GE 位（index 0..3）。 */
    public static boolean ge(final int flags, final int index) { return ((flags >>> (16 + index)) & 1) != 0; }

    /** 清 Q（ARM：只能 MSR 清，任何饱和/乘法指令都不会清 Q）。 */
    public static int clearQ(final int flags) { return flags & ~FLAG_Q; }

    /** 清 GE。 */
    public static int clearGE(final int flags) { return flags & ~GE_MASK; }

    /**
     * ConditionHolds（ARM ARM 伪代码）：按条件码与 APSR 判定条件是否成立。
     * 条件链：EQ/NE 读 Z；CS/CC 读 C；MI/PL 读 N；VS/VC 读 V；
     * HI/LS 读 C+Z；GE/LT 读 N^V；GT/LE 读 Z+(N^V)。
     */
    public static boolean conditionHolds(final int cond, final int flags) {
        final boolean N = n(flags);
        final boolean Z = z(flags);
        final boolean C = c(flags);
        final boolean V = v(flags);
        return switch (cond & 15) {
            case COND_EQ -> Z;
            case COND_NE -> !Z;
            case COND_CS -> C;
            case COND_CC -> !C;
            case COND_MI -> N;
            case COND_PL -> !N;
            case COND_VS -> V;
            case COND_VC -> !V;
            case COND_HI -> C && !Z;
            case COND_LS -> !C || Z;
            case COND_GE -> N == V;
            case COND_LT -> N != V;
            case COND_GT -> !Z && (N == V);
            case COND_LE -> Z || (N != V);
            case COND_AL -> true;
            default -> false; // COND_NV：ARM 状态永不成立
        };
    }

    // ══════════════════════════════════════════════════════════════════
    // 四、AddWithCarry 核心（ARM ARM 伪代码逐行）
    // ══════════════════════════════════════════════════════════════════

    /**
     * AddWithCarry(x, y, carry_in)：
     * <pre>
     * unsigned_sum = UInt(x) + UInt(y) + UInt(carry_in)
     * signed_sum   = SInt(x) + SInt(y) + UInt(carry_in)
     * result       = unsigned_sum&lt;31:0&gt;
     * carry_out    = UInt(result) != unsigned_sum
     * overflow     = SInt(result) != signed_sum
     * </pre>
     * 这里是 ARMv7 一切加减/比较/多字进位链的「路径原点」。
     */
    public static AddWithCarryResult AddWithCarry(final int x, final int y, final boolean carryIn) {
        final long unsignedSum = (x & 0xFFFFFFFFL) + (y & 0xFFFFFFFFL) + (carryIn ? 1L : 0L);
        final long signedSum = (long) x + (long) y + (carryIn ? 1L : 0L);
        final int result = (int) unsignedSum;
        final boolean carryOut = (unsignedSum >>> 32) != 0L;
        final boolean overflow = ((long) result) != signedSum;
        return new AddWithCarryResult(result, carryOut, overflow);
    }

    // ══════════════════════════════════════════════════════════════════
    // 五、加减指令族（ADD/ADC/SUB/SBC/RSB/RSC/CMP/CMN）
    // ══════════════════════════════════════════════════════════════════

    /** ADD：无标志，32 位回绕。 */
    public static int ADD(final int a, final int b) { return a + b; }

    /** ADDS：N/Z/C/V 全更新。 */
    public static Result32 ADDS(final int a, final int b, final int flags) {
        final AddWithCarryResult aw = AddWithCarry(a, b, false);
        return new Result32(aw.value, withNZCV(flags, aw.value, aw.carryOut, aw.overflow));
    }

    /** ADDS（flags 初值 0）。 */
    public static Result32 ADDS(final int a, final int b) { return ADDS(a, b, 0); }

    /** ADC：带进位加，无标志。 */
    public static int ADC(final int a, final int b, final boolean carryIn) {
        return AddWithCarry(a, b, carryIn).value;
    }

    /** ADCS：带进位加，N/Z/C/V 全更新（多字进位链的第二环）。 */
    public static Result32 ADCS(final int a, final int b, final int flags) {
        final AddWithCarryResult aw = AddWithCarry(a, b, c(flags));
        return new Result32(aw.value, withNZCV(flags, aw.value, aw.carryOut, aw.overflow));
    }

    /** SUB：无标志。 */
    public static int SUB(final int a, final int b) { return a - b; }

    /** SUBS：x − y = AddWithCarry(x, NOT(y), 1)；减法 C=0 表示借位。 */
    public static Result32 SUBS(final int a, final int b, final int flags) {
        final AddWithCarryResult aw = AddWithCarry(a, ~b, true);
        return new Result32(aw.value, withNZCV(flags, aw.value, aw.carryOut, aw.overflow));
    }

    /** SUBS（flags 初值 0）。 */
    public static Result32 SUBS(final int a, final int b) { return SUBS(a, b, 0); }

    /** SBC：带借位减，无标志（借位 = C 为 0）。 */
    public static int SBC(final int a, final int b, final boolean carryIn) {
        return AddWithCarry(a, ~b, carryIn).value;
    }

    /** SBCS：带借位减，N/Z/C/V 全更新（多字减法链的第二环）。 */
    public static Result32 SBCS(final int a, final int b, final int flags) {
        final AddWithCarryResult aw = AddWithCarry(a, ~b, c(flags));
        return new Result32(aw.value, withNZCV(flags, aw.value, aw.carryOut, aw.overflow));
    }

    /** RSB：y − x（反向减），无标志。 */
    public static int RSB(final int a, final int b) { return b - a; }

    /** RSBS：AddWithCarry(NOT(x), y, 1)。 */
    public static Result32 RSBS(final int a, final int b, final int flags) {
        final AddWithCarryResult aw = AddWithCarry(~a, b, true);
        return new Result32(aw.value, withNZCV(flags, aw.value, aw.carryOut, aw.overflow));
    }

    /** RSC：带借位反向减，无标志。 */
    public static int RSC(final int a, final int b, final boolean carryIn) {
        return AddWithCarry(~a, b, carryIn).value;
    }

    /** RSCS：带借位反向减，N/Z/C/V 全更新。 */
    public static Result32 RSCS(final int a, final int b, final int flags) {
        final AddWithCarryResult aw = AddWithCarry(~a, b, c(flags));
        return new Result32(aw.value, withNZCV(flags, aw.value, aw.carryOut, aw.overflow));
    }

    /** CMP：等于 SUBS（结果丢弃，只留标志）。 */
    public static Result32 CMP(final int a, final int b, final int flags) { return SUBS(a, b, flags); }

    /** CMN：等于 ADDS（结果丢弃，只留标志）。 */
    public static Result32 CMN(final int a, final int b, final int flags) { return ADDS(a, b, flags); }

    // ══════════════════════════════════════════════════════════════════
    // 六、逻辑指令族（N/Z 更新，C/V 不变；移位器的 C 由调用方先行更新）
    // ══════════════════════════════════════════════════════════════════

    public static int AND(final int a, final int b) { return a & b; }
    public static Result32 ANDS(final int a, final int b, final int flags) {
        final int r = a & b;
        return new Result32(r, withNZ(flags, r));
    }
    public static int EOR(final int a, final int b) { return a ^ b; }
    public static Result32 EORS(final int a, final int b, final int flags) {
        final int r = a ^ b;
        return new Result32(r, withNZ(flags, r));
    }
    public static int ORR(final int a, final int b) { return a | b; }
    public static Result32 ORRS(final int a, final int b, final int flags) {
        final int r = a | b;
        return new Result32(r, withNZ(flags, r));
    }
    public static int BIC(final int a, final int b) { return a & ~b; }
    public static Result32 BICS(final int a, final int b, final int flags) {
        final int r = a & ~b;
        return new Result32(r, withNZ(flags, r));
    }
    public static int ORN(final int a, final int b) { return a | ~b; }
    public static Result32 ORNS(final int a, final int b, final int flags) {
        final int r = a | ~b;
        return new Result32(r, withNZ(flags, r));
    }
    public static int MOV(final int value) { return value; }
    public static Result32 MOVS(final int value, final int flags) {
        return new Result32(value, withNZ(flags, value));
    }
    public static int MVN(final int value) { return ~value; }
    public static Result32 MVNS(final int value, final int flags) {
        final int r = ~value;
        return new Result32(r, withNZ(flags, r));
    }
    /** TST：AND 只设标志。 */
    public static Result32 TST(final int a, final int b, final int flags) { return ANDS(a, b, flags); }
    /** TEQ：EOR 只设标志。 */
    public static Result32 TEQ(final int a, final int b, final int flags) { return EORS(a, b, flags); }

    // ══════════════════════════════════════════════════════════════════
    // 七、移位指令族（Shift_C 语义：移位量 0 时 C 不变；32 边界）
    // ══════════════════════════════════════════════════════════════════

    /** LSL_C（amount 按无符号 8 位处理：0..255）。 */
    public static ShiftResult LSL_C(final int value, final int amount, final boolean carryIn) {
        final int amt = amount & 0xFF;
        if (amt == 0) return new ShiftResult(value, carryIn);
        if (amt < 32) return new ShiftResult(value << amt, ((value >>> (32 - amt)) & 1) != 0);
        if (amt == 32) return new ShiftResult(0, (value & 1) != 0);
        return new ShiftResult(0, false);
    }

    /** LSR_C。 */
    public static ShiftResult LSR_C(final int value, final int amount, final boolean carryIn) {
        final int amt = amount & 0xFF;
        if (amt == 0) return new ShiftResult(value, carryIn);
        if (amt < 32) return new ShiftResult(value >>> amt, ((value >>> (amt - 1)) & 1) != 0);
        if (amt == 32) return new ShiftResult(0, value < 0);
        return new ShiftResult(0, false);
    }

    /** ASR_C（≥32 时符号填满，C = 符号位）。 */
    public static ShiftResult ASR_C(final int value, final int amount, final boolean carryIn) {
        final int amt = amount & 0xFF;
        if (amt == 0) return new ShiftResult(value, carryIn);
        if (amt < 32) return new ShiftResult(value >> amt, ((value >> (amt - 1)) & 1) != 0);
        return new ShiftResult(value >> 31, value < 0);
    }

    /** ROR_C（amount mod 32；mod 0 时 C = bit31）。 */
    public static ShiftResult ROR_C(final int value, final int amount, final boolean carryIn) {
        final int amt = amount & 0xFF;
        if (amt == 0) return new ShiftResult(value, carryIn);
        final int m = amt & 31;
        if (m == 0) return new ShiftResult(value, value < 0);
        return new ShiftResult(Integer.rotateRight(value, m), ((value >>> (m - 1)) & 1) != 0);
    }

    /** RRX_C（33 位扩展：carryIn 进 bit31，bit0 出）。 */
    public static ShiftResult RRX_C(final int value, final boolean carryIn) {
        final int r = (carryIn ? 0x80000000 : 0) | (value >>> 1);
        return new ShiftResult(r, (value & 1) != 0);
    }

    public static int LSL(final int value, final int amount) { return LSL_C(value, amount, false).value; }
    public static int LSR(final int value, final int amount) { return LSR_C(value, amount, false).value; }
    public static int ASR(final int value, final int amount) { return ASR_C(value, amount, false).value; }
    public static int ROR(final int value, final int amount) { return ROR_C(value, amount, false).value; }
    public static int RRX(final int value, final boolean carryIn) { return RRX_C(value, carryIn).value; }

    /** LSLS：N/Z 更新 + C = 移出位（移位量 0 时 C 不变）。 */
    public static Result32 LSLS(final int value, final int amount, final int flags) {
        final ShiftResult sr = LSL_C(value, amount, c(flags));
        return new Result32(sr.value, withNZ(withC(flags, sr.carryOut), sr.value));
    }
    public static Result32 LSRS(final int value, final int amount, final int flags) {
        final ShiftResult sr = LSR_C(value, amount, c(flags));
        return new Result32(sr.value, withNZ(withC(flags, sr.carryOut), sr.value));
    }
    public static Result32 ASRS(final int value, final int amount, final int flags) {
        final ShiftResult sr = ASR_C(value, amount, c(flags));
        return new Result32(sr.value, withNZ(withC(flags, sr.carryOut), sr.value));
    }
    public static Result32 RORS(final int value, final int amount, final int flags) {
        final ShiftResult sr = ROR_C(value, amount, c(flags));
        return new Result32(sr.value, withNZ(withC(flags, sr.carryOut), sr.value));
    }
    public static Result32 RRXS(final int value, final int flags) {
        final ShiftResult sr = RRX_C(value, c(flags));
        return new Result32(sr.value, withNZ(withC(flags, sr.carryOut), sr.value));
    }

    /** 立即数移位编码（ARM 编码层：imm5=0 在 LSR/ASR 表示 32，在 ROR 表示 RRX）。 */
    public static int decodeImmShiftLSR(final int imm5) { return imm5 == 0 ? 32 : imm5; }
    public static int decodeImmShiftASR(final int imm5) { return imm5 == 0 ? 32 : imm5; }

    // ══════════════════════════════════════════════════════════════════
    // 八、乘法指令族（32 位低结果 / 64 位结果 / 累加链）
    // ══════════════════════════════════════════════════════════════════

    /** MUL：只留低 32 位（溢出静默回绕）。 */
    public static int MUL(final int a, final int b) { return a * b; }

    /** MULS：只更新 N/Z，**不设 C/V**（ARM 的乘法溢出检测必须走 UMULL/SMULL）。 */
    public static Result32 MULS(final int a, final int b, final int flags) {
        final int r = a * b;
        return new Result32(r, withNZ(flags, r));
    }

    /** MLA：a*b + c（低 32 位）。 */
    public static int MLA(final int a, final int b, final int c) { return a * b + c; }

    /** MLAS：只更新 N/Z。 */
    public static Result32 MLAS(final int a, final int b, final int c, final int flags) {
        final int r = a * b + c;
        return new Result32(r, withNZ(flags, r));
    }

    /** MLS：c − a*b（低 32 位）。 */
    public static int MLS(final int a, final int b, final int c) { return c - a * b; }

    /** MLSS：只更新 N/Z。 */
    public static Result32 MLSS(final int a, final int b, final int c, final int flags) {
        final int r = c - a * b;
        return new Result32(r, withNZ(flags, r));
    }

    /** UMULL：无符号 32×32 → 64 位（结果无标志版）。 */
    public static long UMULL(final int a, final int b) {
        return (a & 0xFFFFFFFFL) * (b & 0xFFFFFFFFL);
    }

    /** UMULLS：N = bit63，Z = 64 位全 0；C/V 不变。 */
    public static Result64 UMULLS(final int a, final int b, final int flags) {
        final long r = (a & 0xFFFFFFFFL) * (b & 0xFFFFFFFFL);
        return new Result64(r, withNZ64(flags, r));
    }

    /** SMULL：有符号 32×32 → 64 位。 */
    public static long SMULL(final int a, final int b) {
        return (long) a * (long) b;
    }

    /** SMULLS：N = bit63，Z = 64 位全 0；C/V 不变。 */
    public static Result64 SMULLS(final int a, final int b, final int flags) {
        final long r = (long) a * (long) b;
        return new Result64(r, withNZ64(flags, r));
    }

    /** UMLAL：RdHi:RdLo = Rn*Rm + RdHi:RdLo（无符号 64 位累加链）。 */
    public static long UMLAL(final int a, final int b, final long acc) {
        return (a & 0xFFFFFFFFL) * (b & 0xFFFFFFFFL) + acc;
    }

    /** UMLALS：N/Z 更新（64 位结果）。 */
    public static Result64 UMLALS(final int a, final int b, final long acc, final int flags) {
        final long r = (a & 0xFFFFFFFFL) * (b & 0xFFFFFFFFL) + acc;
        return new Result64(r, withNZ64(flags, r));
    }

    /** SMLAL：有符号 64 位累加链。 */
    public static long SMLAL(final int a, final int b, final long acc) {
        return (long) a * (long) b + acc;
    }

    /** SMLALS：N/Z 更新。 */
    public static Result64 SMLALS(final int a, final int b, final long acc, final int flags) {
        final long r = (long) a * (long) b + acc;
        return new Result64(r, withNZ64(flags, r));
    }

    /** UMAAL：RdHi:RdLo = Rn*Rm + RdHi + RdLo（无符号；最大 2^64−1 不溢出）。 */
    public static long UMAAL(final int a, final int b, final int rdHi, final int rdLo) {
        return (a & 0xFFFFFFFFL) * (b & 0xFFFFFFFFL) + (rdHi & 0xFFFFFFFFL) + (rdLo & 0xFFFFFFFFL);
    }

    // ── 乘法溢出检测链（ARM 博客 Detecting Overflow from MUL 的官方写法）──

    /** 无符号乘法溢出检测链：UMULL 高位 != 0（CMP ip,#0）。 */
    public static boolean umullOverflow(final int a, final int b) {
        return (UMULL(a, b) >>> 32) != 0L;
    }

    /** 有符号乘法溢出检测链：SMULL 高位 != (低位 ASR 31)（CMP hi, lo, ASR #31）。 */
    public static boolean smullOverflow(final int a, final int b) {
        final long r = SMULL(a, b);
        final int hi = (int) (r >>> 32);
        final int lo = (int) r;
        return hi != (lo >> 31);
    }

    // ── DSP 扩展乘法（16 位半字乘 / 高字乘 / 双乘 / 高 32 位乘）──

    private static int halfLo(final int v) { return (short) v; }
    private static int halfHi(final int v) { return (short) (v >> 16); }

    /** SMULxy：16×16 → 32 有符号乘（BB/BT/TB/TT）。 */
    public static int SMULBB(final int a, final int b) { return halfLo(a) * halfLo(b); }
    public static int SMULBT(final int a, final int b) { return halfLo(a) * halfHi(b); }
    public static int SMULTB(final int a, final int b) { return halfHi(a) * halfLo(b); }
    public static int SMULTT(final int a, final int b) { return halfHi(a) * halfHi(b); }

    /** SMLAxy：16×16 + 32 累加；32 位回绕 + 溢出置 Q（QEMU 注释：溢出只判一次）。 */
    public static Result32 SMLABB(final int a, final int b, final int acc, final int flags) {
        return smla(halfLo(a) * (long) halfLo(b) + acc, flags);
    }
    public static Result32 SMLABT(final int a, final int b, final int acc, final int flags) {
        return smla(halfLo(a) * (long) halfHi(b) + acc, flags);
    }
    public static Result32 SMLATB(final int a, final int b, final int acc, final int flags) {
        return smla(halfHi(a) * (long) halfLo(b) + acc, flags);
    }
    public static Result32 SMLATT(final int a, final int b, final int acc, final int flags) {
        return smla(halfHi(a) * (long) halfHi(b) + acc, flags);
    }

    private static Result32 smla(final long sum, final int flags) {
        final int r = (int) sum;
        final boolean sat = sum != (long) r;
        return new Result32(r, withQ(flags, sat));
    }

    /** SMULWy：32×16高 → 32（取 >> 16）。 */
    public static int SMULWB(final int a, final int b) { return (int) (((long) a * halfHi(b)) >> 16); }
    public static int SMULWT(final int a, final int b) { return (int) (((long) a * halfLo(b)) >> 16); }

    /** SMLAWy：32×16高 + (acc << 16) → >> 16；溢出置 Q。 */
    public static Result32 SMLAWB(final int a, final int b, final int acc, final int flags) {
        final long sum = (long) a * halfHi(b) + ((long) acc << 16);
        return smlaw(sum, flags);
    }
    public static Result32 SMLAWT(final int a, final int b, final int acc, final int flags) {
        final long sum = (long) a * halfLo(b) + ((long) acc << 16);
        return smlaw(sum, flags);
    }

    private static Result32 smlaw(final long sum, final int flags) {
        final long r = sum >> 16;
        final int ri = (int) r;
        return new Result32(ri, withQ(flags, r != (long) ri));
    }

    /** SMUAD：双 16×16 有符号乘加（低半×低半 + 高半×高半）；溢出置 Q。 */
    public static Result32 SMUAD(final int a, final int b, final int flags) {
        final long sum = (long) halfLo(a) * halfLo(b) + (long) halfHi(a) * halfHi(b);
        return smla(sum, flags);
    }

    /** SMUSD：双 16×16 有符号乘减（低×低 − 高×高）；溢出置 Q。 */
    public static Result32 SMUSD(final int a, final int b, final int flags) {
        final long diff = (long) halfLo(a) * halfLo(b) - (long) halfHi(a) * halfHi(b);
        return smla(diff, flags);
    }

    /** SMLAD：SMUAD + 32 位累加；溢出置 Q。 */
    public static Result32 SMLAD(final int a, final int b, final int acc, final int flags) {
        final long sum = (long) halfLo(a) * halfLo(b) + (long) halfHi(a) * halfHi(b) + acc;
        return smla(sum, flags);
    }

    /** SMLSD：SMUSD + 32 位累加；溢出置 Q。 */
    public static Result32 SMLSD(final int a, final int b, final int acc, final int flags) {
        final long diff = (long) halfLo(a) * halfLo(b) - (long) halfHi(a) * halfHi(b) + acc;
        return smla(diff, flags);
    }

    /** SMUADX：双 16×16 交换乘加（低×高 + 高×低）；溢出置 Q。 */
    public static Result32 SMUADX(final int a, final int b, final int flags) {
        final long sum = (long) halfLo(a) * halfHi(b) + (long) halfHi(a) * halfLo(b);
        return smla(sum, flags);
    }

    /** SMUSDX：双 16×16 交换乘减（低×高 − 高×低）；溢出置 Q。 */
    public static Result32 SMUSDX(final int a, final int b, final int flags) {
        final long diff = (long) halfLo(a) * halfHi(b) - (long) halfHi(a) * halfLo(b);
        return smla(diff, flags);
    }

    /** SMLADX：SMUADX + 32 位累加。 */
    public static Result32 SMLADX(final int a, final int b, final int acc, final int flags) {
        final long sum = (long) halfLo(a) * halfHi(b) + (long) halfHi(a) * halfLo(b) + acc;
        return smla(sum, flags);
    }

    /** SMLSDX：SMUSDX + 32 位累加。 */
    public static Result32 SMLSDX(final int a, final int b, final int acc, final int flags) {
        final long diff = (long) halfLo(a) * halfHi(b) - (long) halfHi(a) * halfLo(b) + acc;
        return smla(diff, flags);
    }

    /** SMLALD：64 位累加（双乘加，不设 Q）。 */
    public static long SMLALD(final int a, final int b, final long acc) {
        return acc + (long) halfLo(a) * halfLo(b) + (long) halfHi(a) * halfHi(b);
    }

    /** SMLSLD：64 位累加（双乘减，不设 Q）。 */
    public static long SMLSLD(final int a, final int b, final long acc) {
        return acc + (long) halfLo(a) * halfLo(b) - (long) halfHi(a) * halfHi(b);
    }

    /** SMLALxy：16×16 有符号 → 64 位累加。 */
    public static long SMLALBB(final int a, final int b, final long acc) { return acc + (long) halfLo(a) * halfLo(b); }
    public static long SMLALBT(final int a, final int b, final long acc) { return acc + (long) halfLo(a) * halfHi(b); }
    public static long SMLALTB(final int a, final int b, final long acc) { return acc + (long) halfHi(a) * halfLo(b); }
    public static long SMLALTT(final int a, final int b, final long acc) { return acc + (long) halfHi(a) * halfHi(b); }

    /** SMMUL：32×32 取高 32 位（(a*b) >> 32）。 */
    public static int SMMUL(final int a, final int b) { return (int) (((long) a * b) >> 32); }
    /** SMMULR：四舍五入高 32 位（+ 0x80000000 再 >> 32）。 */
    public static int SMMULR(final int a, final int b) { return (int) (((long) a * b + 0x80000000L) >> 32); }
    /** SMMLA：高 32 位 + acc 累加（((long)acc << 32 + a*b) >> 32）。 */
    public static int SMMLA(final int a, final int b, final int acc) {
        return (int) (((long) a * b + ((long) acc << 32)) >> 32);
    }
    /** SMMLS：高 32 位（acc − a*b）。 */
    public static int SMMLS(final int a, final int b, final int acc) {
        return (int) ((((long) acc << 32) - (long) a * b) >> 32);
    }

    // ══════════════════════════════════════════════════════════════════
    // 九、除法（SDIV/UDIV：除零 0、INT_MIN/-1 = INT_MIN、不设标志）
    // ══════════════════════════════════════════════════════════════════

    /** SDIV：有符号除法（向零截断）；除零返回 0；INT_MIN / -1 返回 INT_MIN（ARMv7-A 不 trap）。 */
    public static int SDIV(final int a, final int b) {
        if (b == 0) return 0;
        if (a == Integer.MIN_VALUE && b == -1) return Integer.MIN_VALUE;
        return a / b;
    }

    /** UDIV：无符号除法；除零返回 0。 */
    public static int UDIV(final int a, final int b) {
        if (b == 0) return 0;
        return Integer.divideUnsigned(a, b);
    }

    /** SDIV 余数：ARM 没有余数指令，用 MLS 求余（r = a − q*b）。 */
    public static int SREM(final int a, final int b) {
        return MLS(SDIV(a, b), b, a);
    }

    /** UDIV 余数（无符号，MLS 同款）。 */
    public static int UREM(final int a, final int b) {
        return MLS(UDIV(a, b), b, a);
    }

    // ══════════════════════════════════════════════════════════════════
    // 十、饱和指令族（QADD/QSUB/QDADD/QDSUB/SSAT/USAT：置 Q，不动 NZCV）
    // ══════════════════════════════════════════════════════════════════

    /** 有符号 32 位饱和。 */
    public static int satSigned(final long value) {
        if (value > Integer.MAX_VALUE) return Integer.MAX_VALUE;
        if (value < Integer.MIN_VALUE) return Integer.MIN_VALUE;
        return (int) value;
    }

    /** 无符号 32 位饱和（0..0xFFFFFFFF）。 */
    public static int satUnsigned(final long value) {
        if (value < 0) return 0;
        if (value > 0xFFFFFFFFL) return -1;
        return (int) value;
    }

    /** 有符号 n 位饱和（n=1..32）。 */
    public static int satSignedBits(final long value, final int bits) {
        if (bits >= 32) return satSigned(value);
        final long min = -(1L << (bits - 1));
        final long max = (1L << (bits - 1)) - 1L;
        if (value < min) return (int) min;
        if (value > max) return (int) max;
        return (int) value;
    }

    /** 无符号 n 位饱和（n=0..31）。 */
    public static int satUnsignedBits(final long value, final int bits) {
        if (bits <= 0) return 0;
        final long max = (1L << bits) - 1L;
        if (value < 0) return 0;
        if (value > max) return (int) max;
        return (int) value;
    }

    /** QADD：饱和加，饱和则置 Q（N/Z/C/V 不变）。 */
    public static Result32 QADD(final int a, final int b, final int flags) {
        final long sum = (long) a + b;
        final int r = satSigned(sum);
        return new Result32(r, withQ(flags, sum != (long) r));
    }

    /** QSUB：饱和减。 */
    public static Result32 QSUB(final int a, final int b, final int flags) {
        final long diff = (long) a - b;
        final int r = satSigned(diff);
        return new Result32(r, withQ(flags, diff != (long) r));
    }

    /** QDADD：b 先加倍并饱和（sat1），再与 a 相加并饱和（sat2）；任一饱和置 Q。 */
    public static Result32 QDADD(final int a, final int b, final int flags) {
        final long doubled = (long) b * 2L;
        final int satDoubled = satSigned(doubled);
        final boolean sat1 = doubled != (long) satDoubled;
        final long sum = (long) a + satDoubled;
        final int r = satSigned(sum);
        final boolean sat2 = sum != (long) r;
        return new Result32(r, withQ(flags, sat1 || sat2));
    }

    /** QDSUB：b 先加倍并饱和，再被 a 减并饱和。 */
    public static Result32 QDSUB(final int a, final int b, final int flags) {
        final long doubled = (long) b * 2L;
        final int satDoubled = satSigned(doubled);
        final boolean sat1 = doubled != (long) satDoubled;
        final long diff = (long) a - satDoubled;
        final int r = satSigned(diff);
        final boolean sat2 = diff != (long) r;
        return new Result32(r, withQ(flags, sat1 || sat2));
    }

    /** SSAT #sat（1..32）：饱和到 n 位有符号范围；置 Q。 */
    public static Result32 SSAT(final int value, final int satBits, final int flags) {
        final int r = satSignedBits(value, satBits);
        return new Result32(r, withQ(flags, r != value));
    }

    /** SSAT 带 LSL 移位（shift 0..31）。 */
    public static Result32 SSAT_LSL(final int value, final int satBits, final int shift, final int flags) {
        final int shifted = value << shift;
        final int r = satSignedBits(shifted, satBits);
        return new Result32(r, withQ(flags, r != shifted));
    }

    /** SSAT 带 ASR 移位（shift 1..32；0 视为 32）。 */
    public static Result32 SSAT_ASR(final int value, final int satBits, final int shift, final int flags) {
        final int sh = shift == 0 ? 32 : shift;
        final int shifted = value >> sh;
        final int r = satSignedBits(shifted, satBits);
        return new Result32(r, withQ(flags, r != shifted));
    }

    /** USAT #sat（0..31）：饱和到 n 位无符号范围（负数→0）；置 Q。 */
    public static Result32 USAT(final int value, final int satBits, final int flags) {
        final int r = satUnsignedBits(value, satBits);
        return new Result32(r, withQ(flags, r != value));
    }

    /** USAT 带 LSL 移位。 */
    public static Result32 USAT_LSL(final int value, final int satBits, final int shift, final int flags) {
        final int shifted = value << shift;
        final int r = satUnsignedBits(shifted, satBits);
        return new Result32(r, withQ(flags, r != shifted));
    }

    /** USAT 带 ASR 移位。 */
    public static Result32 USAT_ASR(final int value, final int satBits, final int shift, final int flags) {
        final int sh = shift == 0 ? 32 : shift;
        final int shifted = value >> sh;
        final int r = satUnsignedBits(shifted, satBits);
        return new Result32(r, withQ(flags, r != shifted));
    }

    /** SSAT16：两个半字分别饱和到 16 位有符号；任一饱和置 Q。 */
    public static Result32 SSAT16(final int value, final int flags) {
        final int lo = satSignedBits((short) value, 16);
        final int hi = satSignedBits((short) (value >> 16), 16);
        final boolean sat = lo != (short) value || hi != (short) (value >> 16);
        return new Result32((hi << 16) | (lo & 0xFFFF), withQ(flags, sat));
    }

    /** USAT16：两个半字分别饱和到 16 位无符号。 */
    public static Result32 USAT16(final int value, final int flags) {
        final int lo = satUnsignedBits((short) value, 16);
        final int hi = satUnsignedBits((short) (value >> 16), 16);
        final boolean sat = lo != ((short) value) || hi != ((short) (value >> 16));
        return new Result32((hi << 16) | (lo & 0xFFFF), withQ(flags, sat));
    }

    // ══════════════════════════════════════════════════════════════════
    // 十一、并行 SIMD（SADD/UADD/SSUB/USUB 设 GE；QADD/QSUB 饱和但不置 Q）
    // ══════════════════════════════════════════════════════════════════

    private static int setGE(final int flags, final int ge) {
        return (flags & ~GE_MASK) | ((ge & 0xF) << 16);
    }

    /** SADD8：4 个有符号字节模加；GE[i] = 该字节和 >= 0。 */
    public static Result32 SADD8(final int a, final int b, final int flags) {
        int r = 0;
        int ge = 0;
        for (int i = 0; i < 4; i++) {
            final int ai = (byte) (a >> (8 * i));
            final int bi = (byte) (b >> (8 * i));
            final int sum = ai + bi;
            r |= (sum & 0xFF) << (8 * i);
            if (sum >= 0) ge |= 1 << i;
        }
        return new Result32(r, setGE(flags, ge));
    }

    /** SSUB8：4 个有符号字节模减；GE[i] = a_i − b_i >= 0。 */
    public static Result32 SSUB8(final int a, final int b, final int flags) {
        int r = 0;
        int ge = 0;
        for (int i = 0; i < 4; i++) {
            final int ai = (byte) (a >> (8 * i));
            final int bi = (byte) (b >> (8 * i));
            final int diff = ai - bi;
            r |= (diff & 0xFF) << (8 * i);
            if (diff >= 0) ge |= 1 << i;
        }
        return new Result32(r, setGE(flags, ge));
    }

    /** UADD8：4 个无符号字节加；GE[i] = 进位。 */
    public static Result32 UADD8(final int a, final int b, final int flags) {
        int r = 0;
        int ge = 0;
        for (int i = 0; i < 4; i++) {
            final int ai = (a >> (8 * i)) & 0xFF;
            final int bi = (b >> (8 * i)) & 0xFF;
            final int sum = ai + bi;
            r |= (sum & 0xFF) << (8 * i);
            if (sum >= 256) ge |= 1 << i;
        }
        return new Result32(r, setGE(flags, ge));
    }

    /** USUB8：4 个无符号字节减；GE[i] = 无借位（a_i >= b_i）。 */
    public static Result32 USUB8(final int a, final int b, final int flags) {
        int r = 0;
        int ge = 0;
        for (int i = 0; i < 4; i++) {
            final int ai = (a >> (8 * i)) & 0xFF;
            final int bi = (b >> (8 * i)) & 0xFF;
            final int diff = ai - bi;
            r |= (diff & 0xFF) << (8 * i);
            if (ai >= bi) ge |= 1 << i;
        }
        return new Result32(r, setGE(flags, ge));
    }

    /** SADD16：2 个有符号半字模加；GE[1:0]=低半字、GE[3:2]=高半字。 */
    public static Result32 SADD16(final int a, final int b, final int flags) {
        int r = 0;
        int ge = 0;
        for (int i = 0; i < 2; i++) {
            final int ai = (short) (a >> (16 * i));
            final int bi = (short) (b >> (16 * i));
            final int sum = ai + bi;
            r |= (sum & 0xFFFF) << (16 * i);
            if (sum >= 0) ge |= 3 << (2 * i);
        }
        return new Result32(r, setGE(flags, ge));
    }

    /** SSUB16：2 个有符号半字模减。 */
    public static Result32 SSUB16(final int a, final int b, final int flags) {
        int r = 0;
        int ge = 0;
        for (int i = 0; i < 2; i++) {
            final int ai = (short) (a >> (16 * i));
            final int bi = (short) (b >> (16 * i));
            final int diff = ai - bi;
            r |= (diff & 0xFFFF) << (16 * i);
            if (diff >= 0) ge |= 3 << (2 * i);
        }
        return new Result32(r, setGE(flags, ge));
    }

    /** UADD16：2 个无符号半字加；GE 按进位。 */
    public static Result32 UADD16(final int a, final int b, final int flags) {
        int r = 0;
        int ge = 0;
        for (int i = 0; i < 2; i++) {
            final int ai = (a >> (16 * i)) & 0xFFFF;
            final int bi = (b >> (16 * i)) & 0xFFFF;
            final int sum = ai + bi;
            r |= (sum & 0xFFFF) << (16 * i);
            if (sum >= 0x10000) ge |= 3 << (2 * i);
        }
        return new Result32(r, setGE(flags, ge));
    }

    /** USUB16：2 个无符号半字减；GE 按无借位。 */
    public static Result32 USUB16(final int a, final int b, final int flags) {
        int r = 0;
        int ge = 0;
        for (int i = 0; i < 2; i++) {
            final int ai = (a >> (16 * i)) & 0xFFFF;
            final int bi = (b >> (16 * i)) & 0xFFFF;
            final int diff = ai - bi;
            r |= (diff & 0xFFFF) << (16 * i);
            if (ai >= bi) ge |= 3 << (2 * i);
        }
        return new Result32(r, setGE(flags, ge));
    }

    /** SASX：低半字 = a_lo + b_hi，高半字 = a_hi − b_lo（有符号）。 */
    public static Result32 SASX(final int a, final int b, final int flags) {
        final int aLo = (short) a;
        final int aHi = (short) (a >> 16);
        final int bLo = (short) b;
        final int bHi = (short) (b >> 16);
        final int low = aLo + bHi;
        final int high = aHi - bLo;
        int ge = 0;
        if (low >= 0) ge |= 3;
        if (high >= 0) ge |= 12;
        return new Result32(((high & 0xFFFF) << 16) | (low & 0xFFFF), setGE(flags, ge));
    }

    /** SSAX：低半字 = a_lo − b_hi，高半字 = a_hi + b_lo。 */
    public static Result32 SSAX(final int a, final int b, final int flags) {
        final int aLo = (short) a;
        final int aHi = (short) (a >> 16);
        final int bLo = (short) b;
        final int bHi = (short) (b >> 16);
        final int low = aLo - bHi;
        final int high = aHi + bLo;
        int ge = 0;
        if (low >= 0) ge |= 3;
        if (high >= 0) ge |= 12;
        return new Result32(((high & 0xFFFF) << 16) | (low & 0xFFFF), setGE(flags, ge));
    }

    /** UASX：低 = a_lo + b_hi（无符号），高 = a_hi − b_lo（无符号）。 */
    public static Result32 UASX(final int a, final int b, final int flags) {
        final int aLo = a & 0xFFFF;
        final int aHi = (a >>> 16) & 0xFFFF;
        final int bLo = b & 0xFFFF;
        final int bHi = (b >>> 16) & 0xFFFF;
        final int low = aLo + bHi;
        final int high = aHi - bLo;
        int ge = 0;
        if (low >= 0x10000) ge |= 3;
        if (aHi >= bLo) ge |= 12;
        return new Result32(((high & 0xFFFF) << 16) | (low & 0xFFFF), setGE(flags, ge));
    }

    /** USAX：低 = a_lo − b_hi（无符号），高 = a_hi + b_lo（无符号）。 */
    public static Result32 USAX(final int a, final int b, final int flags) {
        final int aLo = a & 0xFFFF;
        final int aHi = (a >>> 16) & 0xFFFF;
        final int bLo = b & 0xFFFF;
        final int bHi = (b >>> 16) & 0xFFFF;
        final int low = aLo - bHi;
        final int high = aHi + bLo;
        int ge = 0;
        if (aLo >= bHi) ge |= 3;
        if (high >= 0x10000) ge |= 12;
        return new Result32(((high & 0xFFFF) << 16) | (low & 0xFFFF), setGE(flags, ge));
    }

    /** SEL：按 GE[i] 从 a（GE=1）或 b（GE=0）选第 i 个字节。 */
    public static int SEL(final int a, final int b, final int flags) {
        int r = 0;
        for (int i = 0; i < 4; i++) {
            final int src = ge(flags, i) ? a : b;
            r |= src & (0xFF << (8 * i));
        }
        return r;
    }

    /** QADD8：4 个有符号字节饱和加（到 −128..127）；**不置 Q**。 */
    public static int QADD8(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 4; i++) {
            final int sum = (byte) (a >> (8 * i)) + (byte) (b >> (8 * i));
            r |= (satSignedBits(sum, 8) & 0xFF) << (8 * i);
        }
        return r;
    }

    /** QSUB8：4 个有符号字节饱和减；不置 Q。 */
    public static int QSUB8(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 4; i++) {
            final int diff = (byte) (a >> (8 * i)) - (byte) (b >> (8 * i));
            r |= (satSignedBits(diff, 8) & 0xFF) << (8 * i);
        }
        return r;
    }

    /** QADD16：2 个有符号半字饱和加；不置 Q。 */
    public static int QADD16(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 2; i++) {
            final int sum = (short) (a >> (16 * i)) + (short) (b >> (16 * i));
            r |= (satSignedBits(sum, 16) & 0xFFFF) << (16 * i);
        }
        return r;
    }

    /** QSUB16：2 个有符号半字饱和减；不置 Q。 */
    public static int QSUB16(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 2; i++) {
            final int diff = (short) (a >> (16 * i)) - (short) (b >> (16 * i));
            r |= (satSignedBits(diff, 16) & 0xFFFF) << (16 * i);
        }
        return r;
    }

    /** UQADD8：4 个无符号字节饱和加（0..255）；不置 Q。 */
    public static int UQADD8(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 4; i++) {
            final int sum = ((a >> (8 * i)) & 0xFF) + ((b >> (8 * i)) & 0xFF);
            r |= (Math.min(sum, 255)) << (8 * i);
        }
        return r;
    }

    /** UQSUB8：4 个无符号字节饱和减（下限 0）。 */
    public static int UQSUB8(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 4; i++) {
            final int diff = ((a >> (8 * i)) & 0xFF) - ((b >> (8 * i)) & 0xFF);
            r |= (Math.max(diff, 0)) << (8 * i);
        }
        return r;
    }

    /** UQADD16：2 个无符号半字饱和加（0..65535）。 */
    public static int UQADD16(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 2; i++) {
            final int sum = ((a >> (16 * i)) & 0xFFFF) + ((b >> (16 * i)) & 0xFFFF);
            r |= (Math.min(sum, 0xFFFF)) << (16 * i);
        }
        return r;
    }

    /** UQSUB16：2 个无符号半字饱和减。 */
    public static int UQSUB16(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 2; i++) {
            final int diff = ((a >> (16 * i)) & 0xFFFF) - ((b >> (16 * i)) & 0xFFFF);
            r |= (Math.max(diff, 0)) << (16 * i);
        }
        return r;
    }

    /** QASX：低 = a_lo + b_hi，高 = a_hi − b_lo（饱和）。 */
    public static int QASX(final int a, final int b) {
        final int low = satSignedBits((short) a + (short) (b >> 16), 16);
        final int high = satSignedBits((short) (a >> 16) - (short) b, 16);
        return ((high & 0xFFFF) << 16) | (low & 0xFFFF);
    }

    /** QSAX：低 = a_lo − b_hi，高 = a_hi + b_lo（饱和）。 */
    public static int QSAX(final int a, final int b) {
        final int low = satSignedBits((short) a - (short) (b >> 16), 16);
        final int high = satSignedBits((short) (a >> 16) + (short) b, 16);
        return ((high & 0xFFFF) << 16) | (low & 0xFFFF);
    }

    /** UQASX：无符号饱和版。 */
    public static int UQASX(final int a, final int b) {
        final int low = satUnsignedBits((a & 0xFFFF) + ((b >>> 16) & 0xFFFF), 16);
        final int high = satUnsignedBits((a >>> 16 & 0xFFFF) - (b & 0xFFFF), 16);
        return ((high & 0xFFFF) << 16) | (low & 0xFFFF);
    }

    /** UQSAX：无符号饱和版。 */
    public static int UQSAX(final int a, final int b) {
        final int low = satUnsignedBits((a & 0xFFFF) - ((b >>> 16) & 0xFFFF), 16);
        final int high = satUnsignedBits((a >>> 16 & 0xFFFF) + (b & 0xFFFF), 16);
        return ((high & 0xFFFF) << 16) | (low & 0xFFFF);
    }

    /** SHADD8：4 个有符号字节折半加（(a_i + b_i) >> 1，算术）。 */
    public static int SHADD8(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 4; i++) {
            final int sum = (byte) (a >> (8 * i)) + (byte) (b >> (8 * i));
            r |= ((sum >> 1) & 0xFF) << (8 * i);
        }
        return r;
    }

    /** SHSUB8：4 个有符号字节折半减。 */
    public static int SHSUB8(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 4; i++) {
            final int diff = (byte) (a >> (8 * i)) - (byte) (b >> (8 * i));
            r |= ((diff >> 1) & 0xFF) << (8 * i);
        }
        return r;
    }

    /** SHADD16：2 个有符号半字折半加。 */
    public static int SHADD16(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 2; i++) {
            final int sum = (short) (a >> (16 * i)) + (short) (b >> (16 * i));
            r |= ((sum >> 1) & 0xFFFF) << (16 * i);
        }
        return r;
    }

    /** SHSUB16：2 个有符号半字折半减。 */
    public static int SHSUB16(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 2; i++) {
            final int diff = (short) (a >> (16 * i)) - (short) (b >> (16 * i));
            r |= ((diff >> 1) & 0xFFFF) << (16 * i);
        }
        return r;
    }

    /** SHASX：低 = (a_lo + b_hi) >> 1，高 = (a_hi − b_lo) >> 1（有符号折半）。 */
    public static int SHASX(final int a, final int b) {
        final int low = ((short) a + (short) (b >> 16)) >> 1;
        final int high = ((short) (a >> 16) - (short) b) >> 1;
        return ((high & 0xFFFF) << 16) | (low & 0xFFFF);
    }

    /** SHSAX：低 = (a_lo − b_hi) >> 1，高 = (a_hi + b_lo) >> 1。 */
    public static int SHSAX(final int a, final int b) {
        final int low = ((short) a - (short) (b >> 16)) >> 1;
        final int high = ((short) (a >> 16) + (short) b) >> 1;
        return ((high & 0xFFFF) << 16) | (low & 0xFFFF);
    }

    /** UHADD8：4 个无符号字节折半加（(a_i + b_i) >> 1，无符号）。 */
    public static int UHADD8(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 4; i++) {
            final int sum = ((a >> (8 * i)) & 0xFF) + ((b >> (8 * i)) & 0xFF);
            r |= ((sum >> 1) & 0xFF) << (8 * i);
        }
        return r;
    }

    /** UHSUB8：4 个无符号字节折半减（(a_i − b_i) >> 1，无符号截断）。 */
    public static int UHSUB8(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 4; i++) {
            final int diff = ((a >> (8 * i)) & 0xFF) - ((b >> (8 * i)) & 0xFF);
            r |= ((diff >> 1) & 0xFF) << (8 * i);
        }
        return r;
    }

    /** UHADD16：2 个无符号半字折半加。 */
    public static int UHADD16(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 2; i++) {
            final int sum = ((a >> (16 * i)) & 0xFFFF) + ((b >> (16 * i)) & 0xFFFF);
            r |= ((sum >> 1) & 0xFFFF) << (16 * i);
        }
        return r;
    }

    /** UHSUB16：2 个无符号半字折半减。 */
    public static int UHSUB16(final int a, final int b) {
        int r = 0;
        for (int i = 0; i < 2; i++) {
            final int diff = ((a >> (16 * i)) & 0xFFFF) - ((b >> (16 * i)) & 0xFFFF);
            r |= ((diff >> 1) & 0xFFFF) << (16 * i);
        }
        return r;
    }

    // ══════════════════════════════════════════════════════════════════
    // 十二、位操作指令（CLZ/RBIT/REV/REV16/REVSH/BFI/BFC/UBFX/SBFX/PKH）
    // ══════════════════════════════════════════════════════════════════

    /** CLZ：前导零计数（value=0 返回 32）。 */
    public static int CLZ(final int value) { return Integer.numberOfLeadingZeros(value); }

    /** RBIT：位反转。 */
    public static int RBIT(final int value) { return Integer.reverse(value); }

    /** REV：字节序反转。 */
    public static int REV(final int value) { return Integer.reverseBytes(value); }

    /** REV16：两个半字内部各交换字节。 */
    public static int REV16(final int value) {
        return ((value & 0x00FF00FF) << 8) | ((value & 0xFF00FF00) >>> 8);
    }

    /** REVSH：低半字字节交换后符号扩展。 */
    public static int REVSH(final int value) {
        return (short) (((value & 0xFF) << 8) | ((value >>> 8) & 0xFF));
    }

    /** UBFX：无符号位域提取（lsb 0..31，width 1..32）。 */
    public static int UBFX(final int value, final int lsb, final int width) {
        if (width >= 32) return value;
        final int mask = (1 << width) - 1;
        return (value >>> lsb) & mask;
    }

    /** SBFX：有符号位域提取（符号扩展到 32 位）。 */
    public static int SBFX(final int value, final int lsb, final int width) {
        if (width >= 32) return value;
        return (value << (32 - lsb - width)) >> (32 - width);
    }

    /** BFI：位域插入（dest 的 [lsb+width-1:lsb] 换成 src 的低 width 位）。 */
    public static int BFI(final int dest, final int src, final int lsb, final int width) {
        if (width >= 32) return src;
        final int mask = ((1 << width) - 1) << lsb;
        return (dest & ~mask) | ((src << lsb) & mask);
    }

    /** BFC：清位域。 */
    public static int BFC(final int dest, final int lsb, final int width) {
        if (width >= 32) return 0;
        final int mask = ((1 << width) - 1) << lsb;
        return dest & ~mask;
    }

    /** PKHBT：低半字取 a，高半字取 b << shift（shift 0..31）。 */
    public static int PKHBT(final int a, final int b, final int shift) {
        return (a & 0xFFFF) | ((b << (shift & 31)) & 0xFFFF0000);
    }

    /** PKHTB：高半字取 a，低半字取 b 算术右移 shift（shift 0 表示 ASR #32）。 */
    public static int PKHTB(final int a, final int b, final int shift) {
        final int bottom = shift == 0 ? ((b >> 31) & 0xFFFF) : ((b >> (shift & 31)) & 0xFFFF);
        return (a & 0xFFFF0000) | bottom;
    }

    /** SXTB：符号扩展字节（可带循环移位 rotation = 0/8/16/24）。 */
    public static int SXTB(final int value, final int rotation) {
        return (byte) Integer.rotateRight(value, rotation & 31);
    }

    /** SXTH：符号扩展半字。 */
    public static int SXTH(final int value, final int rotation) {
        return (short) Integer.rotateRight(value, rotation & 31);
    }

    /** UXTB：零扩展字节。 */
    public static int UXTB(final int value, final int rotation) {
        return Integer.rotateRight(value, rotation & 31) & 0xFF;
    }

    /** UXTH：零扩展半字。 */
    public static int UXTH(final int value, final int rotation) {
        return Integer.rotateRight(value, rotation & 31) & 0xFFFF;
    }

    /** USAD8：4 个字节的绝对差之和（|a_i − b_i| 累加）。 */
    public static int USAD8(final int a, final int b) {
        int sum = 0;
        for (int i = 0; i < 4; i++) {
            sum += Math.abs(((a >> (8 * i)) & 0xFF) - ((b >> (8 * i)) & 0xFF));
        }
        return sum;
    }

    /** USADA8：USAD8 + acc 累加。 */
    public static int USADA8(final int a, final int b, final int acc) {
        return USAD8(a, b) + acc;
    }

    // ══════════════════════════════════════════════════════════════════
    // 十三、VFP 浮点（IEEE 754 单/双精度；浮点→整数为饱和语义）
    // ══════════════════════════════════════════════════════════════════

    public static float FADD(final float a, final float b) { return a + b; }
    public static float FSUB(final float a, final float b) { return a - b; }
    public static float FMUL(final float a, final float b) { return a * b; }
    public static float FDIV(final float a, final float b) { return a / b; }
    public static float FSQRT(final float a) { return (float) Math.sqrt(a); }
    public static float FABS(final float a) { return Math.abs(a); }
    public static float FNEG(final float a) { return -a; }

    public static double DADD(final double a, final double b) { return a + b; }
    public static double DSUB(final double a, final double b) { return a - b; }
    public static double DMUL(final double a, final double b) { return a * b; }
    public static double DDIV(final double a, final double b) { return a / b; }
    public static double DSQRT(final double a) { return Math.sqrt(a); }

    /** VCVT.S32.F32（FPSCR 舍入模式 RN：round-to-nearest-even，饱和，NaN→0）。 */
    public static int VCVT_S32_F32(final float f) {
        if (Float.isNaN(f)) return 0;
        final double r = Math.rint((double) f);
        if (r >= 2147483648.0) return Integer.MAX_VALUE;
        if (r < -2147483648.0) return Integer.MIN_VALUE;
        return (int) r;
    }

    /** VCVT.U32.F32（RN 舍入到无符号 32 位，饱和，NaN→0，负数→0）。 */
    public static int VCVT_U32_F32(final float f) {
        if (Float.isNaN(f)) return 0;
        final double r = Math.rint((double) f);
        if (r <= 0.0) return 0;
        if (r >= 4294967296.0) return -1;
        return (int) (long) r;
    }

    /** VCVT.S32.F64。 */
    public static int VCVT_S32_F64(final double d) {
        if (Double.isNaN(d)) return 0;
        final double r = Math.rint(d);
        if (r >= 2147483648.0) return Integer.MAX_VALUE;
        if (r < -2147483648.0) return Integer.MIN_VALUE;
        return (int) r;
    }

    /** VCVT.U32.F64。 */
    public static int VCVT_U32_F64(final double d) {
        if (Double.isNaN(d)) return 0;
        final double r = Math.rint(d);
        if (r <= 0.0) return 0;
        if (r >= 4294967296.0) return -1;
        return (int) (long) r;
    }

    /** FTOSIZ（浮点→有符号 32 位，向零截断，饱和，NaN→0）——与 Java 的 (int) 强转逐位一致。 */
    public static int FTOSIZ(final float f) { return (int) f; }

    /** FTOSIZD（double → 有符号 32 位，向零截断，饱和，NaN→0）。 */
    public static int FTOSIZD(final double d) { return (int) d; }

    /** FTOUIZ（浮点→无符号 32 位，向零截断，饱和，NaN→0，负数→0）。 */
    public static int FTOUIZ(final float f) {
        if (Float.isNaN(f)) return 0;
        if (f <= 0.0f) return 0;
        if (f >= 4294967296.0f) return -1;
        return (int) (long) f;
    }

    /** FTOUIZD（double → 无符号 32 位，向零截断）。 */
    public static int FTOUIZD(final double d) {
        if (Double.isNaN(d)) return 0;
        if (d <= 0.0) return 0;
        if (d >= 4294967296.0) return -1;
        return (int) (long) d;
    }

    /** VCVT.F32.S32（整数→单精度，round-to-nearest-even）。 */
    public static float VCVT_F32_S32(final int i) { return (float) i; }
    /** VCVT.F32.U32。 */
    public static float VCVT_F32_U32(final int i) { return (float) Integer.toUnsignedLong(i); }
    /** VCVT.F64.S32。 */
    public static double VCVT_F64_S32(final int i) { return (double) i; }
    /** VCVT.F64.U32。 */
    public static double VCVT_F64_U32(final int i) { return (double) Integer.toUnsignedLong(i); }

    /**
     * VCMP（浮点比较，设 FPSCR 的 NZCV）：
     * EQ → Z=1 C=1；LT → N=1；GT → C=1；unordered（任一 NaN）→ C=1 V=1。
     */
    public static int VCMP(final float a, final float b) {
        if (Float.isNaN(a) || Float.isNaN(b)) return FLAG_C | FLAG_V;
        if (a == b) return FLAG_Z | FLAG_C;
        if (a < b) return FLAG_N;
        return FLAG_C;
    }

    /** VCMP（double 版）。 */
    public static int VCMP(final double a, final double b) {
        if (Double.isNaN(a) || Double.isNaN(b)) return FLAG_C | FLAG_V;
        if (a == b) return FLAG_Z | FLAG_C;
        if (a < b) return FLAG_N;
        return FLAG_C;
    }

    // ── ARMv7 VFPv3 无 VRINT：floor 走「VCVT 向零截断 + 负非整数修正」；fmod 走 libm ──

    /** FFLOOR：floorf（VCVT.S32.F32 向零截断 + 负非整数减一；超出 int 域返回自身；±0 保持符号）。 */
    public static float FFLOOR(final float v) {
        if (Float.isNaN(v) || Float.isInfinite(v)) return v;
        if (v == 0.0f) return v;
        if (v >= 2147483648.0f || v <= -2147483648.0f) return v;
        final int t = FTOSIZ(v);
        final float tf = (float) t;
        return tf > v ? (float) (t - 1) : tf;
    }

    /** DFLOOR：double 版 floor（VCVT 向零截断 + 修正；超出 long 域返回自身；±0 保持符号）。 */
    public static double DFLOOR(final double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return v;
        if (v == 0.0) return v;
        if (v >= 9.223372036854776E18 || v <= -9.223372036854776E18) return v;
        final long t = (long) v;
        final double td = (double) t;
        return td > v ? td - 1.0 : td;
    }

    /** FMOD：float 取余（fmod 语义：向零截断余数）。 */
    public static float FMOD(final float a, final float b) { return a % b; }

    /** D2F：double → float（VCVT.F32.F64，RN-even）。 */
    public static float D2F(final double v) { return (float) v; }

    /** F2D：float → double（精确扩展）。 */
    public static double F2D(final float v) { return (double) v; }

    /** L2F：64 位整数 → float（ARMv7 VFP 无 64 位整数转换，走运行时库；RN-even）。 */
    public static float L2F(final long v) { return (float) v; }

    /** I2D：int → double。 */
    public static double I2D(final int v) { return (double) v; }

    /** L2D：long → double（RN-even）。 */
    public static double L2D(final long v) { return (double) v; }

    /** DPOW：double 幂（ARMv7 走 libm pow）。 */
    public static double DPOW(final double a, final double b) { return Math.pow(a, b); }

    // ══════════════════════════════════════════════════════════════════
    // 十四、64 位寄存器对链（ARMv7 上 long 就是 RdLo:RdHi 对）
    // ══════════════════════════════════════════════════════════════════

    /** 64 位加法链：低位 ADDS → 高位 ADC（flags 为高位结果标志）。 */
    public static Result64 ADDS64(final long a, final long b, final int flags) {
        final int loA = (int) a;
        final int hiA = (int) (a >>> 32);
        final int loB = (int) b;
        final int hiB = (int) (b >>> 32);
        final AddWithCarryResult lo = AddWithCarry(loA, loB, false);
        final AddWithCarryResult hi = AddWithCarry(hiA, hiB, lo.carryOut);
        final long r = ((long) hi.value << 32) | (lo.value & 0xFFFFFFFFL);
        return new Result64(r, withNZCV(flags, hi.value, hi.carryOut, hi.overflow));
    }

    /** 64 位减法链：低位 SUBS → 高位 SBC。 */
    public static Result64 SUBS64(final long a, final long b, final int flags) {
        final int loA = (int) a;
        final int hiA = (int) (a >>> 32);
        final int loB = (int) b;
        final int hiB = (int) (b >>> 32);
        final AddWithCarryResult lo = AddWithCarry(loA, ~loB, true);
        final AddWithCarryResult hi = AddWithCarry(hiA, ~hiB, lo.carryOut);
        final long r = ((long) hi.value << 32) | (lo.value & 0xFFFFFFFFL);
        return new Result64(r, withNZCV(flags, hi.value, hi.carryOut, hi.overflow));
    }

    /** 64 位乘法链（低 64 位）：UMULL 低×低 → MLA 交叉项累加（ARMv7 上 long 乘法的实际路径）。 */
    public static long MUL64(final long a, final long b) {
        final int aLo = (int) a;
        final int aHi = (int) (a >>> 32);
        final int bLo = (int) b;
        final int bHi = (int) (b >>> 32);
        final long p0 = (aLo & 0xFFFFFFFFL) * (bLo & 0xFFFFFFFFL); // UMULL
        final int lo = (int) p0;
        int hi = (int) (p0 >>> 32);
        hi += aLo * bHi; // MLA 链第一环
        hi += aHi * bLo; // MLA 链第二环
        return ((long) hi << 32) | (lo & 0xFFFFFFFFL);
    }

    /** 64 位带符号乘法的高 64 位（SMMUL 链：128 位乘积的 hi）。 */
    public static long MUL64High(final long a, final long b) {
        return Math.multiplyHigh(a, b);
    }

    /** 64 位无符号乘法的高 64 位（ARMv7 无 64×64 指令，走运行时库 __aeabi_ldivmod 链）。 */
    public static long UMUL64High(final long a, final long b) {
        return Math.unsignedMultiplyHigh(a, b);
    }

    /** 64 位除法（ARMv7 无 64 位除法指令，走运行时库；语义与 Java long 除法一致）。 */
    public static long SDIV64(final long a, final long b) {
        if (b == 0) return 0;
        if (a == Long.MIN_VALUE && b == -1) return Long.MIN_VALUE;
        return a / b;
    }

    /** 64 位无符号除法。 */
    public static long UDIV64(final long a, final long b) {
        if (b == 0) return 0;
        return Long.divideUnsigned(a, b);
    }

    // ══════════════════════════════════════════════════════════════════
    // 十五、内部标志打包（N/Z/C/V 的「链条」写入点）
    // ══════════════════════════════════════════════════════════════════

    private static int withNZ(final int flags, final int result) {
        int f = flags & ~(FLAG_N | FLAG_Z);
        if (result < 0) f |= FLAG_N;
        if (result == 0) f |= FLAG_Z;
        return f;
    }

    private static int withNZ64(final int flags, final long result) {
        int f = flags & ~(FLAG_N | FLAG_Z);
        if (result < 0) f |= FLAG_N;
        if (result == 0L) f |= FLAG_Z;
        return f;
    }

    private static int withC(final int flags, final boolean carry) {
        return carry ? (flags | FLAG_C) : (flags & ~FLAG_C);
    }

    private static int withNZCV(final int flags, final int result, final boolean carry, final boolean overflow) {
        int f = withNZ(flags, result);
        f = carry ? (f | FLAG_C) : (f & ~FLAG_C);
        f = overflow ? (f | FLAG_V) : (f & ~FLAG_V);
        return f;
    }

    private static int withQ(final int flags, final boolean sat) {
        return sat ? (flags | FLAG_Q) : flags; // Q 是 sticky：只置不清
    }

    /** 调试：把 APSR 位掩码转成 NZCVQ 字符串（无标志返回 "-"）。 */
    public static String flagsToString(final int flags) {
        final StringBuilder sb = new StringBuilder();
        if (n(flags)) sb.append('N');
        if (z(flags)) sb.append('Z');
        if (c(flags)) sb.append('C');
        if (v(flags)) sb.append('V');
        if (q(flags)) sb.append('Q');
        return sb.length() == 0 ? "-" : sb.toString();
    }
}
