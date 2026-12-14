package net.minecraft.world.level.lighting;

import java.util.NavigableSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LightChunkGetter;

/**
 * SkyLightSectionStorage — 天空光照存储（MCRe NoiseFarlands 对象化版）
 * long sectionNode → SectionPos 对象。
 */
public class SkyLightSectionStorage extends LayerLightSectionStorage<SkyLightSectionStorage.SkyDataLayerStorageMap> {
    protected SkyLightSectionStorage(final LightChunkGetter chunkSource) {
        super(
            LightLayer.SKY,
            chunkSource,
            new SkyLightSectionStorage.SkyDataLayerStorageMap()
        );
    }

    @Override
    protected int getLightValue(final BlockPos blockNode) {
        return this.getLightValue(blockNode, false);
    }

    protected int getLightValue(final BlockPos blockNode, final boolean updating) {
        SectionPos sectionNode = SectionPos.of(blockNode);
        SkyLightSectionStorage.SkyDataLayerStorageMap sections = updating ? this.updatingSectionData : this.visibleSectionData;
        int localX = SectionPos.sectionRelative(blockNode.getXAsLong());
        int localZ = SectionPos.sectionRelative(blockNode.getZAsLong());
        DataLayer layer = this.getDataLayer(sections, sectionNode);
        if (layer != null) {
            return layer.get(localX, SectionPos.sectionRelative(blockNode.getY()), localZ);
        }
        Integer aboveY = sections.sectionYs(sectionNode.withY(0)).higher(sectionNode.y());
        if (aboveY != null) {
            return sections.getLayer(sectionNode.withY(aboveY)).get(localX, 0, localZ);
        }
        return updating && !this.lightOnInSection(sectionNode) ? 0 : 15;
    }

    @Override
    protected DataLayer createDataLayer(final SectionPos sectionNode) {
        DataLayer queuedLayer = this.queuedLayer(sectionNode);
        if (queuedLayer != null) {
            return queuedLayer;
        }

        Integer aboveY = this.sectionYs(sectionNode.withY(0)).higher(sectionNode.y());
        if (aboveY != null) {
            return repeatFirstLayer(this.updatingSectionData.getLayer(sectionNode.withY(aboveY)));
        }
        return this.lightOnInSection(sectionNode) ? new DataLayer(15) : new DataLayer();
    }

    private static DataLayer repeatFirstLayer(final DataLayer data) {
        if (data.isDefinitelyHomogenous()) {
            return data.copy();
        }

        byte[] input = data.getData();
        byte[] output = new byte[2048];

        for (int i = 0; i < 16; i++) {
            System.arraycopy(input, 0, output, i * 128, 128);
        }

        return new DataLayer(output);
    }

    NavigableSet<Integer> sectionYs(final SectionPos column) {
        return this.updatingSectionData.sectionYs(column);
    }

    protected static final class SkyDataLayerStorageMap extends DataLayerStorageMap<SkyLightSectionStorage.SkyDataLayerStorageMap> {
        private SkyDataLayerStorageMap() {
        }

        private SkyDataLayerStorageMap(final SkyDataLayerStorageMap source) {
            super(source);
        }

        public SkyLightSectionStorage.SkyDataLayerStorageMap copy() {
            return new SkyLightSectionStorage.SkyDataLayerStorageMap(this);
        }
    }
}
