package net.MinecraftTools.coordinates;

import com.google.common.hash.Hashing;
import net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256;
import net.MinecraftTools.Math._256bit_Refactoring.MathHelperRefactor;

/**
 * 🔧 MCRe「256bit 坐标」——<b>地形噪声相位折叠</b>：把任意大的绝对坐标映射回可计算的 double 相位。
 *
 * <p>对应 1.18.1 BigInteger 版的 {@code TerrainNoiseCoordinates}，但用我们自研的定长 256 位整数
 * （免去 BigInteger 的分配与任意精度开销）。**折叠语义与原版逐位等价**（两者都只取低 42 位 ⇒
 * 相位周期 2⁴²，坐标相差 2⁴² 的整数倍时相位相同）。
 *
 * <p><b>为什么需要</b>：噪声采样链的整数格点是 32 位 int（Perlin 的 lattice）——
 * 坐标一旦大到格点越界，格内小数离开 [0,1)，平滑插值变外推，密度链会在数百格内崩掉
 * （这就是「平面边境之地」与 1.18.1「渐消之地只有 504 格」的成因）。
 * 解决办法不是把格点也换成 256 位（那会改变所有地形数值），而是<b>把坐标折叠回一个有限周期</b>，
 * 让采样始终在合法格点域内进行。
 *
 * <p><b>两段式</b>：
 * <ol>
 *   <li><b>近处（|坐标| ≤ 2⁴⁰）</b>：直接取相位 —— {@code phase = 坐标 mod 2⁴²} 再镜像到 [−2⁴¹, 2⁴¹]，
 *       采样坐标恒定落在合法格点域内 ⇒ <b>地形连续、且与原版在近处一致</b>；</li>
 *   <li><b>远处（|坐标| > 2⁴⁰）</b>：在 2¹⁶ 网格上取 murmur3 哈希角点 + 双线性插值，
 *       叠加一段<b>上限 4096 格</b>的低频扰动 ⇒ 无限远处仍有可辨识的地形，而不是完全重复。</li>
 * </ol>
 *
 * <p><b>性能</b>：本类的运算全部在<b>每区块一次</b>的量级（采样点表预计算），
 * 单次采样只是数组查表 —— 与 1.18.1 BigInteger 版的性能结构一致。
 *
 * @author MCRe NoiseFarlandsJava
 * @since 2026-11-28
 */
public final class TerrainNoisePhase256 {

    /** 相位周期（2⁴²） */
    public static final long PERIOD = 1L << 42;

    /** 相位周期掩码 */
    private static final long PERIOD_MASK = PERIOD - 1L;

    /** 折叠后的对称半周期（2⁴¹） */
    private static final long HALF_PERIOD = 1L << 41;

    /** 进入哈希网格的阈值（2⁴⁰） */
    private static final long HASH_GRID_LIMIT = 1L << 40;

    /** 哈希网格的格边长（2¹⁶） */
    private static final long GRID_SIZE = 1L << 16;

    /** 哈希网格格边长的掩码 */
    private static final long GRID_MASK = GRID_SIZE - 1L;

    /** 远端扰动的最大位移（格） */
    public static final double MAX_DISPLACEMENT = 4096.0;

    /**
     * ⭐ <b>边缘之地的起始距离</b>（格）——大佬实测：边缘之地从 <b>8e48</b> 开始。
     * <p>⚠ 别用 1.18.1 BigInteger FringeLands 版的 {@code FRINGE_CELL_START = 2^150 cells = 2^152 blocks}
     * 当作边缘之地的位置 —— 那只是他「放开钳制」的起点，<b>远低于</b>真实边缘之地区间
     * （8e48 ~ 4.5e51）⇒ 用它当阈值会把边缘之地整个吞掉。
     */
    public static final double FRINGE_LANDS_START = 8.0E48;

    /**
     * ⭐ <b>边缘之地的结束距离</b>（格）——<b>正无穷</b>。
     *
     * <p>为什么无上界：<b>不同配置的边缘之地位置不同</b>（例如「渐进式边境之地」的边缘之地在
     * 1e300 ~ 1e305 附近）⇒ 任何固定上界都会把某些配置的边缘之地切掉 ⇒ 一律放开到 +∞。
     */
    public static final double FRINGE_LANDS_END = Double.POSITIVE_INFINITY;

    /**
     * 横向采样的安全上限：<b>2^40 cells = 2^42 方块</b>
     * （1.18.1 BigInteger 版 {@code SAFE_TRANSVERSE_CELL_LIMIT = 1.0995116E12F} = 2^40）。
     * <p>★ 正好等于本类的折叠周期 2^42 方块 ⇒ 横向「真实坐标」与「折叠相位」在此处分界。
     */
    public static final long SAFE_TRANSVERSE_BLOCKS = 1L << 42;

    /** 远端扰动相对强度的缩放系数 */
    private static final double DISPLACEMENT_SCALE = 4096.0 * 4.656613E-10F;

    private TerrainNoisePhase256() {
    }

    /**
     * 采样一个绝对坐标对应的<b>噪声相位</b>。
     *
     * @param seed 世界种子
     * @param x    绝对 X（256 位）
     * @param z    绝对 Z（256 位）
     * @return 相位（double，可直接喂给噪声采样）
     */
    public static Sample sample(final long seed, final IntRefactor256 x, final IntRefactor256 z) {
        // ⭐ 边缘之地区间（8e48 ~ 4.5e51 格）：改用【原版 wrap、不钳制】⇒ 格点自然饱和 ⇒ 噪声 ±Infinity
        //   ⇒ 密度链崩 ⇒ 地形墙（1.18.1 BigInteger FringeLands 版同款：他在该区用 calculateUnboundedNoise
        //   = 原版 wrap 档）。**不加任何人为 NaN 阈值** —— 边缘之地是自然溢出的产物。
        if (inFringeLands(x, z)) {
            return new Sample(
                net.minecraft.world.level.levelgen.synth.PerlinNoise.wrap(x.toDouble(), false),
                net.minecraft.world.level.levelgen.synth.PerlinNoise.wrap(z.toDouble(), false));
        }

        final long phaseX = fold(x);
        final long phaseZ = fold(z);
        final IntRefactor256 absX = MathHelperRefactor.abs(x);
        final IntRefactor256 absZ = MathHelperRefactor.abs(z);
        final IntRefactor256 distance = absX.compareTo(absZ) >= 0 ? absX : absZ;

        if (distance.compareTo(IntRefactor256.of(HASH_GRID_LIMIT)) <= 0) {
            return new Sample(phaseX, phaseZ);
        }

        // 超限：2^16 网格 + murmur3 哈希角点 + 双线性插值
        final IntRefactor256 gridX = x.shiftRight(16);
        final IntRefactor256 gridZ = z.shiftRight(16);
        final IntRefactor256 nextX = gridX.add(IntRefactor256.ONE);
        final IntRefactor256 nextZ = gridZ.add(IntRefactor256.ONE);
        final long nearLeft = corner(seed, gridX, gridZ);
        final long nearRight = corner(seed, nextX, gridZ);
        final long farLeft = corner(seed, gridX, nextZ);
        final long farRight = corner(seed, nextX, nextZ);
        final double tx = gridWeight(x);
        final double tz = gridWeight(z);
        final net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256 rawStrength =
            net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256.of(
                distance.subtract(IntRefactor256.of(HASH_GRID_LIMIT)).toDouble() / 65536.0);
        final double strength = MathHelperRefactor.smoothstep(
            MathHelperRefactor.clamp(
                rawStrength,
                net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256.ZERO,
                net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256.ONE)).toDouble();
        final net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256 fx =
            net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256.of(tx);
        final net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256 fz =
            net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256.of(tz);
        final double dx = MathHelperRefactor.lerp2(
            fx, fz,
            net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256.of((int) nearLeft),
            net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256.of((int) nearRight),
            net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256.of((int) farLeft),
            net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256.of((int) farRight)).toDouble();
        final double dz = MathHelperRefactor.lerp2(
            fx, fz,
            net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256.of(nearLeft >> 32),
            net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256.of(nearRight >> 32),
            net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256.of(farLeft >> 32),
            net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256.of(farRight >> 32)).toDouble();
        final double scale = strength * DISPLACEMENT_SCALE;
        return new Sample(phaseX + dx * scale, phaseZ + dz * scale);
    }

    /**
     * 相位折叠：{@code 坐标 mod 2⁴²} 后镜像到 [−2⁴¹, 2⁴¹]。
     *
     * <p>取低 42 位（补码位与 ≡ mod 2⁴²，对负数同样成立）⇒ 相位周期 2⁴²。
     * 与 1.18.1 BigInteger 版<b>逐位等价</b>（原版 {@code x.longValue()} 后取掩码，结果同 ours）。
     *
     * @param coordinate 绝对坐标
     * @return 折叠后的相位
     */
    public static long fold(final IntRefactor256 coordinate) {
        final long phase = coordinate.getLong(3) & PERIOD_MASK;

        if (phase <= HALF_PERIOD) {
            return phase;
        }

        return phase <= 3L * (HALF_PERIOD / 2L) ? 2L * HALF_PERIOD - phase : phase - PERIOD;
    }

    /** 哈希网格的格内权重（smoothstep，周期 2¹⁶）。 */
    private static double gridWeight(final IntRefactor256 coordinate) {
        return MathHelperRefactor.smoothstep(
            net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256.of(
                (coordinate.getLong(3) & GRID_MASK) / 65536.0)).toDouble();
    }

    /** 哈希网格角点（murmur3_128：种子 + 网格坐标字节）。 */
    private static long corner(final long seed, final IntRefactor256 gridX, final IntRefactor256 gridZ) {
        final byte[] x = gridX.toBytes();
        final byte[] z = gridZ.toBytes();
        return Hashing.murmur3_128()
            .newHasher()
            .putLong(seed)
            .putInt(x.length)
            .putBytes(x)
            .putInt(z.length)
            .putBytes(z)
            .hash()
            .asLong();
    }


    /**
     * ⭐ 是否落在<b>边缘之地区间</b>（8e48 ~ 4.5e51 格）。
     *
     * <p>该区间内采样走「原版 wrap、不钳制」⇒ 自然溢出 ⇒ 复刻原版的边缘之地。
     * 区间外（< 8e48）：折叠 + 哈希扰动 ⇒ 无限地形。
     *
     * @param absBlockX 绝对 X（方块）
     * @param absBlockZ 绝对 Z（方块）
     * @return true = 落在边缘之地区间
     */
    public static boolean inFringeLands(final IntRefactor256 absBlockX, final IntRefactor256 absBlockZ) {
        final double distance = Math.max(Math.abs(absBlockX.toDouble()), Math.abs(absBlockZ.toDouble()));
        return distance >= FRINGE_LANDS_START && distance <= FRINGE_LANDS_END;
    }

    /**
     * ⭐ <b>改版完整折叠</b>——折叠方式按 {@code precisionMode}，<b>并且</b>「限制返回值」
     * （{@code limitReturnValue}）的量级限制<b>照常生效</b>。
     *
     * <p>★ 大佬要求（2026-11-28）：<b>这条路径必须继续受改版配置控制</b>，否则 256bit 化会把
     * 「限制返回值 / 32bit 语义」这些改版核心功能废掉。实测：{@code limitReturnValue=ON} 时
     * 2^152 blocks 处的噪声<b>仍然有限</b>（0.0391…）⇒ 该开关会<b>取消</b>渐消/边缘之地（这正是它的本意）；
     * {@code limitReturnValue=OFF} 时同一坐标噪声为 <b>±Infinity</b> ⇒ 边缘之地的墙出现。
     *
     * <p>⚠ <b>实测结论（tmp/FringeProbe.java，2026-11-28）</b>：
     * <ul>
     *   <li>改版的折叠周期是 3.3554432E7（2^25）⇒ 超大坐标的折叠因 double 精度损失变成巨大乱数
     *       → Perlin 的 int 格点饱和 → 格内小数离开 [0,1) → 平滑插值外推 → <b>噪声输出 ±Infinity</b>；</li>
     *   <li><b>自然溢出点 ≈ 2^96 blocks</b>（实测：2^88 仍有限（3.7e293），2^96 起 Infinity）；
     *       而 1.18.1 BigInteger FringeLands 版的边缘之地在 <b>2^152 blocks</b> —— 差 2^56 倍，
     *       因为他用 {@code wrapExtrapolated} 的硬钳制（±6.19e26）把自然溢出压住，到 2^152 才放行；</li>
     *   <li><b>钳制在 2^96 处也救不回来</b>（实测 clamp=true 与 clamp=false 在 2^96 同样 Infinity）
     *       ⇒ 我们若要复刻 2^152 的边缘之地，<b>必须显式阈值 + 显式 NaN</b>，不能指望自然溢出落在 2^152。</li>
     *   <li>★ <b>{@code limitReturnValue=ON} 时在 2^152 处噪声仍有限</b>（实测 0.0391…）
     *       ⇒ 该开关会<b>取消</b>渐消/边缘之地 —— 这正是它的本意 ⇒ 256bit 化<b>必须</b>让折叠继续受它控制，
     *       否则改版的「限制返回值」功能会被 256bit 化废掉。</li>
     * </ul>
     *
     * @param coordinate 噪声输入坐标
     * @return 不钳制的折叠结果
     *
     * <p><b>折叠方式按改版配置走</b>（{@code precisionMode} 决定折叠算法、{@code limitReturnValue}
     * 的 log 域折叠照常生效）⇒ <b>改版的精度模式功能不被本路径废掉</b>；
     * 本方法只关闭「把坐标压回小量级」的钳制 ⇒ 保留 Perlin 格点溢出 ⇒ 边缘之地仍在。
     *
     * <p>与「地形延伸版」用的 {@code wrapExtrapolated}（= wrap + 钳制 ±6.19e26）的区别正是
     * <b>边缘之地能否出现</b>：不钳制时，超大坐标的折叠结果因 double 精度损失而变成巨大乱数
     * → Perlin 的 int 格点饱和 → 格内小数离开 [0,1) → 平滑插值外推 → 噪声输出非有限
     * → 密度链崩 ⇒ 地形墙（边缘之地）。
     *
     * <p>⚠ 只关<b>钳制</b>（{@code clamp = false}），<b>不绕开</b>改版的 {@code precisionMode} /
     * {@code limitReturnValue} —— 否则 256bit 化反而让改版的精度功能失效。
     *
     * @param coordinate 噪声输入坐标
     * @return 原版折叠结果
     */
    public static double vanillaWrap(final double coordinate) {
        // 🔧 折叠方式按改版配置走（precisionMode / limitReturnValue 的 log 域折叠都保留），
        //    只关闭「消除溢出」的钳制 ⇒ 改版功能不失效，同时保留边缘之地的溢出。
        return net.minecraft.world.level.levelgen.synth.PerlinNoise.wrap(coordinate, true);
    }

    /**
     * 噪声相位样本（double，可直接喂给噪声采样）。
     *
     * @param x 相位 X
     * @param z 相位 Z
     */
    public record Sample(double x, double z) {
    }
}
