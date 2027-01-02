package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.BedrockReposition;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNoiseMath;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;

/**
 * 🔧 Perlite 逐位转译：bedrock/Surface.hpp/cpp 的 SurfaceSimplex（表面用 2D/3D simplex 噪声）。
 *
 * <p>逐位要点（照抄 Perlite）：
 * <ul>
 * <li>构造：origin 三抽 NextFloat × 256；newOrder=true 时 {a,b,c}、false 时 {c,b,a}（**轴顺序交换**）；
 *     perm 512 镜像在 swap 循环内同步写（与 ImprovedNoise 的循环外镜像不同）</li>
 * <li>FastFloor = SatCast(v) - (v &lt;= 0 ? 1 : 0)——⚠️ v == 0 时返回 -1（照抄原版 simplex 怪癖）</li>
 * <li>梯度索引 P(...) % 12（16 组梯度表只取前 12 个有效）</li>
 * <li>2D 结果加法顺序 (c0 + c1) + c2；3D 为 (((n0+n1)+n2)+n3) * 32.0f</li>
 * <li>AddRegion 的振幅乘法顺序 Corners2d * 70.0f * amplitude</li>
 * </ul>
 *
 * <p>🔧 ARMv7 逐位一致计算：全部算术/转换走 {@link BedrockNoiseMath}（useDArchitectureMathCalculate = ARMv7 时
 * 委托 ARMv7_MathHelper 的 VFP / VCVT / 整数溢出路径与链条；关闭时原 Java 语义逐位不变）。
 */
public final class BedrockSurfaceSimplex {
    private static final float[][] K_GRADIENTS = {
        {1, 1, 0}, {-1, 1, 0}, {1, -1, 0}, {-1, -1, 0}, {1, 0, 1}, {-1, 0, 1}, {1, 0, -1}, {-1, 0, -1},
        {0, 1, 1}, {0, -1, 1}, {0, 1, -1}, {0, -1, -1}, {1, 1, 0}, {0, -1, 1}, {-1, 1, 0}, {0, -1, -1},
    };
    private static final float K_SKEW2 = 0.36602542f;
    private static final float K_UN_SKEW2 = 0.21132487f;
    private static final float K_SKEW3 = 0.33333334f;
    private static final float K_UN_SKEW3 = 0.16666667f;

    private final float[] origin = new float[3];
    private final int[] perm = new int[512];

    public BedrockSurfaceSimplex(final BedrockMersenneTwister random, final boolean newOrder) {
        this.init(random, newOrder);
    }

    public BedrockSurfaceSimplex(final BedrockXoroshiro random, final boolean newOrder) {
        this.init(random, newOrder);
    }

    private interface FloatSource {
        float nextFloat();
    }

    private interface IntBoundSource {
        int nextInt(int bound);
    }

    private void init(final Object random, final boolean newOrder) {
        final FloatSource src;
        final IntBoundSource intSrc;
        if (random instanceof final BedrockMersenneTwister mt) {
            src = mt::nextFloat;
            intSrc = mt::nextInt;
        } else {
            final BedrockXoroshiro x = (BedrockXoroshiro) random;
            src = x::nextFloat;
            intSrc = x::nextInt;
        }
        final float a = src.nextFloat();
        final float b = src.nextFloat();
        final float c = src.nextFloat();
        if (newOrder) {
            this.origin[0] = BedrockNoiseMath.mul(a, 256.0f);
            this.origin[1] = BedrockNoiseMath.mul(b, 256.0f);
            this.origin[2] = BedrockNoiseMath.mul(c, 256.0f);
        } else {
            this.origin[0] = BedrockNoiseMath.mul(c, 256.0f);
            this.origin[1] = BedrockNoiseMath.mul(b, 256.0f);
            this.origin[2] = BedrockNoiseMath.mul(a, 256.0f);
        }
        for (int i = 0; i < 256; i++) {
            this.perm[i] = i;
        }
        for (int i = 0; i < 256; i++) {
            final int j = BedrockNoiseMath.iadd(intSrc.nextInt(BedrockNoiseMath.isub(256, i)), i);
            final int tmp = this.perm[i];
            this.perm[i] = this.perm[j];
            this.perm[j] = tmp;
            this.perm[i + 256] = this.perm[i];
        }
    }

    private int p(final int i) {
        return this.perm[i];
    }

    /** FastFloor：SatCast(v) - (v &lt;= 0 ? 1 : 0)——0 返回 -1 的原版怪癖照抄。 */
    private static int fastFloor(final float v) {
        return BedrockNoiseMath.isub(BedrockNoiseMath.satCast(v), v <= 0.0f ? 1 : 0);
    }

    private static float corner2(final int g, final float x, final float y) {
        final float f = BedrockNoiseMath.sub(BedrockNoiseMath.sub(0.5f,
                BedrockNoiseMath.mul(x, x)), BedrockNoiseMath.mul(y, y));
        if (f < 0.0f) {
            return 0.0f;
        }
        return BedrockNoiseMath.mul(
                BedrockNoiseMath.mul(BedrockNoiseMath.mul(BedrockNoiseMath.mul(f, f), f), f),
                BedrockNoiseMath.add(BedrockNoiseMath.mul(K_GRADIENTS[g][0], x),
                        BedrockNoiseMath.mul(K_GRADIENTS[g][1], y)));
    }

    private static float corner3(final int g, final float x, final float y, final float z) {
        final float f = BedrockNoiseMath.sub(BedrockNoiseMath.sub(
                BedrockNoiseMath.sub(0.6f, BedrockNoiseMath.mul(x, x)),
                BedrockNoiseMath.mul(y, y)), BedrockNoiseMath.mul(z, z));
        if (f < 0.0f) {
            return 0.0f;
        }
        final float dot = BedrockNoiseMath.add(BedrockNoiseMath.add(
                BedrockNoiseMath.mul(K_GRADIENTS[g][2], z),
                BedrockNoiseMath.mul(K_GRADIENTS[g][0], x)), BedrockNoiseMath.mul(K_GRADIENTS[g][1], y));
        return BedrockNoiseMath.mul(BedrockNoiseMath.mul(BedrockNoiseMath.mul(
                BedrockNoiseMath.mul(dot, f), f), f), f);
    }

    /** Corners2d：2D simplex 核（未乘 70）。 */
    public float corners2d(final float x, final float y) {
        final float skew = BedrockNoiseMath.mul(BedrockNoiseMath.add(x, y), K_SKEW2);
        final int i = fastFloor(BedrockNoiseMath.add(x, skew));
        final int j = fastFloor(BedrockNoiseMath.add(y, skew));
        final float unskew = BedrockNoiseMath.mul(BedrockNoiseMath.i2f(BedrockNoiseMath.iadd(i, j)), K_UN_SKEW2);
        final float x0 = BedrockNoiseMath.sub(x, BedrockNoiseMath.sub(BedrockNoiseMath.i2f(i), unskew));
        final float y0 = BedrockNoiseMath.sub(y, BedrockNoiseMath.sub(BedrockNoiseMath.i2f(j), unskew));
        final int i1 = x0 > y0 ? 1 : 0;
        final int j1 = x0 > y0 ? 0 : 1;
        final float x1 = BedrockNoiseMath.add(BedrockNoiseMath.sub(x0, BedrockNoiseMath.i2f(i1)), K_UN_SKEW2);
        final float y1 = BedrockNoiseMath.add(BedrockNoiseMath.sub(y0, BedrockNoiseMath.i2f(j1)), K_UN_SKEW2);
        final float x2 = BedrockNoiseMath.add(BedrockNoiseMath.sub(x0, 1.0f),
                BedrockNoiseMath.add(K_UN_SKEW2, K_UN_SKEW2));
        final float y2 = BedrockNoiseMath.add(BedrockNoiseMath.sub(y0, 1.0f),
                BedrockNoiseMath.add(K_UN_SKEW2, K_UN_SKEW2));
        final int ii = i & 255;
        final int jj = j & 255;
        final int g0 = this.p(BedrockNoiseMath.iadd(ii, this.p(jj))) % 12;
        final int g1 = this.p(BedrockNoiseMath.iadd(BedrockNoiseMath.iadd(ii, i1), this.p(BedrockNoiseMath.iadd(jj, j1)))) % 12;
        final int g2 = this.p(BedrockNoiseMath.iadd(BedrockNoiseMath.iadd(ii, 1), this.p(BedrockNoiseMath.iadd(jj, 1)))) % 12;
        return BedrockNoiseMath.add(BedrockNoiseMath.add(
                corner2(g0, x0, y0), corner2(g1, x1, y1)), corner2(g2, x2, y2));
    }

    /** Sample2d：Corners2d * 70。 */
    public float sample2d(final float x, final float y) {
        return BedrockNoiseMath.mul(this.corners2d(x, y), 70.0f);
    }

    /** Sample3d：3D simplex 核（8 分支角点选择照抄，×32）。 */
    public float sample3d(final float x, final float y, final float z) {
        final float skew = BedrockNoiseMath.mul(BedrockNoiseMath.add(BedrockNoiseMath.add(x, y), z), K_SKEW3);
        final int i = fastFloor(BedrockNoiseMath.add(skew, x));
        final int j = fastFloor(BedrockNoiseMath.add(y, skew));
        final int k = fastFloor(BedrockNoiseMath.add(skew, z));
        final float unskew = BedrockNoiseMath.mul(BedrockNoiseMath.i2f(BedrockNoiseMath.iadd(
                BedrockNoiseMath.iadd(i, j), k)), K_UN_SKEW3);
        final float x0 = BedrockNoiseMath.sub(x, BedrockNoiseMath.sub(BedrockNoiseMath.i2f(i), unskew));
        final float y0 = BedrockNoiseMath.sub(y, BedrockNoiseMath.sub(BedrockNoiseMath.i2f(j), unskew));
        final float z0 = BedrockNoiseMath.sub(z, BedrockNoiseMath.sub(BedrockNoiseMath.i2f(k), unskew));
        int i1;
        int j1;
        int k1;
        int i2;
        int j2;
        int k2;
        if (y0 <= x0) {
            if (z0 <= y0) {
                i1 = 1; j1 = 0; k1 = 0; i2 = 1; j2 = 1; k2 = 0;
            } else if (x0 >= z0) {
                i1 = 1; j1 = 0; k1 = 0; i2 = 1; j2 = 0; k2 = 1;
            } else {
                i1 = 0; j1 = 0; k1 = 1; i2 = 1; j2 = 0; k2 = 1;
            }
        } else if (y0 < z0) {
            i1 = 0; j1 = 0; k1 = 1; i2 = 0; j2 = 1; k2 = 1;
        } else if (z0 <= x0) {
            i1 = 0; j1 = 1; k1 = 0; i2 = 1; j2 = 1; k2 = 0;
        } else {
            i1 = 0; j1 = 1; k1 = 0; i2 = 0; j2 = 1; k2 = 1;
        }
        final float x1 = BedrockNoiseMath.add(BedrockNoiseMath.sub(x0, BedrockNoiseMath.i2f(i1)), K_UN_SKEW3);
        final float y1 = BedrockNoiseMath.add(BedrockNoiseMath.sub(y0, BedrockNoiseMath.i2f(j1)), K_UN_SKEW3);
        final float z1 = BedrockNoiseMath.add(BedrockNoiseMath.sub(z0, BedrockNoiseMath.i2f(k1)), K_UN_SKEW3);
        final float x2 = BedrockNoiseMath.add(BedrockNoiseMath.sub(x0, BedrockNoiseMath.i2f(i2)), 0.33333334f);
        final float y2 = BedrockNoiseMath.add(BedrockNoiseMath.sub(y0, BedrockNoiseMath.i2f(j2)), 0.33333334f);
        final float z2 = BedrockNoiseMath.add(BedrockNoiseMath.sub(z0, BedrockNoiseMath.i2f(k2)), 0.33333334f);
        final float x3 = BedrockNoiseMath.add(BedrockNoiseMath.add(x0, -1.0f), 0.5f);
        final float y3 = BedrockNoiseMath.add(BedrockNoiseMath.add(y0, -1.0f), 0.5f);
        final float z3 = BedrockNoiseMath.add(BedrockNoiseMath.add(z0, -1.0f), 0.5f);
        final int ii = i & 255;
        final int jj = j & 255;
        final int kk = k & 255;
        final int n0 = this.p(BedrockNoiseMath.iadd(ii, this.p(BedrockNoiseMath.iadd(jj, this.p(kk))))) % 12;
        final int n1 = this.p(BedrockNoiseMath.iadd(BedrockNoiseMath.iadd(ii, i1),
                this.p(BedrockNoiseMath.iadd(BedrockNoiseMath.iadd(jj, j1), this.p(BedrockNoiseMath.iadd(kk, k1)))))) % 12;
        final int n2 = this.p(BedrockNoiseMath.iadd(BedrockNoiseMath.iadd(ii, i2),
                this.p(BedrockNoiseMath.iadd(BedrockNoiseMath.iadd(jj, j2), this.p(BedrockNoiseMath.iadd(kk, k2)))))) % 12;
        final int n3 = this.p(BedrockNoiseMath.iadd(BedrockNoiseMath.iadd(ii, 1),
                this.p(BedrockNoiseMath.iadd(BedrockNoiseMath.iadd(jj, 1), this.p(BedrockNoiseMath.iadd(kk, 1)))))) % 12;
        final float c0 = corner3(n0, x0, y0, z0);
        final float c1 = corner3(n1, x1, y1, z1);
        final float c2 = corner3(n2, x2, y2, z2);
        final float c3 = corner3(n3, x3, y3, z3);
        return BedrockNoiseMath.mul(BedrockNoiseMath.add(BedrockNoiseMath.add(
                BedrockNoiseMath.add(c0, c1), c2), c3), 32.0f);
    }

    /** AddRegion：16x16 网格累加（buffer[zi*16+xi] += Corners2d * 70 * amplitude）。 */
    public void addRegion(final float[] buffer, final long originBlockX, final long originBlockZ, final float step, final float amplitude) {
        if (BedrockReposition.hasSurfaceTransform()) {
            // 🔧 MCRe：偏移缩放——表面噪声网格逐点过 surface 变换（对应主线 repositionSurface）
            for (int zi = 0; zi < 16; zi++) {
                final float y = BedrockNoiseMath.add(BedrockNoiseMath.mul(
                        BedrockReposition.surfaceBlockZ(BedrockNoiseMath.ladd(originBlockZ, BedrockNoiseMath.i2l(zi))),
                        step), this.origin[1]);
                for (int xi = 0; xi < 16; xi++) {
                    final float x = BedrockNoiseMath.add(BedrockNoiseMath.mul(
                            BedrockReposition.surfaceBlockX(BedrockNoiseMath.ladd(originBlockX, BedrockNoiseMath.i2l(xi))),
                            step), this.origin[0]);
                    final int idx = zi * 16 + xi;
                    buffer[idx] = BedrockNoiseMath.add(buffer[idx], BedrockNoiseMath.mul(
                            BedrockNoiseMath.mul(this.corners2d(x, y), 70.0f), amplitude));
                }
            }
            return;
        }
        final float originX = BedrockNoiseMath.l2f(originBlockX);
        final float originZ = BedrockNoiseMath.l2f(originBlockZ);
        for (int zi = 0; zi < 16; zi++) {
            final float y = BedrockNoiseMath.add(BedrockNoiseMath.mul(
                    BedrockNoiseMath.add(BedrockNoiseMath.i2f(zi), originZ), step), this.origin[1]);
            for (int xi = 0; xi < 16; xi++) {
                final float x = BedrockNoiseMath.add(BedrockNoiseMath.mul(
                        BedrockNoiseMath.add(BedrockNoiseMath.i2f(xi), originX), step), this.origin[0]);
                final int idx = zi * 16 + xi;
                buffer[idx] = BedrockNoiseMath.add(buffer[idx], BedrockNoiseMath.mul(
                        BedrockNoiseMath.mul(this.corners2d(x, y), 70.0f), amplitude));
            }
        }
    }
}
