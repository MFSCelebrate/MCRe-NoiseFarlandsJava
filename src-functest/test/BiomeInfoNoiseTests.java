package net.minecraft.world.level.levelgen.placement;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSpecialEffects;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.synth.PerlinSimplexNoise;
import org.junit.jupiter.api.Test;

class BiomeInfoNoiseTests {
    @Test
    void preservesPlacementColorAndTemperatureAtWideCoordinates() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        PerlinSimplexNoise infoNoise = new PerlinSimplexNoise(new WorldgenRandom(new LegacyRandomSource(2345L)), List.of(0));
        PerlinSimplexNoise frozenNoise = new PerlinSimplexNoise(new WorldgenRandom(new LegacyRandomSource(3456L)), List.of(-2, -1, 0));
        NoiseBasedCountPlacement based = NoiseBasedCountPlacement.of(40, 80.0, 1.0);
        NoiseThresholdCountPlacement threshold = NoiseThresholdCountPlacement.of(0.1, 3, 7);
        RandomSource random = RandomSource.create(0L);
        for (long base : new long[]{0, 1L << 31, -(1L << 31), 1L << 40, -(1L << 40)}) {
            for (int i = 0; i < 32; i++) {
                long x = base + 73L * i + 15;
                long z = -base - 29L * i - 35;
                BlockPos pos = BlockPos.of(x, 64, z);
                assertEquals((int)Math.ceil((infoNoise.getValue(x / 80.0, z / 80.0, false) + 1.0) * 40), based.count(random, pos));
                assertEquals(infoNoise.getValue(x / 200.0, z / 200.0, false) < 0.1 ? 3 : 7, threshold.count(random, pos));
                int color = infoNoise.getValue(x * 0.0225, z * 0.0225, false) < -0.1 ? -11766212 : -9801671;
                assertEquals(color, BiomeSpecialEffects.GrassColorModifier.SWAMP.modifyColor(x, z, 0));
                double icePatches = frozenNoise.getValue(x * 0.05, z * 0.05, false) * 7.0 + infoNoise.getValue(x * 0.2, z * 0.2, false);
                float temperature = icePatches < 0.3 && infoNoise.getValue(x * 0.09, z * 0.09, false) < 0.8 ? 0.2F : 0.0F;
                assertEquals(temperature, Biome.TemperatureModifier.FROZEN.modifyTemperature(pos, 0.0F));
            }
        }
    }
}
