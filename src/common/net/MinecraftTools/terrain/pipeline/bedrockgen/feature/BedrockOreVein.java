package net.MinecraftTools.terrain.pipeline.bedrockgen.feature;

import net.MinecraftTools.terrain.pipeline.bedrockgen.random.BedrockMersenneTwister;

/**
 * 🔧 Perlite 逐位转译：levelgen/OreVein.cpp（矿脉球体链）。
 *
 * <p>逐位照抄：TableSine 的 65536 表（sin(i * (2pi/65536)) double 算后降 float；索引 (uint16)(int)angle
 * 回绕）；构造的 angle=NextFloat*pi*angleScale、spread=size*0.125f、dx/dz 用 quarterTurn 偏移的
 * TableSine、x0/x1 与 y0/y1 的 (NextInt(3)-2) 偏移、step=1.0f/size、每球 thickness 与半径公式；
 * ForEach 的三层循环与 a*a+b*b+c*c < squared 判定（a=x+0.5f-cx 等）。
 */
public final class BedrockOreVein {
    public static final int K_MAX_SIZE = 64;

    private static final float K_PI = 3.1415927410125732f;
    private static final float K_ANGLE_SCALE = 10430.3779296875f;
    private static final float K_QUARTER_TURN = 16384.0f;

    private static final float[] SINE_TABLE = new float[65536];

    static {
        for (int i = 0; i < SINE_TABLE.length; i++) {
            SINE_TABLE[i] = (float) StrictMath.sin(i * (6.28318530717958647692 / 65536.0));
        }
    }

    private static float tableSine(final float angle) {
        return SINE_TABLE[(int) angle & 0xFFFF];
    }

    private final float[] sphereX = new float[K_MAX_SIZE];
    private final float[] sphereY = new float[K_MAX_SIZE];
    private final float[] sphereZ = new float[K_MAX_SIZE];
    private final float[] sphereRadius = new float[K_MAX_SIZE];
    private final int size;

    public BedrockOreVein(final BedrockMersenneTwister random, final int x, final int y, final int z, final int veinSize) {
        this.size = veinSize;
        final float angle = random.nextFloat() * K_PI * K_ANGLE_SCALE;
        final float spread = (float) veinSize * 0.125f;
        final float dx = tableSine(angle) * spread;
        final float dz = tableSine(angle + K_QUARTER_TURN) * spread;
        final float x0 = (dx + 8.0f) + x;
        final float x1 = (8.0f - dx) + x;
        final float z0 = (dz + 8.0f) + z;
        final float z1 = (8.0f - dz) + z;
        final float y0 = (random.nextInt(3) - 2) + y;
        final float y1 = (random.nextInt(3) - 2) + y;
        final float step = 1.0f / veinSize;
        for (int i = 0; i < veinSize; ++i) {
            final float thickness = tableSine((i * (step * K_PI)) * K_ANGLE_SCALE) + 1.0f;
            this.sphereX[i] = x0 + ((x1 - x0) * i) * step;
            this.sphereY[i] = y0 + ((y1 - y0) * i) * step;
            this.sphereZ[i] = z0 + ((z1 - z0) * i) * step;
            this.sphereRadius[i] = (thickness * (random.nextFloat() * veinSize * 0.0625f) + 1.0f) * 0.5f;
        }
    }

    /** 访问回调：与 C++ 模板 ForEach(visit) 的调用顺序一致（球 → x → y → z）。 */
    public interface Visit {
        void at(int x, int y, int z);
    }

    /** ForEach：按球、x、y、z 顺序遍历球内方块（a*a+b*b+c*c < squared）。 */
    public void forEach(final Visit visit) {
        for (int i = 0; i < this.size; ++i) {
            final float cx = this.sphereX[i];
            final float cy = this.sphereY[i];
            final float cz = this.sphereZ[i];
            final float radius = this.sphereRadius[i];
            final float squared = radius * radius;
            for (int x = (int) Math.floor(cx - radius); x <= cx + radius; ++x) {
                final float a = (float) x + 0.5f - cx;
                for (int y = (int) Math.floor(cy - radius); y <= cy + radius; ++y) {
                    final float b = (float) y + 0.5f - cy;
                    for (int z = (int) Math.floor(cz - radius); z <= cz + radius; ++z) {
                        final float c = (float) z + 0.5f - cz;
                        if (a * a + b * b + c * c < squared) {
                            visit.at(x, y, z);
                        }
                    }
                }
            }
        }
    }
}
