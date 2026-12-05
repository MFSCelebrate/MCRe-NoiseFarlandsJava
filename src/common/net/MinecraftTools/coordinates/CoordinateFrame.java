package net.MinecraftTools.coordinates;

import net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256;

/**
 * 🔧 MCRe「256bit 坐标」——<b>坐标窗口</b>：256 位绝对锚点 + int 局部坐标
 * （对应 1.18.1 BigInteger 版的 {@code WorldCoordinateFrame}）。
 *
 * <p><b>这是「无限世界」真正的引擎</b>：把绝对坐标拆成
 * <pre>{@code
 *   绝对区块坐标 = 锚点(256bit) + 局部区块坐标(int)
 * }</pre>
 * 于是：
 * <ul>
 *   <li><b>局部坐标永远是 int</b> → 集合键 / 数组下标 / AABB / 区块键全部零退化，
 *       热路径继续跑原生 int 与 double；</li>
 *   <li><b>绝对坐标永不溢出</b> → 玩家在世界里走多远都不会撞上 int/long 天花板；</li>
 *   <li>玩家走到窗口边缘时<b>把锚点整体搬家</b>（世界坐标系重定位），局部坐标归零 → 继续走。</li>
 * </ul>
 *
 * <p><b>与本改版 {@code WorldReposition}（偏移缩放）的关系：正交 ✅</b> ——
 * {@code WorldReposition} 改的是<b>地形生成器采样到的坐标</b>（生成什么地形），
 * 坐标窗口改的是<b>绝对坐标的记账基准</b>（坐标怎么表示）；两者互不干涉，可同时存在。
 *
 * <p><b>与本改版「窗口化分层生成」的关系：不同层级，可叠加 ✅</b> ——
 * 分层生成管的是<b>哪些 section 要生成/释放</b>（生成窗口），
 * 坐标窗口管的是<b>实体/存档/协议的绝对坐标</b>（坐标系原点）。
 *
 * @author MCRe NoiseFarlandsJava
 * @since 2026-11-28
 */
public record CoordinateFrame(IntChunkPos origin) {

    /** 恒等窗口（锚点在原点）——此时局部坐标 == 绝对坐标 */
    public static final CoordinateFrame IDENTITY = new CoordinateFrame(IntChunkPos.ZERO);

    /** Java int 下界（−2³¹） */
    private static final IntRefactor256 INT_MIN = IntRefactor256.of(Integer.MIN_VALUE);

    /** Java int 上界（2³¹−1） */
    private static final IntRefactor256 INT_MAX = IntRefactor256.of(Integer.MAX_VALUE);

    /** 局部区块坐标超出 int 范围时抛出（说明该坐标不属于本窗口） */
    public static final class LocalOverflowException extends IllegalArgumentException {
        LocalOverflowException(final String message) {
            super(message);
        }
    }

    public CoordinateFrame {
        if (origin == null) {
            throw new IllegalArgumentException("frame origin must not be null");
        }
    }

    /** 是否为恒等窗口 */
    public boolean isIdentity() {
        return this.origin.isZero();
    }

    /**
     * 局部区块坐标 → 绝对区块坐标。
     *
     * @param localX 局部区块 X（int 语义）
     * @param localZ 局部区块 Z（int 语义）
     * @return 绝对区块坐标（256 位）
     */
    public IntChunkPos toAbsoluteChunk(final int localX, final int localZ) {
        if (this.isIdentity()) {
            return IntChunkPos.of(localX, localZ);
        }

        return new IntChunkPos(
            this.origin.x().add(IntRefactor256.of(localX)),
            this.origin.z().add(IntRefactor256.of(localZ))
        );
    }

    /**
     * 绝对区块坐标 → 局部区块 X。
     *
     * @param absolute 绝对区块坐标
     * @return 局部区块 X
     * @throws LocalOverflowException 该绝对坐标超出本窗口的局部 int 范围
     */
    public int toLocalChunkX(final IntChunkPos absolute) {
        if (this.isIdentity()) {
            return exactInt(absolute.x(), "X");
        }

        return exactInt(absolute.x().subtract(this.origin.x()), "X");
    }

    /**
     * 绝对区块坐标 → 局部区块 Z。
     *
     * @param absolute 绝对区块坐标
     * @return 局部区块 Z
     * @throws LocalOverflowException 该绝对坐标超出本窗口的局部 int 范围
     */
    public int toLocalChunkZ(final IntChunkPos absolute) {
        if (this.isIdentity()) {
            return exactInt(absolute.z(), "Z");
        }

        return exactInt(absolute.z().subtract(this.origin.z()), "Z");
    }

    /**
     * 把 256 位值精确收进 int（越界即抛异常，绝不静默截断）。
     *
     * @param value 256 位值
     * @param axis  轴名（异常信息用）
     * @return int 值
     */
    public static int exactInt(final IntRefactor256 value, final String axis) {
        if (!fitsInInt(value)) {
            throw new LocalOverflowException(
                "coordinate axis " + axis + " does not fit in int: " + value
            );
        }

        return value.toInt();
    }

    /**
     * 判断 256 位值能否精确放进 Java int（范围 [−2³¹, 2³¹−1]）。
     *
     * <p>{@link IntRefactor256#bitLength()} 给的是<b>无符号幅值</b>位长：正数 ≤31 位、
     * 负数 ≤32 位才落在 int 范围内（−2³¹ 的幅值位长是 32）。
     *
     * @param value 256 位值
     * @return true = 可精确放进 int
     */
    public static boolean fitsInInt(final IntRefactor256 value) {
        return value.compareTo(INT_MIN) >= 0 && value.compareTo(INT_MAX) <= 0;
    }

    /**
     * 绝对区块坐标 → 局部区块键（沿用 vanilla 的 32+32 打包，局部坐标是 int ⇒ 键仍是原生 long）。
     *
     * @param absolute 绝对区块坐标
     * @return 局部区块键
     * @throws LocalOverflowException 超出本窗口的局部 int 范围
     */
    public long toLocalChunkKey(final IntChunkPos absolute) {
        final int localX = this.toLocalChunkX(absolute);
        final int localZ = this.toLocalChunkZ(absolute);
        return (localX & 0xFFFFFFFFL) | ((localZ & 0xFFFFFFFFL) << 32);
    }

    /**
     * 局部区块键 → 局部区块坐标。
     *
     * @param key 局部区块键
     * @return 局部区块 X / Z（长度 2 的数组：[x, z]）
     */
    public static int[] fromLocalChunkKey(final long key) {
        return new int[] {(int) key, (int) (key >> 32)};
    }

    @Override
    public String toString() {
        return "CoordinateFrame[origin=" + this.origin + "]";
    }
}
