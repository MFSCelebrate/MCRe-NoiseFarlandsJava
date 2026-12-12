package net.minecraft.world.level;

import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import org.jspecify.annotations.Nullable;

public interface WorldGenLevel extends ServerLevelAccessor {
    long getSeed();

    default boolean ensureCanWrite(final BlockPos pos) {
        return true;
    }

    default void setCurrentlyGenerating(final @Nullable Supplier<String> currentlyGenerating) {
    }

    /** 🔧 256bit 坐标链：宽 XZ 的高度图查询（编译锚点；int 域内与 int 版等价）。
     *  运行时由 WorldGenRegion 覆写为真宽查询（long 区块定位 + 局部差值）。 */
    default int getHeight(final net.minecraft.world.level.levelgen.Heightmap.Types type, final long x, final long z) {
        return this.getHeight(type, (int) x, (int) z);
    }
}