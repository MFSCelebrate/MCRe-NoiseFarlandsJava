package net.minecraft.client.multiplayer;

import com.mojang.logging.LogUtils;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.minecraft.client.Minecraft;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLevelChunkPacketData;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

@OnlyIn(Dist.CLIENT)
public class ClientChunkCache extends ChunkSource {
    private static final Logger LOGGER = LogUtils.getLogger();
    private final LevelChunk emptyChunk;
    private final LevelLightEngine lightEngine;
    private volatile ClientChunkCache.Storage storage;
    private final ClientLevel level;

    public ClientChunkCache(final ClientLevel level, final int serverChunkRadius) {
        this.level = level;
        this.emptyChunk = new EmptyLevelChunk(level, new ChunkPos(0, 0), level.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS));
        this.lightEngine = new LevelLightEngine(this, true, level.dimensionType().hasSkyLight());
        this.storage = new ClientChunkCache.Storage(calculateStorageRange(serverChunkRadius));
    }

    @Override
    public LevelLightEngine getLightEngine() {
        return this.lightEngine;
    }

    /**
     * 🔧 256bit 坐标链：区块坐标按 long 比较（去掉 {@code fitsInInt} 门禁——宽坐标区块同样有效）。
     */
    private static boolean isValidChunk(final @Nullable LevelChunk chunk, final long x, final long z) {
        if (chunk == null) {
            return false;
        }

        ChunkPos pos = chunk.getPos();
        return pos.x() == x && pos.z() == z;
    }

    public void drop(final ChunkPos pos) {
        // 🔧 256bit 坐标链：区块坐标用 long（(int) 强转会静默镜像到错误槽位）
        if (this.storage.inRange(pos.x(), pos.z())) {
            int index = this.storage.getIndex(pos.x(), pos.z());
            LevelChunk currentChunk = this.storage.getChunk(index);
            if (isValidChunk(currentChunk, pos.x(), pos.z())) {
                this.storage.drop(index, currentChunk);
            }
        }
    }

    @Override
    public @Nullable LevelChunk getChunk(final long x, final long z, final boolean loadOrGenerate) {
        // 🔧 256bit 坐标链：long 版区块获取（Storage 已 long 化 ⇒ 超界也能查）
        if (this.storage.inRange(x, z)) {
            LevelChunk chunk = this.storage.getChunk(this.storage.getIndex(x, z));
            if (isValidChunk(chunk, x, z)) {
                return chunk;
            }
        }

        return loadOrGenerate ? this.emptyChunk : null;
    }

    /**
     * 🔧 256bit 坐标链：按 ChunkPos 获取（超 int 范围也能查，供渲染/实体 tick）。
     */
    @Override
    public @Nullable LevelChunk getChunkNow(final ChunkPos pos) {
        return this.storage.inRange(pos.x(), pos.z())
            ? this.storage.getChunk(this.storage.getIndex(pos.x(), pos.z()))
            : null;
    }

    @Override
    public @Nullable LevelChunk getChunkForLighting(final ChunkPos pos) {
        return this.getChunk(pos.x(), pos.z(), false);
    }

    public @Nullable LevelChunk getChunk(final int x, final int z, final ChunkStatus targetStatus, final boolean loadOrGenerate) {
        if (this.storage.inRange(x, z)) {
            LevelChunk chunk = this.storage.getChunk(this.storage.getIndex(x, z));
            if (isValidChunk(chunk, x, z)) {
                return chunk;
            }
        }

        return loadOrGenerate ? this.emptyChunk : null;
    }

    /**
     * 🔧 2^35 突破：宽区块坐标四参覆写（原 ChunkSource default 在超 int 域直接短路返回 null
     * ⇒ Level.getChunk(long,long) require=true 抛 "Should always be able to create a chunk!"）。
     * Storage 已 long 化 ⇒ 与 int 版同实现，超界同样可查（客户端宽路径补全——服务端 ServerChunkCache 已有覆写）。
     */
    @Override
    public @Nullable LevelChunk getChunk(final long x, final long z, final ChunkStatus targetStatus, final boolean loadOrGenerate) {
        if (this.storage.inRange(x, z)) {
            LevelChunk chunk = this.storage.getChunk(this.storage.getIndex(x, z));
            if (isValidChunk(chunk, x, z)) {
                return chunk;
            }
        }

        return loadOrGenerate ? this.emptyChunk : null;
    }

    @Override
    public BlockGetter getLevel() {
        return this.level;
    }

    public void replaceBiomes(final int chunkX, final int chunkZ, final FriendlyByteBuf readBuffer) {
        if (!this.storage.inRange(chunkX, chunkZ)) {
            LOGGER.warn("Ignoring chunk since it's not in the view range: {}, {}", chunkX, chunkZ);
        } else {
            int index = this.storage.getIndex(chunkX, chunkZ);
            LevelChunk chunk = this.storage.chunks.get(index);
            if (!isValidChunk(chunk, chunkX, chunkZ)) {
                LOGGER.warn("Ignoring chunk since it's not present: {}, {}", chunkX, chunkZ);
            } else {
                chunk.replaceBiomes(readBuffer);
            }
        }
    }

    /** 🔧 256bit 坐标链：区块坐标用 long（协议已 long 化）。 */
    public @Nullable LevelChunk replaceWithPacketData(
        final long chunkX,
        final long chunkZ,
        final FriendlyByteBuf readBuffer,
        final Map<Heightmap.Types, long[]> heightmaps,
        final Consumer<ClientboundLevelChunkPacketData.BlockEntityTagOutput> blockEntities
    ) {
        if (!this.storage.inRange(chunkX, chunkZ)) {
            LOGGER.warn("Ignoring chunk since it's not in the view range: {}, {}", chunkX, chunkZ);
            return null;
        }

        int index = this.storage.getIndex(chunkX, chunkZ);
        LevelChunk chunk = this.storage.chunks.get(index);
        ChunkPos pos = new ChunkPos(chunkX, chunkZ);
        if (!isValidChunk(chunk, chunkX, chunkZ)) {
            chunk = new LevelChunk(this.level, pos);
            chunk.replaceWithPacketData(readBuffer, heightmaps, blockEntities);
            this.storage.replace(index, chunk);
        } else {
            chunk.replaceWithPacketData(readBuffer, heightmaps, blockEntities);
            this.storage.refreshEmptySections(chunk);
        }

        this.level.onChunkLoaded(pos);
        return chunk;
    }

    @Override
    public void tick(final BooleanSupplier haveTime, final boolean tickChunks) {
    }

    /** 🔧 256bit 坐标链：视图中心用 long 区块坐标。 */
    public void updateViewCenter(final long x, final long z) {
        this.storage.viewCenterX = x;
        this.storage.viewCenterZ = z;
    }

    public void updateViewRadius(final int viewRange) {
        int chunkRadius = this.storage.chunkRadius;
        int newChunkRadius = calculateStorageRange(viewRange);
        if (chunkRadius != newChunkRadius) {
            ClientChunkCache.Storage newStorage = new ClientChunkCache.Storage(newChunkRadius);
            newStorage.viewCenterX = this.storage.viewCenterX;
            newStorage.viewCenterZ = this.storage.viewCenterZ;

            for (int i = 0; i < this.storage.chunks.length(); i++) {
                LevelChunk chunk = this.storage.chunks.get(i);
                if (chunk != null) {
                    ChunkPos pos = chunk.getPos();
                    if (newStorage.inRange(pos.x(), pos.z())) {
                        newStorage.replace(newStorage.getIndex(pos.x(), pos.z()), chunk);
                    }
                }
            }

            this.storage = newStorage;
        }
    }

    private static int calculateStorageRange(final int viewRange) {
        return Math.max(2, viewRange) + 3;
    }

    @Override
    public String gatherStats() {
        return this.storage.chunks.length() + ", " + this.getLoadedChunksCount();
    }

    @Override
    public int getLoadedChunksCount() {
        return this.storage.chunkCount;
    }

    @Override
    public void onLightUpdate(final LightLayer layer, final SectionPos pos) {
        // 🔧 2^35 突破：wide section 的 x()/z() 走 toIntExact 抛 ArithmeticException——setSectionDirty long 版
        Minecraft.getInstance().levelExtractor.setSectionDirty(pos.xExact().toLong(), pos.y(), pos.zExact().toLong());
    }

    public Set<SectionPos> addedEmptySections() {
        return this.storage.addedEmptySections[this.storage.updatingSetsIndex];
    }

    public Set<SectionPos> removedEmptySections() {
        return this.storage.removedEmptySections[this.storage.updatingSetsIndex];
    }

    public Set<ChunkPos> addedLoadedChunks() {
        return this.storage.addedLoadedChunks[this.storage.updatingSetsIndex];
    }

    public Set<ChunkPos> removedLoadedChunks() {
        return this.storage.removedLoadedChunks[this.storage.updatingSetsIndex];
    }

    public void flipUpdateTrackingSets() {
        this.storage.updatingSetsIndex = (this.storage.updatingSetsIndex + 1) % 2;
        this.storage.addedEmptySections[this.storage.updatingSetsIndex].clear();
        this.storage.removedEmptySections[this.storage.updatingSetsIndex].clear();
        this.storage.addedLoadedChunks[this.storage.updatingSetsIndex].clear();
        this.storage.removedLoadedChunks[this.storage.updatingSetsIndex].clear();
    }

    @Override
    public void onSectionEmptinessChanged(final int sectionX, final int sectionY, final int sectionZ, final boolean empty) {
        this.storage.onSectionEmptinessChanged(sectionX, sectionY, sectionZ, empty);
    }

    @OnlyIn(Dist.CLIENT)
    private final class Storage {
        private static final int UPDATE_TRACKING_BUFFERS = 2;
        private final AtomicReferenceArray<@Nullable LevelChunk> chunks;
        private final Set<SectionPos>[] addedEmptySections = new Set[2];
        private final Set<SectionPos>[] removedEmptySections = new Set[2];
        private final Set<ChunkPos>[] addedLoadedChunks = new Set[2];
        private final Set<ChunkPos>[] removedLoadedChunks = new Set[2];
        private int updatingSetsIndex;
        private final int chunkRadius;
        private final int viewRange;
        private volatile long viewCenterX;
        private volatile long viewCenterZ;
        private int chunkCount;

        private Storage(final int chunkRadius) {
            this.chunkRadius = chunkRadius;
            this.viewRange = chunkRadius * 2 + 1;
            this.chunks = new AtomicReferenceArray<>(this.viewRange * this.viewRange);

            for (int i = 0; i < 2; i++) {
                this.addedEmptySections[i] = new HashSet<>();
                this.removedEmptySections[i] = new HashSet<>();
                this.addedLoadedChunks[i] = new HashSet<>();
                this.removedLoadedChunks[i] = new HashSet<>();
            }
        }

        /** 🔧 256bit 坐标链：槽位索引按 long 绝对坐标取模（超 int 范围也不会镜像）。 */
        private int getIndex(final long chunkX, final long chunkZ) {
            return Math.floorMod(chunkZ, this.viewRange) * this.viewRange + Math.floorMod(chunkX, this.viewRange);
        }

        private void replace(final int index, final @Nullable LevelChunk newChunk) {
            LevelChunk removedChunk = this.chunks.getAndSet(index, newChunk);
            if (removedChunk != null) {
                this.chunkCount--;
                this.onChunkRemoved(removedChunk);
                ClientChunkCache.this.level.unload(removedChunk);
            }

            if (newChunk != null) {
                this.chunkCount++;
                this.onChunkAdded(newChunk);
            }
        }

        private void drop(final int index, final LevelChunk oldChunk) {
            if (this.chunks.compareAndSet(index, oldChunk, null)) {
                this.chunkCount--;
                this.onChunkRemoved(oldChunk);
            }

            ClientChunkCache.this.level.unload(oldChunk);
        }

        public void onSectionEmptinessChanged(final int sectionX, final int sectionY, final int sectionZ, final boolean empty) {
            if (this.inRange(sectionX, sectionZ)) {
                SectionPos sectionNode = SectionPos.of(sectionX, sectionY, sectionZ);
                if (empty) {
                    this.addedEmptySections[this.updatingSetsIndex].add(sectionNode);
                } else {
                    this.removedEmptySections[this.updatingSetsIndex].add(sectionNode);
                }
            }
        }

        private void onChunkRemoved(final LevelChunk chunk) {
            ChunkPos chunkPos = chunk.getPos();
            this.removedLoadedChunks[this.updatingSetsIndex].add(chunkPos);
            // 🔧 MCRe：遍历「无限仓库」全部 section（绝对 sectionY）——原版用窗口数组，
            // 会漏掉窗口外的 section（分带生成的高 Y 带 / 玩家在高 Y 放置的方块）
            forEachSection(chunk, (sectionY, section) -> this.removedEmptySections[this.updatingSetsIndex]
                    .add(SectionPos.of(chunkPos.x(), sectionY, chunkPos.z())));
        }

        private void onChunkAdded(final LevelChunk chunk) {
            ChunkPos chunkPos = chunk.getPos();
            this.addedLoadedChunks[this.updatingSetsIndex].add(chunkPos);
            forEachSection(chunk, (sectionY, section) -> {
                if (section.hasOnlyAir()) {
                    this.addedEmptySections[this.updatingSetsIndex]
                        .add(SectionPos.of(chunkPos.x(), sectionY, chunkPos.z()));
                }
            });
        }

        private void refreshEmptySections(final LevelChunk chunk) {
            ChunkPos chunkPos = chunk.getPos();
            forEachSection(chunk, (sectionY, section) -> {
                // 🔧 256bit 坐标链：用 ChunkPos 版（(int) 强转会镜像到错误节坐标）
                SectionPos sectionNode = SectionPos.of(chunkPos, sectionY);
                if (section.hasOnlyAir()) {
                    this.addedEmptySections[this.updatingSetsIndex].add(sectionNode);
                } else {
                    this.removedEmptySections[this.updatingSetsIndex].add(sectionNode);
                }
            });
        }

        /** 🔧 MCRe：遍历区块全部 section（无限仓库的绝对 sectionY + section），窗口内外都覆盖。 */
        private static void forEachSection(
                final LevelChunk chunk, final java.util.function.BiConsumer<Integer, LevelChunkSection> action
        ) {
            if (chunk instanceof net.minecraft.world.level.chunk.WindowedChunk windowed) {
                for (java.util.Map.Entry<Integer, LevelChunkSection> entry : windowed.windowedAllSections().entrySet()) {
                    action.accept(entry.getKey(), entry.getValue());
                }
            } else {
                LevelChunkSection[] sections = chunk.getSections();
                for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
                    action.accept(chunk.getSectionYFromSectionIndex(sectionIndex), sections[sectionIndex]);
                }
            }
        }

        /** 🔧 256bit 坐标链：视距判定用 long 区块坐标。 */
        private boolean inRange(final long chunkX, final long chunkZ) {
            return Math.abs(chunkX - this.viewCenterX) <= this.chunkRadius && Math.abs(chunkZ - this.viewCenterZ) <= this.chunkRadius;
        }

        public @Nullable LevelChunk getChunk(final int index) {
            return this.chunks.get(index);
        }

        private void dumpChunks(final String file) {
            try (FileOutputStream stream = new FileOutputStream(file)) {
                int chunkRadius = ClientChunkCache.this.storage.chunkRadius;

                for (long z = this.viewCenterZ - chunkRadius; z <= this.viewCenterZ + chunkRadius; z++) {
                    for (long x = this.viewCenterX - chunkRadius; x <= this.viewCenterX + chunkRadius; x++) {
                        LevelChunk chunk = ClientChunkCache.this.storage.chunks.get(ClientChunkCache.this.storage.getIndex(x, z));
                        if (chunk != null) {
                            ChunkPos pos = chunk.getPos();
                            stream.write((pos.x() + "\t" + pos.z() + "\t" + chunk.isEmpty() + "\n").getBytes(StandardCharsets.UTF_8));
                        }
                    }
                }
            } catch (IOException e) {
                ClientChunkCache.LOGGER.error("Failed to dump chunks to file {}", file, e);
            }
        }
    }
}
