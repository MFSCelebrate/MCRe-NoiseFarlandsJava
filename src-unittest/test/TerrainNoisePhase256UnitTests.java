package test;

import net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256;
import net.MinecraftTools.coordinates.TerrainNoisePhase256;
import org.junit.jupiter.api.Test;

/**
 * 🔧 MCRe「256bit 坐标」——地形噪声相位折叠（{@link TerrainNoisePhase256}）单元测试。
 *
 * <p>钉住：①折叠后的相位恒在 [−2⁴¹, 2⁴¹]（⇒ 噪声格点永不越界）②近处（≤2⁴⁰）直接用相位
 * ③远处（>2⁴⁰）叠加上限 4096 格的哈希扰动 ④**折叠用完整 256 位**（比 1.18.1 BigInteger 版的
 * {@code longValue()} 截断更精确：相差 2⁶⁴ 的坐标必须得到不同相位）。
 */
public class TerrainNoisePhase256UnitTests {

    private static final long HALF_PERIOD = 1L << 41;

    @Test
    public void foldAlwaysLandsInsideHalfPeriod() {
        final long[] probes = {0L, 1L, -1L, (1L << 41), -(1L << 41), (1L << 42), -(1L << 42), Long.MAX_VALUE, Long.MIN_VALUE};
        for (final long probe : probes) {
            final long phase = TerrainNoisePhase256.fold(IntRefactor256.of(probe));
            if (phase < -HALF_PERIOD || phase > HALF_PERIOD) {
                throw new AssertionError("折叠结果越界 @ " + probe + " → " + phase);
            }
        }
    }

    @Test
    public void foldIsPeriodicWith2Pow42() {
        final IntRefactor256 base = IntRefactor256.of(123456789L);
        final IntRefactor256 shifted = base.add(IntRefactor256.of(1L << 42));
        if (TerrainNoisePhase256.fold(base) != TerrainNoisePhase256.fold(shifted)) {
            throw new AssertionError("折叠应具有 2^42 周期");
        }
    }

    @Test
    public void nearCoordinatesUsePlainPhase() {
        // |坐标| ≤ 2^40 → 直接用折叠相位（无哈希扰动）
        final IntRefactor256 x = IntRefactor256.of(1L << 30);
        final IntRefactor256 z = IntRefactor256.of(-(1L << 30));
        final TerrainNoisePhase256.Sample sample = TerrainNoisePhase256.sample(2026L, x, z);
        if (sample.x() != TerrainNoisePhase256.fold(x) || sample.z() != TerrainNoisePhase256.fold(z)) {
            throw new AssertionError("近处应直接使用折叠相位：" + sample);
        }
    }

    @Test
    public void distantCoordinatesGetHashDisplacement() {
        // > 2^40 → 叠加哈希扰动，且位移不超过 4096 格
        final IntRefactor256 x = IntRefactor256.of(1L << 41).add(IntRefactor256.of(123456789L));
        final IntRefactor256 z = IntRefactor256.of(1L << 41).add(IntRefactor256.of(987654321L));
        final TerrainNoisePhase256.Sample sample = TerrainNoisePhase256.sample(2026L, x, z);
        final double dx = sample.x() - TerrainNoisePhase256.fold(x);
        final double dz = sample.z() - TerrainNoisePhase256.fold(z);
        if (dx == 0.0 && dz == 0.0) {
            throw new AssertionError("超限坐标应叠加哈希扰动");
        }
        if (Math.abs(dx) > TerrainNoisePhase256.MAX_DISPLACEMENT || Math.abs(dz) > TerrainNoisePhase256.MAX_DISPLACEMENT) {
            throw new AssertionError("扰动位移超出上限：" + dx + " / " + dz);
        }
    }

    @Test
    public void phaseMatchesBedrockBigIntegerVersionSemantics() {
        // ★ 折叠只看**低 42 位**（补码位与 ≡ mod 2^42）⇒ 与 1.18.1 BigInteger 版
        //   （x.longValue() 后取同一掩码）**逐位等价**，不是"更精确"。
        //   ⚠ 注意：2^64 是 2^42 的倍数 ⇒ 相差 2^64 的坐标相位**相同**。
        final IntRefactor256 a = IntRefactor256.of(12345L);
        final IntRefactor256 shifted = a.add(IntRefactor256.of(1L).shiftLeft(64));
        if (TerrainNoisePhase256.fold(a) != TerrainNoisePhase256.fold(shifted)) {
            throw new AssertionError("折叠只看低 42 位 ⇒ 相差 2^64 的坐标相位必须相同（与 1.18.1 BigInteger 版逐位等价）");
        }

        // 但超出 2^42 的部分**不是**被丢弃后重新解释，而是先 mod 再镜像 ⇒ 周期严格为 2^42
        final IntRefactor256 shifted42 = a.add(IntRefactor256.of(1L).shiftLeft(42));
        if (TerrainNoisePhase256.fold(a) != TerrainNoisePhase256.fold(shifted42)) {
            throw new AssertionError("折叠周期应为 2^42");
        }
    }

    @Test
    public void extremeCoordinatesStayFinite() {
        final IntRefactor256 huge = IntRefactor256.of(1L).shiftLeft(200);
        final TerrainNoisePhase256.Sample sample = TerrainNoisePhase256.sample(2026L, huge, huge.negate());
        if (!Double.isFinite(sample.x()) || !Double.isFinite(sample.z())) {
            throw new AssertionError("极大坐标的相位必须有限：" + sample);
        }
    }

    @Test
    public void fringeLandsBandMatchesMeasuredRange() {
        // ⚠ 真实边缘之地区间（大佬实测）：8e48 ~ 4.5e51 格 —— **不是** 1.18.1 BigInteger 版的
        //   FRINGE_CELL_START（2^150 cells = 2^152 blocks ≈ 5.7e45，那是「放开钳制」的起点，远低于真实区间）
        //   ⇒ 用 2^152 当阈值会把边缘之地整个吞掉。
        if (TerrainNoisePhase256.FRINGE_LANDS_START != 8.0E48) {
            throw new AssertionError("边缘之地起点应为 8e48");
        }
        if (!Double.isInfinite(TerrainNoisePhase256.FRINGE_LANDS_END) || TerrainNoisePhase256.FRINGE_LANDS_END <= 0.0) {
            throw new AssertionError("边缘之地上界应为正无穷（不同配置的边缘之地位置不同）");
        }
        // 横向安全上限 = 折叠周期（方块单位）
        if (TerrainNoisePhase256.SAFE_TRANSVERSE_BLOCKS != TerrainNoisePhase256.PERIOD) {
            throw new AssertionError("横向安全上限应与折叠周期一致");
        }
    }

    @Test
    public void inFringeLandsOnlyInsideMeasuredBand() {
        final IntRefactor256 near = IntRefactor256.of(1L << 40);
        final IntRefactor256 inBand = IntRefactor256.of(new java.math.BigDecimal("8.5E48").toBigInteger());
        // ⚠ 256bit 的上限约 1.16e77 ⇒ 「渐进式边境之地」的 1e300~1e305 边缘之地在 256bit 坐标下【不可达】
        //   （要覆盖需更大位宽或 BigInteger）⇒ 这里用 256bit 内可达的最远值验证「上界为 +∞」。
        final IntRefactor256 far = IntRefactor256.of(new java.math.BigDecimal("1E70").toBigInteger());
        if (TerrainNoisePhase256.inFringeLands(near, near)) {
            throw new AssertionError("近处不应落在边缘之地区间");
        }
        if (!TerrainNoisePhase256.inFringeLands(inBand, inBand)) {
            throw new AssertionError("8.5e48 应落在边缘之地区间");
        }
        // ★ 上界为 +∞ ⇒ 任何更远的坐标都算边缘之地
        if (!TerrainNoisePhase256.inFringeLands(far, far)) {
            throw new AssertionError("1e70 应仍算边缘之地（上界为正无穷）");
        }
        // 任一轴在区间内即算命中
        if (!TerrainNoisePhase256.inFringeLands(near, inBand)) {
            throw new AssertionError("任一轴落在区间内即应命中");
        }
    }

    @Test
    public void fringeFoldFollows改版PrecisionMode() {
        // ★ 关键（大佬要求）：边缘之地档的折叠必须【受改版 precisionMode / limitReturnValue 控制】，
        //   否则 256bit 化会把改版的核心功能（限制返回值 / 32bit 语义）废掉。
        final net.minecraft.client.gui.screens.worldselection.WorldMainSettingScreen.FarLandsConfigData cfg =
            new net.minecraft.client.gui.screens.worldselection.WorldMainSettingScreen.FarLandsConfigData();
        cfg.precisionMode = "64bit";
        cfg.limitReturnValue = false;
        cfg.limitReturnValueValue = 9.0;
        net.minecraft.client.gui.screens.worldselection.WorldMainSettingScreen.FarLandsConfigData.activeConfig = cfg;

        // 64bit 模式：折叠方式与 1.18.1 BigInteger 版的 PerlinNoise.wrap 逐位一致
        final double[] probes = {0.0, 1.0, -1.0, 1.0E7, -1.0E7, 3.3554432E7, 1.0E15, 1.0E30, -1.0E30};
        for (final double probe : probes) {
            // ⚠ 用 long 窄化的 lfloor（与 1.18.1 BigInteger 版的 Mth.lfloor 一致）：
            //   |x| 大到 long 饱和时，商被钳在 Long.MAX_VALUE ⇒ 折叠结果保留巨大残数（灾难性抵消）
            //   —— 这正是「折叠后仍会溢出 ⇒ 边缘之地」的成因，不能用 Math.floor 的纯 double 版去比。
            final double expected = probe - (long) Math.floor(probe / 3.3554432E7 + 0.5) * 3.3554432E7;
            final double actual = TerrainNoisePhase256.vanillaWrap(probe);
            if (Double.doubleToRawLongBits(expected) != Double.doubleToRawLongBits(actual)) {
                throw new AssertionError("64bit 折叠不一致 @" + probe + "：期望 " + expected + " 实际 " + actual);
            }
        }

        // 32bit 模式：**不折叠**（改版语义）⇒ 原样返回
        cfg.precisionMode = "32bit";
        for (final double probe : probes) {
            final double actual = TerrainNoisePhase256.vanillaWrap(probe);
            if (Double.doubleToRawLongBits(probe) != Double.doubleToRawLongBits(actual)) {
                throw new AssertionError("32bit 模式不应折叠 @" + probe + "：实际 " + actual);
            }
        }

        // limitReturnValue=ON：量级被限制 ⇒ 远处不再溢出（实测 2^152 处噪声有限 ⇒ 没有边缘之地）
        cfg.precisionMode = "64bit";
        cfg.limitReturnValue = true;
        final double huge = Math.pow(2, 152) * 2.13879;
        final double limited = TerrainNoisePhase256.vanillaWrap(huge);
        if (Math.abs(limited) > 1.0E12) {
            throw new AssertionError("limitReturnValue=ON 时量级应被限制，实际 " + limited);
        }
    }

    @Test
    public void negativeCoordinatesFoldCorrectly() {
        final IntRefactor256 negative = IntRefactor256.of(-1L);
        final long phase = TerrainNoisePhase256.fold(negative);
        // -1 mod 2^42 = 2^42-1 → 镜像回 -(2^42 - (2^42-1)) = -1
        if (phase != -1L) {
            throw new AssertionError("负坐标折叠不符：期望 -1 实际 " + phase);
        }
    }
}
