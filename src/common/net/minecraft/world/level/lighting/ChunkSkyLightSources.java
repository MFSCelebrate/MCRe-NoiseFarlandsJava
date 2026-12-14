package net.minecraft.world.level.lighting;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * ChunkSkyLightSources — 天空光源最低 Y 记录（MCRe NoiseFarlands 对象化版）
 *
 * <p>🔧 修复：原版用 SimpleBitStorage 按「value - minY」相对值存列最低光源 Y，
 * 超高世界（±21.47 亿）span 达 42.9 亿 → ceillog2 位宽膨胀且相对值溢出 int。
 * 改为 Int2IntOpenHashMap 直接存绝对 sourceY（列号 0..255 为键），
 * 未设置 = minY（无光源），消除高度敏感性。
 */
public class ChunkSkyLightSources {
    private static final int SIZE = 16;
    public static final int NEGATIVE_INFINITY = Integer.MIN_VALUE;
    private final int minY;
    /** 🔧 MCRe：列号 → 绝对 sourceY（替代 BitStorage 相对值，支持任意高度） */
    private volatile Int2IntOpenHashMap sourceMap = new Int2IntOpenHashMap();
    private final BlockPos.MutableBlockPos mutablePos1 = new BlockPos.MutableBlockPos();
    private final BlockPos.MutableBlockPos mutablePos2 = new BlockPos.MutableBlockPos();

    public ChunkSkyLightSources(final LevelHeightAccessor level) {
        this.minY = level.getMinY() - 1;
    }

    public void fillFrom(final ChunkAccess chunk) {
        List<Map.Entry<Integer, LevelChunkSection>> sections = nonEmptySections(chunk);
        Int2IntOpenHashMap sources = new Int2IntOpenHashMap();
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                int y = this.findLowestSourceY(sections, x, z);
                if (y != this.minY) {
                    sources.put(index(x, z), y);
                }
            }
        }
        this.sourceMap = sources;
    }

    private static List<Map.Entry<Integer, LevelChunkSection>> nonEmptySections(final ChunkAccess chunk) {
        return chunk.windowedAllSections().entrySet().stream()
            .filter(entry -> !entry.getValue().hasOnlyAir())
            .sorted(Map.Entry.<Integer, LevelChunkSection>comparingByKey().reversed())
            .toList();
    }

    private int findLowestSourceY(final List<Map.Entry<Integer, LevelChunkSection>> sections, final int x, final int z) {
        BlockState air = Blocks.AIR.defaultBlockState();
        BlockState topState = air;
        int previousBottomY = this.minY;

        for (Map.Entry<Integer, LevelChunkSection> entry : sections) {
            int sectionBottomY = SectionPos.sectionToBlockCoord(entry.getKey());
            if (previousBottomY != (long)sectionBottomY + SIZE) {
                // 空档只需检查和上方 section 的交界，空档内部没有遮挡。
                if (isEdgeOccluded(topState, air)) {
                    return previousBottomY;
                }
                topState = air;
            }
            for (int y = SIZE - 1; y >= 0; y--) {
                BlockState bottomState = entry.getValue().getBlockState(x, y, z);
                if (isEdgeOccluded(topState, bottomState)) {
                    return sectionBottomY + y + 1;
                }
                topState = bottomState;
            }
            previousBottomY = sectionBottomY;
        }

        return previousBottomY > (long)this.minY + 1 && isEdgeOccluded(topState, air) ? previousBottomY : this.minY;
    }

    public boolean update(final ChunkAccess chunk, final int x, final int y, final int z) {
        int upperEdgeY = y + 1;
        int index = index(x, z);
        int currentLowestSourceY = this.get(index);
        if (upperEdgeY < currentLowestSourceY) {
            return false;
        }

        BlockPos topPos = this.mutablePos1.set(x, y + 1, z);
        BlockState topState = chunk.getBlockState(topPos);
        BlockPos middlePos = this.mutablePos2.set(x, y, z);
        BlockState middleState = chunk.getBlockState(middlePos);
        if (this.updateEdge(chunk, index, currentLowestSourceY, topPos, topState, middleState)) {
            return true;
        }

        BlockPos bottomPos = this.mutablePos1.set(x, y - 1, z);
        BlockState bottomState = chunk.getBlockState(bottomPos);
        return this.updateEdge(chunk, index, currentLowestSourceY, middlePos, middleState, bottomState);
    }

    private boolean updateEdge(
        final ChunkAccess chunk,
        final int index,
        final int oldTopEdgeY,
        final BlockPos topPos,
        final BlockState topState,
        final BlockState bottomState
    ) {
        int checkedEdgeY = topPos.getY();
        if (isEdgeOccluded(topState, bottomState)) {
            if (checkedEdgeY > oldTopEdgeY) {
                this.set(index, checkedEdgeY);
                return true;
            }
        } else if (checkedEdgeY == oldTopEdgeY) {
            int x = SectionPos.sectionRelative(topPos.getXAsLong());
            int z = SectionPos.sectionRelative(topPos.getZAsLong());
            this.set(index, this.findLowestSourceY(nonEmptySections(chunk), x, z));
            return true;
        }

        return false;
    }

    private static boolean isEdgeOccluded(final BlockState topState, final BlockState bottomState) {
        if (bottomState.getLightDampening() != 0) {
            return true;
        }

        VoxelShape topShape = LightEngine.getOcclusionShape(topState, Direction.DOWN);
        VoxelShape bottomShape = LightEngine.getOcclusionShape(bottomState, Direction.UP);
        return Shapes.faceShapeOccludes(topShape, bottomShape);
    }

    public int getLowestSourceY(final int x, final int z) {
        int value = this.get(index(x, z));
        return this.extendSourcesBelowWorld(value);
    }

    public int getHighestLowestSourceY() {
        int maxValue = this.minY;
        for (int v : this.sourceMap.values()) {
            if (v > maxValue) {
                maxValue = v;
            }
        }
        return this.extendSourcesBelowWorld(maxValue);
    }

    private void set(final int index, final int value) {
        if (value == this.minY) {
            this.sourceMap.remove(index);
        } else {
            this.sourceMap.put(index, value);
        }
    }

    private int get(final int index) {
        return this.sourceMap.getOrDefault(index, this.minY);
    }

    private int extendSourcesBelowWorld(final int value) {
        return value == this.minY ? Integer.MIN_VALUE : value;
    }

    private static int index(final int x, final int z) {
        return x + z * 16;
    }
}
