package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;

/**
 * 🔧 Perlite 逐位转译：bedrock/Surface.cpp 的 GenerateBands（恶地黏土带，192 格，MT19937 驱动）。
 *
 * <p>流程照抄：fill 16 → 随机 1 号带位（gap=NextInt(5) 步进）→ stripe(4,0)/stripe(12,1)/stripe(14,0)
 * → limit=NextInt(7) 的 0/8 号散布循环（position += NextInt(16) + 4）。
 */
public final class BedrockSurfaceBands {
    private BedrockSurfaceBands() {
    }

    /** stripe：color 色带（NextInt(10)+5+1 次尝试，每次长度 NextInt(3)+extra，起点 NextInt(192)）。 */
    private static void stripe(final BedrockMersenneTwister random, final byte[] bands, final int color, final int extra) {
        final int count = random.nextInt(10);
        final int total = Math.max(count + 5, 0) + 1;
        for (int n = 0; n < total; n++) {
            final int length = random.nextInt(3) + extra;
            final int start = random.nextInt(192);
            if (length < 0) {
                continue;
            }
            final int last = Math.min(length, 191 - start);
            for (int o = 0; o <= last; o++) {
                bands[start + o] = (byte) color;
            }
        }
    }

    public static byte[] generateBands(final int seed) {
        final BedrockMersenneTwister random = new BedrockMersenneTwister(seed);
        final byte[] bands = new byte[192];
        java.util.Arrays.fill(bands, (byte) 16);
        int index = 0;
        for (; ; ) {
            final int gap = random.nextInt(5);
            final int position = gap + index + 1;
            if (position >= 192) {
                break;
            }
            bands[position] = 1;
            index = gap + index + 2;
            if (position == 191) {
                break;
            }
        }
        stripe(random, bands, 4, 0);
        stripe(random, bands, 12, 1);
        stripe(random, bands, 14, 0);
        final int limit = random.nextInt(7);
        int position = 0;
        int iteration = 0;
        for (; ; ) {
            bands[position] = 0;
            if (position >= 2) {
                if (random.nextBoolean()) {
                    bands[position - 1] = 8;
                }
                if (position < 191 && random.nextBoolean()) {
                    bands[position + 1] = 8;
                }
            } else if (random.nextBoolean()) {
                bands[position + 1] = 8;
            }
            final int step = random.nextInt(16);
            if (limit + 8 <= iteration) {
                break;
            }
            iteration++;
            position += step + 4;
            if (position >= 192) {
                break;
            }
        }
        return bands;
    }
}
