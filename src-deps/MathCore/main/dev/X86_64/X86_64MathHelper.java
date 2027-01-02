package dev.X86_64;

import java.math.BigInteger;

/**
 * X86_64MathHelper —— x86-64（IA-32e）数学运算的 Java 还原：全部走 x86 的溢出路径与链条。
 *
 * <p>「路径」= 溢出在哪条指令路径上产生（RFLAGS 的 CF/PF/AF/ZF/SF/OF 怎么算、ADC/SBB 怎么吃进位、
 * 移位/乘/除的边界语义）；「链条」= 溢出怎么沿链条传播（ADD→ADC 进位链、SUB→SBB 借位链、
 * MUL→RDX:RAX→DIV 乘除链、MULX+ADCX+ADOX 双独立进位链、IMUL→JO 溢出检测链、
 * 条件码→Jcc/SETcc/CMOVcc 链、x87/MXCSR 浮点 sticky 标志链）。
 *
 * <p>语义来源（Intel SDM Vol.1/2 + AMD64 手册）：
 * <ul>
 *   <li>RFLAGS 状态位：CF=bit0、PF=bit2、AF=bit4、ZF=bit6、SF=bit7、OF=bit11（DF=bit10）。</li>
 *   <li>加减族：OF = 最高位进位 in XOR 最高位进位 out；CF = 无符号进位/借位（减法 CF=borrow，
 *       与 ARM 的 C 语义相反）；AF = bit3 进位/借位；INC/DEC 不改 CF；NEG 的 CF = (操作数 != 0)。</li>
 *   <li>逻辑族：AND/OR/XOR/TEST 清 CF/OF，更新 SF/ZF/PF（AF 未定义，保留原值）。</li>
 *   <li>乘法：MUL 无符号（RDX:RAX，CF=OF=(高半!=0)）；IMUL 单操作数有符号（CF=OF=(高半!=低半符号扩展)）；
 *       IMUL 双/三操作数截断（CF=OF=(结果不能符号扩展)）；MULX 不修改任何标志。</li>
 *   <li>除法：DIV/IDIV 不设标志（未定义），除零或商溢出 → #DE（divideError=true）；
 *       IDIV 的 INT_MIN/-1 也 #DE；余数符号同被除数（向零截断）。</li>
 *   <li>移位：计数 mask 5 位（32 位及以下 0x1F），64 位 REX.W mask 0x3F；计数 0 不改任何标志；
 *       OF 只在计数 1 时有定义（SHL = MSB(结果) XOR CF；SHR = 原最高位；SAR = 0）；
 *       ROL/ROR/RCL/RCR 只改 CF/OF；SHLD/SHRD 的 OF 只在计数 1 定义（符号变化）。</li>
 *   <li>ADX：ADCX 只读写 CF、ADOX 只读写 OF（OF 被当作无符号进位位用），MULX 不改标志 → 双链可交错。</li>
 *   <li>浮点：MXCSR（IE/DE/ZE/OE/UE/PE sticky + 掩码 + RC 舍入控制 + FTZ/DAZ）的掩码响应；
 *       浮点→整数溢出 = 整数不定值（32 位 0x80000000、64 位 0x8000000000000000）+ IE；
 *       x87 状态字 + FIST 溢出不定值。</li>
 * </ul>
 *
 * <p>命名约定：方法名 = x86 指令助记符（全大写）；32 位 / 64 位后缀区分操作数宽度（x86-64 默认 32 位）；
 * 所有算术指令返回 {@link Result32}/{@link Result64}（值 + 新 RFLAGS）；flags 参数 = 进入指令前的 RFLAGS
 * （int 位掩码，位布局见 FLAG_*）。乘法返回 {@link MulResult32}/{@link MulResult64}（低/高半 + 标志），
 * 除法返回 {@link DivResult32}/{@link DivResult64}（商 + 余数 + divideError）。浮点返回带 MXCSR 的结果。
 *
 * <p>⚠ 与 Java 语义的关系：Java 的 int/long 溢出是 JLS 规定的模 2^n 回绕（与平台无关）；本类不改变
 * Java 语义，只是把 x86-64 硬件实际走过的「路径与链条」显式还原出来，供 256bit/宽化数学库做逐指令对照。
 */
public final class X86_64MathHelper {

    private X86_64MathHelper() {
    }

    // ══════════════════════════════════════════════════════════════════
    // 一、RFLAGS 标志位（x86-64：CF=0 PF=2 AF=4 ZF=6 SF=7 DF=10 OF=11）
    // ══════════════════════════════════════════════════════════════════

    /** Carry Flag：无符号进位（加法进位出 / 减法借位 = 1）。 */
    public static final int FLAG_CF = 1 << 0;
    /** Parity Flag：结果低 8 位 1 的个数为偶数。 */
    public static final int FLAG_PF = 1 << 2;
    /** Auxiliary Carry：bit3 向 bit4 的进位/借位（BCD 用）。 */
    public static final int FLAG_AF = 1 << 4;
    /** Zero Flag。 */
    public static final int FLAG_ZF = 1 << 6;
    /** Sign Flag：结果最高位。 */
    public static final int FLAG_SF = 1 << 7;
    /** Direction Flag（字符串指令方向）。 */
    public static final int FLAG_DF = 1 << 10;
    /** Overflow Flag：有符号溢出（最高位进位 in XOR 进位 out）。 */
    public static final int FLAG_OF = 1 << 11;

    /** 状态标志掩码（CF|PF|AF|ZF|SF|OF）。 */
    public static final int STATUS_MASK = FLAG_CF | FLAG_PF | FLAG_AF | FLAG_ZF | FLAG_SF | FLAG_OF;

    /** 条件码（x86 cc 编码 0..15）。 */
    public static final int COND_O = 0;
    public static final int COND_NO = 1;
    public static final int COND_B = 2; // C / NAE
    public static final int COND_AE = 3; // NB / NC
    public static final int COND_E = 4; // Z
    public static final int COND_NE = 5; // NZ
    public static final int COND_BE = 6; // NA
    public static final int COND_A = 7; // NBE
    public static final int COND_S = 8;
    public static final int COND_NS = 9;
    public static final int COND_P = 10; // PE
    public static final int COND_NP = 11; // PO
    public static final int COND_L = 12; // NGE
    public static final int COND_GE = 13; // NL
    public static final int COND_LE = 14; // NG
    public static final int COND_G = 15; // NLE

    // ══════════════════════════════════════════════════════════════════
    // 二、结果载体
    // ══════════════════════════════════════════════════════════════════

    /** 32 位结果 + RFLAGS。 */
    public record Result32(int value, int flags) {
        public boolean cf() { return (flags & FLAG_CF) != 0; }
        public boolean pf() { return (flags & FLAG_PF) != 0; }
        public boolean af() { return (flags & FLAG_AF) != 0; }
        public boolean zf() { return (flags & FLAG_ZF) != 0; }
        public boolean sf() { return (flags & FLAG_SF) != 0; }
        public boolean of() { return (flags & FLAG_OF) != 0; }
    }

    /** 64 位结果 + RFLAGS。 */
    public record Result64(long value, int flags) {
        public boolean cf() { return (flags & FLAG_CF) != 0; }
        public boolean pf() { return (flags & FLAG_PF) != 0; }
        public boolean af() { return (flags & FLAG_AF) != 0; }
        public boolean zf() { return (flags & FLAG_ZF) != 0; }
        public boolean sf() { return (flags & FLAG_SF) != 0; }
        public boolean of() { return (flags & FLAG_OF) != 0; }
    }

    /** 32 位乘法结果（EDX:EAX）+ RFLAGS。 */
    public record MulResult32(int lo, int hi, int flags) {
        public boolean cf() { return (flags & FLAG_CF) != 0; }
        public boolean of() { return (flags & FLAG_OF) != 0; }
    }

    /** 64 位乘法结果（RDX:RAX）+ RFLAGS。 */
    public record MulResult64(long lo, long hi, int flags) {
        public boolean cf() { return (flags & FLAG_CF) != 0; }
        public boolean of() { return (flags & FLAG_OF) != 0; }
    }

    /** MULX 结果（不修改标志）。 */
    public record MulPair(long lo, long hi) {
    }

    /** 32 位除法结果（EAX 商 / EDX 余数 / #DE）。 */
    public record DivResult32(int quotient, int remainder, boolean divideError, int flags) {
    }

    /** 64 位除法结果（RAX 商 / RDX 余数 / #DE）。 */
    public record DivResult64(long quotient, long remainder, boolean divideError, int flags) {
    }

    /** 单精度浮点结果 + MXCSR。 */
    public record FpResult32(float value, int mxcsr) {
    }

    /** 双精度浮点结果 + MXCSR。 */
    public record FpResult64(double value, int mxcsr) {
    }

    /** 浮点→32 位整数转换结果 + MXCSR。 */
    public record CvtResult32(int value, int mxcsr) {
    }

    /** 浮点→64 位整数转换结果 + MXCSR。 */
    public record CvtResult64(long value, int mxcsr) {
    }

    /** x87 整数转换结果（值 + 状态字）。 */
    public record X87IntResult(long value, int sw) {
    }

    // ══════════════════════════════════════════════════════════════════
    // 三、标志访问器与条件码（条件执行链）
    // ══════════════════════════════════════════════════════════════════

    public static boolean cf(final int flags) { return (flags & FLAG_CF) != 0; }
    public static boolean pf(final int flags) { return (flags & FLAG_PF) != 0; }
    public static boolean af(final int flags) { return (flags & FLAG_AF) != 0; }
    public static boolean zf(final int flags) { return (flags & FLAG_ZF) != 0; }
    public static boolean sf(final int flags) { return (flags & FLAG_SF) != 0; }
    public static boolean df(final int flags) { return (flags & FLAG_DF) != 0; }
    public static boolean of(final int flags) { return (flags & FLAG_OF) != 0; }

    /**
     * 条件码判定（x86 Jcc/SETcc/CMOVcc 的 cc 字段）：
     * O/NO 读 OF；B/AE 读 CF；E/NE 读 ZF；BE/A 读 CF+ZF；S/NS 读 SF；P/NP 读 PF；
     * L/GE 读 SF^OF；LE/G 读 ZF+(SF^OF)。
     */
    public static boolean conditionHolds(final int cc, final int flags) {
        final boolean cf = cf(flags);
        final boolean zf = zf(flags);
        final boolean sf = sf(flags);
        final boolean of = of(flags);
        final boolean pf = pf(flags);
        return switch (cc & 15) {
            case COND_O -> of;
            case COND_NO -> !of;
            case COND_B -> cf;
            case COND_AE -> !cf;
            case COND_E -> zf;
            case COND_NE -> !zf;
            case COND_BE -> cf || zf;
            case COND_A -> !cf && !zf;
            case COND_S -> sf;
            case COND_NS -> !sf;
            case COND_P -> pf;
            case COND_NP -> !pf;
            case COND_L -> sf != of;
            case COND_GE -> sf == of;
            case COND_LE -> zf || (sf != of);
            default -> !zf && (sf == of); // COND_G
        };
    }

    /** SETcc：条件成立写 1，否则 0（不改标志）。 */
    public static int SETcc(final int cc, final int flags) {
        return conditionHolds(cc, flags) ? 1 : 0;
    }

    /** CMOVcc（32 位）：条件成立取 src，否则保留 dest。 */
    public static int CMOVcc32(final int cc, final int dest, final int src, final int flags) {
        return conditionHolds(cc, flags) ? src : dest;
    }

    /** CMOVcc（64 位）。 */
    public static long CMOVcc64(final int cc, final long dest, final long src, final int flags) {
        return conditionHolds(cc, flags) ? src : dest;
    }

    // ══════════════════════════════════════════════════════════════════
    // 四、标志计算辅助
    // ══════════════════════════════════════════════════════════════════

    /** PF：结果低 8 位 1 的个数为偶数。 */
    public static boolean parity(final int value) {
        return (Integer.bitCount(value & 0xFF) & 1) == 0;
    }

    private static int withStatus32(final int flags, final int result, final boolean cf, final boolean of,
                                    final boolean af) {
        int f = flags & ~(FLAG_CF | FLAG_PF | FLAG_AF | FLAG_ZF | FLAG_SF | FLAG_OF);
        if (cf) f |= FLAG_CF;
        if (of) f |= FLAG_OF;
        if (af) f |= FLAG_AF;
        if (result == 0) f |= FLAG_ZF;
        if (result < 0) f |= FLAG_SF;
        if (parity(result)) f |= FLAG_PF;
        return f;
    }

    private static int withStatus64(final int flags, final long result, final boolean cf, final boolean of,
                                    final boolean af) {
        int f = flags & ~(FLAG_CF | FLAG_PF | FLAG_AF | FLAG_ZF | FLAG_SF | FLAG_OF);
        if (cf) f |= FLAG_CF;
        if (of) f |= FLAG_OF;
        if (af) f |= FLAG_AF;
        if (result == 0L) f |= FLAG_ZF;
        if (result < 0L) f |= FLAG_SF;
        if (parity((int) result)) f |= FLAG_PF;
        return f;
    }

    private static int withSZP32(final int flags, final int result) {
        int f = flags & ~(FLAG_PF | FLAG_ZF | FLAG_SF);
        if (result == 0) f |= FLAG_ZF;
        if (result < 0) f |= FLAG_SF;
        if (parity(result)) f |= FLAG_PF;
        return f;
    }

    private static int withSZP64(final int flags, final long result) {
        int f = flags & ~(FLAG_PF | FLAG_ZF | FLAG_SF);
        if (result == 0L) f |= FLAG_ZF;
        if (result < 0L) f |= FLAG_SF;
        if (parity((int) result)) f |= FLAG_PF;
        return f;
    }

    /** 逻辑指令：CF=0、OF=0、SF/ZF/PF 按结果；AF 未定义（保留原值）。 */
    private static int withLogic32(final int flags, final int result) {
        int f = withSZP32(flags & ~(FLAG_CF | FLAG_OF), result);
        return f;
    }

    private static int withLogic64(final int flags, final long result) {
        int f = withSZP64(flags & ~(FLAG_CF | FLAG_OF), result);
        return f;
    }

    /** 乘法/除法后 SF/ZF/AF/PF 未定义（保留原值），只写 CF/OF。 */
    private static int withCFOF(final int flags, final boolean cf, final boolean of) {
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (cf) f |= FLAG_CF;
        if (of) f |= FLAG_OF;
        return f;
    }

    private static int withCF(final int flags, final boolean carry) {
        return carry ? (flags | FLAG_CF) : (flags & ~FLAG_CF);
    }

    private static int withOF(final int flags, final boolean overflow) {
        return overflow ? (flags | FLAG_OF) : (flags & ~FLAG_OF);
    }

    // ══════════════════════════════════════════════════════════════════
    // 五、加减指令族（ADD/ADC/SUB/SBB/CMP/NEG/INC/DEC）
    // ══════════════════════════════════════════════════════════════════

    /** ADD 32：CF/OF/AF/SF/ZF/PF 全更新。 */
    public static Result32 ADD32(final int a, final int b, final int flags) {
        final long u = (a & 0xFFFFFFFFL) + (b & 0xFFFFFFFFL);
        final int r = (int) u;
        final boolean cf = (u >>> 32) != 0L;
        final boolean of = ((a ^ r) & (b ^ r)) < 0;
        final boolean af = ((a ^ b ^ r) & 0x10) != 0;
        return new Result32(r, withStatus32(flags, r, cf, of, af));
    }

    /** ADD 64。 */
    public static Result64 ADD64(final long a, final long b, final int flags) {
        final long r = a + b;
        final boolean cf = Long.compareUnsigned(r, a) < 0;
        final boolean of = ((a ^ r) & (b ^ r)) < 0L;
        final boolean af = ((a ^ b ^ r) & 0x10L) != 0L;
        return new Result64(r, withStatus64(flags, r, cf, of, af));
    }

    /** ADC 32：a + b + CF（进位链第二环）。 */
    public static Result32 ADC32(final int a, final int b, final int flags) {
        final int c = cf(flags) ? 1 : 0;
        final long u = (a & 0xFFFFFFFFL) + (b & 0xFFFFFFFFL) + c;
        final int r = (int) u;
        final boolean out = (u >>> 32) != 0L;
        final boolean of = ((a ^ r) & (b ^ r)) < 0;
        final boolean af = ((a ^ b ^ r) & 0x10) != 0;
        return new Result32(r, withStatus32(flags, r, out, of, af));
    }

    /** ADC 64。 */
    public static Result64 ADC64(final long a, final long b, final int flags) {
        final boolean c = cf(flags);
        final long s = a + b;
        final boolean c1 = Long.compareUnsigned(s, a) < 0;
        final long r = c ? s + 1L : s;
        final boolean c2 = c && r == 0L;
        final boolean out = c1 || c2;
        final boolean of = ((a ^ r) & (b ^ r)) < 0L;
        final boolean af = ((a ^ b ^ r) & 0x10L) != 0L;
        return new Result64(r, withStatus64(flags, r, out, of, af));
    }

    /** SUB 32：CF = 借位（a < b 无符号）。 */
    public static Result32 SUB32(final int a, final int b, final int flags) {
        final int r = a - b;
        final boolean borrow = Integer.compareUnsigned(a, b) < 0;
        final boolean of = ((a ^ b) & (a ^ r)) < 0;
        final boolean af = ((a ^ b ^ r) & 0x10) != 0;
        return new Result32(r, withStatus32(flags, r, borrow, of, af));
    }

    /** SUB 64。 */
    public static Result64 SUB64(final long a, final long b, final int flags) {
        final long r = a - b;
        final boolean borrow = Long.compareUnsigned(a, b) < 0;
        final boolean of = ((a ^ b) & (a ^ r)) < 0L;
        final boolean af = ((a ^ b ^ r) & 0x10L) != 0L;
        return new Result64(r, withStatus64(flags, r, borrow, of, af));
    }

    /** SBB 32：a - b - CF（借位链第二环）。 */
    public static Result32 SBB32(final int a, final int b, final int flags) {
        final int borrow = cf(flags) ? 1 : 0;
        final long u = (a & 0xFFFFFFFFL) - (b & 0xFFFFFFFFL) - borrow;
        final int r = (int) u;
        final boolean out = u < 0L;
        final boolean of = ((a ^ b) & (a ^ r)) < 0;
        final boolean af = ((a ^ b ^ r) & 0x10) != 0;
        return new Result32(r, withStatus32(flags, r, out, of, af));
    }

    /** SBB 64。 */
    public static Result64 SBB64(final long a, final long b, final int flags) {
        final boolean borrow = cf(flags);
        final long d = a - b;
        final boolean b1 = Long.compareUnsigned(a, b) < 0;
        final long r = borrow ? d - 1L : d;
        final boolean b2 = borrow && d == 0L;
        final boolean out = b1 || b2;
        final boolean of = ((a ^ b) & (a ^ r)) < 0L;
        final boolean af = ((a ^ b ^ r) & 0x10L) != 0L;
        return new Result64(r, withStatus64(flags, r, out, of, af));
    }

    /** CMP 32（= SUB 但不写目的，值 = 差）。 */
    public static Result32 CMP32(final int a, final int b, final int flags) {
        return SUB32(a, b, flags);
    }

    /** CMP 64。 */
    public static Result64 CMP64(final long a, final long b, final int flags) {
        return SUB64(a, b, flags);
    }

    /** NEG 32：0 - a；CF = (a != 0)，OF = (a == INT_MIN)。 */
    public static Result32 NEG32(final int a, final int flags) {
        final int r = -a;
        final boolean cf = a != 0;
        final boolean of = a == Integer.MIN_VALUE;
        final boolean af = (a & 0xF) != 0;
        return new Result32(r, withStatus32(flags, r, cf, of, af));
    }

    /** NEG 64。 */
    public static Result64 NEG64(final long a, final int flags) {
        final long r = -a;
        final boolean cf = a != 0L;
        final boolean of = a == Long.MIN_VALUE;
        final boolean af = (a & 0xFL) != 0L;
        return new Result64(r, withStatus64(flags, r, cf, of, af));
    }

    /** INC 32：**不改 CF**，OF = (a == INT_MAX)。 */
    public static Result32 INC32(final int a, final int flags) {
        final int r = a + 1;
        final boolean of = a == Integer.MAX_VALUE;
        final boolean af = (a & 0xF) == 0xF;
        int f = flags & ~(FLAG_PF | FLAG_AF | FLAG_ZF | FLAG_SF | FLAG_OF);
        if (of) f |= FLAG_OF;
        if (af) f |= FLAG_AF;
        return new Result32(r, withSZP32(f, r));
    }

    /** INC 64。 */
    public static Result64 INC64(final long a, final int flags) {
        final long r = a + 1L;
        final boolean of = a == Long.MAX_VALUE;
        final boolean af = (a & 0xFL) == 0xFL;
        int f = flags & ~(FLAG_PF | FLAG_AF | FLAG_ZF | FLAG_SF | FLAG_OF);
        if (of) f |= FLAG_OF;
        if (af) f |= FLAG_AF;
        return new Result64(r, withSZP64(f, r));
    }

    /** DEC 32：**不改 CF**，OF = (a == INT_MIN)。 */
    public static Result32 DEC32(final int a, final int flags) {
        final int r = a - 1;
        final boolean of = a == Integer.MIN_VALUE;
        final boolean af = (a & 0xF) == 0;
        int f = flags & ~(FLAG_PF | FLAG_AF | FLAG_ZF | FLAG_SF | FLAG_OF);
        if (of) f |= FLAG_OF;
        if (af) f |= FLAG_AF;
        return new Result32(r, withSZP32(f, r));
    }

    /** DEC 64。 */
    public static Result64 DEC64(final long a, final int flags) {
        final long r = a - 1L;
        final boolean of = a == Long.MIN_VALUE;
        final boolean af = (a & 0xFL) == 0L;
        int f = flags & ~(FLAG_PF | FLAG_AF | FLAG_ZF | FLAG_SF | FLAG_OF);
        if (of) f |= FLAG_OF;
        if (af) f |= FLAG_AF;
        return new Result64(r, withSZP64(f, r));
    }

    // ══════════════════════════════════════════════════════════════════
    // 六、逻辑指令族（AND/OR/XOR/TEST/NOT）
    // ══════════════════════════════════════════════════════════════════

    public static Result32 AND32(final int a, final int b, final int flags) {
        final int r = a & b;
        return new Result32(r, withLogic32(flags, r));
    }

    public static Result64 AND64(final long a, final long b, final int flags) {
        final long r = a & b;
        return new Result64(r, withLogic64(flags, r));
    }

    public static Result32 OR32(final int a, final int b, final int flags) {
        final int r = a | b;
        return new Result32(r, withLogic32(flags, r));
    }

    public static Result64 OR64(final long a, final long b, final int flags) {
        final long r = a | b;
        return new Result64(r, withLogic64(flags, r));
    }

    public static Result32 XOR32(final int a, final int b, final int flags) {
        final int r = a ^ b;
        return new Result32(r, withLogic32(flags, r));
    }

    public static Result64 XOR64(final long a, final long b, final int flags) {
        final long r = a ^ b;
        return new Result64(r, withLogic64(flags, r));
    }

    /** TEST 32（= AND 不写目的）。 */
    public static Result32 TEST32(final int a, final int b, final int flags) {
        return AND32(a, b, flags);
    }

    /** TEST 64。 */
    public static Result64 TEST64(final long a, final long b, final int flags) {
        return AND64(a, b, flags);
    }

    /** NOT 32：不改任何标志。 */
    public static int NOT32(final int a) { return ~a; }

    /** NOT 64：不改任何标志。 */
    public static long NOT64(final long a) { return ~a; }

    // ══════════════════════════════════════════════════════════════════
    // 七、数据传送与扩展（不改标志）
    // ══════════════════════════════════════════════════════════════════

    public static int MOV32(final int value) { return value; }
    public static long MOV64(final long value) { return value; }

    /** MOVSX r32, r/m8。 */
    public static int MOVSX8_32(final int value) { return (byte) value; }
    /** MOVSX r32, r/m16。 */
    public static int MOVSX16_32(final int value) { return (short) value; }
    /** MOVSX r64, r/m8。 */
    public static long MOVSX8_64(final long value) { return (byte) value; }
    /** MOVSX r64, r/m16。 */
    public static long MOVSX16_64(final long value) { return (short) value; }
    /** MOVSX r64, r/m32（= MOVSXD）。 */
    public static long MOVSX32_64(final int value) { return value; }
    /** MOVZX r32, r/m8。 */
    public static int MOVZX8_32(final int value) { return value & 0xFF; }
    /** MOVZX r32, r/m16。 */
    public static int MOVZX16_32(final int value) { return value & 0xFFFF; }
    /** MOVZX r64, r/m8。 */
    public static long MOVZX8_64(final long value) { return value & 0xFFL; }
    /** MOVZX r64, r/m16。 */
    public static long MOVZX16_64(final long value) { return value & 0xFFFFL; }
    /** MOVZX r64, r/m32。 */
    public static long MOVZX32_64(final int value) { return value & 0xFFFFFFFFL; }

    /** CBW：AL 符号扩展到 AX（低 8 → 16）。 */
    public static int CBW(final int al) { return (byte) al; }
    /** CWDE：AX 符号扩展到 EAX（低 16 → 32）。 */
    public static int CWDE(final int ax) { return (short) ax; }
    /** CDQE：EAX 符号扩展到 RAX。 */
    public static long CDQE(final int eax) { return eax; }
    /** CWD：AX 的符号填 DX（返回 DX 值 0 或 0xFFFF）。 */
    public static int CWD(final int ax) { return ax < 0 ? 0xFFFF : 0; }
    /** CDQ：EAX 的符号填 EDX。 */
    public static int CDQ(final int eax) { return eax < 0 ? -1 : 0; }
    /** CQO：RAX 的符号填 RDX。 */
    public static long CQO(final long rax) { return rax < 0L ? -1L : 0L; }

    /** XCHG 32（不改标志）。 */
    public static int[] XCHG32(final int a, final int b) { return new int[] {b, a}; }
    /** XCHG 64（不改标志）。 */
    public static long[] XCHG64(final long a, final long b) { return new long[] {b, a}; }

    /** LEA（不改标志）：base + index*scale + disp（32 位）。 */
    public static int LEA32(final int base, final int index, final int scale, final int disp) {
        return base + index * scale + disp;
    }

    /** LEA 64。 */
    public static long LEA64(final long base, final long index, final int scale, final long disp) {
        return base + index * scale + disp;
    }

    // ══════════════════════════════════════════════════════════════════
    // 八、移位与循环族（SHL/SHR/SAR/ROL/ROR/RCL/RCR/SHLD/SHRD）
    // ══════════════════════════════════════════════════════════════════

    /** SHL 32：计数 mask 0x1F；计数 0 不改标志；OF 仅计数 1 定义。 */
    public static Result32 SHL32(final int value, final int count, final int flags) {
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result32(value, flags);
        }
        final int r = value << c;
        final boolean carry = ((value >>> (32 - c)) & 1) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((r < 0) != carry)) f |= FLAG_OF;
        return new Result32(r, withSZP32(f, r));
    }

    /** SHL 64：计数 mask 0x3F。 */
    public static Result64 SHL64(final long value, final int count, final int flags) {
        final int c = count & 0x3F;
        if (c == 0) {
            return new Result64(value, flags);
        }
        final long r = value << c;
        final boolean carry = ((value >>> (64 - c)) & 1L) != 0L;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((r < 0L) != carry)) f |= FLAG_OF;
        return new Result64(r, withSZP64(f, r));
    }

    /** SHR 32。 */
    public static Result32 SHR32(final int value, final int count, final int flags) {
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result32(value, flags);
        }
        final int r = value >>> c;
        final boolean carry = ((value >>> (c - 1)) & 1) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && value < 0) f |= FLAG_OF;
        return new Result32(r, withSZP32(f, r));
    }

    /** SHR 64。 */
    public static Result64 SHR64(final long value, final int count, final int flags) {
        final int c = count & 0x3F;
        if (c == 0) {
            return new Result64(value, flags);
        }
        final long r = value >>> c;
        final boolean carry = ((value >>> (c - 1)) & 1L) != 0L;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && value < 0L) f |= FLAG_OF;
        return new Result64(r, withSZP64(f, r));
    }

    /** SAR 32。 */
    public static Result32 SAR32(final int value, final int count, final int flags) {
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result32(value, flags);
        }
        final int r = value >> c;
        final boolean carry = ((value >> (c - 1)) & 1) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        return new Result32(r, withSZP32(f, r));
    }

    /** SAR 64。 */
    public static Result64 SAR64(final long value, final int count, final int flags) {
        final int c = count & 0x3F;
        if (c == 0) {
            return new Result64(value, flags);
        }
        final long r = value >> c;
        final boolean carry = ((value >> (c - 1)) & 1L) != 0L;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        return new Result64(r, withSZP64(f, r));
    }

    /** ROL 32：只改 CF/OF；计数 0 不改标志。 */
    public static Result32 ROL32(final int value, final int count, final int flags) {
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result32(value, flags);
        }
        final int r = Integer.rotateLeft(value, c);
        final boolean carry = (r & 1) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((r < 0) != carry)) f |= FLAG_OF;
        return new Result32(r, f);
    }

    /** ROL 64。 */
    public static Result64 ROL64(final long value, final int count, final int flags) {
        final int c = count & 0x3F;
        if (c == 0) {
            return new Result64(value, flags);
        }
        final long r = Long.rotateLeft(value, c);
        final boolean carry = (r & 1L) != 0L;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((r < 0L) != carry)) f |= FLAG_OF;
        return new Result64(r, f);
    }

    /** ROR 32。 */
    public static Result32 ROR32(final int value, final int count, final int flags) {
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result32(value, flags);
        }
        final int r = Integer.rotateRight(value, c);
        final boolean carry = r < 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((r < 0) != (((r >>> 30) & 1) != 0))) f |= FLAG_OF;
        return new Result32(r, f);
    }

    /** ROR 64。 */
    public static Result64 ROR64(final long value, final int count, final int flags) {
        final int c = count & 0x3F;
        if (c == 0) {
            return new Result64(value, flags);
        }
        final long r = Long.rotateRight(value, c);
        final boolean carry = r < 0L;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((r < 0L) != (((r >>> 62) & 1L) != 0L))) f |= FLAG_OF;
        return new Result64(r, f);
    }

    /** RCL 32：33 位循环（CF 作为第 33 位）。 */
    public static Result32 RCL32(final int value, final int count, final int flags) {
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result32(value, flags);
        }
        int v = value;
        boolean carry = cf(flags);
        for (int i = 0; i < c; i++) {
            final boolean next = v < 0;
            v = (v << 1) | (carry ? 1 : 0);
            carry = next;
        }
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((v < 0) != carry)) f |= FLAG_OF;
        return new Result32(v, f);
    }

    /** RCL 64。 */
    public static Result64 RCL64(final long value, final int count, final int flags) {
        final int c = count & 0x3F;
        if (c == 0) {
            return new Result64(value, flags);
        }
        long v = value;
        boolean carry = cf(flags);
        for (int i = 0; i < c; i++) {
            final boolean next = v < 0L;
            v = (v << 1) | (carry ? 1L : 0L);
            carry = next;
        }
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((v < 0L) != carry)) f |= FLAG_OF;
        return new Result64(v, f);
    }

    /** RCR 32。 */
    public static Result32 RCR32(final int value, final int count, final int flags) {
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result32(value, flags);
        }
        int v = value;
        boolean carry = cf(flags);
        for (int i = 0; i < c; i++) {
            final boolean next = (v & 1) != 0;
            v = (v >>> 1) | (carry ? 0x80000000 : 0);
            carry = next;
        }
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((v < 0) != carry)) f |= FLAG_OF;
        return new Result32(v, f);
    }

    /** RCR 64。 */
    public static Result64 RCR64(final long value, final int count, final int flags) {
        final int c = count & 0x3F;
        if (c == 0) {
            return new Result64(value, flags);
        }
        long v = value;
        boolean carry = cf(flags);
        for (int i = 0; i < c; i++) {
            final boolean next = (v & 1L) != 0L;
            v = (v >>> 1) | (carry ? 0x8000000000000000L : 0L);
            carry = next;
        }
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((v < 0L) != carry)) f |= FLAG_OF;
        return new Result64(v, f);
    }

    /** SHLD 32：左移 dest 并把 src 高位补入；OF 仅计数 1 定义（符号变化）。 */
    public static Result32 SHLD32(final int dest, final int src, final int count, final int flags) {
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result32(dest, flags);
        }
        final int r = (dest << c) | (src >>> (32 - c));
        final boolean carry = ((dest >>> (32 - c)) & 1) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((dest ^ r) < 0)) f |= FLAG_OF;
        return new Result32(r, withSZP32(f, r));
    }

    /** SHLD 64。 */
    public static Result64 SHLD64(final long dest, final long src, final int count, final int flags) {
        final int c = count & 0x3F;
        if (c == 0) {
            return new Result64(dest, flags);
        }
        final long r = (dest << c) | (src >>> (64 - c));
        final boolean carry = ((dest >>> (64 - c)) & 1L) != 0L;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((dest ^ r) < 0L)) f |= FLAG_OF;
        return new Result64(r, withSZP64(f, r));
    }

    /** SHRD 32。 */
    public static Result32 SHRD32(final int dest, final int src, final int count, final int flags) {
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result32(dest, flags);
        }
        final int r = (dest >>> c) | (src << (32 - c));
        final boolean carry = ((dest >>> (c - 1)) & 1) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((dest ^ r) < 0)) f |= FLAG_OF;
        return new Result32(r, withSZP32(f, r));
    }

    /** SHRD 64。 */
    public static Result64 SHRD64(final long dest, final long src, final int count, final int flags) {
        final int c = count & 0x3F;
        if (c == 0) {
            return new Result64(dest, flags);
        }
        final long r = (dest >>> c) | (src << (64 - c));
        final boolean carry = ((dest >>> (c - 1)) & 1L) != 0L;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((dest ^ r) < 0L)) f |= FLAG_OF;
        return new Result64(r, withSZP64(f, r));
    }

    // ══════════════════════════════════════════════════════════════════
    // 九、位操作（BT/BTS/BTR/BTC）
    // ══════════════════════════════════════════════════════════════════

    /** BT 32：CF = 指定位（只改 CF）。 */
    public static Result32 BT32(final int value, final int bitIndex, final int flags) {
        final int bit = (value >>> (bitIndex & 31)) & 1;
        return new Result32(value, withCF(flags, bit != 0));
    }

    /** BT 64。 */
    public static Result64 BT64(final long value, final int bitIndex, final int flags) {
        final long bit = (value >>> (bitIndex & 63)) & 1L;
        return new Result64(value, withCF(flags, bit != 0L));
    }

    /** BTS 32：置位 + CF = 原位。 */
    public static Result32 BTS32(final int value, final int bitIndex, final int flags) {
        final int b = bitIndex & 31;
        final boolean old = ((value >>> b) & 1) != 0;
        return new Result32(value | (1 << b), withCF(flags, old));
    }

    /** BTR 32：清位 + CF = 原位。 */
    public static Result32 BTR32(final int value, final int bitIndex, final int flags) {
        final int b = bitIndex & 31;
        final boolean old = ((value >>> b) & 1) != 0;
        return new Result32(value & ~(1 << b), withCF(flags, old));
    }

    /** BTC 32：取反位 + CF = 原位。 */
    public static Result32 BTC32(final int value, final int bitIndex, final int flags) {
        final int b = bitIndex & 31;
        final boolean old = ((value >>> b) & 1) != 0;
        return new Result32(value ^ (1 << b), withCF(flags, old));
    }

    /** BTS 64。 */
    public static Result64 BTS64(final long value, final int bitIndex, final int flags) {
        final int b = bitIndex & 63;
        final boolean old = ((value >>> b) & 1L) != 0L;
        return new Result64(value | (1L << b), withCF(flags, old));
    }

    /** BTR 64。 */
    public static Result64 BTR64(final long value, final int bitIndex, final int flags) {
        final int b = bitIndex & 63;
        final boolean old = ((value >>> b) & 1L) != 0L;
        return new Result64(value & ~(1L << b), withCF(flags, old));
    }

    /** BTC 64。 */
    public static Result64 BTC64(final long value, final int bitIndex, final int flags) {
        final int b = bitIndex & 63;
        final boolean old = ((value >>> b) & 1L) != 0L;
        return new Result64(value ^ (1L << b), withCF(flags, old));
    }

    /** BSF 32：最低置位位索引（输入 0 时 ZF=1，结果未定义）。 */
    public static Result32 BSF32(final int value, final int flags) {
        if (value == 0) {
            return new Result32(0, flags | FLAG_ZF);
        }
        int f = flags & ~FLAG_ZF;
        return new Result32(Integer.numberOfTrailingZeros(value), f);
    }

    /** BSR 32：最高置位位索引（输入 0 时 ZF=1）。 */
    public static Result32 BSR32(final int value, final int flags) {
        if (value == 0) {
            return new Result32(0, flags | FLAG_ZF);
        }
        int f = flags & ~FLAG_ZF;
        return new Result32(31 - Integer.numberOfLeadingZeros(value), f);
    }

    /** BSF 64。 */
    public static Result64 BSF64(final long value, final int flags) {
        if (value == 0L) {
            return new Result64(0L, flags | FLAG_ZF);
        }
        int f = flags & ~FLAG_ZF;
        return new Result64(Long.numberOfTrailingZeros(value), f);
    }

    /** BSR 64。 */
    public static Result64 BSR64(final long value, final int flags) {
        if (value == 0L) {
            return new Result64(0L, flags | FLAG_ZF);
        }
        int f = flags & ~FLAG_ZF;
        return new Result64(63 - Long.numberOfLeadingZeros(value), f);
    }

    /** POPCNT 32（不改标志）。 */
    public static int POPCNT32(final int value) { return Integer.bitCount(value); }

    /** POPCNT 64（不改标志）。 */
    public static int POPCNT64(final long value) { return Long.bitCount(value); }

    /** TZCNT 32：尾随零（不改标志；输入 0 返回 32）。 */
    public static int TZCNT32(final int value) { return Integer.numberOfTrailingZeros(value); }

    /** LZCNT 32：前导零（不改标志；输入 0 返回 32）。 */
    public static int LZCNT32(final int value) { return Integer.numberOfLeadingZeros(value); }

    // ══════════════════════════════════════════════════════════════════
    // 十、乘法指令族（MUL/IMUL 单操作数/双操作数/三操作数/MULX）
    // ══════════════════════════════════════════════════════════════════

    /** MUL 32：EDX:EAX = EAX * src（无符号）；CF = OF = (EDX != 0)。 */
    public static MulResult32 MUL32(final int a, final int b, final int flags) {
        final long p = (a & 0xFFFFFFFFL) * (b & 0xFFFFFFFFL);
        final int lo = (int) p;
        final int hi = (int) (p >>> 32);
        final boolean overflow = hi != 0;
        return new MulResult32(lo, hi, withCFOF(flags, overflow, overflow));
    }

    /** IMUL 32 单操作数：EDX:EAX = EAX * src（有符号）；CF = OF = (EDX != 符号扩展(EAX))。 */
    public static MulResult32 IMUL32(final int a, final int b, final int flags) {
        final long p = (long) a * (long) b;
        final int lo = (int) p;
        final int hi = (int) (p >> 32);
        final boolean overflow = hi != (lo >> 31);
        return new MulResult32(lo, hi, withCFOF(flags, overflow, overflow));
    }

    /** IMUL 双操作数（32 位）：dst = dst * src（截断）；CF = OF = 结果不能符号扩展。 */
    public static Result32 IMUL2_32(final int a, final int b, final int flags) {
        final long p = (long) a * (long) b;
        final int lo = (int) p;
        final boolean overflow = p != (long) lo;
        return new Result32(lo, withCFOF(flags, overflow, overflow));
    }

    /** IMUL 三操作数（32 位）：dst = src * imm（截断）。 */
    public static Result32 IMUL3_32(final int a, final int imm, final int flags) {
        return IMUL2_32(a, imm, flags);
    }

    /** MUL 64：RDX:RAX = RAX * src（无符号）；CF = OF = (RDX != 0)。 */
    public static MulResult64 MUL64(final long a, final long b, final int flags) {
        final long lo = a * b;
        final long hi = Math.unsignedMultiplyHigh(a, b);
        final boolean overflow = hi != 0L;
        return new MulResult64(lo, hi, withCFOF(flags, overflow, overflow));
    }

    /** IMUL 64 单操作数：RDX:RAX = RAX * src（有符号）；CF = OF = (RDX != 符号扩展(RAX))。 */
    public static MulResult64 IMUL64(final long a, final long b, final int flags) {
        final long lo = a * b;
        final long hi = Math.multiplyHigh(a, b);
        final boolean overflow = hi != (lo >> 63);
        return new MulResult64(lo, hi, withCFOF(flags, overflow, overflow));
    }

    /** IMUL 双操作数（64 位）：截断；CF = OF = 结果不能符号扩展。 */
    public static Result64 IMUL2_64(final long a, final long b, final int flags) {
        final long lo = a * b;
        final long hi = Math.multiplyHigh(a, b);
        final boolean overflow = hi != (lo >> 63);
        return new Result64(lo, withCFOF(flags, overflow, overflow));
    }

    /** IMUL 三操作数（64 位）。 */
    public static Result64 IMUL3_64(final long a, final long imm, final int flags) {
        return IMUL2_64(a, imm, flags);
    }

    /** MULX 64（BMI2）：RDX:RAX = RAX * src；**不修改任何标志**。 */
    public static MulPair MULX64(final long a, final long b) {
        return new MulPair(a * b, Math.unsignedMultiplyHigh(a, b));
    }

    /** MULX 32（BMI2）：EDX:EAX = EAX * src；**不修改任何标志**（lo/hi 为零扩展的 32 位值）。 */
    public static MulPair MULX32(final int a, final int b) {
        final long p = (a & 0xFFFFFFFFL) * (b & 0xFFFFFFFFL);
        return new MulPair(p & 0xFFFFFFFFL, (p >>> 32) & 0xFFFFFFFFL);
    }

    /** IMUL 溢出检测链：单操作数结果高半是否非符号扩展（等价 JO 条件）。 */
    public static boolean imulOverflow32(final int a, final int b) {
        final long p = (long) a * (long) b;
        return (int) (p >> 32) != ((int) p >> 31);
    }

    /** IMUL 溢出检测链（64 位）。 */
    public static boolean imulOverflow64(final long a, final long b) {
        final long lo = a * b;
        return Math.multiplyHigh(a, b) != (lo >> 63);
    }

    // ══════════════════════════════════════════════════════════════════
    // 十一、除法指令族（DIV/IDIV）：除零或商溢出 → #DE（divideError）
    // ══════════════════════════════════════════════════════════════════

    /** DIV 32：EDX:EAX（64 位无符号） / src（32 位无符号）；商 EAX 余数 EDX。 */
    public static DivResult32 DIV32(final long dividend, final int divisor, final int flags) {
        if (divisor == 0) {
            return new DivResult32(0, 0, true, flags);
        }
        final long d = divisor & 0xFFFFFFFFL;
        final long q = Long.divideUnsigned(dividend, d);
        final long r = Long.remainderUnsigned(dividend, d);
        if ((q >>> 32) != 0L) {
            return new DivResult32(0, 0, true, flags);
        }
        return new DivResult32((int) q, (int) r, false, flags);
    }

    /** IDIV 32：EDX:EAX（64 位有符号） / src（32 位有符号）；INT_MIN/-1 也 #DE。 */
    public static DivResult32 IDIV32(final long dividend, final int divisor, final int flags) {
        if (divisor == 0) {
            return new DivResult32(0, 0, true, flags);
        }
        final long d = divisor;
        final long q = dividend / d;
        final long r = dividend % d;
        if (q < Integer.MIN_VALUE || q > Integer.MAX_VALUE) {
            return new DivResult32(0, 0, true, flags);
        }
        return new DivResult32((int) q, (int) r, false, flags);
    }

    /** DIV 64：RDX:RAX（128 位无符号 hi:lo） / src（64 位无符号）；商 RAX 余数 RDX。 */
    public static DivResult64 DIV64(final long lo, final long hi, final long divisor, final int flags) {
        if (divisor == 0L) {
            return new DivResult64(0L, 0L, true, flags);
        }
        final BigInteger dividend = unsigned128(hi, lo);
        final BigInteger d = unsigned64(divisor);
        final BigInteger[] qr = dividend.divideAndRemainder(d);
        if (qr[0].bitLength() > 64) {
            return new DivResult64(0L, 0L, true, flags);
        }
        return new DivResult64(qr[0].longValue(), qr[1].longValue(), false, flags);
    }

    /** IDIV 64：RDX:RAX（128 位有符号 hi:lo） / src（64 位有符号）；商超 64 位或除零 → #DE。 */
    public static DivResult64 IDIV64(final long lo, final long hi, final long divisor, final int flags) {
        if (divisor == 0L) {
            return new DivResult64(0L, 0L, true, flags);
        }
        final BigInteger dividend = signed128(hi, lo);
        final BigInteger d = BigInteger.valueOf(divisor);
        final BigInteger[] qr = dividend.divideAndRemainder(d);
        if (qr[0].compareTo(BigInteger.valueOf(Long.MIN_VALUE)) < 0
                || qr[0].compareTo(BigInteger.valueOf(Long.MAX_VALUE)) > 0) {
            return new DivResult64(0L, 0L, true, flags);
        }
        return new DivResult64(qr[0].longValue(), qr[1].longValue(), false, flags);
    }

    private static BigInteger unsigned64(final long v) {
        final BigInteger b = BigInteger.valueOf(v);
        return v < 0L ? b.add(BigInteger.ONE.shiftLeft(64)) : b;
    }

    private static BigInteger unsigned128(final long hi, final long lo) {
        return unsigned64(hi).shiftLeft(64).add(unsigned64(lo));
    }

    private static BigInteger signed128(final long hi, final long lo) {
        return BigInteger.valueOf(hi).shiftLeft(64).add(unsigned64(lo));
    }

    // ══════════════════════════════════════════════════════════════════
    // 十二、ADX 扩展（ADCX 只用 CF / ADOX 只用 OF）→ 双独立进位链
    // ══════════════════════════════════════════════════════════════════

    /** ADCX 32：dst = dst + src + CF；**只改 CF**（OF 保持）。 */
    public static Result32 ADCX32(final int a, final int b, final int flags) {
        final long u = (a & 0xFFFFFFFFL) + (b & 0xFFFFFFFFL) + (cf(flags) ? 1L : 0L);
        final int r = (int) u;
        return new Result32(r, withCF(flags, (u >>> 32) != 0L));
    }

    /** ADCX 64。 */
    public static Result64 ADCX64(final long a, final long b, final int flags) {
        final boolean c = cf(flags);
        final long s = a + b;
        final boolean c1 = Long.compareUnsigned(s, a) < 0;
        final long r = c ? s + 1L : s;
        final boolean c2 = c && r == 0L;
        return new Result64(r, withCF(flags, c1 || c2));
    }

    /** ADOX 32：dst = dst + src + OF；**只改 OF**（OF 在这里当无符号进位位用，CF 保持）。 */
    public static Result32 ADOX32(final int a, final int b, final int flags) {
        final long u = (a & 0xFFFFFFFFL) + (b & 0xFFFFFFFFL) + (of(flags) ? 1L : 0L);
        final int r = (int) u;
        return new Result32(r, withOF(flags, (u >>> 32) != 0L));
    }

    /** ADOX 64。 */
    public static Result64 ADOX64(final long a, final long b, final int flags) {
        final boolean c = of(flags);
        final long s = a + b;
        final boolean c1 = Long.compareUnsigned(s, a) < 0;
        final long r = c ? s + 1L : s;
        final boolean c2 = c && r == 0L;
        return new Result64(r, withOF(flags, c1 || c2));
    }

    // ══════════════════════════════════════════════════════════════════
    // 十三、64 位寄存器对链（ADDS→ADC 链的 32 位写法）
    // ══════════════════════════════════════════════════════════════════

    /** 32 位进位链的 64 位加法：ADD 低 32 → ADC 高 32（x86 的 32 位时代 long 加法）。 */
    public static Result64 ADD64_CHAIN(final int aLo, final int aHi, final int bLo, final int bHi, final int flags) {
        final Result32 low = ADD32(aLo, bLo, flags);
        final Result32 high = ADC32(aHi, bHi, low.flags());
        return new Result64(((long) high.value() << 32) | (low.value() & 0xFFFFFFFFL), high.flags());
    }

    /** 32 位借位链的 64 位减法：SUB 低 32 → SBB 高 32。 */
    public static Result64 SUB64_CHAIN(final int aLo, final int aHi, final int bLo, final int bHi, final int flags) {
        final Result32 low = SUB32(aLo, bLo, flags);
        final Result32 high = SBB32(aHi, bHi, low.flags());
        return new Result64(((long) high.value() << 32) | (low.value() & 0xFFFFFFFFL), high.flags());
    }

    // ══════════════════════════════════════════════════════════════════
    // 十四、SSE / AVX 浮点（MXCSR：sticky 标志 + 掩码 + RC + FTZ/DAZ）
    // ══════════════════════════════════════════════════════════════════

    /** MXCSR 异常标志（sticky，bit0..5）。 */
    public static final int MXCSR_IE = 1 << 0;
    public static final int MXCSR_DE = 1 << 1;
    public static final int MXCSR_ZE = 1 << 2;
    public static final int MXCSR_OE = 1 << 3;
    public static final int MXCSR_UE = 1 << 4;
    public static final int MXCSR_PE = 1 << 5;
    /** Denormals-Are-Zeros。 */
    public static final int MXCSR_DAZ = 1 << 6;
    /** 异常掩码（bit7..12）。 */
    public static final int MXCSR_IM = 1 << 7;
    public static final int MXCSR_DM = 1 << 8;
    public static final int MXCSR_ZM = 1 << 9;
    public static final int MXCSR_OM = 1 << 10;
    public static final int MXCSR_UM = 1 << 11;
    public static final int MXCSR_PM = 1 << 12;
    /** 舍入控制（bit13..14）。 */
    public static final int MXCSR_RC_SHIFT = 13;
    public static final int RC_NEAREST = 0;
    public static final int RC_DOWN = 1;
    public static final int RC_UP = 2;
    public static final int RC_ZERO = 3;
    /** Flush-To-Zero。 */
    public static final int MXCSR_FTZ = 1 << 15;
    /** 默认 MXCSR（0x1F80：全掩码 + 最近偶数）。 */
    public static final int MXCSR_DEFAULT = 0x1F80;

    /** 单精度最小正规格化数。 */
    public static final float FLT_MIN_NORMAL = Float.MIN_NORMAL;
    /** 双精度最小正规格化数。 */
    public static final double DBL_MIN_NORMAL = Double.MIN_NORMAL;
    /** 整数不定值（32 位）。 */
    public static final int INT_INDEFINITE = 0x80000000;
    /** 整数不定值（64 位）。 */
    public static final long LONG_INDEFINITE = 0x8000000000000000L;

    public static int mxcsrRC(final int mxcsr) {
        return (mxcsr >>> MXCSR_RC_SHIFT) & 3;
    }

    public static boolean mxcsrFlag(final int mxcsr, final int flag) {
        return (mxcsr & flag) != 0;
    }

    /** 按 RC 把 double 舍入为 float（含溢出边界响应：Inf 或最大有限值）。 */
    private static float roundToFloat(final double v, final int rc) {
        if (Double.isNaN(v)) {
            return Float.NaN;
        }
        if (Double.isInfinite(v)) {
            return (float) v;
        }
        if (rc == RC_NEAREST) {
            return (float) v;
        }
        float r = (float) v;
        if (Float.isInfinite(r)) {
            if (rc == RC_DOWN) {
                return v > 0 ? Float.MAX_VALUE : Float.NEGATIVE_INFINITY;
            }
            if (rc == RC_UP) {
                return v > 0 ? Float.POSITIVE_INFINITY : -Float.MAX_VALUE;
            }
            return v > 0 ? Float.MAX_VALUE : -Float.MAX_VALUE;
        }
        if (rc == RC_DOWN) {
            if (r > v) r = Math.nextDown(r);
        } else if (rc == RC_UP) {
            if (r < v) r = Math.nextUp(r);
        } else {
            if (v > 0 && r > v) r = Math.nextDown(r);
            if (v < 0 && r < v) r = Math.nextUp(r);
        }
        return r;
    }

    /** 单精度浮点舍入 + MXCSR 状态（溢出 OE、下溢 UE、精度 PE、FTZ、无效 IE）。 */
    private static FpResult32 roundFp32(final double exact, final boolean invalid, final int mxcsr) {
        int f = mxcsr;
        if (invalid || Double.isNaN(exact)) {
            f |= MXCSR_IE;
            return new FpResult32(Float.NaN, f);
        }
        final int rc = mxcsrRC(mxcsr);
        if (Double.isInfinite(exact)) {
            f |= MXCSR_OE | MXCSR_PE;
            return new FpResult32((float) exact, f);
        }
        final double abs = Math.abs(exact);
        if (abs > Float.MAX_VALUE) {
            f |= MXCSR_OE | MXCSR_PE;
            return new FpResult32(roundToFloat(exact, rc), f);
        }
        final boolean tiny = abs < (double) FLT_MIN_NORMAL;
        if (tiny && (mxcsr & MXCSR_FTZ) != 0) {
            f |= MXCSR_UE | MXCSR_PE;
            final float zero = exact < 0 ? -0.0f : 0.0f;
            return new FpResult32(zero, f);
        }
        float r = roundToFloat(exact, rc);
        if ((double) r != exact) {
            f |= MXCSR_PE;
        }
        if (tiny) {
            f |= MXCSR_UE;
        }
        return new FpResult32(r, f);
    }

    /** 双精度浮点舍入 + MXCSR 状态。 */
    private static FpResult64 roundFp64(final double v, final boolean invalid, final int mxcsr) {
        int f = mxcsr;
        if (invalid || Double.isNaN(v)) {
            f |= MXCSR_IE;
            return new FpResult64(Double.NaN, f);
        }
        if (Double.isInfinite(v)) {
            f |= MXCSR_OE | MXCSR_PE;
            return new FpResult64(v, f);
        }
        if (Math.abs(v) < DBL_MIN_NORMAL) {
            if ((mxcsr & MXCSR_FTZ) != 0) {
                f |= MXCSR_UE | MXCSR_PE;
                return new FpResult64(v < 0 ? -0.0 : 0.0, f);
            }
            f |= MXCSR_UE | MXCSR_PE;
            return new FpResult64(v, f);
        }
        return new FpResult64(v, f);
    }

    private static float daz32(final float v, final int mxcsr) {
        if ((mxcsr & MXCSR_DAZ) != 0 && v != 0.0f && Math.abs(v) < FLT_MIN_NORMAL) {
            return v < 0 ? -0.0f : 0.0f;
        }
        return v;
    }

    private static double daz64(final double v, final int mxcsr) {
        if ((mxcsr & MXCSR_DAZ) != 0 && v != 0.0 && Math.abs(v) < DBL_MIN_NORMAL) {
            return v < 0 ? -0.0 : 0.0;
        }
        return v;
    }

    /** ADDSS：单精度加（溢出/下溢/精度/无效按 MXCSR 掩码响应）。 */
    public static FpResult32 ADDSS(final float a, final float b, final int mxcsr) {
        final float x = daz32(a, mxcsr);
        final float y = daz32(b, mxcsr);
        final boolean invalid = Float.isNaN(x) || Float.isNaN(y) || (Float.isInfinite(x) && Float.isInfinite(y)
                && (x > 0) != (y > 0));
        return roundFp32((double) x + (double) y, invalid, mxcsr);
    }

    /** SUBSS。 */
    public static FpResult32 SUBSS(final float a, final float b, final int mxcsr) {
        final float x = daz32(a, mxcsr);
        final float y = daz32(b, mxcsr);
        final boolean invalid = Float.isNaN(x) || Float.isNaN(y) || (Float.isInfinite(x) && Float.isInfinite(y)
                && (x > 0) == (y > 0));
        return roundFp32((double) x - (double) y, invalid, mxcsr);
    }

    /** MULSS。 */
    public static FpResult32 MULSS(final float a, final float b, final int mxcsr) {
        final float x = daz32(a, mxcsr);
        final float y = daz32(b, mxcsr);
        final boolean invalid = Float.isNaN(x) || Float.isNaN(y)
                || (Float.isInfinite(x) && y == 0.0f) || (Float.isInfinite(y) && x == 0.0f);
        return roundFp32((double) x * (double) y, invalid, mxcsr);
    }

    /** DIVSS。 */
    public static FpResult32 DIVSS(final float a, final float b, final int mxcsr) {
        final float x = daz32(a, mxcsr);
        final float y = daz32(b, mxcsr);
        if (Float.isNaN(x) || Float.isNaN(y) || (x == 0.0f && y == 0.0f)
                || (Float.isInfinite(x) && Float.isInfinite(y))) {
            return new FpResult32(Float.NaN, mxcsr | MXCSR_IE);
        }
        if (y == 0.0f && x != 0.0f) {
            return new FpResult32(x > 0 == (Float.floatToRawIntBits(y) >= 0) ? Float.POSITIVE_INFINITY
                    : Float.NEGATIVE_INFINITY, mxcsr | MXCSR_ZE);
        }
        return roundFp32((double) x / (double) y, false, mxcsr);
    }

    /** SQRTSS。 */
    public static FpResult32 SQRTSS(final float a, final int mxcsr) {
        final float x = daz32(a, mxcsr);
        if (Float.isNaN(x) || x < 0.0f) {
            return new FpResult32(Float.NaN, mxcsr | MXCSR_IE);
        }
        return roundFp32(Math.sqrt(x), false, mxcsr);
    }

    /** ADDSD：双精度加。 */
    public static FpResult64 ADDSD(final double a, final double b, final int mxcsr) {
        final double x = daz64(a, mxcsr);
        final double y = daz64(b, mxcsr);
        final boolean invalid = Double.isNaN(x) || Double.isNaN(y) || (Double.isInfinite(x) && Double.isInfinite(y)
                && (x > 0) != (y > 0));
        return roundFp64(x + y, invalid, mxcsr);
    }

    /** SUBSD。 */
    public static FpResult64 SUBSD(final double a, final double b, final int mxcsr) {
        final double x = daz64(a, mxcsr);
        final double y = daz64(b, mxcsr);
        final boolean invalid = Double.isNaN(x) || Double.isNaN(y) || (Double.isInfinite(x) && Double.isInfinite(y)
                && (x > 0) == (y > 0));
        return roundFp64(x - y, invalid, mxcsr);
    }

    /** MULSD。 */
    public static FpResult64 MULSD(final double a, final double b, final int mxcsr) {
        final double x = daz64(a, mxcsr);
        final double y = daz64(b, mxcsr);
        final boolean invalid = Double.isNaN(x) || Double.isNaN(y)
                || (Double.isInfinite(x) && y == 0.0) || (Double.isInfinite(y) && x == 0.0);
        return roundFp64(x * y, invalid, mxcsr);
    }

    /** DIVSD。 */
    public static FpResult64 DIVSD(final double a, final double b, final int mxcsr) {
        final double x = daz64(a, mxcsr);
        final double y = daz64(b, mxcsr);
        if (Double.isNaN(x) || Double.isNaN(y) || (x == 0.0 && y == 0.0)
                || (Double.isInfinite(x) && Double.isInfinite(y))) {
            return new FpResult64(Double.NaN, mxcsr | MXCSR_IE);
        }
        if (y == 0.0 && x != 0.0) {
            return new FpResult64(x > 0 == (Double.doubleToRawLongBits(y) >= 0) ? Double.POSITIVE_INFINITY
                    : Double.NEGATIVE_INFINITY, mxcsr | MXCSR_ZE);
        }
        return roundFp64(x / y, false, mxcsr);
    }

    /** SQRTSD。 */
    public static FpResult64 SQRTSD(final double a, final int mxcsr) {
        final double x = daz64(a, mxcsr);
        if (Double.isNaN(x) || x < 0.0) {
            return new FpResult64(Double.NaN, mxcsr | MXCSR_IE);
        }
        return roundFp64(Math.sqrt(x), false, mxcsr);
    }

    /** COMISS：比较（QNaN 置 IE；结果标志 ZF/PF/CF：无序=111，大于=000，小于=001，等于=100）。 */
    public static Result32 COMISS32(final float a, final float b, final int flags) {
        return compareFlags(a, b, flags, true);
    }

    /** UCOMISS：比较（QNaN 不置 IE）。 */
    public static Result32 UCOMISS32(final float a, final float b, final int flags) {
        return compareFlags(a, b, flags, false);
    }

    /** COMISD。 */
    public static Result64 COMISD64(final double a, final double b, final int flags) {
        return compareFlags64(a, b, flags, true);
    }

    /** UCOMISD。 */
    public static Result64 UCOMISD64(final double a, final double b, final int flags) {
        return compareFlags64(a, b, flags, false);
    }

    private static Result32 compareFlags(final float a, final float b, final int flags, final boolean signalNaN) {
        int f = flags & ~(FLAG_CF | FLAG_PF | FLAG_ZF | FLAG_OF | FLAG_SF | FLAG_AF);
        if (Float.isNaN(a) || Float.isNaN(b)) {
            f |= FLAG_CF | FLAG_PF | FLAG_ZF;
            return new Result32(0, f);
        }
        if (a > b) {
            // greater: ZF=0 PF=0 CF=0
        } else if (a < b) {
            f |= FLAG_CF;
        } else {
            f |= FLAG_ZF;
        }
        return new Result32(0, f);
    }

    private static Result64 compareFlags64(final double a, final double b, final int flags,
                                           final boolean signalNaN) {
        int f = flags & ~(FLAG_CF | FLAG_PF | FLAG_ZF | FLAG_OF | FLAG_SF | FLAG_AF);
        if (Double.isNaN(a) || Double.isNaN(b)) {
            f |= FLAG_CF | FLAG_PF | FLAG_ZF;
            return new Result64(0L, f);
        }
        if (a < b) {
            f |= FLAG_CF;
        } else if (a == b) {
            f |= FLAG_ZF;
        }
        return new Result64(0L, f);
    }

    // ══════════════════════════════════════════════════════════════════
    // 十五、浮点→整数转换（不定值 = 0x80000000 / 0x8000000000000000）
    // ══════════════════════════════════════════════════════════════════

    /** 按 MXCSR.RC 把浮点舍入到整数（double 值）。 */
    private static double roundToInteger(final double v, final int rc) {
        if (rc == RC_NEAREST) {
            return Math.rint(v);
        }
        if (rc == RC_DOWN) {
            return Math.floor(v);
        }
        if (rc == RC_UP) {
            return Math.ceil(v);
        }
        return v < 0 ? Math.ceil(v) : Math.floor(v);
    }

    private static CvtResult32 cvtToInt32(final double v, final int mxcsr, final boolean truncate) {
        int f = mxcsr;
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            f |= MXCSR_IE;
            return new CvtResult32(INT_INDEFINITE, f);
        }
        final double t = truncate ? (v < 0 ? Math.ceil(v) : Math.floor(v)) : roundToInteger(v, mxcsrRC(mxcsr));
        if (t < -2147483648.0 || t > 2147483647.0) {
            f |= MXCSR_IE;
            return new CvtResult32(INT_INDEFINITE, f);
        }
        if (t != v) {
            f |= MXCSR_PE;
        }
        return new CvtResult32((int) t, f);
    }

    private static CvtResult64 cvtToInt64(final double v, final int mxcsr, final boolean truncate) {
        int f = mxcsr;
        if (Double.isNaN(v) || Double.isInfinite(v)) {
            f |= MXCSR_IE;
            return new CvtResult64(LONG_INDEFINITE, f);
        }
        final double t = truncate ? (v < 0 ? Math.ceil(v) : Math.floor(v)) : roundToInteger(v, mxcsrRC(mxcsr));
        if (t < -9223372036854775808.0 || t >= 9223372036854775808.0) {
            f |= MXCSR_IE;
            return new CvtResult64(LONG_INDEFINITE, f);
        }
        if (t != v) {
            f |= MXCSR_PE;
        }
        return new CvtResult64((long) t, f);
    }

    /** CVTTSS2SI（32 位）：截断；NaN/Inf/超范围 → 0x80000000 + IE。 */
    public static CvtResult32 CVTTSS2SI32(final float src, final int mxcsr) {
        return cvtToInt32(src, mxcsr, true);
    }

    /** CVTTSS2SI（64 位）。 */
    public static CvtResult64 CVTTSS2SI64(final float src, final int mxcsr) {
        return cvtToInt64(src, mxcsr, true);
    }

    /** CVTTSD2SI（32 位）。 */
    public static CvtResult32 CVTTSD2SI32(final double src, final int mxcsr) {
        return cvtToInt32(src, mxcsr, true);
    }

    /** CVTTSD2SI（64 位）。 */
    public static CvtResult64 CVTTSD2SI64(final double src, final int mxcsr) {
        return cvtToInt64(src, mxcsr, true);
    }

    /** CVTSS2SI（32 位）：按 MXCSR.RC 舍入。 */
    public static CvtResult32 CVTSS2SI32(final float src, final int mxcsr) {
        return cvtToInt32(src, mxcsr, false);
    }

    /** CVTSS2SI（64 位）。 */
    public static CvtResult64 CVTSS2SI64(final float src, final int mxcsr) {
        return cvtToInt64(src, mxcsr, false);
    }

    /** CVTSD2SI（32 位）。 */
    public static CvtResult32 CVTSD2SI32(final double src, final int mxcsr) {
        return cvtToInt32(src, mxcsr, false);
    }

    /** CVTSD2SI（64 位）。 */
    public static CvtResult64 CVTSD2SI64(final double src, final int mxcsr) {
        return cvtToInt64(src, mxcsr, false);
    }

    /** CVTSI2SS：整数→单精度（按 MXCSR.RC 舍入）。 */
    public static FpResult32 CVTSI2SS32(final int value, final int mxcsr) {
        return roundFp32(value, false, mxcsr);
    }

    /** CVTSI2SS（64 位源）。 */
    public static FpResult32 CVTSI2SS64(final long value, final int mxcsr) {
        return roundFp32((double) value, false, mxcsr);
    }

    /** CVTSI2SD：整数→双精度（精确）。 */
    public static FpResult64 CVTSI2SD32(final int value, final int mxcsr) {
        return new FpResult64(value, mxcsr);
    }

    /** CVTSI2SD（64 位源）。 */
    public static FpResult64 CVTSI2SD64(final long value, final int mxcsr) {
        return new FpResult64((double) value, mxcsr);
    }

    /** CVTSS2SD：单精度→双精度（精确）。 */
    public static FpResult64 CVTSS2SD(final float value, final int mxcsr) {
        return new FpResult64(value, mxcsr);
    }

    /** CVTSD2SS：双精度→单精度（按 MXCSR.RC 舍入，溢出/下溢按掩码响应）。 */
    public static FpResult32 CVTSD2SS(final double value, final int mxcsr) {
        return roundFp32(value, false, mxcsr);
    }

    // ══════════════════════════════════════════════════════════════════
    // 十六、x87 FPU 状态字（sticky 异常 + FIST 溢出不定值）
    // ══════════════════════════════════════════════════════════════════

    public static final int X87_IE = 1 << 0;
    public static final int X87_DE = 1 << 1;
    public static final int X87_ZE = 1 << 2;
    public static final int X87_OE = 1 << 3;
    public static final int X87_UE = 1 << 4;
    public static final int X87_PE = 1 << 5;
    public static final int X87_SF = 1 << 6;
    public static final int X87_ES = 1 << 7;
    public static final int X87_C0 = 1 << 8;
    public static final int X87_C1 = 1 << 9;
    public static final int X87_C2 = 1 << 10;
    public static final int X87_C3 = 1 << 14;
    public static final int X87_B = 1 << 15;

    /** FIST/FISTP（32 位）：默认 RN 舍入；NaN/Inf/超范围 → 整数不定值 0x80000000 + IE。 */
    public static X87IntResult FIST32(final double value, final int sw) {
        int f = sw;
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return new X87IntResult(INT_INDEFINITE, f | X87_IE);
        }
        final double t = Math.rint(value);
        if (t < -2147483648.0 || t > 2147483647.0) {
            return new X87IntResult(INT_INDEFINITE, f | X87_IE);
        }
        if (t != value) {
            f |= X87_PE;
        }
        return new X87IntResult((int) t, f);
    }

    /** FIST/FISTP（64 位）：溢出 → 0x8000000000000000 + IE。 */
    public static X87IntResult FIST64(final double value, final int sw) {
        int f = sw;
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return new X87IntResult(LONG_INDEFINITE, f | X87_IE);
        }
        final double t = Math.rint(value);
        if (t < -9223372036854775808.0 || t >= 9223372036854775808.0) {
            return new X87IntResult(LONG_INDEFINITE, f | X87_IE);
        }
        if (t != value) {
            f |= X87_PE;
        }
        return new X87IntResult((long) t, f);
    }

    /** x87 FADD/FSUB/FMUL/FDIV（双精度扩展近似）：溢出/无效置状态字 sticky 标志。 */
    public static X87IntResult x87Arithmetic(final double value, final int sw, final boolean invalid,
                                             final boolean divideByZero) {
        int f = sw;
        if (invalid) {
            f |= X87_IE;
        }
        if (divideByZero) {
            f |= X87_ZE;
        }
        if (!Double.isNaN(value) && !Double.isInfinite(value) && Math.abs(value) > Double.MAX_VALUE) {
            f |= X87_OE | X87_PE;
        }
        return new X87IntResult(Double.doubleToRawLongBits(value), f);
    }

    // ══════════════════════════════════════════════════════════════════
    // 十七、调试字符串
    // ══════════════════════════════════════════════════════════════════

    /** 把 RFLAGS 位掩码转成状态标志字符串（无标志返回 "-"）。 */
    public static String flagsToString(final int flags) {
        final StringBuilder sb = new StringBuilder();
        if (cf(flags)) sb.append("CF ");
        if (pf(flags)) sb.append("PF ");
        if (af(flags)) sb.append("AF ");
        if (zf(flags)) sb.append("ZF ");
        if (sf(flags)) sb.append("SF ");
        if (of(flags)) sb.append("OF ");
        return sb.length() == 0 ? "-" : sb.toString().trim();
    }

    /** 把 MXCSR 位掩码转成异常标志 + RC 字符串。 */
    public static String mxcsrToString(final int mxcsr) {
        final StringBuilder sb = new StringBuilder();
        if ((mxcsr & MXCSR_IE) != 0) sb.append("IE ");
        if ((mxcsr & MXCSR_DE) != 0) sb.append("DE ");
        if ((mxcsr & MXCSR_ZE) != 0) sb.append("ZE ");
        if ((mxcsr & MXCSR_OE) != 0) sb.append("OE ");
        if ((mxcsr & MXCSR_UE) != 0) sb.append("UE ");
        if ((mxcsr & MXCSR_PE) != 0) sb.append("PE ");
        sb.append("RC=").append(mxcsrRC(mxcsr));
        if ((mxcsr & MXCSR_FTZ) != 0) sb.append(" FTZ");
        if ((mxcsr & MXCSR_DAZ) != 0) sb.append(" DAZ");
        return sb.toString();
    }

    // ══════════════════════════════════════════════════════════════════
    // 十八、x86-64 64 位模式语义：8/16 位宽度（全宽度溢出路径）
    // ══════════════════════════════════════════════════════════════════

    /** 8 位结果（低 8 位有效）+ RFLAGS。 */
    public record Result8(int value, int flags) {
        public boolean cf() { return (flags & FLAG_CF) != 0; }
        public boolean pf() { return (flags & FLAG_PF) != 0; }
        public boolean af() { return (flags & FLAG_AF) != 0; }
        public boolean zf() { return (flags & FLAG_ZF) != 0; }
        public boolean sf() { return (flags & FLAG_SF) != 0; }
        public boolean of() { return (flags & FLAG_OF) != 0; }
    }

    /** 16 位结果（低 16 位有效）+ RFLAGS。 */
    public record Result16(int value, int flags) {
        public boolean cf() { return (flags & FLAG_CF) != 0; }
        public boolean pf() { return (flags & FLAG_PF) != 0; }
        public boolean af() { return (flags & FLAG_AF) != 0; }
        public boolean zf() { return (flags & FLAG_ZF) != 0; }
        public boolean sf() { return (flags & FLAG_SF) != 0; }
        public boolean of() { return (flags & FLAG_OF) != 0; }
    }

    /** 8 位乘法结果（AX = AH:AL，lo=AL，hi=AH）+ RFLAGS。 */
    public record MulResult16(int lo, int hi, int flags) {
        public boolean cf() { return (flags & FLAG_CF) != 0; }
        public boolean of() { return (flags & FLAG_OF) != 0; }
    }

    /** 8 位除法结果（AL 商 / AH 余数 / #DE）。 */
    public record DivResult8(int quotient, int remainder, boolean divideError, int flags) {
    }

    /** 16 位除法结果（AX 商 / DX 余数 / #DE）。 */
    public record DivResult16(int quotient, int remainder, boolean divideError, int flags) {
    }

    private static int withStatus8(final int flags, final int r, final boolean cf, final boolean of,
                                   final boolean af) {
        int f = flags & ~(FLAG_CF | FLAG_PF | FLAG_AF | FLAG_ZF | FLAG_SF | FLAG_OF);
        if (cf) f |= FLAG_CF;
        if (of) f |= FLAG_OF;
        if (af) f |= FLAG_AF;
        if ((r & 0xFF) == 0) f |= FLAG_ZF;
        if ((r & 0x80) != 0) f |= FLAG_SF;
        if ((Integer.bitCount(r & 0xFF) & 1) == 0) f |= FLAG_PF;
        return f;
    }

    private static int withStatus16(final int flags, final int r, final boolean cf, final boolean of,
                                    final boolean af) {
        int f = flags & ~(FLAG_CF | FLAG_PF | FLAG_AF | FLAG_ZF | FLAG_SF | FLAG_OF);
        if (cf) f |= FLAG_CF;
        if (of) f |= FLAG_OF;
        if (af) f |= FLAG_AF;
        if ((r & 0xFFFF) == 0) f |= FLAG_ZF;
        if ((r & 0x8000) != 0) f |= FLAG_SF;
        if ((Integer.bitCount(r & 0xFF) & 1) == 0) f |= FLAG_PF;
        return f;
    }

    private static int withSZP8(final int flags, final int r) {
        int f = flags & ~(FLAG_PF | FLAG_ZF | FLAG_SF);
        if ((r & 0xFF) == 0) f |= FLAG_ZF;
        if ((r & 0x80) != 0) f |= FLAG_SF;
        if ((Integer.bitCount(r & 0xFF) & 1) == 0) f |= FLAG_PF;
        return f;
    }

    private static int withSZP16(final int flags, final int r) {
        int f = flags & ~(FLAG_PF | FLAG_ZF | FLAG_SF);
        if ((r & 0xFFFF) == 0) f |= FLAG_ZF;
        if ((r & 0x8000) != 0) f |= FLAG_SF;
        if ((Integer.bitCount(r & 0xFF) & 1) == 0) f |= FLAG_PF;
        return f;
    }

    private static int withLogic8(final int flags, final int r) {
        return withSZP8(flags & ~(FLAG_CF | FLAG_OF), r);
    }

    private static int withLogic16(final int flags, final int r) {
        return withSZP16(flags & ~(FLAG_CF | FLAG_OF), r);
    }

    // ── 8 位加减 ──
    public static Result8 ADD8(final int a, final int b, final int flags) {
        final int x = a & 0xFF, y = b & 0xFF;
        final int sum = x + y;
        final int r = sum & 0xFF;
        final boolean cf = sum > 0xFF;
        final boolean of = (((x ^ r) & (y ^ r)) & 0x80) != 0;
        final boolean af = ((x ^ y ^ r) & 0x10) != 0;
        return new Result8(r, withStatus8(flags, r, cf, of, af));
    }

    public static Result8 ADC8(final int a, final int b, final int flags) {
        final int x = a & 0xFF, y = b & 0xFF;
        final int sum = x + y + (cf(flags) ? 1 : 0);
        final int r = sum & 0xFF;
        final boolean out = sum > 0xFF;
        final boolean of = (((x ^ r) & (y ^ r)) & 0x80) != 0;
        final boolean af = ((x ^ y ^ r) & 0x10) != 0;
        return new Result8(r, withStatus8(flags, r, out, of, af));
    }

    public static Result8 SUB8(final int a, final int b, final int flags) {
        final int x = a & 0xFF, y = b & 0xFF;
        final int diff = x - y;
        final int r = diff & 0xFF;
        final boolean borrow = diff < 0;
        final boolean of = (((x ^ y) & (x ^ r)) & 0x80) != 0;
        final boolean af = ((x ^ y ^ r) & 0x10) != 0;
        return new Result8(r, withStatus8(flags, r, borrow, of, af));
    }

    public static Result8 SBB8(final int a, final int b, final int flags) {
        final int x = a & 0xFF, y = b & 0xFF;
        final int diff = x - y - (cf(flags) ? 1 : 0);
        final int r = diff & 0xFF;
        final boolean borrow = diff < 0;
        final boolean of = (((x ^ y) & (x ^ r)) & 0x80) != 0;
        final boolean af = ((x ^ y ^ r) & 0x10) != 0;
        return new Result8(r, withStatus8(flags, r, borrow, of, af));
    }

    public static Result8 CMP8(final int a, final int b, final int flags) {
        return SUB8(a, b, flags);
    }

    public static Result8 NEG8(final int a, final int flags) {
        final int x = a & 0xFF;
        final int r = (-x) & 0xFF;
        final boolean cf = x != 0;
        final boolean of = x == 0x80;
        final boolean af = (x & 0xF) != 0;
        return new Result8(r, withStatus8(flags, r, cf, of, af));
    }

    public static Result8 INC8(final int a, final int flags) {
        final int x = a & 0xFF;
        final int r = (x + 1) & 0xFF;
        final boolean of = x == 0x7F;
        final boolean af = (x & 0xF) == 0xF;
        int f = flags & ~(FLAG_PF | FLAG_AF | FLAG_ZF | FLAG_SF | FLAG_OF);
        if (of) f |= FLAG_OF;
        if (af) f |= FLAG_AF;
        return new Result8(r, withSZP8(f, r));
    }

    public static Result8 DEC8(final int a, final int flags) {
        final int x = a & 0xFF;
        final int r = (x - 1) & 0xFF;
        final boolean of = x == 0x80;
        final boolean af = (x & 0xF) == 0;
        int f = flags & ~(FLAG_PF | FLAG_AF | FLAG_ZF | FLAG_SF | FLAG_OF);
        if (of) f |= FLAG_OF;
        if (af) f |= FLAG_AF;
        return new Result8(r, withSZP8(f, r));
    }

    // ── 16 位加减 ──
    public static Result16 ADD16(final int a, final int b, final int flags) {
        final int x = a & 0xFFFF, y = b & 0xFFFF;
        final int sum = x + y;
        final int r = sum & 0xFFFF;
        final boolean cf = sum > 0xFFFF;
        final boolean of = (((x ^ r) & (y ^ r)) & 0x8000) != 0;
        final boolean af = ((x ^ y ^ r) & 0x10) != 0;
        return new Result16(r, withStatus16(flags, r, cf, of, af));
    }

    public static Result16 ADC16(final int a, final int b, final int flags) {
        final int x = a & 0xFFFF, y = b & 0xFFFF;
        final int sum = x + y + (cf(flags) ? 1 : 0);
        final int r = sum & 0xFFFF;
        final boolean out = sum > 0xFFFF;
        final boolean of = (((x ^ r) & (y ^ r)) & 0x8000) != 0;
        final boolean af = ((x ^ y ^ r) & 0x10) != 0;
        return new Result16(r, withStatus16(flags, r, out, of, af));
    }

    public static Result16 SUB16(final int a, final int b, final int flags) {
        final int x = a & 0xFFFF, y = b & 0xFFFF;
        final int diff = x - y;
        final int r = diff & 0xFFFF;
        final boolean borrow = diff < 0;
        final boolean of = (((x ^ y) & (x ^ r)) & 0x8000) != 0;
        final boolean af = ((x ^ y ^ r) & 0x10) != 0;
        return new Result16(r, withStatus16(flags, r, borrow, of, af));
    }

    public static Result16 SBB16(final int a, final int b, final int flags) {
        final int x = a & 0xFFFF, y = b & 0xFFFF;
        final int diff = x - y - (cf(flags) ? 1 : 0);
        final int r = diff & 0xFFFF;
        final boolean borrow = diff < 0;
        final boolean of = (((x ^ y) & (x ^ r)) & 0x8000) != 0;
        final boolean af = ((x ^ y ^ r) & 0x10) != 0;
        return new Result16(r, withStatus16(flags, r, borrow, of, af));
    }

    public static Result16 CMP16(final int a, final int b, final int flags) {
        return SUB16(a, b, flags);
    }

    public static Result16 NEG16(final int a, final int flags) {
        final int x = a & 0xFFFF;
        final int r = (-x) & 0xFFFF;
        final boolean cf = x != 0;
        final boolean of = x == 0x8000;
        final boolean af = (x & 0xF) != 0;
        return new Result16(r, withStatus16(flags, r, cf, of, af));
    }

    public static Result16 INC16(final int a, final int flags) {
        final int x = a & 0xFFFF;
        final int r = (x + 1) & 0xFFFF;
        final boolean of = x == 0x7FFF;
        final boolean af = (x & 0xF) == 0xF;
        int f = flags & ~(FLAG_PF | FLAG_AF | FLAG_ZF | FLAG_SF | FLAG_OF);
        if (of) f |= FLAG_OF;
        if (af) f |= FLAG_AF;
        return new Result16(r, withSZP16(f, r));
    }

    public static Result16 DEC16(final int a, final int flags) {
        final int x = a & 0xFFFF;
        final int r = (x - 1) & 0xFFFF;
        final boolean of = x == 0x8000;
        final boolean af = (x & 0xF) == 0;
        int f = flags & ~(FLAG_PF | FLAG_AF | FLAG_ZF | FLAG_SF | FLAG_OF);
        if (of) f |= FLAG_OF;
        if (af) f |= FLAG_AF;
        return new Result16(r, withSZP16(f, r));
    }

    // ── 8/16 位逻辑 ──
    public static Result8 AND8(final int a, final int b, final int flags) {
        final int r = (a & b) & 0xFF;
        return new Result8(r, withLogic8(flags, r));
    }

    public static Result8 OR8(final int a, final int b, final int flags) {
        final int r = (a | b) & 0xFF;
        return new Result8(r, withLogic8(flags, r));
    }

    public static Result8 XOR8(final int a, final int b, final int flags) {
        final int r = (a ^ b) & 0xFF;
        return new Result8(r, withLogic8(flags, r));
    }

    public static Result8 TEST8(final int a, final int b, final int flags) {
        return AND8(a, b, flags);
    }

    public static int NOT8(final int a) { return (~a) & 0xFF; }

    public static Result16 AND16(final int a, final int b, final int flags) {
        final int r = (a & b) & 0xFFFF;
        return new Result16(r, withLogic16(flags, r));
    }

    public static Result16 OR16(final int a, final int b, final int flags) {
        final int r = (a | b) & 0xFFFF;
        return new Result16(r, withLogic16(flags, r));
    }

    public static Result16 XOR16(final int a, final int b, final int flags) {
        final int r = (a ^ b) & 0xFFFF;
        return new Result16(r, withLogic16(flags, r));
    }

    public static Result16 TEST16(final int a, final int b, final int flags) {
        return AND16(a, b, flags);
    }

    public static int NOT16(final int a) { return (~a) & 0xFFFF; }

    // ── 8 位移位（count mask 0x1F；RCL/RCR mod 9） ──
    public static Result8 SHL8(final int value, final int count, final int flags) {
        final int x = value & 0xFF;
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result8(x, flags);
        }
        final int r = (c >= 8) ? 0 : ((x << c) & 0xFF);
        final boolean carry = c < 8 && ((x >>> (8 - c)) & 1) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && (((r & 0x80) != 0) != carry)) f |= FLAG_OF;
        return new Result8(r, withSZP8(f, r));
    }

    public static Result8 SHR8(final int value, final int count, final int flags) {
        final int x = value & 0xFF;
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result8(x, flags);
        }
        final int r = (c >= 8) ? 0 : (x >>> c);
        final boolean carry = c < 8 && ((x >>> (c - 1)) & 1) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && (x & 0x80) != 0) f |= FLAG_OF;
        return new Result8(r, withSZP8(f, r));
    }

    public static Result8 SAR8(final int value, final int count, final int flags) {
        final int x = value & 0xFF;
        final int sx = (byte) x;
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result8(x, flags);
        }
        final int r = ((c >= 8) ? (sx >> 7) : (sx >> c)) & 0xFF;
        final boolean carry = ((c >= 8) ? (sx >> 7) : (sx >> (c - 1))) < 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        return new Result8(r, withSZP8(f, r));
    }

    public static Result8 ROL8(final int value, final int count, final int flags) {
        final int x = value & 0xFF;
        final int c = (count & 0x1F) % 8;
        if (c == 0) {
            return new Result8(x, flags);
        }
        final int r = ((x << c) | (x >>> (8 - c))) & 0xFF;
        final boolean carry = (r & 1) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && (((r & 0x80) != 0) != carry)) f |= FLAG_OF;
        return new Result8(r, f);
    }

    public static Result8 ROR8(final int value, final int count, final int flags) {
        final int x = value & 0xFF;
        final int c = (count & 0x1F) % 8;
        if (c == 0) {
            return new Result8(x, flags);
        }
        final int r = ((x >>> c) | (x << (8 - c))) & 0xFF;
        final boolean carry = (r & 0x80) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && (((r & 0x80) != 0) != (((r >>> 6) & 1) != 0))) f |= FLAG_OF;
        return new Result8(r, f);
    }

    public static Result8 RCL8(final int value, final int count, final int flags) {
        final int x = value & 0xFF;
        final int c = (count & 0x1F) % 9;
        if (c == 0) {
            return new Result8(x, flags);
        }
        int v = x;
        boolean carry = cf(flags);
        for (int i = 0; i < c; i++) {
            final boolean next = (v & 0x80) != 0;
            v = ((v << 1) | (carry ? 1 : 0)) & 0xFF;
            carry = next;
        }
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && (((v & 0x80) != 0) != carry)) f |= FLAG_OF;
        return new Result8(v, f);
    }

    public static Result8 RCR8(final int value, final int count, final int flags) {
        final int x = value & 0xFF;
        final int c = (count & 0x1F) % 9;
        if (c == 0) {
            return new Result8(x, flags);
        }
        int v = x;
        boolean carry = cf(flags);
        for (int i = 0; i < c; i++) {
            final boolean next = (v & 1) != 0;
            v = ((v >>> 1) | (carry ? 0x80 : 0)) & 0xFF;
            carry = next;
        }
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && (((v & 0x80) != 0) != carry)) f |= FLAG_OF;
        return new Result8(v, f);
    }

    // ── 16 位移位（count mask 0x1F；RCL/RCR mod 17） ──
    public static Result16 SHL16(final int value, final int count, final int flags) {
        final int x = value & 0xFFFF;
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result16(x, flags);
        }
        final int r = (c >= 16) ? 0 : ((x << c) & 0xFFFF);
        final boolean carry = c < 16 && ((x >>> (16 - c)) & 1) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && (((r & 0x8000) != 0) != carry)) f |= FLAG_OF;
        return new Result16(r, withSZP16(f, r));
    }

    public static Result16 SHR16(final int value, final int count, final int flags) {
        final int x = value & 0xFFFF;
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result16(x, flags);
        }
        final int r = (c >= 16) ? 0 : (x >>> c);
        final boolean carry = c < 16 && ((x >>> (c - 1)) & 1) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && (x & 0x8000) != 0) f |= FLAG_OF;
        return new Result16(r, withSZP16(f, r));
    }

    public static Result16 SAR16(final int value, final int count, final int flags) {
        final int x = value & 0xFFFF;
        final int sx = (short) x;
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result16(x, flags);
        }
        final int r = ((c >= 16) ? (sx >> 15) : (sx >> c)) & 0xFFFF;
        final boolean carry = ((c >= 16) ? (sx >> 15) : (sx >> (c - 1))) < 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        return new Result16(r, withSZP16(f, r));
    }

    public static Result16 ROL16(final int value, final int count, final int flags) {
        final int x = value & 0xFFFF;
        final int c = (count & 0x1F) % 16;
        if (c == 0) {
            return new Result16(x, flags);
        }
        final int r = ((x << c) | (x >>> (16 - c))) & 0xFFFF;
        final boolean carry = (r & 1) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && (((r & 0x8000) != 0) != carry)) f |= FLAG_OF;
        return new Result16(r, f);
    }

    public static Result16 ROR16(final int value, final int count, final int flags) {
        final int x = value & 0xFFFF;
        final int c = (count & 0x1F) % 16;
        if (c == 0) {
            return new Result16(x, flags);
        }
        final int r = ((x >>> c) | (x << (16 - c))) & 0xFFFF;
        final boolean carry = (r & 0x8000) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && (((r & 0x8000) != 0) != (((r >>> 14) & 1) != 0))) f |= FLAG_OF;
        return new Result16(r, f);
    }

    public static Result16 RCL16(final int value, final int count, final int flags) {
        final int x = value & 0xFFFF;
        final int c = (count & 0x1F) % 17;
        if (c == 0) {
            return new Result16(x, flags);
        }
        int v = x;
        boolean carry = cf(flags);
        for (int i = 0; i < c; i++) {
            final boolean next = (v & 0x8000) != 0;
            v = ((v << 1) | (carry ? 1 : 0)) & 0xFFFF;
            carry = next;
        }
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && (((v & 0x8000) != 0) != carry)) f |= FLAG_OF;
        return new Result16(v, f);
    }

    public static Result16 RCR16(final int value, final int count, final int flags) {
        final int x = value & 0xFFFF;
        final int c = (count & 0x1F) % 17;
        if (c == 0) {
            return new Result16(x, flags);
        }
        int v = x;
        boolean carry = cf(flags);
        for (int i = 0; i < c; i++) {
            final boolean next = (v & 1) != 0;
            v = ((v >>> 1) | (carry ? 0x8000 : 0)) & 0xFFFF;
            carry = next;
        }
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && (((v & 0x8000) != 0) != carry)) f |= FLAG_OF;
        return new Result16(v, f);
    }

    public static Result16 SHLD16(final int dest, final int src, final int count, final int flags) {
        final int d = dest & 0xFFFF, s = src & 0xFFFF;
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result16(d, flags);
        }
        if (c >= 16) {
            final int r = 0;
            return new Result16(r, withSZP16(flags & ~(FLAG_CF | FLAG_OF), r));
        }
        final int r = ((d << c) | (s >>> (16 - c))) & 0xFFFF;
        final boolean carry = ((d >>> (16 - c)) & 1) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((d ^ r) & 0x8000) != 0) f |= FLAG_OF;
        return new Result16(r, withSZP16(f, r));
    }

    public static Result16 SHRD16(final int dest, final int src, final int count, final int flags) {
        final int d = dest & 0xFFFF, s = src & 0xFFFF;
        final int c = count & 0x1F;
        if (c == 0) {
            return new Result16(d, flags);
        }
        if (c >= 16) {
            final int r = 0;
            return new Result16(r, withSZP16(flags & ~(FLAG_CF | FLAG_OF), r));
        }
        final int r = ((d >>> c) | (s << (16 - c))) & 0xFFFF;
        final boolean carry = ((d >>> (c - 1)) & 1) != 0;
        int f = flags & ~(FLAG_CF | FLAG_OF);
        if (carry) f |= FLAG_CF;
        if (c == 1 && ((d ^ r) & 0x8000) != 0) f |= FLAG_OF;
        return new Result16(r, withSZP16(f, r));
    }

    // ── 8/16 位乘法 ──
    public static MulResult16 MUL8(final int al, final int src, final int flags) {
        final int p = (al & 0xFF) * (src & 0xFF);
        final int lo = p & 0xFF;
        final int hi = (p >>> 8) & 0xFF;
        final boolean ov = hi != 0;
        return new MulResult16(lo, hi, withCFOF(flags, ov, ov));
    }

    public static MulResult16 IMUL8(final int al, final int src, final int flags) {
        final int p = (byte) al * (byte) src;
        final int lo = p & 0xFF;
        final int hi = (p >> 8) & 0xFF;
        final boolean ov = hi != (((lo & 0x80) != 0) ? 0xFF : 0);
        return new MulResult16(lo, hi, withCFOF(flags, ov, ov));
    }

    public static MulResult32 MUL16(final int ax, final int src, final int flags) {
        final long p = (ax & 0xFFFFL) * (src & 0xFFFFL);
        final int lo = (int) (p & 0xFFFFL);
        final int hi = (int) ((p >>> 16) & 0xFFFFL);
        final boolean ov = hi != 0;
        return new MulResult32(lo, hi, withCFOF(flags, ov, ov));
    }

    public static MulResult32 IMUL16(final int ax, final int src, final int flags) {
        final int p = (short) ax * (short) src;
        final int lo = p & 0xFFFF;
        final int hi = (p >> 16) & 0xFFFF;
        final boolean ov = hi != (((lo & 0x8000) != 0) ? 0xFFFF : 0);
        return new MulResult32(lo, hi, withCFOF(flags, ov, ov));
    }

    public static Result16 IMUL2_16(final int a, final int b, final int flags) {
        final int p = (short) a * (short) b;
        final int lo = p & 0xFFFF;
        final boolean ov = (short) p != (short) lo;
        return new Result16(lo, withCFOF(flags, ov, ov));
    }

    public static Result16 IMUL3_16(final int a, final int imm, final int flags) {
        return IMUL2_16(a, imm, flags);
    }

    // ── 8/16 位除法（#DE：除零或商溢出） ──
    public static DivResult8 DIV8(final int ax, final int divisor, final int flags) {
        final int d = divisor & 0xFF;
        if (d == 0) {
            return new DivResult8(0, 0, true, flags);
        }
        final int dividend = ax & 0xFFFF;
        final int q = dividend / d;
        final int r = dividend % d;
        if (q > 0xFF) {
            return new DivResult8(0, 0, true, flags);
        }
        return new DivResult8(q & 0xFF, r & 0xFF, false, flags);
    }

    public static DivResult8 IDIV8(final int ax, final int divisor, final int flags) {
        final int d = (byte) divisor;
        if (d == 0) {
            return new DivResult8(0, 0, true, flags);
        }
        final int dividend = (short) ax;
        final int q = dividend / d;
        final int r = dividend % d;
        if (q < -128 || q > 127) {
            return new DivResult8(0, 0, true, flags);
        }
        return new DivResult8(q & 0xFF, r & 0xFF, false, flags);
    }

    public static DivResult16 DIV16(final int dxax, final int divisor, final int flags) {
        final int d = divisor & 0xFFFF;
        if (d == 0) {
            return new DivResult16(0, 0, true, flags);
        }
        final long dividend = dxax & 0xFFFFFFFFL;
        final long q = dividend / d;
        final long r = dividend % d;
        if (q > 0xFFFFL) {
            return new DivResult16(0, 0, true, flags);
        }
        return new DivResult16((int) (q & 0xFFFFL), (int) (r & 0xFFFFL), false, flags);
    }

    public static DivResult16 IDIV16(final int dxax, final int divisor, final int flags) {
        final int d = (short) divisor;
        if (d == 0) {
            return new DivResult16(0, 0, true, flags);
        }
        final int dividend = dxax;
        final int q = dividend / d;
        final int r = dividend % d;
        if (q < -32768 || q > 32767) {
            return new DivResult16(0, 0, true, flags);
        }
        return new DivResult16(q & 0xFFFF, r & 0xFFFF, false, flags);
    }

    // ── 8/16 位位操作 ──
    public static Result8 BT8(final int value, final int bitIndex, final int flags) {
        return new Result8(value & 0xFF, withCF(flags, ((value >>> (bitIndex & 7)) & 1) != 0));
    }

    public static Result8 BTS8(final int value, final int bitIndex, final int flags) {
        final int b = bitIndex & 7;
        final boolean old = ((value >>> b) & 1) != 0;
        return new Result8((value | (1 << b)) & 0xFF, withCF(flags, old));
    }

    public static Result8 BTR8(final int value, final int bitIndex, final int flags) {
        final int b = bitIndex & 7;
        final boolean old = ((value >>> b) & 1) != 0;
        return new Result8((value & ~(1 << b)) & 0xFF, withCF(flags, old));
    }

    public static Result8 BTC8(final int value, final int bitIndex, final int flags) {
        final int b = bitIndex & 7;
        final boolean old = ((value >>> b) & 1) != 0;
        return new Result8((value ^ (1 << b)) & 0xFF, withCF(flags, old));
    }

    public static Result16 BT16(final int value, final int bitIndex, final int flags) {
        return new Result16(value & 0xFFFF, withCF(flags, ((value >>> (bitIndex & 15)) & 1) != 0));
    }

    public static Result16 BTS16(final int value, final int bitIndex, final int flags) {
        final int b = bitIndex & 15;
        final boolean old = ((value >>> b) & 1) != 0;
        return new Result16((value | (1 << b)) & 0xFFFF, withCF(flags, old));
    }

    public static Result16 BTR16(final int value, final int bitIndex, final int flags) {
        final int b = bitIndex & 15;
        final boolean old = ((value >>> b) & 1) != 0;
        return new Result16((value & ~(1 << b)) & 0xFFFF, withCF(flags, old));
    }

    public static Result16 BTC16(final int value, final int bitIndex, final int flags) {
        final int b = bitIndex & 15;
        final boolean old = ((value >>> b) & 1) != 0;
        return new Result16((value ^ (1 << b)) & 0xFFFF, withCF(flags, old));
    }

    public static Result16 BSF16(final int value, final int flags) {
        if ((value & 0xFFFF) == 0) {
            return new Result16(0, flags | FLAG_ZF);
        }
        return new Result16(Integer.numberOfTrailingZeros(value & 0xFFFF), flags & ~FLAG_ZF);
    }

    public static Result16 BSR16(final int value, final int flags) {
        if ((value & 0xFFFF) == 0) {
            return new Result16(0, flags | FLAG_ZF);
        }
        return new Result16(31 - Integer.numberOfLeadingZeros(value & 0xFFFF), flags & ~FLAG_ZF);
    }

    public static int POPCNT16(final int value) { return Integer.bitCount(value & 0xFFFF); }
    public static int TZCNT16(final int value) {
        final int v = value & 0xFFFF;
        return v == 0 ? 16 : Integer.numberOfTrailingZeros(v);
    }
    public static int LZCNT16(final int value) { return Integer.numberOfLeadingZeros(value & 0xFFFF) - 16; }

    // ══════════════════════════════════════════════════════════════════
    // 十九、64 位模式寄存器写语义（32 位写零扩展 / 8 16 位保留高位）
    // ══════════════════════════════════════════════════════════════════

    public static int readReg8(final long reg) { return (int) (reg & 0xFFL); }
    public static int readReg16(final long reg) { return (int) (reg & 0xFFFFL); }
    public static int readReg32(final long reg) { return (int) reg; }

    /** 写 8 位：保留高 56 位（8 位写不修改未写的高位）。 */
    public static long writeReg8(final long old, final int value) {
        return (old & ~0xFFL) | (value & 0xFFL);
    }

    /** 写 16 位：保留高 48 位。 */
    public static long writeReg16(final long old, final int value) {
        return (old & ~0xFFFFL) | (value & 0xFFFFL);
    }

    /** 写 32 位：**零扩展到 64 位**（高 32 位清零，old 的高半被丢弃）。 */
    public static long writeReg32(final long old, final int value) {
        return value & 0xFFFFFFFFL;
    }

    public static long writeReg64(final long old, final long value) {
        return value;
    }

    /** imm32 → 64：符号扩展（64 位指令的立即数/位移语义）。 */
    public static long imm32To64(final int imm) { return imm; }
    /** imm8 → 32：符号扩展。 */
    public static int imm8To32(final int imm) { return (byte) imm; }
    /** imm16 → 32：符号扩展。 */
    public static int imm16To32(final int imm) { return (short) imm; }

    /** 8/16/32 位结果用于 64 位地址计算前必须显式符号扩展（movsxd/cdqe 语义）。 */
    public static long signExtend8To64(final int value) { return (byte) value; }
    public static long signExtend16To64(final int value) { return (short) value; }
    public static long signExtend32To64(final int value) { return value; }

    /** LOOP：RCX 递减（不改标志）；非零则跳转。 */
    public static long LOOP(final long rcx) { return rcx - 1L; }
    public static boolean loopTaken(final long rcx) { return rcx != 0L; }

    // ══════════════════════════════════════════════════════════════════
    // 二十、canonical 地址（64 位模式地址溢出：非规范 → #GP / #SS）
    // ══════════════════════════════════════════════════════════════════

    /** 48 位虚拟地址（4 级页表）：bits 63..47 必须全等于 bit47。 */
    public static boolean isCanonical48(final long addr) {
        return (addr >> 47) == 0L || (addr >> 47) == -1L;
    }

    /** 57 位虚拟地址（LA57，5 级页表）：bits 63..56 必须全等于 bit56。 */
    public static boolean isCanonical57(final long addr) {
        return (addr >> 56) == 0L || (addr >> 56) == -1L;
    }

    /** 48 位 canonicalize：截取低 48 位并符号扩展回 64 位。 */
    public static long canonicalize48(final long addr) {
        return (addr << 16) >> 16;
    }

    /** 57 位 canonicalize。 */
    public static long canonicalize57(final long addr) {
        return (addr << 7) >> 7;
    }

    /** 访存/跳转的 canonical 检查：非规范 → #GP。 */
    public static boolean generalProtectionFault(final long addr) {
        return !isCanonical48(addr);
    }

    /** 栈引用（RSP/RBP）的 canonical 检查：非规范 → #SS。 */
    public static boolean stackFault(final long addr) {
        return !isCanonical48(addr);
    }

    /** LEA：只做移位加，**不做 canonical 检查**（纯算术，可算非规范值）。 */
    public static long LEA64_RAW(final long base, final long index, final int scale, final long disp) {
        return base + index * scale + disp;
    }

    // ══════════════════════════════════════════════════════════════════
    // 二十一、比较交换 / 交换加（CMPXCHG / XADD 的溢出链）
    // ══════════════════════════════════════════════════════════════════

    public record XaddResult32(int dest, int src, int flags) {
    }

    public record XaddResult64(long dest, long src, int flags) {
    }

    public record CmpxchgResult32(int dest, int accumulator, int flags) {
    }

    public record CmpxchgResult64(long dest, long accumulator, int flags) {
    }

    /** XADD 32：temp = dest + src；src = dest；dest = temp；flags = ADD 的标志。 */
    public static XaddResult32 XADD32(final int dest, final int src, final int flags) {
        final Result32 r = ADD32(dest, src, flags);
        return new XaddResult32(r.value(), dest, r.flags());
    }

    /** XADD 64。 */
    public static XaddResult64 XADD64(final long dest, final long src, final int flags) {
        final Result64 r = ADD64(dest, src, flags);
        return new XaddResult64(r.value(), dest, r.flags());
    }

    /** CMPXCHG 32：比较 accumulator 与 dest（SUB 标志）；相等 → dest=src；不等 → accumulator=dest。 */
    public static CmpxchgResult32 CMPXCHG32(final int accumulator, final int dest, final int src,
                                            final int flags) {
        final Result32 cmp = CMP32(accumulator, dest, flags);
        if (cmp.zf()) {
            return new CmpxchgResult32(src, accumulator, cmp.flags());
        }
        return new CmpxchgResult32(dest, dest, cmp.flags());
    }

    /** CMPXCHG 64。 */
    public static CmpxchgResult64 CMPXCHG64(final long accumulator, final long dest, final long src,
                                            final int flags) {
        final Result64 cmp = CMP64(accumulator, dest, flags);
        if (cmp.zf()) {
            return new CmpxchgResult64(src, accumulator, cmp.flags());
        }
        return new CmpxchgResult64(dest, dest, cmp.flags());
    }

}
