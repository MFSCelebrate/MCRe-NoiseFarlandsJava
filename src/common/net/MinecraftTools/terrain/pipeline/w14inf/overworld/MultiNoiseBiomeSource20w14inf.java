package net.MinecraftTools.terrain.pipeline.w14inf.overworld;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 🔧 20w14inf 管线：老版 4 通道 MultiNoise 群系源（逐字移植）。
 * <p>温度/湿度/海拔/怪异度 4 组 PerlinNoise（octave 参数来自 settings），
 * fitness 最近匹配（20w14inf 的 ClimateParameters 4 通道 + weight）。
 * <p>26.2 的 Climate 是 6 通道（多大陆性/侵蚀度）——本类保持老版 4 通道语义。
 */
public final class MultiNoiseBiomeSource20w14inf {

    /** 群系气候参数（老版 4 通道——照抄 20w14inf 的 Biome.ClimateParameters） */
    public record ClimateParameters(float temperature, float humidity, float altitude, float weirdness, float weight) {
        public float fitness(final ClimateParameters target) {
            return (this.temperature - target.temperature) * (this.temperature - target.temperature)
                 + (this.humidity - target.humidity) * (this.humidity - target.humidity)
                 + (this.altitude - target.altitude) * (this.altitude - target.altitude)
                 + (this.weirdness - target.weirdness) * (this.weirdness - target.weirdness);
        }

        public static ClimateParameters random(final Random random) {
            return new ClimateParameters(
                random.nextFloat() * 2.0F - 1.0F,
                random.nextFloat() * 2.0F - 1.0F,
                random.nextFloat() * 2.0F - 1.0F,
                random.nextFloat() * 2.0F - 1.0F,
                random.nextFloat() / 2.0F + 0.5F
            );
        }

        public static List<ClimateParameters> randomList(final Random random) {
            final List<ClimateParameters> list = new java.util.ArrayList<>();
            do {
                list.add(random(random));
            } while (random.nextBoolean());
            return list;
        }
    }

    private final PerlinNoise20w14inf temperatureNoise;
    private final PerlinNoise20w14inf humidityNoise;
    private final PerlinNoise20w14inf altitudeNoise;
    private final PerlinNoise20w14inf weirdnessNoise;
    private final Map<Object, List<ClimateParameters>> biomePoints;
    private final List<Object> possibleBiomes;

    /**
     * @param biomeKeys 群系键列表（任意对象类型——由管线层映射到 26.2 的 Holder<Biome>）
     * @param biomePoints 群系 → 气候参数列表
     * @param seed 群系源种子（维度 id 派生）
     */
    public MultiNoiseBiomeSource20w14inf(
        final List<Object> biomeKeys,
        final Map<Object, List<ClimateParameters>> biomePoints,
        final long seed
    ) {
        this.possibleBiomes = List.copyOf(biomeKeys);
        this.biomePoints = Map.copyOf(biomePoints);
        this.temperatureNoise = new PerlinNoise20w14inf(new Random(seed), List.of(-8, -7, -6, -5, -4, -3, -2, -1));
        this.humidityNoise = new PerlinNoise20w14inf(new Random(seed + 1L), List.of(-8, -7, -6, -5, -4, -3, -2, -1));
        this.altitudeNoise = new PerlinNoise20w14inf(new Random(seed + 2L), List.of(-9, -8, -7, -6, -5, -4, -3, -2, -1));
        this.weirdnessNoise = new PerlinNoise20w14inf(new Random(seed + 3L), List.of(-8, -7, -6, -5, -4, -3, -2, -1));
    }

    /** 老版 4 通道采样 → fitness 最近群系键。 */
    public Object getBiome(final int quartX, final int quartZ) {
        final double f = quartX * 1.0181268882175227;
        final double g = quartZ * 1.0181268882175227;
        final double h = quartX * 1.0;
        final double l = quartZ * 1.0;
        final ClimateParameters target = new ClimateParameters(
            (float) ((this.temperatureNoise.getValue(f, 0.0, g) + this.temperatureNoise.getValue(h, 0.0, l)) * 0.5),
            (float) ((this.humidityNoise.getValue(f, 0.0, g) + this.humidityNoise.getValue(h, 0.0, l)) * 0.5),
            (float) ((this.altitudeNoise.getValue(f, 0.0, g) + this.altitudeNoise.getValue(h, 0.0, l)) * 0.5),
            (float) ((this.weirdnessNoise.getValue(f, 0.0, g) + this.weirdnessNoise.getValue(h, 0.0, l)) * 0.5),
            1.0F
        );
        return this.possibleBiomes.stream()
            .min(Comparator.comparing(biome -> this.getFitness(biome, target)))
            .orElse(this.possibleBiomes.get(0));
    }

    private float getFitness(final Object biome, final ClimateParameters target) {
        float best = Float.POSITIVE_INFINITY;
        for (final ClimateParameters params : this.biomePoints.get(biome)) {
            final float fit = params.fitness(target);
            if (fit < best) {
                best = fit;
            }
        }
        return best;
    }

    public List<ClimateParameters> climateParamsFor(final Object biome) {
        return this.biomePoints.getOrDefault(biome, List.of());
    }

    public List<Object> possibleBiomes() {
        return this.possibleBiomes;
    }
}
