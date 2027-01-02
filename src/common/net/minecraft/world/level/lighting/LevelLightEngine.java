package net.minecraft.world.level.lighting;

import java.util.Map;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.LightChunkGetter;
import org.jspecify.annotations.Nullable;

public class LevelLightEngine implements LightEventListener {
    public static final int LIGHT_SECTION_PADDING = 1;
    public static final LevelLightEngine EMPTY = new LevelLightEngine();
    protected final LevelHeightAccessor levelHeightAccessor;
    private final @Nullable LightEngine<?, ?> blockEngine;
    private final @Nullable SkyLightEngine skyEngine;

    public LevelLightEngine(final LightChunkGetter chunkSource, final boolean hasBlockLight, final boolean hasSkyLight) {
        this.levelHeightAccessor = chunkSource.getLevel();
        this.blockEngine = hasBlockLight ? new BlockLightEngine(chunkSource) : null;
        this.skyEngine = hasSkyLight ? new SkyLightEngine(chunkSource) : null;
    }

    private LevelLightEngine() {
        this.levelHeightAccessor = LevelHeightAccessor.create(0, 0);
        this.blockEngine = null;
        this.skyEngine = null;
    }

    @Override
    public void checkBlock(final BlockPos pos) {
        if (this.blockEngine != null) {
            this.blockEngine.checkBlock(pos);
        }

        if (this.skyEngine != null) {
            this.skyEngine.checkBlock(pos);
        }
    }

    @Override
    public boolean hasLightWork() {
        return this.skyEngine != null && this.skyEngine.hasLightWork() ? true : this.blockEngine != null && this.blockEngine.hasLightWork();
    }

    @Override
    public int runLightUpdates() {
        return this.runLightUpdates(null);
    }

    protected final int runLightUpdates(final @Nullable BiConsumer<LightLayer, SectionPos> onPublished) {
        int count = 0;
        if (this.blockEngine != null) {
            count += this.blockEngine.runLightUpdates(onPublished);
        }

        if (this.skyEngine != null) {
            count += this.skyEngine.runLightUpdates(onPublished);
        }

        return count;
    }

    @Override
    public void updateSectionStatus(final SectionPos pos, final boolean sectionEmpty) {
        if (this.blockEngine != null) {
            this.blockEngine.updateSectionStatus(pos, sectionEmpty);
        }

        if (this.skyEngine != null) {
            this.skyEngine.updateSectionStatus(pos, sectionEmpty);
        }
    }

    @Override
    public void setLightEnabled(final ChunkPos pos, final boolean enable) {
        if (this.blockEngine != null) {
            this.blockEngine.setLightEnabled(pos, enable);
        }

        if (this.skyEngine != null) {
            this.skyEngine.setLightEnabled(pos, enable);
        }
    }

    @Override
    public void propagateLightSources(final ChunkPos pos) {
        if (this.blockEngine != null) {
            this.blockEngine.propagateLightSources(pos);
        }

        if (this.skyEngine != null) {
            this.skyEngine.propagateLightSources(pos);
        }
    }

    protected final void updateGeneratedSectionLight(final ChunkAccess chunk, final int minSectionY, final int maxSectionY) {
        ChunkPos pos = chunk.getPos();
        for (int sectionY = minSectionY; sectionY <= maxSectionY; sectionY++) {
            LevelChunkSection section = chunk.getSectionAt(sectionY);
            SectionPos sectionPos = SectionPos.of(pos, sectionY);
            boolean empty = section == null || section.hasOnlyAir();
            if (this.blockEngine != null) {
                this.blockEngine.updateSectionStatus(sectionPos, empty);
            }
            if (this.skyEngine != null) {
                this.skyEngine.updateSectionStatus(sectionPos, empty);
            }
        }

        ChunkSkyLightSources sources = chunk.getSkyLightSources();
        if (this.skyEngine != null) {
            // 🔧 MCRe 分带性能修复：只刷新本次生成的带内光照层（带外段光照此前已算好，重刷既慢又可能被新 lowestSourceY 误清）
            this.skyEngine.refreshSources(pos, sources, minSectionY, maxSectionY);
        }

        BlockState air = Blocks.AIR.defaultBlockState();
        for (int sectionY = minSectionY; sectionY <= maxSectionY; sectionY++) {
            LevelChunkSection section = chunk.getSectionAt(sectionY);
            if (section == null || section.hasOnlyAir()) {
                continue;
            }

            SectionPos sectionPos = SectionPos.of(pos, sectionY);
            BlockPos origin = sectionPos.origin();
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int lowestSourceY = sources.getLowestSourceY(x, z);
                    for (int y = 0; y < 16; y++) {
                        BlockState state = section.getBlockState(x, y, z);
                        // 分带只填原先无地形的 section，光学性质与空气相同的方块无需进队列。
                        if (LightEngine.hasDifferentLightProperties(air, state)) {
                            BlockPos block = origin.offsetExact(x, y, z);
                            if (this.blockEngine != null) {
                                this.blockEngine.checkBlock(block);
                            }
                            if (this.skyEngine != null) {
                                this.skyEngine.checkLightAtBlock(block, sectionPos, lowestSourceY);
                            }
                        }
                    }
                }
            }
        }
    }

    public LayerLightEventListener getLayerListener(final LightLayer layer) {
        if (layer == LightLayer.BLOCK) {
            return this.blockEngine == null ? LayerLightEventListener.DummyLightLayerEventListener.INSTANCE : this.blockEngine;
        } else {
            return this.skyEngine == null ? LayerLightEventListener.DummyLightLayerEventListener.INSTANCE : this.skyEngine;
        }
    }

    public Map<Integer, DataLayer> getColumnData(final LightLayer layer, final ChunkPos pos, final boolean includeQueued) {
        LightEngine<?, ?> engine = layer == LightLayer.BLOCK ? this.blockEngine : this.skyEngine;
        return engine == null ? Map.of() : engine.storage.columnData(SectionPos.of(pos, 0), includeQueued);
    }

    public void clearColumnLightData(final ChunkPos pos) {
        SectionPos column = SectionPos.of(pos, 0);
        if (this.blockEngine != null) {
            this.blockEngine.storage.clearColumnData(column);
        }
        if (this.skyEngine != null) {
            this.skyEngine.storage.clearColumnData(column);
        }
    }

    /** 🔧 MCRe（窗口化段释放）：清除某段的双层光照数据（客户端窗口移动释放路径用，ChunkAccess 跨包调用入口） */
    public void clearSectionLightData(final SectionPos sectionNode) {
        if (this.blockEngine != null) {
            this.blockEngine.storage.clearSectionData(sectionNode);
        }
        if (this.skyEngine != null) {
            this.skyEngine.storage.clearSectionData(sectionNode);
        }
    }

    public String getDebugData(final LightLayer layer, final SectionPos pos) {
        if (layer == LightLayer.BLOCK) {
            if (this.blockEngine != null) {
                return this.blockEngine.getDebugData(pos);
            }
        } else if (this.skyEngine != null) {
            return this.skyEngine.getDebugData(pos);
        }

        return "n/a";
    }

    public LayerLightSectionStorage.SectionType getDebugSectionType(final LightLayer layer, final SectionPos pos) {
        if (layer == LightLayer.BLOCK) {
            if (this.blockEngine != null) {
                return this.blockEngine.getDebugSectionType(pos);
            }
        } else if (this.skyEngine != null) {
            return this.skyEngine.getDebugSectionType(pos);
        }

        return LayerLightSectionStorage.SectionType.EMPTY;
    }

    public void queueSectionData(final LightLayer layer, final SectionPos pos, final @Nullable DataLayer data) {
        if (layer == LightLayer.BLOCK) {
            if (this.blockEngine != null) {
                this.blockEngine.queueSectionData(pos, data);
            }
        } else if (this.skyEngine != null) {
            this.skyEngine.queueSectionData(pos, data);
        }
    }

    public void retainData(final ChunkPos pos, final boolean retain) {
        if (this.blockEngine != null) {
            this.blockEngine.retainData(pos, retain);
        }

        if (this.skyEngine != null) {
            this.skyEngine.retainData(pos, retain);
        }
    }

    public int getRawBrightness(final BlockPos pos, final int skyDampen) {
        int skyLight = this.skyEngine == null ? 0 : this.skyEngine.getLightValue(pos) - skyDampen;
        int blockLight = this.blockEngine == null ? 0 : this.blockEngine.getLightValue(pos);
        return Math.max(blockLight, skyLight);
    }

    public boolean lightOnInColumn(final SectionPos sectionZeroNode) {
        return this.blockEngine == null
            || this.blockEngine.storage.lightOnInColumn(sectionZeroNode) && (this.skyEngine == null || this.skyEngine.storage.lightOnInColumn(sectionZeroNode));
    }

    public int getLightSectionCount() {
        return this.levelHeightAccessor.getSectionsCount() + 2;
    }

    public int getMinLightSection() {
        return this.levelHeightAccessor.getMinSectionY() - 1;
    }

    public int getMaxLightSection() {
        return this.getMinLightSection() + this.getLightSectionCount();
    }
}
