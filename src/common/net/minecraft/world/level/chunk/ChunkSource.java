package net.minecraft.world.level.chunk;


import java.io.IOException;
import java.util.Set;
import java.util.function.BooleanSupplier;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.jspecify.annotations.Nullable;

public abstract class ChunkSource implements AutoCloseable, LightChunkGetter {
    public @Nullable LevelChunk getChunk(final int x, final int z, final boolean loadOrGenerate) {
        return (LevelChunk)this.getChunk(x, z, ChunkStatus.FULL, loadOrGenerate);
    }

    /**
     * 🔧 256bit 坐标链：long 版区块获取（超 int 范围时默认返回 null，由子类覆写）。
     *
     * <p>客户端区块缓存已 long 化（协议坐标改 long）⇒ 需要 long 入口。
     */
    public @Nullable LevelChunk getChunk(final long x, final long z, final boolean loadOrGenerate) {
        if ((int)x != x || (int)z != z) {
            return null;
        }

        return this.getChunk((int)x, (int)z, loadOrGenerate);
    }

    public @Nullable LevelChunk getChunkNow(final int x, final int z) {
        return this.getChunk(x, z, false);
    }

    /**
     * 🔧 256bit 坐标链：按区块坐标取已加载区块（超 int 范围 ⇒ 无缓存可取，返回 null）。
     *
     * <p>宽坐标下的区块不在 int 键缓存里 ⇒ 只能走「已加载区块表」；本实现保守返回 null，
     * 由调用方回落（与 vanilla「未加载」语义一致）。
     */
    public @Nullable LevelChunk getChunkNow(final ChunkPos pos) {
        return pos.fitsInInt() ? this.getChunkNow((int)pos.x(), (int)pos.z()) : null;
    }

    /**
     * 🔧 256bit 坐标链：按区块坐标取光照区块（超 int 范围 ⇒ 无缓存可取，返回 null）。
     */
    public @Nullable LightChunk getChunkForLighting(final ChunkPos pos) {
        // 🔧 2^35 突破：宽区块坐标（原 fitsInInt 防护在 2^31 区块外返回 null ⇒ 光照查询失效）
        return this.getChunkForLighting(pos.x(), pos.z());
    }

    @Override
    public @Nullable LightChunk getChunkForLighting(final int x, final int z) {
        // 🔧 2^35 突破：四参 long（2^31 区块外的光照查询）
        return this.getChunk((long)x, (long)z, ChunkStatus.EMPTY, false);
    }

    public boolean hasChunk(final int x, final int z) {
        return this.getChunk(x, z, ChunkStatus.FULL, false) != null;
    }

    public abstract @Nullable ChunkAccess getChunk(int x, int z, ChunkStatus targetStatus, boolean loadOrGenerate);

    /** 🔧 2^35 突破：long 区块坐标四参（超 int 域默认 null，ServerChunkCache 覆写真宽路径）。 */
    public @Nullable ChunkAccess getChunk(final long x, final long z, final ChunkStatus targetStatus, final boolean loadOrGenerate) {
        return (int)x == x && (int)z == z ? this.getChunk((int)x, (int)z, targetStatus, loadOrGenerate) : null;
    }

    public abstract void tick(BooleanSupplier haveTime, final boolean tickChunks);

    /**
     * 🔧 256bit 坐标链：按区块坐标回调空段变化（超 int 范围 ⇒ 无 int 键缓存可更新）。
     */
    public void onSectionEmptinessChanged(final ChunkPos pos, final int sectionY, final boolean empty) {
        if (pos.fitsInInt()) {
            this.onSectionEmptinessChanged((int) pos.x(), sectionY, (int) pos.z(), empty);
        }
    }

    public void onSectionEmptinessChanged(final int sectionX, final int sectionY, final int sectionZ, final boolean empty) {
    }

    public abstract String gatherStats();

    public abstract int getLoadedChunksCount();

    @Override
    public void close() throws IOException {
    }

    public abstract LevelLightEngine getLightEngine();

    public void setSpawnSettings(final boolean spawnEnemies) {
    }

    public boolean updateChunkForced(final ChunkPos pos, final boolean forced) {
        return false;
    }

    public Set<ChunkPos> getForceLoadedChunks() {
        return Set.of();
    }
}