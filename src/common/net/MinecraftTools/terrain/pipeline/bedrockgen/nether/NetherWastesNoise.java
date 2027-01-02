package net.MinecraftTools.terrain.pipeline.bedrockgen.nether;

import java.util.ArrayList;
import java.util.List;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockImprovedNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNoiseMath;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockLegacyRandom;

/**
 * 🔧 Perlite 逐位转译：levelgen/nether/WastesNoise（基岩版下界地表用的双层去谐 legacy 噪声栈）。
 *
 * <p>逐位要点（照抄 Perlite）：
 * <ul>
 * <li>构造：frequency = 2^firstOctave、amplitude = baseAmplitude * 0.5^-(count-1) / (0.5^-count - 1)；
 *     逐层 amplitude *= 0.5、frequency *= 2；跳过 octaves[i] == 0 的层</li>
 * <li>normalization = (sum * 1/3) / (sqrt(deviation) * sqrt(2))，deviation 每层
 *     (0.2702247831245211 * |value|)²</li>
 * <li>两层去谐：同 octave 名用 PositionalSeed first / second（各消耗一次 LegacyRandom.NextLong），
 *     第二层频率 ×1.0181268882175227</li>
 * <li>Layer：origin = NextDouble() * 256.0（3 个）；perm 256 用 swap(perm[i], perm[i + NextInt(256-i)])；
 *     Sample 的 X/Z 先 Wrap（周期 33554432）再加 origin，Y 恒为 origin[1]；Gradient/Fade/Lerp 走
 *     BedrockImprovedNoise（kGradients[hash &amp; 15]）</li>
 * </ul>
 *
 * <p>🔧 ARMv7 逐位一致计算：全部算术/转换走 {@link BedrockNoiseMath}（useDArchitectureMathCalculate = ARMv7 时
 * 委托 ARMv7_MathHelper 的 VFP / VCVT / 整数溢出路径与链条；关闭时原 Java 语义逐位不变）。
 */
public final class NetherWastesNoise {
    private static final double K_PERIOD = 33554432.0;

    private final List<Layer> layers = new ArrayList<>();

    public NetherWastesNoise(final BedrockLegacyRandom random, final int firstOctave, final double baseAmplitude,
                             final double[] octaves) {
        final int count = octaves.length;
        double frequency = BedrockNoiseMath.dpow(2.0, (double) firstOctave);
        double amplitude = BedrockNoiseMath.ddiv(
                BedrockNoiseMath.dmul(baseAmplitude, BedrockNoiseMath.dpow(0.5, (double) -(count - 1))),
                BedrockNoiseMath.dsub(BedrockNoiseMath.dpow(0.5, (double) -count), 1.0));
        final List<Octave> used = new ArrayList<>();
        double sum = 0.0;
        double deviation = 0.0;
        for (int i = 0; i < count; i++, frequency = BedrockNoiseMath.dmul(frequency, 2.0),
                amplitude = BedrockNoiseMath.dmul(amplitude, 0.5)) {
            if (octaves[i] == 0.0) {
                continue;
            }
            final double value = BedrockNoiseMath.dmul(amplitude, octaves[i]);
            used.add(new Octave(firstOctave + i, frequency, value));
            sum = BedrockNoiseMath.dadd(sum, BedrockNoiseMath.dabs(value));
            final double d = BedrockNoiseMath.dmul(0.2702247831245211, BedrockNoiseMath.dabs(value));
            deviation = BedrockNoiseMath.dadd(deviation, BedrockNoiseMath.dmul(d, d));
        }
        final double normalization = BedrockNoiseMath.ddiv(
                BedrockNoiseMath.dmul(sum, 0.3333333333333333),
                BedrockNoiseMath.dmul(BedrockNoiseMath.dsqrt(deviation), BedrockNoiseMath.dsqrt(2.0)));
        final NetherPositionalSeed first = new NetherPositionalSeed(random);
        final NetherPositionalSeed second = new NetherPositionalSeed(random);
        for (final Octave o : used) {
            final String name = "octave_" + o.index;
            final float scaled = BedrockNoiseMath.d2f(BedrockNoiseMath.dmul(normalization, o.amplitude));
            this.layers.add(new Layer(first.named(name), o.frequency, scaled));
            this.layers.add(new Layer(second.named(name),
                    BedrockNoiseMath.dmul(o.frequency, 1.0181268882175227), scaled));
        }
    }

    public float at(final long x, final long z) {
        return this.atDouble(BedrockNoiseMath.l2d(x), BedrockNoiseMath.l2d(z));
    }

    /** 🔧 偏移缩放：surface 变换后的浮点坐标采样（恒等时 (double) x 与原式逐位一致）。 */
    public float atDouble(final double x, final double z) {
        float sum = 0.0f;
        for (final Layer l : this.layers) {
            sum = BedrockNoiseMath.add(sum, BedrockNoiseMath.mul(l.amplitude,
                    l.sample(BedrockNoiseMath.dmul(x, l.frequency), BedrockNoiseMath.dmul(z, l.frequency))));
        }
        return sum;
    }

    private record Octave(int index, double frequency, double amplitude) {
    }

    private static final class Layer {
        private final double frequency;
        private final float amplitude;
        private final double[] origin = new double[3];
        private final int[] perm = new int[256];

        Layer(final BedrockLegacyRandom random, final double frequency, final float amplitude) {
            this.frequency = frequency;
            this.amplitude = amplitude;
            for (int i = 0; i < 3; i++) {
                this.origin[i] = BedrockNoiseMath.dmul(random.nextDouble(), 256.0);
            }
            for (int i = 0; i < 256; i++) {
                this.perm[i] = i;
            }
            for (int i = 0; i < 256; i++) {
                final int j = BedrockNoiseMath.iadd(i, random.nextInt(BedrockNoiseMath.isub(256, i)));
                final int tmp = this.perm[i];
                this.perm[i] = this.perm[j];
                this.perm[j] = tmp;
            }
        }

        private static double wrap(final double x) {
            return x >= -K_PERIOD / 2 && x < K_PERIOD / 2
                    ? x : BedrockNoiseMath.dsub(x, BedrockNoiseMath.dmul(
                            BedrockNoiseMath.dfloor(BedrockNoiseMath.dadd(
                                    BedrockNoiseMath.ddiv(x, K_PERIOD), 0.5)), K_PERIOD));
        }

        private int p(final int i) {
            return this.perm[i & 255];
        }

        float sample(final double x, final double z) {
            final double px = BedrockNoiseMath.dadd(wrap(x), this.origin[0]);
            final double py = this.origin[1];
            final double pz = BedrockNoiseMath.dadd(wrap(z), this.origin[2]);
            final int ix = (int) BedrockNoiseMath.dfloor(px);
            final int iy = (int) BedrockNoiseMath.dfloor(py);
            final int iz = (int) BedrockNoiseMath.dfloor(pz);
            final float fx = BedrockNoiseMath.d2f(BedrockNoiseMath.dsub(px, BedrockNoiseMath.i2d(ix)));
            final float fy = BedrockNoiseMath.d2f(BedrockNoiseMath.dsub(py, BedrockNoiseMath.i2d(iy)));
            final float fz = BedrockNoiseMath.d2f(BedrockNoiseMath.dsub(pz, BedrockNoiseMath.i2d(iz)));
            final float u = BedrockImprovedNoise.fade(fx);
            final float v = BedrockImprovedNoise.fade(fy);
            final float w = BedrockImprovedNoise.fade(fz);
            final float plane0 = this.plane(ix, iy, iz, fx, fy, fz, u, v, 0);
            final float plane1 = this.plane(ix, iy, iz, fx, fy, fz, u, v, 1);
            return BedrockImprovedNoise.lerp(w, plane0, plane1);
        }

        private float plane(final int ix, final int iy, final int iz, final float fx, final float fy, final float fz,
                            final float u, final float v, final int dz) {
            return BedrockImprovedNoise.lerp(v,
                    BedrockImprovedNoise.lerp(u, this.corner(ix, iy, iz, fx, fy, fz, 0, 0, dz),
                            this.corner(ix, iy, iz, fx, fy, fz, 1, 0, dz)),
                    BedrockImprovedNoise.lerp(u, this.corner(ix, iy, iz, fx, fy, fz, 0, 1, dz),
                            this.corner(ix, iy, iz, fx, fy, fz, 1, 1, dz)));
        }

        private float corner(final int ix, final int iy, final int iz, final float fx, final float fy, final float fz,
                             final int dx, final int dy, final int dz) {
            final int a = this.p(BedrockNoiseMath.iadd(ix, dx));
            final int b = this.p(BedrockNoiseMath.iadd(BedrockNoiseMath.iadd(a, iy), dy));
            final int h = this.p(BedrockNoiseMath.iadd(BedrockNoiseMath.iadd(b, iz), dz));
            return BedrockImprovedNoise.gradient(h, BedrockNoiseMath.sub(fx, BedrockNoiseMath.i2f(dx)),
                    BedrockNoiseMath.sub(fy, BedrockNoiseMath.i2f(dy)),
                    BedrockNoiseMath.sub(fz, BedrockNoiseMath.i2f(dz)));
        }
    }
}
