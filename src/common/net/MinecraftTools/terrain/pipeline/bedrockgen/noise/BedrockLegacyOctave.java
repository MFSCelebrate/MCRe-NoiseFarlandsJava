package net.MinecraftTools.terrain.pipeline.bedrockgen.noise;

import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockWrap;

import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockMersenneTwister;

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
 */
public final class BedrockLegacyOctave {
    private final float[] origin = new float[3];
    private final int[] perm = new int[512];

    public BedrockLegacyOctave(final BedrockMersenneTwister random) {
        for (int i = 0; i < 3; i++) {
            this.origin[i] = random.nextFloat() * 256.0f;
        }
        for (int i = 0; i < 256; i++) {
            this.perm[i] = i;
        }
        for (int i = 0; i < 256; i++) {
            final int j = i + random.nextInt(256 - i);
            final int tmp = this.perm[i];
            this.perm[i] = this.perm[j];
            this.perm[j] = tmp;
        }
        for (int i = 0; i < 256; i++) {
            this.perm[i + 256] = this.perm[i];
        }
    }

    /** Sample：单点采样（X/Z 用 float 域 fmod 周期折叠）。 */
    public float sample(float x, float y, float z) {
        x += this.origin[0];
        y += this.origin[1];
        z += this.origin[2];
        final float fx = (float) Math.floor(x);
        final float fy = (float) Math.floor(y);
        final float fz = (float) Math.floor(z);
        final int xi = (int) (fx % 256.0f) & 255;
        final int yi = (int) (fy % 256.0f) & 255;
        final int zi = (int) (fz % 256.0f) & 255;
        x -= BedrockWrap.remainderFloor(fx);
        y -= BedrockWrap.remainderFloor(fy);
        z -= BedrockWrap.remainderFloor(fz);
        final int a = this.perm[xi] + yi;
        final int b = this.perm[xi + 1] + yi;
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
        final int h = this.perm[this.perm[(xo != 0 ? b : a) + yo] + zi + zo];
        return BedrockImprovedNoise.gradient(h, x - xo, y - yo, z - zo);
    }

    /**
     * Add：列式累加（out 布局 = width × width × height，x 外层、y 内层；调用方先清零）。
     * X/Z 的整数部分在 float 域按 256 周期折叠（远区块防 int 溢出）；Y 用 (int)floorY &amp; 255；
     * gy = fy（完整小数 Y）；输出除以 frequency。
     */
    public void add(final float[] out, final int width, final int height, final int cx, final int cz, final float horizontal, final float vertical, final float frequency) {
        final float xs = horizontal * frequency;
        final float ys = vertical * frequency;
        int index = 0;
        for (int x = 0; x < width; ++x) {
            for (int z = 0; z < width; ++z) {
                final float px = (float) ((long) cx * (width - 1) + x) * xs + this.origin[0];
                final float pz = (float) ((long) cz * (width - 1) + z) * xs + this.origin[2];
                final float fx0 = (float) Math.floor(px);
                final float fz0 = (float) Math.floor(pz);
                final int ix = (int) (fx0 % 256.0f) & 255;
                final int iz = (int) (fz0 % 256.0f) & 255;
                final float fx = px - BedrockWrap.remainderFloor(fx0);
                final float fz = pz - BedrockWrap.remainderFloor(fz0);
                final float u = BedrockImprovedNoise.fade(fx);
                final float w = BedrockImprovedNoise.fade(fz);
                int previous = -1;
                final float[] cached = {0.0f, 0.0f, 0.0f, 0.0f};
                for (int y = 0; y < height; ++y) {
                    final float py = (float) y * ys + this.origin[1];
                    final float floorY = (float) Math.floor(py);
                    final float fy = py - BedrockWrap.remainderFloor(floorY);
                    final int iy = (int) floorY & 255;
                    final float gy = fy;
                    if (y == 0 || iy != previous) {
                        final int a = this.perm[ix] + iy;
                        final int b = this.perm[ix + 1] + iy;
                        // cached[zo * 2 + yo] = Lerp(u, gradient(0, yo, zo), gradient(1, yo, zo))——
                        // X 方向在缓存时插值（照抄 Perlite 的双梯度 lambda）
                        for (int zo = 0; zo < 2; ++zo) {
                            for (int yo = 0; yo < 2; ++yo) {
                                final int h0 = this.perm[this.perm[a + yo] + iz + zo];
                                final int h1 = this.perm[this.perm[b + yo] + iz + zo];
                                cached[zo * 2 + yo] = BedrockImprovedNoise.lerp(u, BedrockImprovedNoise.gradient(h0, fx, gy - yo, fz - zo), BedrockImprovedNoise.gradient(h1, fx - 1.0f, gy - yo, fz - zo));
                            }
                        }
                        previous = iy;
                    }
                    final float v = BedrockImprovedNoise.fade(fy);
                    out[index] += BedrockImprovedNoise.lerp(w, BedrockImprovedNoise.lerp(v, cached[0], cached[1]), BedrockImprovedNoise.lerp(v, cached[2], cached[3])) / frequency;
                    index++;
                }
            }
        }
    }
}
