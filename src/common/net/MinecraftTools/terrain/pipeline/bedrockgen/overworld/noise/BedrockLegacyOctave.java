package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.BedrockReposition;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;

/**
 * 🔧 Perlite 逐位转译：levelgen/LegacyOctave（老版改良噪声单八度，Nether/End 密度网格用，MT19937 播种）。
 *
 * <p>逐位要点（照抄 Perlite）：
 * <ul>
 * <li>origin = NextFloat() * 256.0f（float 乘）；perm 为 int[512] 镜像布局；构造用
 *     {@code swap(perm[i], perm[i + NextInt(256 - i)])}（与 ImprovedNoise 的等价写法同语义）</li>
 * <li>Sample/X/Z 周期折叠用 {@code (int)fmod(floor(v), 256.0f) &amp; 255}——float 域取模
 *     （蓝本注释：「Reduce the integer part in floating point to avoid an overflowing int conversion
 *     in distant chunks. The permutation itself is periodic with period 256.」）；Y 用 (int)floorY &amp; 255</li>
 * <li>Add 的列缓存：进入新 perm cell 才重算 4 个 X/Z 梯度；gy = fy（完整小数 Y——蓝本注释：
 *     「The legacy dimension sampler uses the full fractional Y coordinate when evaluating the cached
 *     gradients. Reducing it modulo the octave step distorts low-frequency terrain.」）</li>
 * <li>Add 输出布局 = width × width × height（x 外层、y 内层），累加语义（out += …/frequency）</li>
 * </ul>
 *
 * <p>🔧 ARMv7 逐位一致计算：全部算术/转换走 {@link BedrockNoiseMath}（useDArchitectureMathCalculate = ARMv7 时
 * 委托 ARMv7_MathHelper 的 VFP / VCVT / long 进位链与乘法链；关闭时原 Java 语义逐位不变）。
 */
public final class BedrockLegacyOctave {
    private final float[] origin = new float[3];
    private final int[] perm = new int[512];

    public BedrockLegacyOctave(final BedrockMersenneTwister random) {
        for (int i = 0; i < 3; i++) {
            this.origin[i] = BedrockNoiseMath.mul(random.nextFloat(), 256.0f);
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
        for (int i = 0; i < 256; i++) {
            this.perm[BedrockNoiseMath.iadd(i, 256)] = this.perm[i];
        }
    }

    /** Sample：单点采样（X/Z 用 float 域 fmod 周期折叠）。 */
    public float sample(float x, float y, float z) {
        x = BedrockNoiseMath.add(x, this.origin[0]);
        y = BedrockNoiseMath.add(y, this.origin[1]);
        z = BedrockNoiseMath.add(z, this.origin[2]);
        final float fx = BedrockNoiseMath.floor(x);
        final float fy = BedrockNoiseMath.floor(y);
        final float fz = BedrockNoiseMath.floor(z);
        final int xi = BedrockNoiseMath.f2i(BedrockNoiseMath.rem(fx, 256.0f)) & 255;
        final int yi = BedrockNoiseMath.f2i(BedrockNoiseMath.rem(fy, 256.0f)) & 255;
        final int zi = BedrockNoiseMath.f2i(BedrockNoiseMath.rem(fz, 256.0f)) & 255;
        x = BedrockNoiseMath.sub(x, BedrockNoiseMath.remainderFloor(fx));
        y = BedrockNoiseMath.sub(y, BedrockNoiseMath.remainderFloor(fy));
        z = BedrockNoiseMath.sub(z, BedrockNoiseMath.remainderFloor(fz));
        final int a = BedrockNoiseMath.iadd(this.perm[xi], yi);
        final int b = BedrockNoiseMath.iadd(this.perm[BedrockNoiseMath.iadd(xi, 1)], yi);
        final float u = BedrockImprovedNoise.fade(x);
        final float v = BedrockImprovedNoise.fade(y);
        final float w = BedrockImprovedNoise.fade(z);
        final float plane0 = plane(x, y, z, u, v, a, b, zi, 0);
        final float plane1 = plane(x, y, z, u, v, a, b, zi, 1);
        return BedrockImprovedNoise.lerp(w, plane0, plane1);
    }

    private float plane(final float x, final float y, final float z, final float u, final float v, final int a, final int b, final int zi, final int zo) {
        final float g00 = gradientAt(0, 0, zo, x, y, z, a, b, zi);
        final float g10 = gradientAt(1, 0, zo, x, y, z, a, b, zi);
        final float g01 = gradientAt(0, 1, zo, x, y, z, a, b, zi);
        final float g11 = gradientAt(1, 1, zo, x, y, z, a, b, zi);
        return BedrockImprovedNoise.lerp(v, BedrockImprovedNoise.lerp(u, g00, g10), BedrockImprovedNoise.lerp(u, g01, g11));
    }

    private float gradientAt(final int xo, final int yo, final int zo, final float x, final float y, final float z, final int a, final int b, final int zi) {
        final int h = this.perm[BedrockNoiseMath.iadd(BedrockNoiseMath.iadd(this.perm[BedrockNoiseMath.iadd(xo != 0 ? b : a, yo)], zi), zo)];
        return BedrockImprovedNoise.gradient(h,
                BedrockNoiseMath.sub(x, BedrockNoiseMath.i2f(xo)),
                BedrockNoiseMath.sub(y, BedrockNoiseMath.i2f(yo)),
                BedrockNoiseMath.sub(z, BedrockNoiseMath.i2f(zo)));
    }

    /**
     * Add：列式累加（out 布局 = width × width × height，x 外层、y 内层；调用方先清零）。
     * X/Z 的整数部分在 float 域按 256 周期折叠（远区块防 int 溢出）；Y 用 (int)floorY &amp; 255；
     * gy = fy（完整小数 Y）；输出除以 frequency。
     */
    public void add(final float[] out, final int width, final int height, final long cx, final long cz, final float horizontal, final float vertical, final float frequency) {
        this.add(out, width, height, cx, cz, horizontal, vertical, frequency, 0.0f);
    }

    /**
     * 🔧 MCRe：偏移缩放版 Add——cellWidth &gt; 0 且 BedrockReposition 主变换生效时，网格点坐标按
     * reposition(方块坐标) / cellWidth 采样（对应主线密度噪声的 reposition；恒等时走原表达式逐位不变）。
     */
    public void add(final float[] out, final int width, final int height, final long cx, final long cz, final float horizontal, final float vertical, final float frequency, final float cellWidth) {
        final float xs = BedrockNoiseMath.mul(horizontal, frequency);
        final float ys = BedrockNoiseMath.mul(vertical, frequency);
        final boolean reposition = cellWidth > 0.0f && BedrockReposition.hasMainTransform();
        int index = 0;
        for (int x = 0; x < width; ++x) {
            for (int z = 0; z < width; ++z) {
                final long cellX = BedrockNoiseMath.ladd(
                        BedrockNoiseMath.lmul(cx, BedrockNoiseMath.i2l(BedrockNoiseMath.isub(width, 1))),
                        BedrockNoiseMath.i2l(x));
                final long cellZ = BedrockNoiseMath.ladd(
                        BedrockNoiseMath.lmul(cz, BedrockNoiseMath.i2l(BedrockNoiseMath.isub(width, 1))),
                        BedrockNoiseMath.i2l(z));
                final float px;
                final float pz;
                if (reposition) {
                    final float fx = BedrockNoiseMath.div(
                            BedrockReposition.blockX(BedrockNoiseMath.lmul(cellX, (long) cellWidth)), cellWidth);
                    final float fz = BedrockNoiseMath.div(
                            BedrockReposition.blockZ(BedrockNoiseMath.lmul(cellZ, (long) cellWidth)), cellWidth);
                    px = BedrockNoiseMath.add(BedrockNoiseMath.mul(fx, xs), this.origin[0]);
                    pz = BedrockNoiseMath.add(BedrockNoiseMath.mul(fz, xs), this.origin[2]);
                } else {
                    px = BedrockNoiseMath.add(BedrockNoiseMath.mul(BedrockNoiseMath.l2f(cellX), xs), this.origin[0]);
                    pz = BedrockNoiseMath.add(BedrockNoiseMath.mul(BedrockNoiseMath.l2f(cellZ), xs), this.origin[2]);
                }
                final float fx0 = BedrockNoiseMath.floor(px);
                final float fz0 = BedrockNoiseMath.floor(pz);
                final int ix = BedrockNoiseMath.f2i(BedrockNoiseMath.rem(fx0, 256.0f)) & 255;
                final int iz = BedrockNoiseMath.f2i(BedrockNoiseMath.rem(fz0, 256.0f)) & 255;
                final float fx = BedrockNoiseMath.sub(px, BedrockNoiseMath.remainderFloor(fx0));
                final float fz = BedrockNoiseMath.sub(pz, BedrockNoiseMath.remainderFloor(fz0));
                final float u = BedrockImprovedNoise.fade(fx);
                final float w = BedrockImprovedNoise.fade(fz);
                int previous = -1;
                final float[] cached = {0.0f, 0.0f, 0.0f, 0.0f};
                for (int y = 0; y < height; ++y) {
                    final float py = BedrockNoiseMath.add(BedrockNoiseMath.mul(BedrockNoiseMath.i2f(y), ys), this.origin[1]);
                    final float floorY = BedrockNoiseMath.floor(py);
                    final float fy = BedrockNoiseMath.sub(py, BedrockNoiseMath.remainderFloor(floorY));
                    final int iy = BedrockNoiseMath.f2i(floorY) & 255;
                    final float gy = fy;
                    if (y == 0 || iy != previous) {
                        final int a = BedrockNoiseMath.iadd(this.perm[ix], iy);
                        final int b = BedrockNoiseMath.iadd(this.perm[BedrockNoiseMath.iadd(ix, 1)], iy);
                        // cached[zo * 2 + yo] = Lerp(u, gradient(0, yo, zo), gradient(1, yo, zo))——
                        // X 方向在缓存时插值（照抄 Perlite 的双梯度 lambda）
                        for (int zo = 0; zo < 2; ++zo) {
                            for (int yo = 0; yo < 2; ++yo) {
                                final int h0 = this.perm[BedrockNoiseMath.iadd(BedrockNoiseMath.iadd(this.perm[BedrockNoiseMath.iadd(a, yo)], iz), zo)];
                                final int h1 = this.perm[BedrockNoiseMath.iadd(BedrockNoiseMath.iadd(this.perm[BedrockNoiseMath.iadd(b, yo)], iz), zo)];
                                final float gyMinusYo = BedrockNoiseMath.sub(gy, BedrockNoiseMath.i2f(yo));
                                final float fzMinusZo = BedrockNoiseMath.sub(fz, BedrockNoiseMath.i2f(zo));
                                cached[BedrockNoiseMath.iadd(BedrockNoiseMath.imul(zo, 2), yo)] = BedrockImprovedNoise.lerp(u,
                                        BedrockImprovedNoise.gradient(h0, fx, gyMinusYo, fzMinusZo),
                                        BedrockImprovedNoise.gradient(h1, BedrockNoiseMath.sub(fx, 1.0f), gyMinusYo, fzMinusZo));
                            }
                        }
                        previous = iy;
                    }
                    final float v = BedrockImprovedNoise.fade(fy);
                    out[index] = BedrockNoiseMath.add(out[index], BedrockNoiseMath.div(
                            BedrockImprovedNoise.lerp(w, BedrockImprovedNoise.lerp(v, cached[0], cached[1]), BedrockImprovedNoise.lerp(v, cached[2], cached[3])),
                            frequency));
                    index++;
                }
            }
        }
    }
}
