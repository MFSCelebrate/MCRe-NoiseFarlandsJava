package net.MinecraftTools.terrain.pipeline.w14inf.overworld;

/**
 * 🔧 20w14inf 管线：老版 ImprovedNoise（逐字移植——java.util.Random 播种保证随机流逐位一致）。
 * <p>26.2 的 ImprovedNoise 用 RandomSource 播种（Xoroshiro/Legacy 随机流不同），
 * 且带 MCRe 魔改（exact/BedrockMode 等）——为了逐位还原 20w14inf 的噪声值，用独立纯净版。
 * <p>梯度表/平滑函数/三线性插值与原版数学逐位一致。
 */
public final class ImprovedNoise20w14inf {
    private final byte[] p;
    public final double xo;
    public final double yo;
    public final double zo;

    public ImprovedNoise20w14inf(final java.util.Random random) {
        this.xo = random.nextDouble() * 256.0;
        this.yo = random.nextDouble() * 256.0;
        this.zo = random.nextDouble() * 256.0;
        this.p = new byte[256];

        for (int i = 0; i < 256; i++) {
            this.p[i] = (byte) i;
        }

        for (int i = 0; i < 256; i++) {
            final int j = random.nextInt(256 - i);
            final byte b = this.p[i];
            this.p[i] = this.p[i + j];
            this.p[i + j] = b;
        }
    }

    public double noise(final double x, final double y, final double z, final double yScale, final double yMax) {
        final double dx = x + this.xo;
        final double dy = y + this.yo;
        final double dz = z + this.zo;
        final int floorX = (int) dx;
        final int floorY = (int) dy;
        final int floorZ = (int) dz;
        if (dx < floorX || dy < floorY || dz < floorZ) {
            return 0.0;
        }
        final int x0 = floorX & 255;
        final int y0 = floorY & 255;
        final int z0 = floorZ & 255;
        final double fx = dx - floorX;
        final double fy = dy - floorY;
        final double fz = dz - floorZ;

        final double n000 = gradDot(x0, y0, z0, fx, fy, fz);
        final double n001 = gradDot(x0, y0, z0 + 1, fx, fy, fz - 1.0);
        final double n010 = gradDot(x0, y0 + 1, z0, fx, fy - 1.0, fz);
        final double n011 = gradDot(x0, y0 + 1, z0 + 1, fx, fy - 1.0, fz - 1.0);
        final double n100 = gradDot(x0 + 1, y0, z0, fx - 1.0, fy, fz);
        final double n101 = gradDot(x0 + 1, y0, z0 + 1, fx - 1.0, fy, fz - 1.0);
        final double n110 = gradDot(x0 + 1, y0 + 1, z0, fx - 1.0, fy - 1.0, fz);
        final double n111 = gradDot(x0 + 1, y0 + 1, z0 + 1, fx - 1.0, fy - 1.0, fz - 1.0);

        final double sx = smooth(fx);
        final double sy = smooth(fy);
        final double sz = smooth(fz);

        return lerp3(sx, sy, sz, n000, n001, n010, n011, n100, n101, n110, n111);
    }

    public double noise(final double x, final double y, final double z) {
        return this.noise(x, y, z, 0.0, 0.0);
    }

    private double gradDot(final int x, final int y, final int z, final double dx, final double dy, final double dz) {
        // 🔧 Perlin p[] 三层索引：p 值是有符号 byte（−128..127），每层读后 & 255 转无符号再当索引
        //    p[p[p[X]+Y]+Z]：X/Y/Z 已在调用方 & 255 过，但 p[] 读出的 byte 必须再 mask
        final int a = this.p[x & 255] & 255;                    // 第一层：byte → 无符号
        final int b = this.p[(a + (y & 255)) & 255] & 255;     // 第二层：a + y 可能 > 255 → & 255
        final int hash = this.p[(b + (z & 255)) & 255] & 255;  // 第三层：b + z 可能 > 255 → & 255
        // 原版 ImprovedNoise 的 12 梯度向量（16 索引 = 12 边 × 正负）
        return switch (hash & 15) {
            case 0 -> dx + dy;
            case 1 -> -dx + dy;
            case 2 -> dx - dy;
            case 3 -> -dx - dy;
            case 4 -> dx + dz;
            case 5 -> -dx + dz;
            case 6 -> dx - dz;
            case 7 -> -dx - dz;
            case 8 -> dy + dz;
            case 9 -> -dy + dz;
            case 10 -> dy - dz;
            case 11 -> -dy - dz;
            case 12 -> dx + dy;
            case 13 -> -dx + dy;
            case 14 -> -dy + dz;
            default -> -dy - dz;
        };
    }

    private static double smooth(final double d) {
        return d * d * d * (d * (d * 6.0 - 15.0) + 10.0);
    }

    private static double lerp(final double delta, final double start, final double end) {
        return start + delta * (end - start);
    }

    private static double lerp3(final double dx, final double dy, final double dz,
                                final double n000, final double n001, final double n010, final double n011,
                                final double n100, final double n101, final double n110, final double n111) {
        return lerp(dz,
            lerp(dy, lerp(dx, n000, n100), lerp(dx, n010, n110)),
            lerp(dy, lerp(dx, n001, n101), lerp(dx, n011, n111)));
    }
}
