package net.MinecraftTools.coordinates;

import net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256;

/**
 * 🔧 MCRe「256bit 坐标」——256 位区块坐标（对应 1.18.1 BigInteger 版的 {@code BigChunkPos}）。
 *
 * <p><b>为什么是 256 位而不是 long</b>：long 只有 63 位有效整数（约 9.2×10¹⁸ 格区块），
 * 而本改版的偏移缩放（{@code WorldReposition}）可以把世界推到任意远；定长 256 位
 * （±1.16×10⁷⁷ 格区块）足以覆盖任何现实可达的坐标，同时保持**固定 48 字节、无堆分配**。
 *
 * <p><b>⚠ 与 {@code java.math.BigInteger} 的语义差异（本改版的刻意选择）</b>：
 * {@link IntRefactor256} 是<b>定长 256 位、溢出回绕</b>（算术保留低 256 位，按补码解释），
 * 而 {@code BigInteger} 是<b>任意精度、绝不回绕</b>。也就是说：
 * <ul>
 *   <li>1.18.1 BigInteger 版：坐标再大也只是"越来越慢"，不会算错；</li>
 *   <li>本改版：坐标超过 2²⁵⁵ 格区块会<b>回绕</b>（等价于"绕回世界另一端"）。</li>
 * </ul>
 * 选回绕而不是抛异常，是因为<b>回绕是确定性的、且与 Minecraft 原版 int 溢出行为同构</b>
 * （原版越界坐标也是回绕），且窗口重定位机制（{@link CoordinateFrame}）本来就保证
 * <b>局部坐标永远落在 int 范围内</b>，绝对坐标的回绕只在人为构造超远坐标时才会发生。
 *
 * <p><b>本类只做「坐标真值」</b>：热路径（采样/碰撞/渲染）一律走局部 int/double，
 * 详见 {@link CoordinateFrame}。
 *
 * @author MCRe NoiseFarlandsJava
 * @since 2026-11-28
 */
public record IntChunkPos(IntRefactor256 x, IntRefactor256 z) {

    /** 原点区块坐标 */
    public static final IntChunkPos ZERO = new IntChunkPos(IntRefactor256.ZERO, IntRefactor256.ZERO);

    public IntChunkPos {
        if (x == null || z == null) {
            throw new IllegalArgumentException("chunk coordinate components must not be null");
        }
    }

    /**
     * 由 long 构造（常规坐标的快路径）。
     *
     * @param x 区块 X
     * @param z 区块 Z
     * @return 256 位区块坐标
     */
    public static IntChunkPos of(final long x, final long z) {
        return new IntChunkPos(IntRefactor256.of(x), IntRefactor256.of(z));
    }

    /** 该区块的最小方块 X（= 区块坐标 × 16，左移 4 位在 256 位域内精确） */
    public IntRefactor256 minBlockX() {
        return this.x.shiftLeft(4);
    }

    /** 该区块的最小方块 Z */
    public IntRefactor256 minBlockZ() {
        return this.z.shiftLeft(4);
    }

    /**
     * 相对偏移（局部坐标语义，偏移量必须是 int —— 窗口内才允许）。
     *
     * @param dx 区块 X 偏移
     * @param dz 区块 Z 偏移
     * @return 偏移后的区块坐标
     */
    public IntChunkPos offset(final int dx, final int dz) {
        return new IntChunkPos(
            this.x.add(IntRefactor256.of(dx)),
            this.z.add(IntRefactor256.of(dz))
        );
    }

    /** 是否为零点区块 */
    public boolean isZero() {
        return this.x.isZero() && this.z.isZero();
    }

    @Override
    public String toString() {
        return "IntChunkPos[" + this.x + ", " + this.z + "]";
    }
}
