package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.BedrockReposition;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockTerrain;

/**
 * 🔧 Perlite 逐位转译：bedrock/Fill.hpp/cpp 的 TerrainFill（密度→方块的主填充）。
 *
 * <p>Classify 的 cell 分类（Air/Solid/Mixed 的阈值：main.high < -0.01 → Air；
 * main.low <= 0.01 → Mixed；noodle/vein 的缺席判定）+ Squeeze（clamp(density*0.005,-1,1) 的
 * t³/-24 + t*0.5）+ Lane 三线性插值（惰性通道）+ DefaultBlock（深板岩/石头按深度概率）+
 * VeinBlock（铜/铁矿脉的 edge/strength/richness/gap 判定）+ Run 主循环（kinds 分类 →
 * Solid 直填 / Mixed 插值 + noodle 挖洞 + 含水层流体）——全部照抄。
 */
public final class BedrockTerrainFill {
    private record Vein(int minY, int maxY, int ore, int raw, int filler) {
    }

    private static final float K_RIDGE_SCALE = BedrockCornerColumns.K_RIDGE_SCALE;
    private static final float K_VEIN_SCALE = BedrockCornerColumns.K_VEIN_SCALE;
    private static final float K_VEININESS_SCALE = BedrockCornerColumns.K_VEININESS_SCALE;

    private final BedrockGenBlocksHolder blocks = new BedrockGenBlocksHolder();
    private final Vein copper = new Vein(0, 50, BedrockGenBlocks.COPPER_ORE, BedrockGenBlocks.RAW_COPPER, BedrockGenBlocks.GRANITE);
    private final Vein iron = new Vein(-60, -8, BedrockGenBlocks.DEEPSLATE_IRON_ORE, BedrockGenBlocks.RAW_IRON, BedrockGenBlocks.TUFF);
    private final BedrockXoroshiro.BedrockPositionalFactory depth;
    private final BedrockXoroshiro.BedrockPositionalFactory ore;
    private final BedrockNormalNoiseHolder oreGapHolder;

    public BedrockTerrainFill(final BedrockXoroshiro.BedrockPositionalFactory root) {
        this.depth = root.hashOf("minecraft:depth_based_layer").forkPositional();
        this.ore = root.hashOf("minecraft:ore").forkPositional();
        this.oreGapHolder = new BedrockNormalNoiseHolder(root.hashOf("minecraft:ore_gap"), -5);
    }

    /** GenBlocks 的常量持有（占位结构，与 Perlite 的引用语义对齐）。 */
    private static final class BedrockGenBlocksHolder {
    }

    /** NormalNoise 持有（oreGap 单八度）。 */
    private static final class BedrockNormalNoiseHolder {
        private final net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNormalNoise noise;

        BedrockNormalNoiseHolder(final BedrockXoroshiro random, final int octave) {
            this.noise = new net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNormalNoise(random, octave, new double[] {1.0});
        }
    }

    private int defaultBlock(final long x, final int y, final long z) {
        if (y < 0) {
            return BedrockGenBlocks.DEEPSLATE;
        }
        if (y > 8) {
            return BedrockGenBlocks.STONE;
        }
        final float h = (float) y * 0.125f;
        final float chance = h > 1.0f ? 0.0f : 1.0f - h;
        final BedrockXoroshiro r = this.depth.at(x, y, z);
        return chance > r.nextFloat() ? BedrockGenBlocks.DEEPSLATE : BedrockGenBlocks.STONE;
    }

    /** NotLessOrEqual：partial_cmp 语义（NaN 通过）。 */
    private static boolean notLessOrEqual(final float a, final float b) {
        return !(a <= b);
    }

    private static boolean notLess(final float a, final float b) {
        return !(a < b);
    }

    private static boolean notGreater(final float a, final float b) {
        return !(a > b);
    }

    private int veinBlock(final float veininess, final float raIn, final float rbIn, final long x, final int y, final long z, final int fallback) {
        final Vein vein = veininess > 0.0f ? this.copper : this.iron;
        final float above = (float) y - (float) vein.minY;
        if (notLessOrEqual(0.0f, above)) {
            return fallback;
        }
        final float below = (float) vein.maxY - (float) y;
        if (notLessOrEqual(0.0f, below)) {
            return fallback;
        }
        final float edgeDistance = Math.min(above, below) / 20.0f;
        final float edge = 0.0f <= edgeDistance ? (edgeDistance <= 1.0f ? edgeDistance * 0.2f + -0.2f : 0.0f) : -0.2f;
        final float strength = Math.abs(veininess);
        if (notLessOrEqual(0.4f, edge + strength)) {
            return fallback;
        }
        final BedrockXoroshiro r = this.ore.at(x, y, z);
        if (notLessOrEqual(r.nextFloat(), 0.7f)) {
            return fallback;
        }
        final float ridge = Math.max(Math.abs(raIn) + -0.08f, Math.abs(rbIn) + -0.08f);
        if (notLess(ridge, 0.0f)) {
            return fallback;
        }
        final float progress = (strength - 0.4f) / 0.20000002f;
        final float richness = 0.0f <= progress ? (progress <= 1.0f ? progress * 0.20000002f + 0.1f : 0.3f) : 0.1f;
        // 🔧 MCRe：偏移缩放——ore_gap 噪声采样坐标走 WorldReposition（恒等时 = 原 (float) 坐标）
        final float gap = this.oreGapHolder.noise.value(BedrockReposition.blockX(x), BedrockReposition.blockY(y), BedrockReposition.blockZ(z));
        if (r.nextFloat() < richness && -1.0f <= gap && Math.min(gap, 1.0f) > -0.3f) {
            return r.nextFloat() < 0.02f ? vein.raw : vein.ore;
        }
        return vein.filler;
    }

    private enum CellKind {
        Air, Solid, Mixed
    }

    private static final class Range {
        float low = Float.POSITIVE_INFINITY;
        float high = Float.NEGATIVE_INFINITY;

        void add(final float v) {
            this.low = Math.min(this.low, v);
            this.high = Math.max(this.high, v);
        }

        boolean clearOfZero(final float d) {
            return this.low > d || this.high < -d;
        }
    }

    private static CellKind classify(final BedrockCornerColumns.NoiseChunk noise, final int cx, final int cy, final int cz, final int yLow) {
        final Range main = new Range();
        final Range noodle = new Range();
        final Range ra = new Range();
        final Range rb = new Range();
        final Range va = new Range();
        final Range vb = new Range();
        float veinStrength = 0.0f;
        for (int a = 0; a < 2; a++) {
            for (int b = 0; b < 2; b++) {
                for (int c = 0; c < 2; c++) {
                    final BedrockCornerColumns.Corner k = noise.at(cx + a, cy + b, cz + c);
                    main.add(k.main);
                    noodle.add(k.noodle);
                    ra.add(k.noodleRidgeA);
                    rb.add(k.noodleRidgeB);
                    veinStrength = Math.max(veinStrength, Math.abs(k.veinToggle));
                    va.add(k.veinA);
                    vb.add(k.veinB);
                }
            }
        }
        if (main.high < -0.01f) {
            return CellKind.Air;
        }
        if (notGreater(main.low, 0.01f)) {
            return CellKind.Mixed;
        }
        final boolean noodleAbsent = noodle.high < -0.01f || ra.clearOfZero(0.07f) || rb.clearOfZero(0.07f);
        if (!noodleAbsent) {
            return CellKind.Mixed;
        }
        final int yHigh = yLow + BedrockTerrain.K_CELL_HEIGHT - 1;
        final boolean veinAbsent = veinStrength < 0.39f || va.clearOfZero(0.085f) || vb.clearOfZero(0.085f);
        if (yHigh >= -60 && yLow <= 50 && !veinAbsent) {
            return CellKind.Mixed;
        }
        return CellKind.Solid;
    }

    /** Squeeze：clamp(density*0.005, -1, 1) 的 t³/-24 + t*0.5。 */
    private static float squeeze(final float density) {
        final float t = Math.max(-1.0f, Math.min(1.0f, density * 0.005f));
        return t * t * t / -24.0f + t * 0.5f;
    }

    private static final class Lane {
        final float low;
        final float high;

        Lane(final float low, final float high) {
            this.low = low;
            this.high = high;
        }

        float at(final float fy) {
            return this.low + fy * (this.high - this.low);
        }
    }

    private interface Field {
        float get(BedrockCornerColumns.Corner c);
    }

    private static final Field MAIN = c -> c.main;
    private static final Field NOODLE = c -> c.noodle;
    private static final Field NOODLE_THICKNESS = c -> c.noodleThickness;
    private static final Field NOODLE_RIDGE_A = c -> c.noodleRidgeA;
    private static final Field NOODLE_RIDGE_B = c -> c.noodleRidgeB;
    private static final Field VEIN_TOGGLE = c -> c.veinToggle;
    private static final Field VEIN_A = c -> c.veinA;
    private static final Field VEIN_B = c -> c.veinB;

    /** Run：从噪声填充区块（全 air 起步的 ProtoChunk）。 */
    public void run(final BedrockTerrain terrain, final BedrockCornerColumns.NoiseChunk noise, final BedrockAquiferSampler aquifer, final BedrockProtoChunk chunk) {
        final int minY = terrain.minY();
        final int noiseCells = terrain.noiseLevels() - 1;
        final CellKind[] kinds = new CellKind[16 * noiseCells];
        for (int index = 0; index < 16; index++) {
            for (int cy = 0; cy < noiseCells; cy++) {
                kinds[index * noiseCells + cy] = classify(noise, index % 4, cy, index / 4, minY + cy * BedrockTerrain.K_CELL_HEIGHT);
            }
        }
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                final int cx = lx / BedrockTerrain.K_CELL_WIDTH;
                final int cz = lz / BedrockTerrain.K_CELL_WIDTH;
                final float fx = (float) (lx % BedrockTerrain.K_CELL_WIDTH) * 0.25f;
                final float fz = (float) (lz % BedrockTerrain.K_CELL_WIDTH) * 0.25f;
                final long x = chunk.minX() + lx;
                final long z = chunk.minZ() + lz;
                for (int cy = 0; cy < noiseCells; cy++) {
                    final int yLow = minY + cy * BedrockTerrain.K_CELL_HEIGHT;
                    final CellKind kind = kinds[(cz * 4 + cx) * noiseCells + cy];
                    if (kind == CellKind.Air && yLow >= aquifer.dryAbove()) {
                        continue;
                    }
                    if (kind == CellKind.Solid) {
                        for (int ly = 0; ly < BedrockTerrain.K_CELL_HEIGHT; ly++) {
                            put(chunk, lx, yLow + ly, lz, defaultBlock(x, yLow + ly, z), minY, BedrockGenBlocks.AIR);
                        }
                        continue;
                    }
                    final BedrockCornerColumns.Corner[][][] corners = new BedrockCornerColumns.Corner[2][2][2];
                    for (int a = 0; a < 2; a++) {
                        for (int b = 0; b < 2; b++) {
                            for (int d = 0; d < 2; d++) {
                                corners[a][b][d] = noise.at(cx + a, cy + b, cz + d);
                            }
                        }
                    }
                    final Lane mainLane = lane(corners, MAIN, fx, fz);
                    final Lane[] toggleL = new Lane[1];
                    final Lane[] thicknessL = new Lane[1];
                    final Lane[] ridgeAL = new Lane[1];
                    final Lane[] ridgeBL = new Lane[1];
                    final Lane[] veinToggleL = new Lane[1];
                    final Lane[] veinAL = new Lane[1];
                    final Lane[] veinBL = new Lane[1];
                    for (int ly = 0; ly < BedrockTerrain.K_CELL_HEIGHT; ly++) {
                        final int y = yLow + ly;
                        final float fy = (float) ly * 0.125f;
                        float value = squeeze(mainLane.at(fy));
                        if (y >= minY + 4 && value > 0.0f) {
                            final float toggle = lazy(toggleL, corners, NOODLE, fx, fz).at(fy);
                            if (notGreater(0.0f, toggle)) {
                                final float thickness = (lazy(thicknessL, corners, NOODLE_THICKNESS, fx, fz).at(fy) + 1.0f) * 0.5f;
                                final float width = thickness < 0.0f ? 0.05f : thickness > 1.0f ? 0.1f : thickness * 0.05f + 0.05f;
                                final float ra = Math.abs(lazy(ridgeAL, corners, NOODLE_RIDGE_A, fx, fz).at(fy) * 1.5f) - width;
                                final float rb = Math.abs(lazy(ridgeBL, corners, NOODLE_RIDGE_B, fx, fz).at(fy) * 1.5f) - width;
                                value = Math.min(value, rb > ra ? rb : ra);
                            }
                        }
                        boolean solid = value > 0.0f;
                        BedrockAquiferSampler.Substance substance = null;
                        if (!solid) {
                            final BedrockAquiferSampler.Substance found = aquifer.at(x, y, z);
                            solid = value + found.barrier > 0.0f;
                            substance = found;
                        }
                        if (solid) {
                            final int fallback = defaultBlock(x, y, z);
                            int block = fallback;
                            if (y >= -60 && y <= 50) {
                                final float veininess = lazy(veinToggleL, corners, VEIN_TOGGLE, fx, fz).at(fy);
                                block = veinBlock(veininess, lazy(veinAL, corners, VEIN_A, fx, fz).at(fy), lazy(veinBL, corners, VEIN_B, fx, fz).at(fy), x, y, z, fallback);
                            }
                            put(chunk, lx, y, lz, block, minY, BedrockGenBlocks.AIR);
                        } else if (substance != null && y < substance.level) {
                            put(chunk, lx, y, lz, substance.lava ? BedrockGenBlocks.LAVA : BedrockGenBlocks.WATER, minY, BedrockGenBlocks.AIR);
                        }
                    }
                }
            }
        }
    }

    private static void put(final BedrockProtoChunk chunk, final int lx, final int y, final int lz, final int block, final int minY, final int air) {
        final int column = (lz << 4) | lx;
        chunk.blocks[(y - minY) * 256 + column] = block;
        if (block != air) {
            chunk.tops[column] = Math.max(chunk.tops[column], y + 1);
        }
    }

    private static Lane lane(final BedrockCornerColumns.Corner[][][] c, final Field field, final float fx, final float fz) {
        final float v00 = alongZ(c, field, 0, 0, fz);
        final float v01 = alongZ(c, field, 0, 1, fz);
        final float v10 = alongZ(c, field, 1, 0, fz);
        final float v11 = alongZ(c, field, 1, 1, fz);
        return new Lane(v00 + fx * (v10 - v00), v01 + fx * (v11 - v01));
    }

    private static float alongZ(final BedrockCornerColumns.Corner[][][] c, final Field field, final int a, final int b, final float fz) {
        final float nearV = field.get(c[a][b][0]);
        final float farV = field.get(c[a][b][1]);
        return nearV + fz * (farV - nearV);
    }

    private static Lane lazy(final Lane[] slot, final BedrockCornerColumns.Corner[][][] c, final Field field, final float fx, final float fz) {
        if (slot[0] == null) {
            slot[0] = lane(c, field, fx, fz);
        }
        return slot[0];
    }
}
