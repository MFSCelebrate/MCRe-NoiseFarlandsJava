package net.MinecraftTools.terrain.pipeline.bedrockgen.surface;

import net.MinecraftTools.terrain.pipeline.bedrockgen.BedrockReposition;
import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockWrap;
import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockXoroshiro;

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
            this.origin[0] = a * 256.0f;
            this.origin[1] = b * 256.0f;
            this.origin[2] = c * 256.0f;
        } else {
            this.origin[0] = c * 256.0f;
            this.origin[1] = b * 256.0f;
            this.origin[2] = a * 256.0f;
        }
        for (int i = 0; i < 256; i++) {
            this.perm[i] = i;
        }
        for (int i = 0; i < 256; i++) {
            final int j = intSrc.nextInt(256 - i) + i;
            final int tmp = this.perm[i];
            this.perm[i] = this.perm[j];
            this.perm[j] = tmp;
            this.perm[i + 256] = this.perm[i];
        }
    }

    private interface IntBoundSource {
        int nextInt(int bound);
    }

    private int p(final int i) {
        return this.perm[i];
    }

    /** FastFloor：SatCast(v) - (v &lt;= 0 ? 1 : 0)——0 返回 -1 的原版怪癖照抄。 */
    private static int fastFloor(final float v) {
        return BedrockWrap.satCast(v) - (v <= 0.0f ? 1 : 0);
    }

    private static float corner2(final int g, final float x, final float y) {
        final float f = 0.5f - x * x - y * y;
        if (f < 0.0f) {
            return 0.0f;
        }
        return f * f * f * f * (K_GRADIENTS[g][0] * x + K_GRADIENTS[g][1] * y);
    }

    private static float corner3(final int g, final float x, final float y, final float z) {
        final float f = ((0.6f - x * x) - y * y) - z * z;
        if (f < 0.0f) {
            return 0.0f;
        }
        return ((K_GRADIENTS[g][2] * z + K_GRADIENTS[g][0] * x) + K_GRADIENTS[g][1] * y) * f * f * f * f;
    }

    /** Corners2d：2D simplex 核（未乘 70）。 */
    public float corners2d(final float x, final float y) {
        final float skew = (x + y) * K_SKEW2;
        final int i = fastFloor(x + skew);
        final int j = fastFloor(y + skew);
        final float unskew = (float) (i + j) * K_UN_SKEW2;
        final float x0 = x - ((float) i - unskew);
        final float y0 = y - ((float) j - unskew);
        final int i1 = x0 > y0 ? 1 : 0;
        final int j1 = x0 > y0 ? 0 : 1;
        final float x1 = x0 - (float) i1 + K_UN_SKEW2;
        final float y1 = y0 - (float) j1 + K_UN_SKEW2;
        final float x2 = x0 - 1.0f + (K_UN_SKEW2 + K_UN_SKEW2);
        final float y2 = y0 - 1.0f + (K_UN_SKEW2 + K_UN_SKEW2);
        final int ii = i & 255;
        final int jj = j & 255;
        final int g0 = this.p(ii + this.p(jj)) % 12;
        final int g1 = this.p(ii + i1 + this.p(jj + j1)) % 12;
        final int g2 = this.p(ii + 1 + this.p(jj + 1)) % 12;
        return (corner2(g0, x0, y0) + corner2(g1, x1, y1)) + corner2(g2, x2, y2);
    }

    /** Sample2d：Corners2d * 70。 */
    public float sample2d(final float x, final float y) {
        return this.corners2d(x, y) * 70.0f;
    }

    /** Sample3d：3D simplex 核（8 分支角点选择照抄，×32）。 */
    public float sample3d(final float x, final float y, final float z) {
        final float skew = (x + y + z) * K_SKEW3;
        final int i = fastFloor(skew + x);
        final int j = fastFloor(y + skew);
        final int k = fastFloor(skew + z);
        final float unskew = (float) (i + j + k) * K_UN_SKEW3;
        final float x0 = x - ((float) i - unskew);
        final float y0 = y - ((float) j - unskew);
        final float z0 = z - ((float) k - unskew);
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
        final float x1 = (x0 - (float) i1) + K_UN_SKEW3;
        final float y1 = (y0 - (float) j1) + K_UN_SKEW3;
        final float z1 = (z0 - (float) k1) + K_UN_SKEW3;
        final float x2 = (x0 - (float) i2) + 0.33333334f;
        final float y2 = (y0 - (float) j2) + 0.33333334f;
        final float z2 = (z0 - (float) k2) + 0.33333334f;
        final float x3 = x0 + -1.0f + 0.5f;
        final float y3 = y0 + -1.0f + 0.5f;
        final float z3 = z0 + -1.0f + 0.5f;
        final int ii = i & 255;
        final int jj = j & 255;
        final int kk = k & 255;
        final int n0 = this.p(ii + this.p(jj + this.p(kk))) % 12;
        final int n1 = this.p(ii + i1 + this.p(jj + j1 + this.p(kk + k1))) % 12;
        final int n2 = this.p(ii + i2 + this.p(jj + j2 + this.p(kk + k2))) % 12;
        final int n3 = this.p(ii + 1 + this.p(jj + 1 + this.p(kk + 1))) % 12;
        final float c0 = corner3(n0, x0, y0, z0);
        final float c1 = corner3(n1, x1, y1, z1);
        final float c2 = corner3(n2, x2, y2, z2);
        final float c3 = corner3(n3, x3, y3, z3);
        return (((c0 + c1) + c2) + c3) * 32.0f;
    }

    /** AddRegion：16x16 网格累加（buffer[zi*16+xi] += Corners2d * 70 * amplitude）。 */
    public void addRegion(final float[] buffer, final long originBlockX, final long originBlockZ, final float step, final float amplitude) {
        if (BedrockReposition.hasSurfaceTransform()) {
            // 🔧 MCRe：偏移缩放——表面噪声网格逐点过 surface 变换（对应主线 repositionSurface）
            for (int zi = 0; zi < 16; zi++) {
                final float y = BedrockReposition.surfaceBlockZ(originBlockZ + zi) * step + this.origin[1];
                for (int xi = 0; xi < 16; xi++) {
                    final float x = BedrockReposition.surfaceBlockX(originBlockX + xi) * step + this.origin[0];
                    buffer[zi * 16 + xi] += this.corners2d(x, y) * 70.0f * amplitude;
                }
            }
            return;
        }
        final float originX = (float) originBlockX;
        final float originZ = (float) originBlockZ;
        for (int zi = 0; zi < 16; zi++) {
            final float y = ((float) zi + originZ) * step + this.origin[1];
            for (int xi = 0; xi < 16; xi++) {
                final float x = ((float) xi + originX) * step + this.origin[0];
                buffer[zi * 16 + xi] += this.corners2d(x, y) * 70.0f * amplitude;
            }
        }
    }
}
