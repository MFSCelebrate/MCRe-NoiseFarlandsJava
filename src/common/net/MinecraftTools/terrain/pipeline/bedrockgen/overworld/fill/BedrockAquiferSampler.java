package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.BedrockReposition;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNormalNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockWrap;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockTerrain;

/**
 * 🔧 Perlite 逐位转译：bedrock/Fill.hpp/cpp 的 AquiferNoises + AquiferSampler（区块含水层）。
 *
 * <p>网格 kCellXZ=16、kCellY=12、kSpan=3；12 点近邻（13 偏移表）、order 打包
 * （(水平²+dy²)*16 + 15-i 的前三小）、Pressure 的分段商 + barrier 噪声、Compute 的
 * floodedness/dryness/spread/lava 判定全部照抄。
 */
public final class BedrockAquiferSampler {
    public static final int K_NO_FLUID = -4096;
    private static final int K_CELL_XZ = 16;
    private static final int K_CELL_Y = 12;
    private static final int K_SPAN = 3;
    private static final int K_DRY_ABOVE_LEVEL = 5;

    /** AquiferNoises：4 噪声 + aquifer 专属 PositionalFactory。 */
    public static final class AquiferNoises {
        final BedrockNormalNoise barrier;
        final BedrockNormalNoise floodedness;
        final BedrockNormalNoise spread;
        final BedrockNormalNoise lava;
        final BedrockXoroshiro.BedrockPositionalFactory factory;

        public AquiferNoises(final BedrockXoroshiro.BedrockPositionalFactory root) {
            this.barrier = make(root, "aquifer_barrier", -3);
            this.floodedness = make(root, "aquifer_fluid_level_floodedness", -7);
            this.spread = make(root, "aquifer_fluid_level_spread", -5);
            this.lava = make(root, "aquifer_lava", -1);
            this.factory = root.hashOf("minecraft:aquifer").forkPositional();
        }

        private static BedrockNormalNoise make(final BedrockXoroshiro.BedrockPositionalFactory f, final String name, final int octave) {
            final BedrockXoroshiro r = f.hashOf("minecraft:" + name);
            return new BedrockNormalNoise(r, octave, new double[] {1.0});
        }
    }

    /** Substance：含水层判定结果。 */
    public static final class Substance {
        public final int level;
        public final boolean lava;
        public final float barrier;

        public Substance(final int level, final boolean lava, final float barrier) {
            this.level = level;
            this.lava = lava;
            this.barrier = barrier;
        }
    }

    private static final class GridPoint {
        final long x;
        final int y;
        final long z;

        GridPoint(final long x, final int y, final long z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    private static final class Status {
        final int level;
        final boolean lava;

        Status(final int level, final boolean lava) {
            this.level = level;
            this.lava = lava;
        }
    }

    private static final int[][] K_OFFSETS = {{-2, -1}, {-1, -1}, {0, -1}, {1, -1}, {-3, 0}, {-2, 0}, {-1, 0}, {0, 0}, {1, 0}, {-2, 1}, {-1, 1}, {0, 1}, {1, 1}};

    private final AquiferNoises noises;
    private final BedrockTerrain terrain;
    private final BedrockSurfaceWindow surface;
    private final long chunkX;
    private final long chunkZ;
    private final List<GridPoint> points = new ArrayList<>();
    private final List<Status> statuses = new ArrayList<>();
    private int dryAbove;
    private int gridMinLevel;
    private int gridLevels;
    private final long[] nearbyKey = {Long.MAX_VALUE, Long.MAX_VALUE, Long.MAX_VALUE};
    private final GridPoint[] nearbyPoints = new GridPoint[12];
    private final int[] nearbySlots = new int[12];
    private final int[] nearbyHeights = new int[12];
    private final int[] nearbyHorizontal = new int[12];
    private long nearbyColumnX = Long.MIN_VALUE;
    private long nearbyColumnZ = Long.MIN_VALUE;

    public BedrockAquiferSampler(final AquiferNoises noises, final BedrockTerrain terrain, final BedrockSurfaceWindow surface, final long chunkX, final long chunkZ) {
        this.noises = noises;
        this.terrain = terrain;
        this.surface = surface;
        this.chunkX = chunkX;
        this.chunkZ = chunkZ;
        final BedrockTerrain.DimensionDefinition def = terrain.definition();
        this.gridMinLevel = floorDiv(def.minY + 1, K_CELL_Y) - 1;
        final int highest = Math.max(def.top() - 72, terrain.seaLevel()) + K_DRY_ABOVE_LEVEL;
        this.gridLevels = floorDiv(highest + 1, K_CELL_Y) + 1 - this.gridMinLevel + 1;
        final int slots = K_SPAN * K_SPAN * this.gridLevels;
        for (int i = 0; i < slots; i++) {
            this.points.add(null);
            this.statuses.add(null);
        }
        int ceiling = terrain.seaLevel();
        for (long qx = chunkX * 4 - 20; qx <= chunkX * 4 + 20; qx++) {
            for (long qz = chunkZ * 4 - 20; qz <= chunkZ * 4 + 20; qz++) {
                ceiling = Math.max(ceiling, surface.at(qx, qz));
            }
        }
        this.dryAbove = ceiling + K_DRY_ABOVE_LEVEL;
    }

    /** DryAbove：此高度以上不受水影响。 */
    public int dryAbove() {
        return this.dryAbove;
    }

    private static int floorDiv(final int a, final int b) {
        final int q = a / b;
        return (a % b != 0 && ((a < 0) != (b < 0))) ? q - 1 : q;
    }

    /** 🔧 宽化：long 版 floorDiv（world 坐标 2^31 域）。 */
    private static long floorDiv(final long a, final int b) {
        final long q = a / b;
        return (a % b != 0 && ((a < 0) != (b < 0))) ? q - 1 : q;
    }

    private int slot(final long gx, final int gy, final long gz) {
        final int ix = (int) (gx - (this.chunkX - 1));
        final int iy = gy - this.gridMinLevel;
        final int iz = (int) (gz - (this.chunkZ - 1));
        return (ix * this.gridLevels + iy) * K_SPAN + iz;
    }

    private GridPoint point(final int slot, final long gx, final int gy, final long gz) {
        GridPoint p = this.points.get(slot);
        if (p == null) {
            final BedrockXoroshiro r = this.noises.factory.at(gx, gy, gz);
            final long x = gx * K_CELL_XZ + r.nextInt(10);
            final int y = gy * K_CELL_Y + r.nextInt(9);
            final long z = gz * K_CELL_XZ + r.nextInt(10);
            p = new GridPoint(x, y, z);
            this.points.set(slot, p);
        }
        return p;
    }

    private Status statusOf(final int slot) {
        Status s = this.statuses.get(slot);
        if (s == null) {
            s = compute(this.points.get(slot));
            this.statuses.set(slot, s);
        }
        return s;
    }

    private Status compute(final GridPoint p) {
        final Status flooded = new Status(this.terrain.seaLevel(), false);
        int minSurface = 32767;
        boolean flagged = false;
        for (final int[] o : K_OFFSETS) {
            final int s = this.surface.at((p.x + K_CELL_XZ * o[0]) >> 2, (p.z + K_CELL_XZ * o[1]) >> 2);
            final boolean center = o[0] == 0 && o[1] == 0;
            if (center && s + 8 < p.y - 12) {
                return flooded;
            }
            if ((center || p.y + 4 > s) && s + 8 < this.terrain.seaLevel()) {
                if (s < p.y + 4) {
                    return flooded;
                }
                flagged |= center;
            }
            minSurface = Math.min(minSurface, s);
        }
        // 🔧 MCRe：偏移缩放（WorldReposition）——erosion/depth 用方块坐标（quart = reposition(block)/4）；depth 通道走梯度开关
        final float[] eo = this.terrain.erosionAndOffsetBlock(p.x, p.z);
        if (eo[0] < -0.225f && BedrockReposition.gradientY(p.y) * -0.0078125f + 1.0f + eo[1] + BedrockTerrain.K_GLOBAL_OFFSET > 0.9f) {
            return new Status(K_NO_FLUID, false);
        }
        float dryness = 1.0f;
        if (flagged) {
            final float span = (float) (minSurface + 8 - p.y) * 0.015625f;
            dryness = span < 0.0f ? -0.0f : span <= 1.0f ? -((1.0f - span) + -1.0f) : 1.0f;
        }
        final float floodedness = clampUnit(this.noises.floodedness.value(
                BedrockReposition.blockX(p.x), BedrockReposition.blockY(p.y) * 0.67f, BedrockReposition.blockZ(p.z)));
        if (floodedness > dryness * 1.1f + -0.3f) {
            return flooded;
        }
        if (floodedness < dryness * 1.2f + -0.8f) {
            return new Status(K_NO_FLUID, false);
        }
        final long sx = floorDiv(p.x, 16);
        final int sy = floorDiv(p.y, 40);
        final long sz = floorDiv(p.z, 16);
        // 🔧 MCRe：spread/lava 的上下文坐标与主线 Aquifer 一致（SinglePointContext 的 cell 坐标）→ 直接变换 cell 坐标
        final float spread = this.noises.spread.value(BedrockReposition.blockX(sx), BedrockReposition.blockY(sy) / 1.4f, BedrockReposition.blockZ(sz));
        final float scaled = (spread * 10.0f) / 3.0f;
        final int level = BedrockWrap.satCast((float) Math.floor(scaled)) * 3 + sy * 40 + 20;
        final boolean lava = level < -9 && Math.abs(this.noises.lava.value(
                BedrockReposition.blockX(floorDiv(p.x, 64)), BedrockReposition.blockY(floorDiv(p.y, 40)), BedrockReposition.blockZ(floorDiv(p.z, 64)))) > 0.3f;
        return new Status(Math.min(level, minSurface), lava);
    }

    /** Pressure：两状态间的屏障压强（分段商 + barrier 噪声缓存经 noiseHolder）。 */
    private float pressure(final long x, final int y, final long z, final Status a, final Status b, final float[] noiseHolder) {
        if (a.level > y && b.level > y && a.lava != b.lava) {
            return 1.0f;
        }
        if (a.level == b.level) {
            return 0.0f;
        }
        final float midpoint = (float) (a.level + b.level) * 0.5f;
        final float offset = ((float) y + 0.5f) - midpoint;
        final float quotient = (float) Math.abs(a.level - b.level) * 0.5f - Math.abs(offset);
        float scaled;
        if (offset > 0.0f) {
            scaled = quotient / (quotient > 0.0f ? 1.5f : 2.5f);
        } else {
            final float shifted = quotient + 3.0f;
            scaled = shifted / (shifted > 0.0f ? 3.0f : 10.0f);
        }
        if (Math.abs(scaled) > 2.0f) {
            return scaled;
        }
        if (Float.isNaN(noiseHolder[0])) {
            noiseHolder[0] = this.noises.barrier.value(BedrockReposition.blockX(x), BedrockReposition.blockY(y) * 0.5f, BedrockReposition.blockZ(z));
        }
        return scaled + noiseHolder[0];
    }

    /** At：单方块的含水层判定（12 点近邻 + 前三小 order）。 */
    public Substance at(final long x, final int y, final long z) {
        // 🔧 MCRe：熔岩面世界 Y 走 inverseY（对应主线 createFluidPicker 的 lavaLevelY；未开启时原值 -54/-55）
        if (y <= BedrockReposition.level(-55)) {
            return new Substance(BedrockReposition.level(-54), true, 0.0f);
        }
        if (y >= this.dryAbove) {
            return new Substance(K_NO_FLUID, false, 0.0f);
        }
        final long gridX = floorDiv(x - 5, K_CELL_XZ);
        final int gridY = floorDiv(y + 1, K_CELL_Y);
        final long gridZ = floorDiv(z - 5, K_CELL_XZ);
        if (this.nearbyKey[0] != gridX || this.nearbyKey[1] != gridY || this.nearbyKey[2] != gridZ) {
            int index = 0;
            for (int sx = 0; sx < 2; sx++) {
                for (int sy = -1; sy <= 1; sy++) {
                    for (int sz = 0; sz < 2; sz++) {
                        final long gx = gridX + sx;
                        final int gy = gridY + sy;
                        final long gz = gridZ + sz;
                        final int slot = slot(gx, gy, gz);
                        this.nearbyPoints[index] = point(slot, gx, gy, gz);
                        this.nearbySlots[index] = slot;
                        this.nearbyHeights[index] = this.nearbyPoints[index].y;
                        index++;
                    }
                }
            }
            this.nearbyKey[0] = gridX;
            this.nearbyKey[1] = gridY;
            this.nearbyKey[2] = gridZ;
            this.nearbyColumnX = Integer.MIN_VALUE;
        }
        if (this.nearbyColumnX != x || this.nearbyColumnZ != z) {
            for (int i = 0; i < 12; i++) {
                final int dx = (int) (this.nearbyPoints[i].x - x);
                final int dz = (int) (this.nearbyPoints[i].z - z);
                this.nearbyHorizontal[i] = dx * dx + dz * dz;
            }
            this.nearbyColumnX = x;
            this.nearbyColumnZ = z;
        }
        final int[] order = new int[12];
        for (int i = 0; i < 12; i++) {
            final int dy = this.nearbyHeights[i] - y;
            order[i] = (this.nearbyHorizontal[i] + dy * dy) * 16 + 15 - i;
        }
        int o1 = Integer.MAX_VALUE;
        int o2 = Integer.MAX_VALUE;
        int o3 = Integer.MAX_VALUE;
        for (final int o : order) {
            final int after1 = Math.max(o1, o);
            final int after2 = Math.max(o2, after1);
            o1 = Math.min(o1, o);
            o2 = Math.min(o2, after1);
            o3 = Math.min(o3, after2);
        }
        final int d1i = o1 >> 4;
        final int d2i = o2 >> 4;
        final int d3i = o3 >> 4;
        final float nearSimilarity = similarity(d1i, d2i);
        final Status first = statusOf(this.nearbySlots[15 - (o1 & 15)]);
        if (nearSimilarity <= -1.0f) {
            return new Substance(first.level, first.lava, 0.0f);
        }
        final Status second = statusOf(this.nearbySlots[15 - (o2 & 15)]);
        final Status third = statusOf(this.nearbySlots[15 - (o3 & 15)]);
        final float[] noiseHolder = {Float.NaN};
        final float p12 = pressure(x, y, z, first, second, noiseHolder);
        final float p13 = pressure(x, y, z, first, third, noiseHolder);
        final float p23 = pressure(x, y, z, second, third, noiseHolder);
        final float w13 = Math.max(similarity(d3i, d1i), 0.0f);
        final float w23 = Math.max(similarity(d3i, d2i), 0.0f);
        final float strongest = Math.max(p12, Math.max(w13 * p13, w23 * p23));
        final float nearW = Math.max(nearSimilarity, 0.0f);
        return new Substance(first.level, first.lava, Math.max((nearW + nearW) * strongest, 0.0f));
    }

    /** Similarity(int32,int32)：距离差的线性相似度（照抄）。 */
    private static float similarity(final int a, final int b) {
        return Math.abs(a - b) * -0.04f + 1.0f;
    }

    private static float clampUnit(final float v) {
        return v < -1.0f ? -1.0f : Math.min(1.0f, v);
    }
}
