package net.MinecraftTools.coordinates;

import net.minecraft.client.gui.screens.worldselection.WorldMainSettingScreen;

/**
 * 🔧 MCRe「256bit 坐标」总开关。
 *
 * <p>开启后：
 * <ul>
 *   <li><b>基础三维噪声</b>（{@code BlendedNoise}）改用<b>折叠相位</b>采样 —— 把绝对坐标折回噪声格点的
 *       合法域（周期 2^42 格）⇒ 远处采样不再因 int 格点越界而崩坏（「平面边境之地」/「渐消之地」的根因）；</li>
 *   <li><b>气候通道</b>（{@code DensityFunctions.ShiftedNoise}）改用<b>绝对坐标</b>（double 投影）采样
 *       ⇒ 不再被 int 截断的方块坐标带偏。</li>
 * </ul>
 *
 * <p>默认关闭 ⇒ 行为与 26.2 原版逐位一致（零变化）。
 */
public final class Coordinate256Mode {

    private Coordinate256Mode() {
    }

    /** int 可表示的方块坐标上限（2³¹ − 1） */
    public static final double INT_BLOCK_LIMIT = 2147483647.0;

    /**
     * ⭐ 相机/玩家坐标是否<b>超出 int 可表示范围</b>（±2³¹ 格）。
     *
     * <p>方块级查询（{@code BlockPos.containing(...)}）会把 double 截断成 int ⇒ 远坐标下查到的是
     * 「镜像位置」的方块 ⇒ 亮度/水下效果/近平面流体判定全错 ⇒ 摄像机异常。
     *
     * @param x 绝对 X（double）
     * @param z 绝对 Z（double）
     * @return true = 超出 int 范围 ⇒ 禁止做方块级查询
     */
    public static boolean exceedsIntBlockRange(final double x, final double z) {
        return Math.abs(x) > INT_BLOCK_LIMIT || Math.abs(z) > INT_BLOCK_LIMIT;
    }

    /**
     * ⭐ 该实体是否<b>需要</b>精确位置（分级启用的判定）。
     *
     * <p>实体的方块/区块坐标（{@code blockPosition()} / {@code chunkPosition()}）是 <b>int</b> ⇒
     * 坐标超出 ±2³¹ 格时会被截断成「镜像位置」⇒ 交互、区块判定、AI 寻路全部跑偏。
     * 而实体的 double 坐标本身在 ±9×10¹⁵ 格内仍精确 ⇒ <b>只有 int 侧才是问题</b>。
     *
     * @param x 实体绝对 X（double）
     * @param z 实体绝对 Z（double）
     * @return true = 超出 int 可表示范围 ⇒ 需要精确位置
     */
    public static boolean needsPrecisePosition(final double x, final double z) {
        return Math.abs(x) > INT_BLOCK_LIMIT || Math.abs(z) > INT_BLOCK_LIMIT;
    }

    /**
     * 「256bit 坐标」是否开启。
     *
     * @return true = 开启
     */
    public static boolean enabled() {
        final WorldMainSettingScreen.FarLandsConfigData config = WorldMainSettingScreen.FarLandsConfigData.activeConfig;
        return config != null && config.enabled256bitCoordinates;
    }
}
