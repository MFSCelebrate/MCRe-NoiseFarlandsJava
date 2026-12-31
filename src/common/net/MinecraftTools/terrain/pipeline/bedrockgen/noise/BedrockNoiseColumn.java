package net.MinecraftTools.terrain.pipeline.bedrockgen.noise;

import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockWrap;

/**
 * 🔧 Perlite 逐位转译：bedrock/OverworldNoise 的 NoiseColumn（「A normal noise at one x and z」）。
 *
 * <p>列式优化：同一 (x, z) 下逐 y 求值——每个八度缓存 X/Z 的 cell 角点（Cell west/east），
 * floorY 变化才重算 CellAt；Sum 按 along + slope * h + across 重组（加法顺序与 SampleCell 逐位一致）。
 * second 半的坐标乘 kSecondScale（照抄 MoveTo/Value 的两段式）。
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
        this.octaves = new Octave[this.firstCount + noise.second().octaveCount()];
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
            final float fx = x * o.source.inputFactor + noise.origin[0];
            final float fz = z * o.source.inputFactor + noise.origin[2];
            final float floorX = (float) Math.floor(fx);
            final float floorZ = (float) Math.floor(fz);
            o.x = fx - BedrockWrap.remainderFloor(floorX);
            o.z = fz - BedrockWrap.remainderFloor(floorZ);
            o.fadeX = BedrockImprovedNoise.fade(o.x);
            o.fadeZ = BedrockImprovedNoise.fade(o.z);
            o.cellX = BedrockImprovedNoise.satCast(floorX);
            o.cellZ = BedrockImprovedNoise.satCast(floorZ);
            o.floorY = Float.NaN;
        }
    }

    public void moveTo(final float x, final float z) {
        final float k = BedrockNormalNoise.K_SECOND_SCALE;
        move(this.octaves, 0, this.firstCount, x, z);
        move(this.octaves, this.firstCount, this.octaves.length, x * k, z * k);
    }

    private static float sum(final Octave[] octaves, final int from, final int to, final float y) {
        float sum = 0.0f;
        for (int i = from; i < to; i++) {
            final Octave o = octaves[i];
            final BedrockImprovedNoise noise = o.source.noise;
            final float fy = y * o.source.inputFactor + noise.origin[1];
            final float floorY = (float) Math.floor(fy);
            if (floorY != o.floorY) {
                o.cell = noise.cellAt(o.x, o.z, o.cellX, BedrockImprovedNoise.satCast(floorY), o.cellZ);
                o.floorY = floorY;
            }
            final float low = fy - BedrockWrap.remainderFloor(floorY);
            final float high = low - 1.0f;
            final float[] heights = {low, low, high, high};
            final BedrockImprovedNoise.Cell.Side west = o.cell.west;
            final BedrockImprovedNoise.Cell.Side east = o.cell.east;
            final float[] edges = new float[4];
            for (int j = 0; j < 4; j++) {
                edges[j] = BedrockImprovedNoise.lerp(o.fadeX, west.along[j] + west.slope[j] * heights[j] + west.across[j], east.along[j] + east.slope[j] * heights[j] + east.across[j]);
            }
            final float fadeY = BedrockImprovedNoise.fade(low);
            sum += BedrockImprovedNoise.lerp(o.fadeZ, BedrockImprovedNoise.lerp(fadeY, edges[0], edges[2]), BedrockImprovedNoise.lerp(fadeY, edges[1], edges[3])) * o.source.valueFactor;
        }
        return sum;
    }

    public float value(final float y) {
        final float k = BedrockNormalNoise.K_SECOND_SCALE;
        return (sum(this.octaves, 0, this.firstCount, y) + sum(this.octaves, this.firstCount, this.octaves.length, y * k)) * this.valueFactor;
    }
}
