package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.BedrockReposition;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockWrap;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockImprovedNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockLegacyBlendedNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNormalNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNoiseColumn;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;

/**
 * 🔧 Perlite 逐位转译：bedrock/Terrain.hpp/cpp——主世界 noise router（单精度 4x8x4 cell 网格）。
 *
 * <p>常量（照抄）：kSeaLevel=63、kGlobalOffset=-0.50375f、kMinCellY=-8、kCaveBoost=128、
 * kDepthPerBlock=-0.0078125f、kSlideTopFloor=-10、kSlideTopOffset=10、kSlideBottomOffset=-15、
 * kSlideBottomTarget=15、kElevationMax=8。
 *
 * <p>七气候/形状噪声（temperature/vegetation/continentalness/erosion/ridge/offset/jagged）+
 * 16 个洞穴噪声 + LegacyBlendedNoise + 三条样条；DensityCorners 是 chunk 的 4x4 列 × 角点密度主循环。
 */
public final class BedrockTerrain {
    public static final int K_SEA_LEVEL = 63;
    public static final float K_GLOBAL_OFFSET = -0.50375f;
    public static final int K_SURFACE_NOT_FOUND = 0x7fff;
    public static final int K_CELL_HEIGHT = 8;
    public static final int K_CELL_WIDTH = 4;

    /** DimensionDefinition：minY/height（Bedrock 默认 -64/384）。 */
    public static final class DimensionDefinition {
        public final int minY = -64;
        public final int height = 384;

        public int top() {
            return this.minY + this.height;
        }
    }

    /** ClimateColumn：六通道气候（float 域）+ 量化点（int64×6，×10000）。 */
    public static final class ClimateColumn {
        public final float temperature;
        public final float humidity;
        public final float continents;
        public final float erosion;
        public final float weirdness;
        public final float offset;

        public ClimateColumn(final float temperature, final float humidity, final float continents, final float erosion, final float weirdness, final float offset) {
            this.temperature = temperature;
            this.humidity = humidity;
            this.continents = continents;
            this.erosion = erosion;
            this.weirdness = weirdness;
            this.offset = offset;
        }

        /** Point：六通道 × 10000 后饱和转 int64（SatCast&lt;int64_t&gt;）。 */
        public long[] point(final int y) {
            // 🔧 MCRe：depth 通道 = Y 海拔梯度（对应主线 YClampedGradient，受 enabledYClampedGradientOffset 开关控制）
            final float depth = BedrockReposition.gradientY(y) * K_DEPTH_PER_BLOCK + 1.0f + this.offset;
            final float[] v = {this.temperature, this.humidity, this.continents, this.erosion, depth, this.weirdness};
            final long[] p = new long[6];
            for (int i = 0; i < 6; i++) {
                p[i] = BedrockWrap.satCastLong((double) v[i] * 10000.0);
            }
            return p;
        }
    }

    /** CaveNoises：16 个洞穴噪声（名字/firstOctave/振幅照抄 Perlite）。 */
    public static final class CaveNoises {
        final BedrockNormalNoise pillar;
        final BedrockNormalNoise pillarRareness;
        final BedrockNormalNoise pillarThickness;
        final BedrockNormalNoise spaghetti2d;
        final BedrockNormalNoise spaghetti2dElevation;
        final BedrockNormalNoise spaghetti2dModulator;
        final BedrockNormalNoise spaghetti2dThickness;
        final BedrockNormalNoise spaghetti3d1;
        final BedrockNormalNoise spaghetti3d2;
        final BedrockNormalNoise spaghetti3dRarity;
        final BedrockNormalNoise spaghetti3dThickness;
        final BedrockNormalNoise spaghettiRoughness;
        final BedrockNormalNoise spaghettiRoughnessModulator;
        final BedrockNormalNoise caveEntrance;
        final BedrockNormalNoise caveLayer;
        final BedrockNormalNoise caveCheese;

        CaveNoises(final BedrockXoroshiro.BedrockPositionalFactory f) {
            this.pillar = make(f, "pillar", -7, 1.0, 1.0);
            this.pillarRareness = make(f, "pillar_rareness", -8, 1.0);
            this.pillarThickness = make(f, "pillar_thickness", -8, 1.0);
            this.spaghetti2d = make(f, "spaghetti_2d", -7, 1.0);
            this.spaghetti2dElevation = make(f, "spaghetti_2d_elevation", -8, 1.0);
            this.spaghetti2dModulator = make(f, "spaghetti_2d_modulator", -11, 1.0);
            this.spaghetti2dThickness = make(f, "spaghetti_2d_thickness", -11, 1.0);
            this.spaghetti3d1 = make(f, "spaghetti_3d_1", -7, 1.0);
            this.spaghetti3d2 = make(f, "spaghetti_3d_2", -7, 1.0);
            this.spaghetti3dRarity = make(f, "spaghetti_3d_rarity", -11, 1.0);
            this.spaghetti3dThickness = make(f, "spaghetti_3d_thickness", -8, 1.0);
            this.spaghettiRoughness = make(f, "spaghetti_roughness", -5, 1.0);
            this.spaghettiRoughnessModulator = make(f, "spaghetti_roughness_modulator", -8, 1.0);
            this.caveEntrance = make(f, "cave_entrance", -7, 0.4, 0.5, 1.0);
            this.caveLayer = make(f, "cave_layer", -8, 1.0);
            this.caveCheese = make(f, "cave_cheese", -8, 0.5, 1.0, 2.0, 1.0, 2.0, 1.0, 0.0, 2.0, 0.0);
        }
    }

    /** CaveColumn：一个 (x, z) 的洞穴密度（Stretched 按尺度缓存列）。 */
    public static final class CaveColumn {
        private static final class Stretched {
            private final BedrockNoiseColumn column;
            private float x;
            private float z;
            private boolean hasStretch;
            private float stretch;

            Stretched(final BedrockNormalNoise noise) {
                this.column = new BedrockNoiseColumn(noise);
            }

            void moveTo(final float toX, final float toZ) {
                this.x = toX;
                this.z = toZ;
                this.hasStretch = false;
            }

            float value(final float inverse, final float y) {
                if (!this.hasStretch || this.stretch != inverse) {
                    this.column.moveTo(this.x * inverse, this.z * inverse);
                    this.stretch = inverse;
                    this.hasStretch = true;
                }
                return this.column.value(y * inverse);
            }
        }

        private static final float K_MIN_CELL_Y = -8.0f;
        private static final float K_CAVE_BOOST = 128.0f;
        private static final float K_ELEVATION_MAX = 8.0f;

        private final BedrockNoiseColumn pillar;
        private final BedrockNoiseColumn pillarRareness;
        private final BedrockNoiseColumn pillarThickness;
        private final BedrockNoiseColumn spaghetti2dElevation;
        private final BedrockNoiseColumn spaghetti2dModulator;
        private final BedrockNoiseColumn spaghetti2dThickness;
        private final BedrockNoiseColumn spaghetti3dRarity;
        private final BedrockNoiseColumn spaghetti3dThickness;
        private final BedrockNoiseColumn spaghettiRoughness;
        private final BedrockNoiseColumn spaghettiRoughnessModulator;
        private final BedrockNoiseColumn caveEntrance;
        private final BedrockNoiseColumn caveLayer;
        private final BedrockNoiseColumn caveCheese;
        private final Stretched spaghetti2d;
        private final Stretched spaghetti3d1;
        private final Stretched spaghetti3d2;
        private boolean hasElevation;
        private float elevation; // flat tunnels 的高度（每个高度相同）

        CaveColumn(final CaveNoises n) {
            this.pillar = new BedrockNoiseColumn(n.pillar);
            this.pillarRareness = new BedrockNoiseColumn(n.pillarRareness);
            this.pillarThickness = new BedrockNoiseColumn(n.pillarThickness);
            this.spaghetti2dElevation = new BedrockNoiseColumn(n.spaghetti2dElevation);
            this.spaghetti2dModulator = new BedrockNoiseColumn(n.spaghetti2dModulator);
            this.spaghetti2dThickness = new BedrockNoiseColumn(n.spaghetti2dThickness);
            this.spaghetti3dRarity = new BedrockNoiseColumn(n.spaghetti3dRarity);
            this.spaghetti3dThickness = new BedrockNoiseColumn(n.spaghetti3dThickness);
            this.spaghettiRoughness = new BedrockNoiseColumn(n.spaghettiRoughness);
            this.spaghettiRoughnessModulator = new BedrockNoiseColumn(n.spaghettiRoughnessModulator);
            this.caveEntrance = new BedrockNoiseColumn(n.caveEntrance);
            this.caveLayer = new BedrockNoiseColumn(n.caveLayer);
            this.caveCheese = new BedrockNoiseColumn(n.caveCheese);
            this.spaghetti2d = new Stretched(n.spaghetti2d);
            this.spaghetti3d1 = new Stretched(n.spaghetti3d1);
            this.spaghetti3d2 = new Stretched(n.spaghetti3d2);
        }

        public void moveTo(final float x, final float z) {
            this.pillarRareness.moveTo(x, z);
            this.pillarThickness.moveTo(x, z);
            this.spaghetti2dElevation.moveTo(x, z);
            this.spaghetti3dThickness.moveTo(x, z);
            this.spaghettiRoughness.moveTo(x, z);
            this.spaghettiRoughnessModulator.moveTo(x, z);
            this.caveLayer.moveTo(x, z);
            this.caveCheese.moveTo(x, z);
            this.spaghetti2dModulator.moveTo(x + x, z + z);
            this.spaghetti2dThickness.moveTo(x + x, z + z);
            this.spaghetti3dRarity.moveTo(x + x, z + z);
            this.spaghetti2d.moveTo(x, z);
            this.spaghetti3d1.moveTo(x, z);
            this.spaghetti3d2.moveTo(x, z);
            this.caveEntrance.moveTo(x * 0.75f, z * 0.75f);
            this.pillar.moveTo(x * 25.0f, z * 25.0f);
            this.hasElevation = false;
        }

        /** Density：洞穴对地形密度的修正（阈值分支照抄；Min/Max 为 fmin/fmax 语义）。 */
        public float density(final float y, final float density) {
            if (density < -150.0f) {
                return density;
            }
            final float roughness = roughness(y);
            // ⚠️ 逐位（照抄 C++）：tunnels = Min(Spaghetti3d + roughness, Entrance)——roughness 加在
            //    spaghetti3d 上再取 min（漏加 = D>=200 分支差 roughness*128，实测 27.78 vs 28.5）
            final float tunnels = min(spaghetti3d(y) + roughness, entrance(y));
            if (density < 200.0f) {
                return min(tunnels * K_CAVE_BOOST * 5.0f, density);
            }
            final float cheese = cheese(y, density);
            final float caves = min(cheese, min(tunnels, roughness + spaghetti2d(y)));
            return max(caves, pillar(y)) * K_CAVE_BOOST;
        }

        private float roughness(final float y) {
            final float modulator = halfShift(this.spaghettiRoughnessModulator.value(y)) * 0.1f + 0.0f;
            return (0.4f - Math.abs(this.spaghettiRoughness.value(y))) * modulator;
        }

        private float spaghetti3d(final float y) {
            final float rarity = this.spaghetti3dRarity.value(y);
            final float scale = rarity < -0.5f ? 0.75f : rarity < 0.0f ? 1.0f : rarity < 0.5f ? 1.5f : 2.0f;
            final float thickness = halfShift(this.spaghetti3dThickness.value(y)) * 0.023000002f + 0.065f;
            final float inverse = 1.0f / scale;
            final float first = this.spaghetti3d1.value(inverse, y);
            final float second = this.spaghetti3d2.value(inverse, y);
            return clampUnit(max(Math.abs(first * scale) - thickness, Math.abs(second * scale) - thickness));
        }

        private float entrance(final float y) {
            final float noise = this.caveEntrance.value(y * 0.5f) + 0.37f;
            final float height = (10.0f + y) / 40.0f;
            return noise + fadeOut(height, 0.3f);
        }

        private float cheese(final float y, final float density) {
            final float noise = clampUnit(this.caveCheese.value(0.6666667f * y) + 0.27f);
            final float fade = (density + -200.0f) * 1.28f;
            final float layer = this.caveLayer.value(8.0f * y);
            return noise + fadeOut(fade, 0.5f) + layer * layer * 4.0f;
        }

        private float spaghetti2d(final float y) {
            final float rarity = this.spaghetti2dModulator.value(y);
            final float scale = rarity < -0.75f ? 0.5f : rarity < -0.5f ? 0.75f : rarity < 0.5f ? 1.0f : rarity < 0.75f ? 2.0f : 3.0f;
            final float thicknessNoise = this.spaghetti2dThickness.value(y);
            final float inverse = 1.0f / scale;
            final float sheet = this.spaghetti2d.value(inverse, y);
            if (!this.hasElevation) {
                this.elevation = Math.abs(K_MIN_CELL_Y + -K_ELEVATION_MAX) > 1.1920929e-07f
                    ? K_MIN_CELL_Y + (K_ELEVATION_MAX - K_MIN_CELL_Y) * halfShift(this.spaghetti2dElevation.value(0.0f))
                    : K_MIN_CELL_Y;
                this.hasElevation = true;
            }
            final float thickness = halfShift(thicknessNoise) * 0.6999999f + 0.6f;
            final float ridge = Math.abs(scale * sheet) + -0.083f * thickness;
            final float offset = Math.abs(-0.125f * y + this.elevation) - thickness;
            return clampUnit(max(offset * offset * offset, ridge));
        }

        private float pillar(final float y) {
            final float rareness = halfShift(this.pillarRareness.value(y)) * 2.0f + 0.0f;
            final float thickness = (float) Math.pow(halfShift(this.pillarThickness.value(y)) * 1.1f + 0.0f, 3.0);
            final float value = (this.pillar.value(y * 0.3f) * 2.0f - rareness) * thickness;
            return value > 0.03f ? value : Float.NEGATIVE_INFINITY;
        }

        private static float clampUnit(final float v) {
            return v < -1.0f ? -1.0f : Math.min(1.0f, v);
        }

        private static float halfShift(final float n) {
            return (n + 1.0f) * 0.5f;
        }

        private static float fadeOut(final float t, final float start) {
            if (t < 0.0f) {
                return start;
            }
            if (t > 1.0f) {
                return 0.0f;
            }
            return t * -start + start;
        }

        /** Max/Min：fmax/fmin 语义（NaN 操作数返回另一个——Java Math.max/min 的 NaN 行为不同，需照抄 fmax）。 */
        private static float max(final float a, final float b) {
            return Float.isNaN(a) ? b : Float.isNaN(b) ? a : Math.max(a, b);
        }

        private static float min(final float a, final float b) {
            return Float.isNaN(a) ? b : Float.isNaN(b) ? a : Math.min(a, b);
        }
    }

    public static final float K_DEPTH_PER_BLOCK = -0.0078125f;
    private static final float K_SLIDE_TOP_FLOOR = -10.0f;
    private static final float K_SLIDE_TOP_OFFSET = 10.0f;
    private static final float K_SLIDE_BOTTOM_OFFSET = -15.0f;
    private static final float K_SLIDE_BOTTOM_TARGET = 15.0f;
    private static final float K_MIN_CELL_Y = -8.0f;
    private static final float K_ELEVATION_MAX = 8.0f;

    /** Shape：一列的 offset/factor/jaggedness。 */
    private record Shape(float offset, float factor, float jaggedness) {
    }

    private final BedrockNormalNoise temperature;
    private final BedrockNormalNoise vegetation;
    private final BedrockNormalNoise continentalness;
    private final BedrockNormalNoise erosion;
    private final BedrockNormalNoise ridge;
    private final BedrockNormalNoise offset;
    private final BedrockNormalNoise jagged;
    private final CaveNoises caves;
    private final BedrockLegacyBlendedNoise blended;
    private final BedrockSpline offsetSpline;
    private final BedrockSpline factorSpline;
    private final BedrockSpline jaggednessSpline;
    private final DimensionDefinition definition = new DimensionDefinition();

    public BedrockTerrain(final BedrockXoroshiro.BedrockPositionalFactory f) {
        this.temperature = make(f, "temperature", -10, 1.5, 0.0, 1.0, 0.0, 0.0, 0.0);
        this.vegetation = make(f, "vegetation", -8, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0);
        this.continentalness = make(f, "continentalness", -9, 1.0, 1.0, 2.0, 2.0, 2.0, 1.0, 1.0, 1.0, 1.0);
        this.erosion = make(f, "erosion", -9, 1.0, 1.0, 0.0, 1.0, 1.0);
        this.ridge = make(f, "ridge", -7, 1.0, 2.0, 1.0, 0.0, 0.0, 0.0);
        this.offset = make(f, "offset", -3, 1.0, 1.0, 1.0, 0.0);
        this.jagged = make(f, "jagged", -16, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1);
        this.caves = new CaveNoises(f);
        this.blended = new BedrockLegacyBlendedNoise(f);
        this.offsetSpline = BedrockSpline.overworldOffset();
        this.factorSpline = BedrockSpline.overworldFactor();
        this.jaggednessSpline = BedrockSpline.overworldJaggedness();
    }

    private static BedrockNormalNoise make(final BedrockXoroshiro.BedrockPositionalFactory f, final String name, final int firstOctave, final double... amplitudes) {
        final BedrockXoroshiro r = f.hashOf("minecraft:" + name);
        return new BedrockNormalNoise(r, firstOctave, amplitudes);
    }

    public DimensionDefinition definition() {
        return this.definition;
    }

    public int minY() {
        return this.definition.minY;
    }

    public int cellsY() {
        return this.definition.height / K_CELL_HEIGHT;
    }

    public int noiseLevels() {
        return cellsY() - 8 + 1;
    }

    public int cornerLevels() {
        return cellsY() + 1;
    }

    public int seaLevel() {
        // 🔧 MCRe：Y 轴扩展（enabledYClampedGradientOffset）时海平面取 inverseY（对应主线 createFluidPicker）
        return BedrockReposition.level(K_SEA_LEVEL);
    }

    /** Shifted：offset 噪声的坐标偏移（x 用 (quartX,0,quartZ)，z 用 (quartZ,quartX,0)——照抄）。 */
    private float[] shifted(final float quartX, final float quartZ) {
        final float x = quartX + this.offset.value(quartX, 0.0f, quartZ) * 4.0f;
        final float z = quartZ + this.offset.value(quartZ, quartX, 0.0f) * 4.0f;
        return new float[] {x, z};
    }

    /** Input：样条四输入（ridges 公式照抄）。 */
    private BedrockSpline.SplineInput input(final float x, final float z) {
        final float continents = this.continentalness.value(x, 0.0f, z);
        final float e = this.erosion.value(x, 0.0f, z);
        final float weirdness = this.ridge.value(x, 0.0f, z);
        final float ridges = (Math.abs(Math.abs(weirdness) + -0.6666667f) + -0.33333334f) * -3.0f;
        return new BedrockSpline.SplineInput(continents, e, weirdness, ridges);
    }

    private float offsetOf(final BedrockSpline.SplineInput in) {
        return this.offsetSpline.sample(in) + K_GLOBAL_OFFSET;
    }

    private float factorOf(final BedrockSpline.SplineInput in) {
        return this.factorSpline.sample(in) * 128.0f;
    }

    /** ErosionAndOffset：生物群系侧的 (erosion, offset)。 */
    public float[] erosionAndOffset(final long quartX, final long quartZ) {
        // 🔧 MCRe：quart 坐标 → 对应方块坐标（quart * 4）→ WorldReposition 变换（恒等时 = (float) quart）
        return this.erosionAndOffsetBlock(quartX * 4L, quartZ * 4L);
    }

    /** ErosionAndOffset（方块坐标版：aquifer 的 p.x/p.z 直接传入；quart = reposition(block) / 4）。 */
    public float[] erosionAndOffsetBlock(final long blockX, final long blockZ) {
        final float[] s = shifted(BedrockReposition.quartX(blockX), BedrockReposition.quartZ(blockZ));
        final BedrockSpline.SplineInput in = input(s[0], s[1]);
        return new float[] {in.erosion, this.offsetSpline.sample(in)};
    }

    /** Column：气候列（temperature/vegetation 在 shifted 坐标，其余来自样条输入）。 */
    public ClimateColumn column(final long x, final long z) {
        final float[] s = shifted(BedrockReposition.quartX(x), BedrockReposition.quartZ(z));
        final BedrockSpline.SplineInput in = input(s[0], s[1]);
        return new ClimateColumn(this.temperature.value(s[0], 0.0f, s[1]), this.vegetation.value(s[0], 0.0f, s[1]), in.continents, in.erosion, in.weirdness, offsetOf(in));
    }

    /** PreliminarySurface：从顶向下扫描的初步表面高度（slide 公式照抄）。 */
    public int preliminarySurface(final long quartX, final long quartZ) {
        final float[] s = shifted(BedrockReposition.quartX(quartX * 4L), BedrockReposition.quartZ(quartZ * 4L));
        final BedrockSpline.SplineInput in = input(s[0], s[1]);
        final float off = offsetOf(in);
        final float factor = factorOf(in);
        int y = this.definition.top() - 72;
        final int count = (this.definition.height - 72) / K_CELL_HEIGHT + 1;
        for (int steps = 0; steps < count; steps++) {
            final int counter = count - steps;
            float density = (BedrockReposition.gradientY(y) * K_DEPTH_PER_BLOCK + 1.0f + off) * factor;
            density *= density > 0.0f ? 4.0f : 1.0f;
            density += -90.0f;
            final float top = (float) (steps + 1) * 0.5f;
            if (top < 0.0f) {
                density = K_SLIDE_TOP_FLOOR;
            } else if (top <= 1.0f) {
                density = (density + K_SLIDE_TOP_OFFSET) * top + K_SLIDE_TOP_FLOOR;
            }
            final float bottom = (float) ((counter - 1) & 0xff) / 3.0f;
            if (bottom <= 1.0f) {
                density = (density + K_SLIDE_BOTTOM_OFFSET) * bottom + K_SLIDE_BOTTOM_TARGET;
            }
            if (density > 50.0f) {
                return y;
            }
            y -= K_CELL_HEIGHT;
        }
        return K_SURFACE_NOT_FOUND;
    }

    private Shape columnShape(final long quartX, final long quartZ) {
        final float[] s = shifted(BedrockReposition.quartX(quartX * 4L), BedrockReposition.quartZ(quartZ * 4L));
        final BedrockSpline.SplineInput in = input(s[0], s[1]);
        final float jv = this.jaggednessSpline.sample(in);
        float jaggedness = 0.0f;
        if (jv > 0.0f) {
            // 🔧 MCRe：jagged 采样坐标 = reposition(方块坐标) × 1500（恒等时 (float)(quart*4)*1500 == 原 (float)quart*4.0f*1500.0f）
            final float noise = this.jagged.value(BedrockReposition.blockX(quartX * 4L) * 1500.0f, 0.0f, BedrockReposition.blockZ(quartZ * 4L) * 1500.0f);
            jaggedness = noise > 0.0f ? jv * noise : (jv * 0.5f) * noise;
        }
        return new Shape(offsetOf(in), factorOf(in), jaggedness);
    }

    /**
     * DensityCorners：chunk 的 4x4 列 × noiseLevels 角点密度（底向上），写入 out。
     * out 布局 = (cx * 4 + cz) * levels + cy（照抄）。
     */
    public void densityCorners(final long chunkX, final long chunkZ, final BedrockLegacyBlendedNoise.TerrainBuffers buffers, final float[] out) {
        final int minY = this.definition.minY;
        final int levels = noiseLevels();
        final int divY = minY >= 0 ? minY / K_CELL_HEIGHT : -((-minY + K_CELL_HEIGHT - 1) / K_CELL_HEIGHT);
        final float[] position = {(float) (chunkX * (long) K_CELL_WIDTH), (float) divY, (float) (chunkZ * (long) K_CELL_WIDTH)};
        if (BedrockReposition.hasMainTransform()) {
            // 🔧 MCRe：偏移缩放——blended 网格按列/行逐点过 reposition（quart = reposition(方块坐标)/4，cell Y = reposition(方块Y)/8）
            final float[] gridX = new float[K_CELL_WIDTH];
            final float[] gridZ = new float[K_CELL_WIDTH];
            for (int i = 0; i < K_CELL_WIDTH; i++) {
                gridX[i] = BedrockReposition.quartX((chunkX * (long) K_CELL_WIDTH + i) * 4L);
                gridZ[i] = BedrockReposition.quartZ((chunkZ * (long) K_CELL_WIDTH + i) * 4L);
            }
            final float[] gridY = new float[levels];
            for (int j = 0; j < levels; j++) {
                gridY[j] = BedrockReposition.cellY((divY + j) * 8L);
            }
            this.blended.fill(buffers, position, levels, gridX, gridY, gridZ, BedrockReposition.cellY(0L));
        } else {
            this.blended.fill(buffers, position, levels);
        }
        final CaveColumn caveColumn = new CaveColumn(this.caves);
        int index = 0;
        for (int cx = 0; cx < K_CELL_WIDTH; cx++) {
            for (int cz = 0; cz < K_CELL_WIDTH; cz++) {
                final long quartX = chunkX * (long) K_CELL_WIDTH + cx;
                final long quartZ = chunkZ * (long) K_CELL_WIDTH + cz;
                final Shape shape = columnShape(quartX, quartZ);
                caveColumn.moveTo(BedrockReposition.blockX(quartX * 4L), BedrockReposition.blockZ(quartZ * 4L));
                for (int cy = 0; cy < levels; cy++) {
                    final int y = minY + K_CELL_HEIGHT * cy;
                    final float minimum = buffers.minLimit[index] * 0.001953125f;
                    final float blend = (buffers.main[index] / 10.0f + 1.0f) * 0.5f;
                    final float blendedValue;
                    if (0.0f > blend) {
                        blendedValue = minimum;
                    } else {
                        final float maximum = buffers.maxLimit[index] * 0.001953125f;
                        blendedValue = blend > 1.0f ? maximum : minimum + blend * (maximum - minimum);
                    }
                    float base = (BedrockReposition.gradientY(y) * K_DEPTH_PER_BLOCK + 1.0f + shape.offset + shape.jaggedness) * shape.factor;
                    base *= base > 0.0f ? 4.0f : 1.0f;
                    float density = base + blendedValue;
                    density = caveColumn.density(BedrockReposition.blockY(y), density);
                    final float top = (float) (cellsY() - 8 - cy) * 0.5f;
                    density = 0.0f > top ? K_SLIDE_TOP_FLOOR : top > 1.0f ? density : (density + K_SLIDE_TOP_OFFSET) * top + K_SLIDE_TOP_FLOOR;
                    final float bottom = (float) cy / 3.0f;
                    density = bottom > 1.0f ? density : (density + K_SLIDE_BOTTOM_OFFSET) * bottom + K_SLIDE_BOTTOM_TARGET;
                    out[index] = density;
                    index++;
                }
            }
        }
    }

    public int densityCornerCount() {
        return K_CELL_WIDTH * K_CELL_WIDTH * noiseLevels();
    }

    /** fmax/fmin 语义（NaN 操作数返回另一个——照抄 C++）。 */
    public static float fmax(final float a, final float b) {
        return Float.isNaN(a) ? b : Float.isNaN(b) ? a : Math.max(a, b);
    }

    public static float fmin(final float a, final float b) {
        return Float.isNaN(a) ? b : Float.isNaN(b) ? a : Math.min(a, b);
    }

    /** Terrain 的 record Shape 便捷（内部使用）。 */
}
