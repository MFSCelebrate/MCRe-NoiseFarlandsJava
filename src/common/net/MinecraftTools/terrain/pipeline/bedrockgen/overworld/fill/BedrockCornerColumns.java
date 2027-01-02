package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockLegacyBlendedNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNoiseColumn;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.BedrockReposition;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNormalNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockTerrain;

/**
 * 🔧 Perlite 逐位转译：bedrock/Fill.hpp 的 Corner/CornerColumns/NoiseChunk + BufferNoises/BufferColumn +
 * MakeCornerColumns（Fill.cpp）——chunk 的 4x4 cell 列角点（main 密度 + noodle/vein 噪声）。
 *
 * <p>BufferColumn::At：density &lt; -150 直通（其余通道缺省 1）；noodleRidge 的 y 乘 kRidgeScale=2.6666667f；
 * veininess 的 y 乘 1.5f；veinA/B 的 y 乘 4.0f。MakeCornerColumns：4x4 列 × CornerLevels 角点，
 * 未采样的角点 main = -10.0f；噪声列的 MoveTo 在区块坐标 + cx/cz*4。
 */
public final class BedrockCornerColumns {
    public static final float K_RIDGE_SCALE = 2.6666667f;
    public static final float K_VEIN_SCALE = 4.0f;
    public static final float K_VEININESS_SCALE = 1.5f;

    /** Corner：一个角点的全部通道。 */
    public static final class Corner {
        public float main;
        public float noodle = 1;
        public float noodleThickness = 1;
        public float noodleRidgeA = 1;
        public float noodleRidgeB = 1;
        public float veinToggle = 1;
        public float veinA = 1;
        public float veinB = 1;
    }

    /** CornerColumns：一个 chunk 的 4x4 列（(cz*4+cx)*levels + cy）。 */
    public static final class CornerColumns {
        public final Corner[] corners;
        public final int levels;

        CornerColumns(final int levels) {
            this.levels = levels;
            this.corners = new Corner[16 * levels];
        }

        public Corner column(final int cx, final int cz, final int cy) {
            return this.corners[(cz * 4 + cx) * this.levels + cy];
        }
    }

    /** NoiseChunk：5x5 插值列（本块 + 东/南/东南邻块的首列）。 */
    public static final class NoiseChunk {
        private final CornerColumns[] parts;

        public NoiseChunk(final CornerColumns own, final CornerColumns east, final CornerColumns south, final CornerColumns southEast) {
            this.parts = new CornerColumns[] {own, east, south, southEast};
        }

        /** At(cx, cy, cz)：按 C++ 的列指针语义做偏移——part 索引 (cz/4)*2 + cx/4，列内偏移 ((cz%4)*4 + cx%4)*levels。 */
        public Corner at(final int cx, final int cy, final int cz) {
            final CornerColumns part = this.parts[(cz / 4) * 2 + cx / 4];
            return part.corners[((cz % 4) * 4 + (cx % 4)) * part.levels + cy];
        }
    }

    /** BufferNoises：7 个 Fill 侧噪声（名字/八度照抄）。 */
    public static final class BufferNoises {
        final BedrockNormalNoise noodle;
        final BedrockNormalNoise noodleThickness;
        final BedrockNormalNoise noodleRidgeA;
        final BedrockNormalNoise noodleRidgeB;
        final BedrockNormalNoise veininess;
        final BedrockNormalNoise veinA;
        final BedrockNormalNoise veinB;

        public BufferNoises(final BedrockXoroshiro.BedrockPositionalFactory f) {
            this.noodle = make(f, "noodle", -8);
            this.noodleThickness = make(f, "noodle_thickness", -8);
            this.noodleRidgeA = make(f, "noodle_ridge_a", -7);
            this.noodleRidgeB = make(f, "noodle_ridge_b", -7);
            this.veininess = make(f, "ore_veininess", -8);
            this.veinA = make(f, "ore_vein_a", -7);
            this.veinB = make(f, "ore_vein_b", -7);
        }

        private static BedrockNormalNoise make(final BedrockXoroshiro.BedrockPositionalFactory f, final String name, final int octave) {
            final BedrockXoroshiro r = f.hashOf("minecraft:" + name);
            return new BedrockNormalNoise(r, octave, new double[] {1.0});
        }
    }

    /** BufferColumn：一个 (x, z) 的全部 Fill 侧通道列。 */
    public static final class BufferColumn {
        private final BedrockNoiseColumn noodle;
        private final BedrockNoiseColumn noodleThickness;
        private final BedrockNoiseColumn noodleRidgeA;
        private final BedrockNoiseColumn noodleRidgeB;
        private final BedrockNoiseColumn veininess;
        private final BedrockNoiseColumn veinA;
        private final BedrockNoiseColumn veinB;

        public BufferColumn(final BufferNoises n) {
            this.noodle = new BedrockNoiseColumn(n.noodle);
            this.noodleThickness = new BedrockNoiseColumn(n.noodleThickness);
            this.noodleRidgeA = new BedrockNoiseColumn(n.noodleRidgeA);
            this.noodleRidgeB = new BedrockNoiseColumn(n.noodleRidgeB);
            this.veininess = new BedrockNoiseColumn(n.veininess);
            this.veinA = new BedrockNoiseColumn(n.veinA);
            this.veinB = new BedrockNoiseColumn(n.veinB);
        }

        public void moveTo(final float x, final float z) {
            this.noodle.moveTo(x, z);
            this.noodleThickness.moveTo(x, z);
            this.noodleRidgeA.moveTo(x * K_RIDGE_SCALE, z * K_RIDGE_SCALE);
            this.noodleRidgeB.moveTo(x * K_RIDGE_SCALE, z * K_RIDGE_SCALE);
            this.veininess.moveTo(x * K_VEININESS_SCALE, z * K_VEININESS_SCALE);
            this.veinA.moveTo(x * K_VEIN_SCALE, z * K_VEIN_SCALE);
            this.veinB.moveTo(x * K_VEIN_SCALE, z * K_VEIN_SCALE);
        }

        public Corner at(final float density, final long y) {
            final Corner c = new Corner();
            c.main = density;
            if (density < -150.0f) {
                return c;
            }
            // 🔧 MCRe：偏移缩放——noodle/vein 噪声的 Y 采样坐标 = reposition(方块 Y)（恒等时 = (float) y）
            final float sy = BedrockReposition.blockY(y);
            c.noodle = clampUnit(this.noodle.value(sy));
            c.noodleThickness = clampUnit(this.noodleThickness.value(sy));
            c.noodleRidgeA = clampUnit(this.noodleRidgeA.value(sy * K_RIDGE_SCALE));
            c.noodleRidgeB = clampUnit(this.noodleRidgeB.value(sy * K_RIDGE_SCALE));
            c.veinToggle = clampUnit(this.veininess.value(sy * K_VEININESS_SCALE));
            c.veinA = clampUnit(this.veinA.value(sy * K_VEIN_SCALE));
            c.veinB = clampUnit(this.veinB.value(sy * K_VEIN_SCALE));
            return c;
        }

        private static float clampUnit(final float v) {
            return v < -1.0f ? -1.0f : Math.min(1.0f, v);
        }
    }

    private BedrockCornerColumns() {
    }

    /** MakeCornerColumns：DensityCorners + BufferColumn 组装（thread_local 缓冲在 Java 用局部）。 */
    public static CornerColumns makeCornerColumns(final BedrockTerrain terrain, final BufferNoises noises, final long chunkX, final long chunkZ) {
        final BedrockLegacyBlendedNoise.TerrainBuffers buffers = new BedrockLegacyBlendedNoise.TerrainBuffers();
        final int levels = terrain.cornerLevels();
        final int noiseLevels = terrain.noiseLevels();
        final int minY = terrain.minY();
        final CornerColumns out = new CornerColumns(levels);
        final Corner unsampled = new Corner();
        unsampled.main = -10.0f;
        for (int i = 0; i < out.corners.length; i++) {
            out.corners[i] = unsampled;
        }
        final float[] densities = new float[terrain.densityCornerCount()];
        terrain.densityCorners(chunkX, chunkZ, buffers, densities);
        final BufferColumn noiseColumn = new BufferColumn(noises);
        for (int cz = 0; cz < 4; cz++) {
            for (int cx = 0; cx < 4; cx++) {
                final int columnBase = (cz * 4 + cx) * levels;
                final int source = (cx * BedrockLegacyBlendedNoise.K_GRID_COLUMNS + cz) * noiseLevels;
                // 🔧 MCRe：偏移缩放——列坐标 = reposition(方块坐标)（恒等时 = (float) 原坐标）
                noiseColumn.moveTo(BedrockReposition.blockX(chunkX * 16L + cx * BedrockTerrain.K_CELL_WIDTH),
                        BedrockReposition.blockZ(chunkZ * 16L + cz * BedrockTerrain.K_CELL_WIDTH));
                for (int cy = 0; cy < noiseLevels; cy++) {
                    final long y = minY + (long) cy * BedrockTerrain.K_CELL_HEIGHT;
                    out.corners[columnBase + cy] = noiseColumn.at(densities[source + cy], y);
                }
            }
        }
        return out;
    }
}
