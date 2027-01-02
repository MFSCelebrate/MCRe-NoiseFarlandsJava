package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld;

import java.util.function.IntUnaryOperator;

/**
 * 🔧 MCRe：WorldReposition 偏移缩放桥（bedrockgen 纯 Java，不依赖 Minecraft 包）。
 *
 * <p>由 {@code MCBedrockGenPipeline#syncConfig} 从主线 {@code WorldReposition} 注入（照
 * {@code BedrockWrap.restoreMCBEFarlands} 的静态字段模式）——bedrockgen 保持无 MC 依赖。
 *
 * <p>三套坐标域对应主线的三个接入点：
 * <ul>
 *   <li><b>主变换</b>（blockX/blockY/blockZ/quartX/quartZ/cellY）：气候、密度（LegacyBlendedNoise）、
 *       洞穴、含水层、矿脉间隙噪声——对应主线 DensityFunctions/BlendedNoise 的 reposition；</li>
 *   <li><b>surface 变换</b>（surfaceBlockX/surfaceBlockZ）：表面噪声（depth/frozen/swamp/iceberg/badlands/
 *       clay_bands）——对应 WorldReposition.repositionSurface（受 surfaceNoiseOffset 开关控制）；</li>
 *   <li><b>梯度 Y</b>（gradientY）：Y 海拔梯度（对应 YClampedGradient）——受 enabledYClampedGradientOffset
 *       开关控制；<b>海平面/熔岩面</b>（level）——对应 createFluidPicker 的 inverseY，同受该开关控制。</li>
 * </ul>
 *
 * <p>恒等（AxisTransform 为 null）时全部走原表达式（例如 quartX 仍是 {@code (float)(block >> 2)} 整数移位），
 * 保证位型参考值测试逐位不变。状态用单个 volatile 快照原子发布（并发 worldgen 读到的是一致的一组变换）。
 */
public final class BedrockReposition {
    /** 单轴坐标变换：世界坐标（方块坐标）→ 采样坐标。null 表示恒等。 */
    @FunctionalInterface
    public interface AxisTransform {
        double at(long coord);
    }

    private record State(
            AxisTransform x,
            AxisTransform y,
            AxisTransform z,
            AxisTransform surfaceX,
            AxisTransform surfaceZ,
            boolean yGradient,
            IntUnaryOperator level) {
        static final State IDENTITY = new State(null, null, null, null, null, false, null);
    }

    private static volatile State state = State.IDENTITY;

    private BedrockReposition() {
    }

    /** 注入变换（全部 null / false = 恒等）。由管线在 syncConfig 调用。 */
    public static void set(final AxisTransform x, final AxisTransform y, final AxisTransform z,
                           final AxisTransform surfaceX, final AxisTransform surfaceZ,
                           final boolean yGradient, final IntUnaryOperator level) {
        state = new State(x, y, z, surfaceX, surfaceZ, yGradient, level);
    }

    /** 复位为恒等（测试 / 管线关闭时用）。 */
    public static void reset() {
        state = State.IDENTITY;
    }

    /** 主变换是否有任意轴生效（LegacyBlendedNoise 走变换网格用）。 */
    public static boolean hasMainTransform() {
        final State s = state;
        return s.x != null || s.y != null || s.z != null;
    }

    /** 表面变换是否生效（PerlinSimplex.addRegion 走变换网格用）。 */
    public static boolean hasSurfaceTransform() {
        final State s = state;
        return s.surfaceX != null || s.surfaceZ != null;
    }

    // ═════════════════ 主变换（方块坐标 → float 采样坐标） ═════════════════

    public static float blockX(final long blockX) {
        final AxisTransform t = state.x;
        return t == null ? (float) blockX : (float) t.at(blockX);
    }

    public static float blockY(final long blockY) {
        final AxisTransform t = state.y;
        return t == null ? (float) blockY : (float) t.at(blockY);
    }

    public static float blockZ(final long blockZ) {
        final AxisTransform t = state.z;
        return t == null ? (float) blockZ : (float) t.at(blockZ);
    }

    /** 方块坐标 → quart 采样坐标（= reposition(block) / 4；恒等时保持原整数移位 block >> 2）。 */
    public static float quartX(final long blockX) {
        final AxisTransform t = state.x;
        return t == null ? (float) (blockX >> 2) : (float) (t.at(blockX) * 0.25);
    }

    public static float quartZ(final long blockZ) {
        final AxisTransform t = state.z;
        return t == null ? (float) (blockZ >> 2) : (float) (t.at(blockZ) * 0.25);
    }

    /** 方块 Y → 8 格 cell 坐标（LegacyBlendedNoise 的 cell Y 域；恒等时保持 blockY >> 3）。 */
    public static float cellY(final long blockY) {
        final AxisTransform t = state.y;
        return t == null ? (float) (blockY >> 3) : (float) (t.at(blockY) * 0.125);
    }

    // ═════════════════ 表面变换（surfaceNoiseOffset） ═════════════════

    public static float surfaceBlockX(final long blockX) {
        final AxisTransform t = state.surfaceX;
        return t == null ? (float) blockX : (float) t.at(blockX);
    }

    public static float surfaceBlockZ(final long blockZ) {
        final AxisTransform t = state.surfaceZ;
        return t == null ? (float) blockZ : (float) t.at(blockZ);
    }

    // ═════════════════ Y 梯度 / 海平面 ═════════════════

    /** Y 海拔梯度用的 Y（enabledYClampedGradientOffset 开启才用 reposition(Y)，否则原 Y）。 */
    public static float gradientY(final long blockY) {
        final State s = state;
        return s.yGradient && s.y != null ? (float) s.y.at(blockY) : (float) blockY;
    }

    /** 海平面/熔岩面等的世界 Y（对应 createFluidPicker 的 inverseY；未开启时为原值）。 */
    public static int level(final int worldY) {
        final IntUnaryOperator op = state.level;
        return op == null ? worldY : op.applyAsInt(worldY);
    }
}
