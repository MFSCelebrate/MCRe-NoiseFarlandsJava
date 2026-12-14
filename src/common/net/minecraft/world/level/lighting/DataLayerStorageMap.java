package net.minecraft.world.level.lighting;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.NavigableSet;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.DataLayer;
import org.jspecify.annotations.Nullable;

/**
 * DataLayerStorageMap — 光照数据层存储（MCRe NoiseFarlands 对象化版）
 * 原版以 long sectionNode 为键，本版直接用 SectionPos 对象为键。
 */
public abstract class DataLayerStorageMap<M extends DataLayerStorageMap<M>> {
    private static final int CACHE_SIZE = 2;
    private final SectionPos[] lastSectionKeys = new SectionPos[2];
    private final @Nullable DataLayer[] lastSections = new DataLayer[2];
    private boolean cacheEnabled;
    private final HashMap<SectionPos, DataLayer> map;
    private final HashMap<SectionPos, NavigableSet<Integer>> columnSections;
    private final Set<SectionPos> ownedColumns = new HashSet<>();

    protected DataLayerStorageMap() {
        this.map = new HashMap<>();
        this.columnSections = new HashMap<>();
        this.clearCache();
        this.cacheEnabled = true;
    }

    protected DataLayerStorageMap(final DataLayerStorageMap<?> source) {
        this.map = new HashMap<>(source.map);
        this.columnSections = new HashMap<>(source.columnSections);
        source.ownedColumns.clear();
        this.cacheEnabled = true;
    }

    public abstract M copy();

    public DataLayer copyDataLayer(final SectionPos sectionNode) {
        DataLayer existing = this.map.get(sectionNode);
        if (existing == null) {
            return null;
        }
        DataLayer newDataLayer = existing.copy();
        this.map.put(sectionNode, newDataLayer);
        this.clearCache();
        return newDataLayer;
    }

    public boolean hasLayer(final SectionPos sectionNode) {
        return this.map.containsKey(sectionNode);
    }

    public @Nullable DataLayer getLayer(final SectionPos sectionNode) {
        if (this.cacheEnabled) {
            for (int i = 0; i < 2; i++) {
                if (sectionNode.equals(this.lastSectionKeys[i])) {
                    return this.lastSections[i];
                }
            }
        }

        DataLayer data = this.map.get(sectionNode);
        if (data == null) {
            return null;
        }

        if (this.cacheEnabled) {
            for (int i = 1; i > 0; i--) {
                this.lastSectionKeys[i] = this.lastSectionKeys[i - 1];
                this.lastSections[i] = this.lastSections[i - 1];
            }

            this.lastSectionKeys[0] = sectionNode;
            this.lastSections[0] = data;
        }

        return data;
    }

    public @Nullable DataLayer removeLayer(final SectionPos sectionNode) {
        DataLayer removed = this.map.remove(sectionNode);
        if (removed != null) {
            SectionPos column = sectionNode.withY(0);
            NavigableSet<Integer> sectionYs = this.writableSectionYs(column);
            sectionYs.remove(sectionNode.y());
            if (sectionYs.isEmpty()) {
                this.columnSections.remove(column);
                this.ownedColumns.remove(column);
            }
        }
        return removed;
    }

    public void setLayer(final SectionPos sectionNode, final DataLayer layer) {
        if (this.map.put(sectionNode, layer) == null) {
            this.writableSectionYs(sectionNode.withY(0)).add(sectionNode.y());
        }
    }

    NavigableSet<Integer> sectionYs(final SectionPos column) {
        NavigableSet<Integer> sectionYs = this.columnSections.get(column);
        return sectionYs != null ? sectionYs : java.util.Collections.emptyNavigableSet();
    }

    Map<Integer, DataLayer> columnData(final SectionPos column) {
        Map<Integer, DataLayer> layers = new HashMap<>();
        for (int sectionY : this.sectionYs(column)) {
            layers.put(sectionY, this.map.get(column.withY(sectionY)));
        }
        return layers;
    }

    private NavigableSet<Integer> writableSectionYs(final SectionPos column) {
        // 发布后的光照快照共享未变动的列索引，更新时只复制发生变化的列。
        if (this.ownedColumns.add(column)) {
            NavigableSet<Integer> previous = this.columnSections.get(column);
            this.columnSections.put(column, previous == null ? new TreeSet<>() : new TreeSet<>(previous));
        }
        return this.columnSections.get(column);
    }

    public void clearCache() {
        for (int i = 0; i < 2; i++) {
            this.lastSectionKeys[i] = null;
            this.lastSections[i] = null;
        }
    }

    public void disableCache() {
        this.cacheEnabled = false;
    }

}
