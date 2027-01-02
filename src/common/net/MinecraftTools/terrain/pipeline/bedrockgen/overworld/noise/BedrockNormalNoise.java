package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;

/**
 * 🔧 Perlite 逐位转译：bedrock/OverworldNoise 的 NormalNoise（成对八度和）。
 *
 * <p>first 与 second 从同一个 Xoroshiro 连续消耗（引用传递）；valueFactor =
 * 0.16666667f / ((1/span + 1) * 0.1f)，span = 非零振幅首尾索引差 + 1（全零时 2.0f）；
 * Value = (first + second * kScale) * valueFactor，kSecondScale = 1.0181268f（与 Java 26.x 同源常量）。
 *
 * <p>🔧 ARMv7 逐位一致计算：全部算术走 {@link BedrockNoiseMath}（useDArchitectureMathCalculate = ARMv7 时委托
 * ARMv7_MathHelper 的 VFP / 整数溢出路径与链条；关闭时原 Java 语义逐位不变）。
 */
public final class BedrockNormalNoise {
    public static final float K_SECOND_SCALE = 1.0181268f;

    final BedrockMultiOctaveNoise first;
    final BedrockMultiOctaveNoise second;
    final float valueFactor;

    public BedrockNormalNoise(final BedrockXoroshiro random, final int firstOctave, final double[] amplitudes) {
        this.first = new BedrockMultiOctaveNoise(random, firstOctave, amplitudes);
        this.second = new BedrockMultiOctaveNoise(random, firstOctave, amplitudes);
        this.valueFactor = normalValueFactor(amplitudes);
    }

    private static float normalValueFactor(final double[] amplitudes) {
        int lo = -1;
        int hi = -1;
        for (int i = 0; i < amplitudes.length; i++) {
            if (amplitudes[i] != 0.0) {
                if (lo < 0) {
                    lo = i;
                }
                hi = i;
            }
        }
        final float span = lo < 0 ? 2.0f : BedrockNoiseMath.add(BedrockNoiseMath.i2f(BedrockNoiseMath.isub(hi, lo)), 1.0f);
        return BedrockNoiseMath.div(0.16666667f,
                BedrockNoiseMath.mul(BedrockNoiseMath.add(BedrockNoiseMath.div(1.0f, span), 1.0f), 0.1f));
    }

    public float value(final float x, final float y, final float z) {
        final float k = K_SECOND_SCALE;
        return BedrockNoiseMath.mul(
                BedrockNoiseMath.add(this.first.sample(x, y, z),
                        this.second.sample(BedrockNoiseMath.mul(x, k), BedrockNoiseMath.mul(y, k), BedrockNoiseMath.mul(z, k))),
                this.valueFactor);
    }

    float valueFactor() {
        return this.valueFactor;
    }

    BedrockMultiOctaveNoise first() {
        return this.first;
    }

    BedrockMultiOctaveNoise second() {
        return this.second;
    }
}
