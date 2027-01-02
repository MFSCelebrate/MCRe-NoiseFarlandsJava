package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;

/**
 * 🔧 Perlite 逐位转译：bedrock/OverworldNoise 的 MultiOctaveNoise（八度和）。
 *
 * <p>构造要点（照抄 C++）：denominator 按【全量振幅数】（含 0）；振幅为 0 的八度跳过不建实例；
 * 每八度用 {@code factory.HashOf("octave_" + octave)}（MD5 字符串播种，octave 可为负）；
 * inputFactor = (float)pow(2.0, octave)；valueFactor = (float)(1 &lt;&lt; (count-1-i)) / denominator。
 *
 * <p>🔧 ARMv7 逐位一致计算：全部算术/转换走 {@link BedrockNoiseMath}（useDArchitectureMathCalculate = ARMv7 时
 * 委托 ARMv7_MathHelper 的 VFP / VCVT / long 进位链与乘法链；关闭时原 Java 语义逐位不变）。
 */
public final class BedrockMultiOctaveNoise {
    /** 一个八度：噪声实例 + 输入/输出因子（全 float）。 */
    public static final class Octave {
        public final BedrockImprovedNoise noise;
        public final float inputFactor;
        public final float valueFactor;

        Octave(final BedrockImprovedNoise noise, final float inputFactor, final float valueFactor) {
            this.noise = noise;
            this.inputFactor = inputFactor;
            this.valueFactor = valueFactor;
        }
    }

    final Octave[] octaves;

    public BedrockMultiOctaveNoise(final BedrockXoroshiro random, final int firstOctave, final double[] amplitudes) {
        final int count = amplitudes.length;
        final BedrockXoroshiro.BedrockPositionalFactory factory = random.forkPositional();
        final float denominator = BedrockNoiseMath.l2f(BedrockNoiseMath.lsub(BedrockNoiseMath.lshl(1L, count), 1L));
        final Octave[] built = new Octave[count];
        int size = 0;
        for (int i = 0; i < count; i++) {
            final double amplitude = amplitudes[i];
            if (amplitude == 0.0) {
                continue;
            }
            final int octave = BedrockNoiseMath.iadd(firstOctave, i);
            final float valueFactor = BedrockNoiseMath.div(
                    BedrockNoiseMath.l2f(BedrockNoiseMath.lshl(1L, BedrockNoiseMath.isub(BedrockNoiseMath.isub(count, 1), i))),
                    denominator);
            final BedrockXoroshiro r = factory.hashOf("octave_" + octave);
            built[size++] = new Octave(new BedrockImprovedNoise(r),
                    BedrockNoiseMath.d2f(BedrockNoiseMath.dpow(2.0, BedrockNoiseMath.i2d(octave))),
                    BedrockNoiseMath.mul(valueFactor, BedrockNoiseMath.d2f(amplitude)));
        }
        // 收紧为实际八度数（0 振幅跳过后）
        if (size == count) {
            this.octaves = built;
        } else {
            final Octave[] compact = new Octave[size];
            System.arraycopy(built, 0, compact, 0, size);
            this.octaves = compact;
        }
    }

    /** Sample：每八度 float 域坐标变换 + floor + cell 采样（⚠️ floor 必须降回 float 再相减）。 */
    public float sample(final float x, final float y, final float z) {
        float sum = 0.0f;
        for (final Octave o : this.octaves) {
            final float fx = BedrockNoiseMath.add(BedrockNoiseMath.mul(x, o.inputFactor), o.noise.origin[0]);
            final float fy = BedrockNoiseMath.add(BedrockNoiseMath.mul(y, o.inputFactor), o.noise.origin[1]);
            final float fz = BedrockNoiseMath.add(BedrockNoiseMath.mul(z, o.inputFactor), o.noise.origin[2]);
            final float floorX = BedrockNoiseMath.floor(fx);
            final float floorY = BedrockNoiseMath.floor(fy);
            final float floorZ = BedrockNoiseMath.floor(fz);
            sum = BedrockNoiseMath.add(sum, BedrockNoiseMath.mul(
                    o.noise.sampleCell(
                            BedrockNoiseMath.sub(fx, BedrockNoiseMath.remainderFloor(floorX)),
                            BedrockNoiseMath.sub(fy, BedrockNoiseMath.remainderFloor(floorY)),
                            BedrockNoiseMath.sub(fz, BedrockNoiseMath.remainderFloor(floorZ)),
                            BedrockNoiseMath.satCast(floorX), BedrockNoiseMath.satCast(floorY), BedrockNoiseMath.satCast(floorZ)),
                    o.valueFactor));
        }
        return sum;
    }

    int octaveCount() {
        return this.octaves.length;
    }

    Octave octave(final int index) {
        return this.octaves[index];
    }
}
