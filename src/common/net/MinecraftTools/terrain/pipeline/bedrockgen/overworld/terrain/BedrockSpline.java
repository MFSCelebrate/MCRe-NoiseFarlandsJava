package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain;

import java.util.ArrayList;
import java.util.List;

/**
 * 🔧 Perlite 逐位转译：bedrock/Spline.hpp/cpp——主世界 router 的三次样条（offset/factor/jaggedness）。
 *
 * <p>蓝本注释：「Cubic terrain splines of the overworld router, built in the game's float arithmetic so
 * every knot lands on the same value.」——样条在游戏 float 算术里构建，节点值逐位确定。
 *
 * <p>Sample：partition_point 定位区间 + 导数端点延伸 + 三次 Hermite
 * {@code Lerpf(t, y1, y2) + t * (1 - t) * Lerpf(t, a, b)}（a/b 为区间两端导数残差，照抄）。
 */
public final class BedrockSpline {
    public enum SplineCoordinate {
        Continents, Erosion, Weirdness, Ridges
    }

    /** SplineInput：router 的四个样条输入（continents/erosion/weirdness/ridges）。 */
    public static final class SplineInput {
        public final float continents;
        public final float erosion;
        public final float weirdness;
        public final float ridges;

        public SplineInput(final float continents, final float erosion, final float weirdness, final float ridges) {
            this.continents = continents;
            this.erosion = erosion;
            this.weirdness = weirdness;
            this.ridges = ridges;
        }

        public float get(final SplineCoordinate c) {
            return switch (c) {
                case Continents -> this.continents;
                case Erosion -> this.erosion;
                case Weirdness -> this.weirdness;
                case Ridges -> this.ridges;
            };
        }
    }

    private static final class Node {
        final SplineCoordinate coordinate;
        final float[] locations;
        final BedrockSpline[] values;
        final float[] derivatives;

        Node(final SplineCoordinate coordinate, final float[] locations, final BedrockSpline[] values, final float[] derivatives) {
            this.coordinate = coordinate;
            this.locations = locations;
            this.values = values;
            this.derivatives = derivatives;
        }
    }

    private final boolean multipoint;
    private final float constant;
    private final Node node; // multipoint 时非空

    private BedrockSpline(final float constant) {
        this.multipoint = false;
        this.constant = constant;
        this.node = null;
    }

    private BedrockSpline(final Node node) {
        this.multipoint = true;
        this.constant = 0.0f;
        this.node = node;
    }

    public static BedrockSpline constant(final float value) {
        return new BedrockSpline(value);
    }

    public boolean isConstant() {
        return !this.multipoint;
    }

    public float sample(final SplineInput input) {
        if (!this.multipoint) {
            return this.constant;
        }
        final float[] locations = this.node.locations;
        final float x = input.get(this.node.coordinate);
        // partition_point 的等价二分：第一个 > x 的位置
        int partition = 0;
        int low = 0;
        int high = locations.length;
        while (low < high) {
            final int mid = (low + high) >>> 1;
            if (locations[mid] <= x) {
                low = mid + 1;
            } else {
                high = mid;
            }
        }
        partition = low;
        final int start = partition - 1;
        final int last = locations.length - 1;
        if (start < 0) {
            return extend(this.node.values[0].sample(input), 0, x);
        }
        if (start == last) {
            return extend(this.node.values[last].sample(input), last, x);
        }
        final float x1 = locations[start];
        final float x2 = locations[start + 1];
        final float t = (x - x1) / (x2 - x1);
        final float y1 = this.node.values[start].sample(input);
        final float y2 = this.node.values[start + 1].sample(input);
        final float a = this.node.derivatives[start] * (x2 - x1) - (y2 - y1);
        final float b = -this.node.derivatives[start + 1] * (x2 - x1) + (y2 - y1);
        return lerpf(t, y1, y2) + t * (1.0f - t) * lerpf(t, a, b);
    }

    private float extend(final float value, final int index, final float x) {
        final float d = this.node.derivatives[index];
        return d == 0.0f ? value : value + d * (x - this.node.locations[index]);
    }

    private static float lerpf(final float t, final float a, final float b) {
        return a + t * (b - a);
    }

    // ══════════ Builder（照抄 C++ 的链式构建） ══════════

    public static final class Builder {
        private final SplineCoordinate coordinate;
        private final List<Float> locations = new ArrayList<>();
        private final List<BedrockSpline> values = new ArrayList<>();
        private final List<Float> derivatives = new ArrayList<>();

        public Builder(final SplineCoordinate coordinate) {
            this.coordinate = coordinate;
        }

        public Builder point(final float location, final BedrockSpline value) {
            return this.point(location, value, 0.0f);
        }

        public Builder point(final float location, final BedrockSpline value, final float derivative) {
            this.locations.add(location);
            this.values.add(value);
            this.derivatives.add(derivative);
            return this;
        }

        public BedrockSpline build() {
            final float[] loc = new float[this.locations.size()];
            final float[] der = new float[this.derivatives.size()];
            for (int i = 0; i < loc.length; i++) {
                loc[i] = this.locations.get(i);
                der[i] = this.derivatives.get(i);
            }
            return new BedrockSpline(new Node(this.coordinate, loc, this.values.toArray(new BedrockSpline[0]), der));
        }
    }

    public static Builder make(final SplineCoordinate c) {
        return new Builder(c);
    }

    /** PeaksAndValleys：山脊/山谷变换（照抄）。 */
    public static float peaksAndValleys(final float weirdness) {
        return -(Math.abs(Math.abs(weirdness) - 0.6666667f) - 0.33333334f) * 3.0f;
    }

    // ══════════ Overworld 三条样条（Spline.cpp 261 行完整转译） ══════════

    private static BedrockSpline weirdnessJaggedness(final float factor) {
        return make(SplineCoordinate.Weirdness).point(-0.01f, constant(0.63f * factor)).point(0.01f, constant(0.3f * factor)).build();
    }

    private static BedrockSpline ridgeJaggedness(final float atPeakRidge, final float atHighRidge) {
        final float start = peaksAndValleys(0.4f);
        final float end = peaksAndValleys(0.56666666f);
        final float middle = (start + end) / 2.0f;
        final Builder ridge = make(SplineCoordinate.Ridges);
        ridge.point(start, constant(0.0f));
        if (atHighRidge > 0.0f) {
            ridge.point(middle, weirdnessJaggedness(atHighRidge));
        } else {
            ridge.point(middle, constant(0.0f));
        }
        if (atPeakRidge > 0.0f) {
            ridge.point(1.0f, weirdnessJaggedness(atPeakRidge));
        } else {
            ridge.point(1.0f, constant(0.0f));
        }
        return ridge.build();
    }

    private static BedrockSpline erosionJaggedness(final float peak0, final float peak1, final float high0, final float high1) {
        final BedrockSpline at0 = ridgeJaggedness(peak0, high0);
        final BedrockSpline at1 = ridgeJaggedness(peak1, high1);
        return make(SplineCoordinate.Erosion)
            .point(-1.0f, at0)
            .point(-0.78f, at1)
            .point(-0.5775f, at1)
            .point(-0.375f, constant(0.0f))
            .build();
    }

    private static BedrockSpline erosionFactor(final float baseValue, final boolean shattered) {
        final BedrockSpline base = make(SplineCoordinate.Weirdness).point(-0.2f, constant(6.3f)).point(0.2f, constant(baseValue)).build();
        final Builder erosion = make(SplineCoordinate.Erosion);
        erosion.point(-0.6f, base)
            .point(-0.5f, make(SplineCoordinate.Weirdness).point(-0.05f, constant(6.3f)).point(0.05f, constant(2.67f)).build())
            .point(-0.35f, base)
            .point(-0.25f, base)
            .point(-0.1f, make(SplineCoordinate.Weirdness).point(-0.05f, constant(2.67f)).point(0.05f, constant(6.3f)).build())
            .point(0.03f, base);
        if (shattered) {
            final BedrockSpline weirdnessShattered =
                make(SplineCoordinate.Weirdness).point(0.0f, constant(baseValue)).point(0.1f, constant(0.625f)).build();
            final BedrockSpline ridgesShattered =
                make(SplineCoordinate.Ridges).point(-0.9f, constant(baseValue)).point(-0.69f, weirdnessShattered).build();
            return erosion.point(0.35f, constant(baseValue))
                .point(0.45f, ridgesShattered)
                .point(0.55f, ridgesShattered)
                .point(0.62f, constant(baseValue))
                .build();
        }
        final BedrockSpline extremeHills = make(SplineCoordinate.Ridges).point(-0.7f, base).point(-0.15f, constant(1.37f)).build();
        final BedrockSpline peaksOnly = make(SplineCoordinate.Ridges).point(0.45f, base).point(0.7f, constant(1.56f)).build();
        return erosion.point(0.05f, peaksOnly)
            .point(0.4f, peaksOnly)
            .point(0.45f, extremeHills)
            .point(0.55f, extremeHills)
            .point(0.58f, constant(baseValue))
            .build();
    }

    private static float slope(final float y1, final float y2, final float x1, final float x2) {
        return (y2 - y1) / (x2 - x1);
    }

    private static float mountainContinentalness(final float ridge, final float modulation, final float allowRiversBelow) {
        final float ridgeSlope = 1.0f - (1.0f - modulation) * 0.5f;
        final float ridgeIntersect = 0.5f * (1.0f - modulation);
        final float adjusted = (ridge + 1.17f) * 0.46082947f;
        final float c = adjusted * ridgeSlope - ridgeIntersect;
        return ridge < allowRiversBelow ? Math.max(c, -0.2222f) : Math.max(c, 0.0f);
    }

    private static float mountainRidgeZeroPoint(final float modulation) {
        final float ridgeSlope = 1.0f - (1.0f - modulation) * 0.5f;
        final float ridgeIntersect = 0.5f * (1.0f - modulation);
        return ridgeIntersect / (0.46082947f * ridgeSlope) - 1.17f;
    }

    private static BedrockSpline mountainRidge(final float modulation, final boolean saddle) {
        final Builder spline = make(SplineCoordinate.Ridges);
        final float minC = mountainContinentalness(-1.0f, modulation, -0.7f);
        final float maxC = mountainContinentalness(1.0f, modulation, -0.7f);
        final float zero = mountainRidgeZeroPoint(modulation);
        if (-0.65f < zero && zero < 1.0f) {
            final float afterRiver = mountainContinentalness(-0.65f, modulation, -0.7f);
            final float beforeRiver = mountainContinentalness(-0.75f, modulation, -0.7f);
            final float minDerivative = slope(minC, beforeRiver, -1.0f, -0.75f);
            final float zeroC = mountainContinentalness(zero, modulation, -0.7f);
            final float maxDerivative = slope(zeroC, maxC, zero, 1.0f);
            return spline.point(-1.0f, constant(minC), minDerivative)
                .point(-0.75f, constant(beforeRiver))
                .point(-0.65f, constant(afterRiver))
                .point(zero - 0.01f, constant(zeroC))
                .point(zero, constant(zeroC), maxDerivative)
                .point(1.0f, constant(maxC), maxDerivative)
                .build();
        }
        final float simple = slope(minC, maxC, -1.0f, 1.0f);
        if (saddle) {
            spline.point(-1.0f, constant(Math.max(0.2f, minC))).point(0.0f, constant(lerpf(0.5f, minC, maxC)), simple);
        } else {
            spline.point(-1.0f, constant(minC), simple);
        }
        return spline.point(1.0f, constant(maxC), simple).build();
    }

    private static BedrockSpline ridgeSpline(final float valley, final float low, final float mid, final float high, final float peaks, final float minValleySteepness) {
        final float d1 = Math.max(0.5f * (low - valley), minValleySteepness);
        final float d2 = 5.0f * (mid - low);
        return make(SplineCoordinate.Ridges)
            .point(-1.0f, constant(valley), d1)
            .point(-0.4f, constant(low), Math.min(d1, d2))
            .point(0.0f, constant(mid), d2)
            .point(0.4f, constant(high), 2.0f * (high - mid))
            .point(1.0f, constant(peaks), 0.7f * (peaks - high))
            .build();
    }

    private static BedrockSpline erosionOffset(final float lowValley, final float hill, final float tallHill, final float mountainFactor, final float plain, final float swamp, final boolean extremeHills, final boolean saddle) {
        final BedrockSpline veryLow = mountainRidge(lerpf(mountainFactor, 0.6f, 1.5f), saddle);
        final BedrockSpline low = mountainRidge(lerpf(mountainFactor, 0.6f, 1.0f), saddle);
        final BedrockSpline mountains = mountainRidge(mountainFactor, saddle);
        final BedrockSpline widePlateau = ridgeSpline(lowValley - 0.15f, 0.5f * mountainFactor, lerpf(0.5f, 0.5f, 0.5f) * mountainFactor, 0.5f * mountainFactor, 0.6f * mountainFactor, 0.5f);
        final BedrockSpline narrowPlateau = ridgeSpline(lowValley, plain * mountainFactor, hill * mountainFactor, 0.5f * mountainFactor, 0.6f * mountainFactor, 0.5f);
        final BedrockSpline plains = ridgeSpline(lowValley, plain, plain, hill, tallHill, 0.5f);
        final BedrockSpline plainsFarInland = ridgeSpline(lowValley, plain, plain, hill, tallHill, 0.5f);
        final BedrockSpline hills = make(SplineCoordinate.Ridges)
            .point(-1.0f, constant(lowValley))
            .point(-0.4f, plains)
            .point(0.0f, constant(tallHill + 0.07f))
            .build();
        final BedrockSpline swamps = ridgeSpline(-0.02f, swamp, swamp, hill, tallHill, 0.0f);
        final Builder erosion = make(SplineCoordinate.Erosion);
        erosion.point(-0.85f, veryLow)
            .point(-0.7f, low)
            .point(-0.4f, mountains)
            .point(-0.35f, widePlateau)
            .point(-0.1f, narrowPlateau)
            .point(0.2f, plains);
        if (extremeHills) {
            erosion.point(0.4f, plainsFarInland)
                .point(0.45f, hills)
                .point(0.55f, hills)
                .point(0.58f, plainsFarInland);
        }
        return erosion.point(0.7f, swamps).build();
    }

    /** OverworldOffset：主世界 offset 样条。 */
    public static BedrockSpline overworldOffset() {
        final BedrockSpline beach = erosionOffset(-0.15f, 0.0f, 0.0f, 0.1f, 0.0f, -0.03f, false, false);
        final BedrockSpline low = erosionOffset(-0.1f, 0.03f, 0.1f, 0.1f, 0.01f, -0.03f, false, false);
        final BedrockSpline mid = erosionOffset(-0.1f, 0.03f, 0.1f, 0.7f, 0.01f, -0.03f, true, true);
        final BedrockSpline high = erosionOffset(-0.05f, 0.03f, 0.1f, 1.0f, 0.01f, 0.01f, true, true);
        return make(SplineCoordinate.Continents)
            .point(-1.1f, constant(0.044f))
            .point(-1.02f, constant(-0.2222f))
            .point(-0.51f, constant(-0.2222f))
            .point(-0.44f, constant(-0.12f))
            .point(-0.18f, constant(-0.12f))
            .point(-0.16f, beach)
            .point(-0.15f, beach)
            .point(-0.1f, low)
            .point(0.25f, mid)
            .point(1.0f, high)
            .build();
    }

    /** OverworldFactor：主世界 factor 样条。 */
    public static BedrockSpline overworldFactor() {
        return make(SplineCoordinate.Continents)
            .point(-0.19f, constant(3.95f))
            .point(-0.15f, erosionFactor(6.25f, true))
            .point(-0.1f, erosionFactor(5.47f, true))
            .point(0.03f, erosionFactor(5.08f, true))
            .point(0.06f, erosionFactor(4.69f, false))
            .build();
    }

    /** OverworldJaggedness：主世界 jaggedness 样条。 */
    public static BedrockSpline overworldJaggedness() {
        return make(SplineCoordinate.Continents)
            .point(-0.11f, constant(0.0f))
            .point(0.03f, erosionJaggedness(1.0f, 0.5f, 0.0f, 0.0f))
            .point(0.65f, erosionJaggedness(1.0f, 1.0f, 1.0f, 0.0f))
            .build();
    }
}
