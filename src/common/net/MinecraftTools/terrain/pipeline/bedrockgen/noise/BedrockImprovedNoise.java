package net.MinecraftTools.terrain.pipeline.bedrockgen.noise;

import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockWrap;
import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockXoroshiro;

/**
 * 🔧 Perlite 逐位转译：bedrock/OverworldNoise 的单精度 ImprovedNoise（改良柏林噪声）。
 *
 * <p>全 float 域（Bedrock router 的 4x8x4 cell 网格单精度）。perm 是 uint8[256]（Java int[] 承载），
 * {@code P(index) = perm[index & 255]}；origin = (float)(RouterDouble(random) * 256.0)——
 * ⚠️ 先 double 乘再转 float（与 LegacyBlendedNoise::Level 的先转 float 再乘 256.0f 顺序不同，照抄）。
 */
public final class BedrockImprovedNoise {
    /** 16 组梯度（照抄 Perlite kGradients——含 4 组重复，index &amp; 15 选择）。 */
    private static final float[][] K_GRADIENTS = {
        {1, 1, 0}, {-1, 1, 0}, {1, -1, 0}, {-1, -1, 0}, {1, 0, 1}, {-1, 0, 1}, {1, 0, -1}, {-1, 0, -1},
        {0, 1, 1}, {0, -1, 1}, {0, 1, -1}, {0, -1, -1}, {1, 1, 0}, {0, -1, 1}, {-1, 1, 0}, {0, -1, -1},
    };

    /** 单个 cell 的角点梯度分解（列插值优化）：along + slope * y + across。 */
    public static final class Cell {
        public static final class Side {
            public final float[] along = new float[4];
            public final float[] slope = new float[4];
            public final float[] across = new float[4];
        }

        public final Side west = new Side();
        public final Side east = new Side();
    }

    public final float[] origin = new float[3];
    private final int[] perm = new int[256];

    public BedrockImprovedNoise(final BedrockXoroshiro random) {
        for (int i = 0; i < 3; i++) {
            this.origin[i] = (float) (BedrockXoroshiro.routerDouble(random) * 256.0);
        }
        for (int i = 0; i < 256; i++) {
            this.perm[i] = i;
        }
        for (int i = 0; i < 256; i++) {
            final int j = random.nextInt(256 - i) + i;
            final int tmp = this.perm[i];
            this.perm[i] = this.perm[j];
            this.perm[j] = tmp;
        }
    }

    private int p(final int index) {
        return this.perm[index & 255];
    }

    /** Gradient：kGradients[hash &amp; 15] 的三项点积（左结合加法，照抄）。 */
    public static float gradient(final int hash, final float x, final float y, final float z) {
        final float[] d = K_GRADIENTS[hash & 15];
        return d[0] * x + d[1] * y + d[2] * z;
    }

    /** Lerp：p0 + alpha * (p1 - p0)（float 域）。 */
    public static float lerp(final float alpha, final float p0, final float p1) {
        return p0 + alpha * (p1 - p0);
    }

    /** Fade：t³(t(6t-15)+10)（float 域）。 */
    public static float fade(final float t) {
        return t * t * t * (t * (t * 6.0f - 15.0f) + 10.0f);
    }

    /** SampleCell：经典 8 角三线性插值（x/y/z 为 cell 内小数）。 */
    public float sampleCell(final float x, final float y, final float z, final int cellX, final int cellY, final int cellZ) {
        final int a = this.p(cellX) + cellY;
        final int b = this.p(cellX + 1) + cellY;
        final int aa = this.p(a) + cellZ;
        final int ab = this.p(a + 1) + cellZ;
        final int ba = this.p(b) + cellZ;
        final int bb = this.p(b + 1) + cellZ;
        final float u = fade(x);
        final float v = fade(y);
        final float w = fade(z);
        final float x1 = lerp(u, gradient(this.p(aa), x, y, z), gradient(this.p(ba), x - 1.0f, y, z));
        final float x2 = lerp(u, gradient(this.p(ab), x, y - 1.0f, z), gradient(this.p(bb), x - 1.0f, y - 1.0f, z));
        final float x3 = lerp(u, gradient(this.p(aa + 1), x, y, z - 1.0f), gradient(this.p(ba + 1), x - 1.0f, y, z - 1.0f));
        final float x4 = lerp(u, gradient(this.p(ab + 1), x, y - 1.0f, z - 1.0f), gradient(this.p(bb + 1), x - 1.0f, y - 1.0f, z - 1.0f));
        return lerp(w, lerp(v, x1, x2), lerp(v, x3, x4));
    }

    /**
     * CellAt：一个 cell 在全部高度上的角点分解（西侧/东侧）。along = d0*x'，slope = d1，
     * across = d2*(i&amp;1 ? z-1 : z)——NoiseColumn 的 Sum 按 along+slope*h+across 重组（加法顺序与
     * SampleCell 逐位一致）。
     */
    public Cell cellAt(final float x, final float z, final int cellX, final int cellY, final int cellZ) {
        final int a = this.p(cellX) + cellY;
        final int b = this.p(cellX + 1) + cellY;
        final int aa = this.p(a) + cellZ;
        final int ab = this.p(a + 1) + cellZ;
        final int ba = this.p(b) + cellZ;
        final int bb = this.p(b + 1) + cellZ;
        final Cell out = new Cell();
        side(out.west, new int[] {this.p(aa), this.p(aa + 1), this.p(ab), this.p(ab + 1)}, x, z);
        side(out.east, new int[] {this.p(ba), this.p(ba + 1), this.p(bb), this.p(bb + 1)}, x - 1.0f, z);
        return out;
    }

    private static void side(final Cell.Side out, final int[] hashes, final float fromSide, final float z) {
        for (int i = 0; i < 4; i++) {
            final float[] d = K_GRADIENTS[hashes[i] & 15];
            out.along[i] = d[0] * fromSide;
            out.slope[i] = d[1];
            out.across[i] = d[2] * ((i & 1) != 0 ? z - 1.0f : z);
        }
    }

    /** SatCast 的便捷转发（测试与调用方共用）。 */
    public static int satCast(final float v) {
        return BedrockWrap.satCast(v);
    }
}
