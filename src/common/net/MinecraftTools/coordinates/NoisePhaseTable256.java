package net.MinecraftTools.coordinates;

import net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256;

/**
 * 🔧 MCRe「256bit 坐标」——<b>每区块一次的噪声相位表</b>（对应 1.18.1 BigInteger 版
 * {@code NoiseChunk.auxiliaryCoordinates[][]}）。
 *
 * <p><b>为什么需要</b>：噪声采样链的整数格点是 32 位 int —— 坐标大到格点越界后，格内小数离开 [0,1)，
 * 平滑插值变成外推，密度链会在数百格内崩坏（这就是「平面边境之地」与 1.18.1「渐消之地只有 504 格」的成因）。
 * 解决办法不是把格点也换成 256 位（那会改变所有地形数值），而是<b>把绝对坐标折叠回一个有限周期</b>
 * （{@link TerrainNoisePhase256}）⇒ 采样始终在合法格点域内进行，而地形在远处仍连续。
 *
 * <p><b>本类做什么</b>：给定「256 位绝对区块原点 + 局部 quart 网格」，为<b>每个 cell 角点</b>算出一个
 * 折叠后的噪声相位（double）—— 采样时只需查表，热路径零 256bit 运算（与 1.18.1 BigInteger 版的性能结构一致）。
 *
 * <p><b>单位</b>：噪声按 <b>quart</b>（4 格）采样 ⇒ 表里存的是 {@code 相位 / 4}（与参考版
 * {@code sampleNoiseData(...)} 里的 {@code sample.x() / 4.0} 一致）。
 *
 * <p><b>近处不变式（最重要）</b>：当绝对坐标小于折叠周期（2^42 格）时，折叠后的相位<b>等于原坐标本身</b>
 * ⇒ 相位表与「直接用局部坐标采样」逐位一致 ⇒ <b>近处地形与原版完全相同</b>（已被单测钉住）。
 *
 * @author MCRe NoiseFarlandsJava
 * @since 2026-11-28
 */
public final class NoisePhaseTable256 {

    private NoisePhaseTable256() {
    }

    /**
     * 构建每区块一次的相位表。
     *
     * @param seed          世界种子
     * @param originBlockX  绝对区块原点 X（256 位，方块坐标）
     * @param originBlockZ  绝对区块原点 Z（256 位，方块坐标）
     * @param firstQuartX   本区块首个 cell 角点的<b>局部</b> quart X
     * @param firstQuartZ   本区块首个 cell 角点的<b>局部</b> quart Z
     * @param cellCountXZ   每轴的 cell 数（表边长 = cellCountXZ + 1）
     * @return 相位表 {@code [zIndex][xIndex] = {phaseX / 4, phaseZ / 4}}
     */
    public static double[][][] buildAuxiliaryPhases(
        final long seed,
        final IntRefactor256 originBlockX,
        final IntRefactor256 originBlockZ,
        final int firstQuartX,
        final int firstQuartZ,
        final int cellCountXZ
    ) {
        final int size = cellCountXZ + 1;
        final double[][][] table = new double[size][size][];

        for (int z = 0; z < size; z++) {
            final int quartZ = firstQuartZ + z;
            final IntRefactor256 absBlockZ = originBlockZ.add(IntRefactor256.of((long) quartZ << 2));

            for (int x = 0; x < size; x++) {
                final int quartX = firstQuartX + x;
                final IntRefactor256 absBlockX = originBlockX.add(IntRefactor256.of((long) quartX << 2));
                final TerrainNoisePhase256.Sample sample = TerrainNoisePhase256.sample(seed, absBlockX, absBlockZ);
                table[z][x] = new double[] {sample.x() / 4.0, sample.z() / 4.0};
            }
        }

        return table;
    }

    /**
     * 相位表查表（采样热路径：纯数组访问，零算术）。
     *
     * @param table      相位表
     * @param firstQuartX 本区块首个 cell 角点的局部 quart X
     * @param firstQuartZ 本区块首个 cell 角点的局部 quart Z
     * @param quartX     目标 quart X
     * @param quartZ     目标 quart Z
     * @return {phaseX / 4, phaseZ / 4}
     */
    public static double[] lookup(
        final double[][][] table,
        final int firstQuartX,
        final int firstQuartZ,
        final int quartX,
        final int quartZ
    ) {
        return table[quartZ - firstQuartZ][quartX - firstQuartX];
    }
}
