package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise;

/**
 * 🔧 Perlite 逐位转译：bedrock/OverworldNoise 的 NoiseColumn（「A normal noise at one x and z」）。
 *
 * <p>列式优化：同一 (x, z) 下逐 y 求值——每个八度缓存 X/Z 的 cell 角点（Cell west/east），
 * floorY 变化才重算 CellAt；Sum 按 along + slope * h + across 重组（加法顺序与 SampleCell 逐位一致）。
 * second 半的坐标乘 kSecondScale（照抄 MoveTo/Value 的两段式）。
 *
 * <p>🔧 ARMv7 逐位一致计算：全部算术/转换走 {@link BedrockNoiseMath}（useDArchitectureMathCalculate = ARMv7 时
 * 委托 ARMv7_MathHelper 的 VFP / VCVT 路径与链条；关闭时原 Java 语义逐位不变）。
 */
public final class BedrockNoiseColumn {
    private static final class Octave {
        final BedrockMultiOctaveNoise.Octave source;
        float x;
        float z;
        float fadeX;
        float fadeZ;
        int cellX;
        int cellZ;
        float floorY; // 角点的 floorY，NaN 表示尚未缓存
        BedrockImprovedNoise.Cell cell;

        Octave(final BedrockMultiOctaveNoise.Octave source) {
            this.source = source;
            this.floorY = Float.NaN;
        }
    }

    private final Octave[] octaves;
    private final int firstCount;
    private final float valueFactor;

    public BedrockNoiseColumn(final BedrockNormalNoise noise) {
        this.firstCount = noise.first().octaveCount();
        this.valueFactor = noise.valueFactor();
        this.octaves = new Octave[BedrockNoiseMath.iadd(this.firstCount, noise.second().octaveCount())];
        int i = 0;
        for (int k = 0; k < noise.first().octaveCount(); k++) {
            this.octaves[i++] = new Octave(noise.first().octave(k));
        }
        for (int k = 0; k < noise.second().octaveCount(); k++) {
            this.octaves[i++] = new Octave(noise.second().octave(k));
        }
    }

    private static void move(final Octave[] octaves, final int from, final int to, final float x, final float z) {
        for (int i = from; i < to; i++) {
            final Octave o = octaves[i];
            final BedrockImprovedNoise noise = o.source.noise;
            final float fx = BedrockNoiseMath.add(BedrockNoiseMath.mul(x, o.source.inputFactor), noise.origin[0]);
            final float fz = BedrockNoiseMath.add(BedrockNoiseMath.mul(z, o.source.inputFactor), noise.origin[2]);
            final float floorX = BedrockNoiseMath.floor(fx);
            final float floorZ = BedrockNoiseMath.floor(fz);
            o.x = BedrockNoiseMath.sub(fx, BedrockNoiseMath.remainderFloor(floorX));
            o.z = BedrockNoiseMath.sub(fz, BedrockNoiseMath.remainderFloor(floorZ));
            o.fadeX = BedrockImprovedNoise.fade(o.x);
            o.fadeZ = BedrockImprovedNoise.fade(o.z);
            o.cellX = BedrockNoiseMath.satCast(floorX);
            o.cellZ = BedrockNoiseMath.satCast(floorZ);
            o.floorY = Float.NaN;
        }
    }

    public void moveTo(final float x, final float z) {
        final float k = BedrockNormalNoise.K_SECOND_SCALE;
        move(this.octaves, 0, this.firstCount, x, z);
        move(this.octaves, this.firstCount, this.octaves.length, BedrockNoiseMath.mul(x, k), BedrockNoiseMath.mul(z, k));
    }

    private static float sum(final Octave[] octaves, final int from, final int to, final float y) {
        float sum = 0.0f;
        for (int i = from; i < to; i++) {
            final Octave o = octaves[i];
            final BedrockImprovedNoise noise = o.source.noise;
            final float fy = BedrockNoiseMath.add(BedrockNoiseMath.mul(y, o.source.inputFactor), noise.origin[1]);
            final float floorY = BedrockNoiseMath.floor(fy);
            if (floorY != o.floorY) {
                o.cell = noise.cellAt(o.x, o.z, o.cellX, BedrockNoiseMath.satCast(floorY), o.cellZ);
                o.floorY = floorY;
            }
            final float low = BedrockNoiseMath.sub(fy, BedrockNoiseMath.remainderFloor(floorY));
            final float high = BedrockNoiseMath.sub(low, 1.0f);
            final float[] heights = {low, low, high, high};
            final BedrockImprovedNoise.Cell.Side west = o.cell.west;
            final BedrockImprovedNoise.Cell.Side east = o.cell.east;
            final float[] edges = new float[4];
            for (int j = 0; j < 4; j++) {
                edges[j] = BedrockImprovedNoise.lerp(o.fadeX,
                        BedrockNoiseMath.add(BedrockNoiseMath.add(west.along[j], BedrockNoiseMath.mul(west.slope[j], heights[j])), west.across[j]),
                        BedrockNoiseMath.add(BedrockNoiseMath.add(east.along[j], BedrockNoiseMath.mul(east.slope[j], heights[j])), east.across[j]));
            }
            final float fadeY = BedrockImprovedNoise.fade(low);
            sum = BedrockNoiseMath.add(sum, BedrockNoiseMath.mul(
                    BedrockImprovedNoise.lerp(o.fadeZ,
                            BedrockImprovedNoise.lerp(fadeY, edges[0], edges[2]),
                            BedrockImprovedNoise.lerp(fadeY, edges[1], edges[3])),
                    o.source.valueFactor));
        }
        return sum;
    }

    public float value(final float y) {
        final float k = BedrockNormalNoise.K_SECOND_SCALE;
        return BedrockNoiseMath.mul(
                BedrockNoiseMath.add(
                        sum(this.octaves, 0, this.firstCount, y),
                        sum(this.octaves, this.firstCount, this.octaves.length, BedrockNoiseMath.mul(y, k))),
                this.valueFactor);
    }
}
