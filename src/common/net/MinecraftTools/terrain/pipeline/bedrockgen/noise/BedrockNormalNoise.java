package net.MinecraftTools.terrain.pipeline.bedrockgen.noise;

import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockXoroshiro;

/**
 * 🔧 Perlite 逐位转译：bedrock/OverworldNoise 的 NormalNoise（成对八度和）。
 *
 * <p>first 与 second 从同一个 Xoroshiro 连续消耗（引用传递）；valueFactor =
 * 0.16666667f / ((1/span + 1) * 0.1f)，span = 非零振幅首尾索引差 + 1（全零时 2.0f）；
 * Value = (first + second * kScale) * valueFactor，kSecondScale = 1.0181268f（与 Java 26.x 同源常量）。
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
        final float span = lo < 0 ? 2.0f : (float) (hi - lo) + 1.0f;
        return 0.16666667f / ((1.0f / span + 1.0f) * 0.1f);
    }

    public float value(final float x, final float y, final float z) {
        final float k = K_SECOND_SCALE;
        return (this.first.sample(x, y, z) + this.second.sample(x * k, y * k, z * k)) * this.valueFactor;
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
