package net.minecraft.world.level.chunk;



import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;

public class BulkSectionAccess implements AutoCloseable {
    private final LevelAccessor level;
    private final Map<SectionPos, LevelChunkSection> acquiredSections = new HashMap<>();
    private @Nullable LevelChunkSection lastSection;
    private SectionPos lastSectionKey;

    public BulkSectionAccess(final LevelAccessor level) {
        this.level = level;
    }

    public @Nullable LevelChunkSection getSection(final BlockPos pos) {
        int sectionIndex = this.level.getSectionIndex(pos.getY());
        if (sectionIndex >= 0 && sectionIndex < this.level.getSectionsCount()) {
            SectionPos sectionKey = SectionPos.of(pos);
            if (this.lastSection == null || !sectionKey.equals(this.lastSectionKey)) {
                this.lastSection = this.acquiredSections.computeIfAbsent(sectionKey, key -> {
                    // 🔧 256bit 坐标链：宽 pos 的区块定位走 XAsLong
                    // 🔧 2^35 突破：区块坐标 long（原 (int) 强转在 2^31 区块外溢出 ⇒ getChunk(-2147483648) ⇒ No generation chunk）
                    ChunkAccess chunk = this.level.getChunk(
                        SectionPos.blockToSectionCoord(pos.getXAsLong()), SectionPos.blockToSectionCoord(pos.getZAsLong()), ChunkStatus.FULL, false);
                    if (chunk == null) {
                        return null;
                    }
                    LevelChunkSection result = chunk.getSection(sectionIndex);
                    result.acquire();
                    return result;
                });
                this.lastSectionKey = sectionKey;
            }

            return this.lastSection;
        } else {
            return null;
        }
    }

    public BlockState getBlockState(final BlockPos pos) {
        LevelChunkSection section = this.getSection(pos);
        if (section == null) {
            return Blocks.AIR.defaultBlockState();
        }

        int sectionRelativeX = SectionPos.sectionRelative(pos.getXAsLong());
        int sectionRelativeY = SectionPos.sectionRelative(pos.getY());
        int sectionRelativeZ = SectionPos.sectionRelative(pos.getZAsLong());
        return section.getBlockState(sectionRelativeX, sectionRelativeY, sectionRelativeZ);
    }

    @Override
    public void close() {
        for (LevelChunkSection section : this.acquiredSections.values()) {
            section.release();
        }
    }
}