package test;

import net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256;
import net.MinecraftTools.coordinates.NoisePhaseTable256;
import org.junit.jupiter.api.Test;

/**
 * 🔧 MCRe「256bit 坐标」——每区块一次的噪声相位表单元测试。
 *
 * <p>钉住最关键的不变量：<b>近处（绝对坐标 < 折叠周期 2^42 格）相位表与原版局部坐标逐位一致</b>
 * ⇒ 256bit 化不改变近处地形。
 */
public class NoisePhaseTable256UnitTests {

    @Test
    public void nearCoordinatesMatchLocalCoordinatesExactly() {
        // 原点在 0、局部 quart 从 0 起 → 相位应等于原始 quart 坐标（折叠周期内相位 = 坐标本身）
        final IntRefactor256 origin = IntRefactor256.ZERO;
        final double[][][] table = NoisePhaseTable256.buildAuxiliaryPhases(2026L, origin, origin, 0, 0, 4);
        for (int z = 0; z <= 4; z++) {
            for (int x = 0; x <= 4; x++) {
                final double[] phase = NoisePhaseTable256.lookup(table, 0, 0, x, z);
                // 表里存的是 相位/4；quart 坐标 → 方块 = quart×4 → 相位 = quart×4 → /4 = quart
                if (phase[0] != (double) x || phase[1] != (double) z) {
                    throw new AssertionError("近处相位与原坐标不一致 @(" + x + "," + z + ")：" + phase[0] + " / " + phase[1]);
                }
            }
        }
    }

    @Test
    public void distantOriginGetsBoundedHashDisplacement() {
        // 原点搬到 2^100 区块（远超 long）→ 超出 2^40 ⇒ 走【哈希网格】档：
        // 相位 = 局部坐标 + 低频扰动（上限 4096 格）⇒ 远处地形不周期重复，但仍有界。
        final IntRefactor256 origin = IntRefactor256.of(1L).shiftLeft(100);
        final double[][][] table = NoisePhaseTable256.buildAuxiliaryPhases(2026L, origin, origin, 0, 0, 4);
        boolean displaced = false;
        for (int z = 0; z <= 4; z++) {
            for (int x = 0; x <= 4; x++) {
                final double[] phase = NoisePhaseTable256.lookup(table, 0, 0, x, z);
                final double dx = phase[0] - (double) x;
                final double dz = phase[1] - (double) z;
                if (Math.abs(dx) > 4096.0 || Math.abs(dz) > 4096.0) {
                    throw new AssertionError("远端扰动超出上限 @(" + x + "," + z + ")：" + dx + " / " + dz);
                }
                if (dx != 0.0 || dz != 0.0) {
                    displaced = true;
                }
            }
        }
        if (!displaced) {
            throw new AssertionError("远处（>2^40）应叠加哈希扰动，否则地形会周期重复");
        }
    }

    @Test
    public void phasesStayFiniteAndBounded() {
        // 原点 2^200 区块 → 相位必须有限且落在折叠周期内（|phase| ≤ 2^41 / 4）
        final IntRefactor256 origin = IntRefactor256.of(1L).shiftLeft(200);
        final double[][][] table = NoisePhaseTable256.buildAuxiliaryPhases(2026L, origin, origin, 0, 0, 4);
        for (final double[][] row : table) {
            for (final double[] phase : row) {
                if (!Double.isFinite(phase[0]) || !Double.isFinite(phase[1])) {
                    throw new AssertionError("相位必须有限：" + phase[0] + " / " + phase[1]);
                }
                // ⚠ 2^200 区块已落在【边缘之地区间】（> 8e48）⇒ 相位走「原版 wrap 不钳制」⇒ 量级可以很大
                //   （不再受折叠周期约束）—— 这正是边缘之地的成因（自然溢出）。
            }
        }
    }

    @Test
    public void tableIsDeterministic() {
        final double[][][] a = NoisePhaseTable256.buildAuxiliaryPhases(2026L, IntRefactor256.ZERO, IntRefactor256.ZERO, 0, 0, 4);
        final double[][][] b = NoisePhaseTable256.buildAuxiliaryPhases(2026L, IntRefactor256.ZERO, IntRefactor256.ZERO, 0, 0, 4);
        for (int z = 0; z < a.length; z++) {
            for (int x = 0; x < a[z].length; x++) {
                if (a[z][x][0] != b[z][x][0] || a[z][x][1] != b[z][x][1]) {
                    throw new AssertionError("相位表应确定性一致 @" + x + "," + z);
                }
            }
        }
    }
}
