package test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.mojang.serialization.Lifecycle;
import java.util.List;
import net.minecraft.SharedConstants;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import org.junit.jupiter.api.Test;

class ChunkSectionHeightTests {
    @Test
    void convertsSectionIndexUsingTheActiveWindow() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var biomeRegistry = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        Registry.register(biomeRegistry, Biomes.PLAINS, VanillaRegistries.createLookup().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS).value());
        var factory = PalettedContainerFactory.create(new RegistryAccess.ImmutableRegistryAccess(List.of(biomeRegistry)).freeze());
        var chunk = new ProtoChunk(new ChunkPos(0, 0), UpgradeData.EMPTY, LevelHeightAccessor.create(-64, 384), factory, null);

        for (int windowMin : new int[]{-100_000_000, 100_000_000}) {
            chunk.buildWindow(windowMin, windowMin + 23);
            assertEquals(-64, chunk.getHighestFilledSectionBottomY());
            chunk.getSection(2).setBlockState(0, 0, 0, Blocks.STONE.defaultBlockState());
            chunk.getSection(21).setBlockState(0, 0, 0, Blocks.STONE.defaultBlockState());
            assertEquals(SectionPos.sectionToBlockCoord(windowMin + 21), chunk.getHighestFilledSectionBottomY());
        }
    }
}
