package net.minecraft.client.renderer.chunk;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

@OnlyIn(Dist.CLIENT)
public class RenderRegionCache {
    private final Map<SectionPos, SectionCopy> sectionCopyCache = new HashMap<>();

    public RenderSectionRegion createRegion(final ClientLevel level, final SectionPos sectionNode) {
        int radius = RenderSectionRegion.RADIUS;
        int size = RenderSectionRegion.SIZE;
        SectionPos minSection = sectionNode.offset(-radius, -radius, -radius);
        SectionCopy[] regionSections = new SectionCopy[size * size * size];

        for (int z = 0; z < size; z++) {
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    regionSections[RenderSectionRegion.index(x, y, z)] = this.getSectionDataCopy(level, minSection.offset(x, y, z));
                }
            }
        }

        return new RenderSectionRegion(level, minSection, regionSections);
    }

    private SectionCopy getSectionDataCopy(final ClientLevel level, final SectionPos section) {
        return this.sectionCopyCache.computeIfAbsent(section, key -> {
            ChunkPos chunkPos = key.chunk();
            LevelChunk chunk = Objects.requireNonNull(level.getChunkSource().getChunk(chunkPos.x(), chunkPos.z(), true));
            return new SectionCopy(chunk, key.y());
        });
    }
}
