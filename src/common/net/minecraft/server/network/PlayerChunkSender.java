package net.minecraft.server.network;

import com.google.common.collect.Comparators;
import com.mojang.logging.LogUtils;


import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.List;
import java.util.Objects;
import net.minecraft.SharedConstants;
import net.minecraft.network.protocol.game.ClientboundChunkBatchFinishedPacket;
import net.minecraft.network.protocol.game.ClientboundChunkBatchStartPacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import org.slf4j.Logger;

public class PlayerChunkSender {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final float MIN_CHUNKS_PER_TICK = 0.01F;
    public static final float MAX_CHUNKS_PER_TICK = 64.0F;
    private static final float START_CHUNKS_PER_TICK = 9.0F;
    private static final int MAX_UNACKNOWLEDGED_BATCHES = 10;
    private final Set<ChunkPos> pendingChunks = new HashSet<>();
    private final boolean memoryConnection;
    private float desiredChunksPerTick = 9.0F;
    private float batchQuota;
    /** 🔧 256bit 诊断：状态日志的时间戳（每 10 秒一次）。 */
    private long lastStateLogTime;
    /** 🔧 死锁修复第二轮诊断：tryBeginExternalWrite 失败累计（分带生成的「生成式独占」挡发区块的次数）。
     *  「Server Chunks 增长但 Client 零增长」时：此值快速增长 = 分带占用主因；不增长 = 看 tick 是否被卡。 */
    private long externalWriteBlockedTotal;
    private int unacknowledgedBatches;
    private int maxUnacknowledgedBatches = 1;

    public PlayerChunkSender(final boolean memoryConnection) {
        this.memoryConnection = memoryConnection;
    }

    public void markChunkPendingToSend(final LevelChunk chunk) {
        this.pendingChunks.add(chunk.getPos());
    }

    public void dropChunk(final ServerPlayer player, final ChunkPos pos) {
        if (!this.pendingChunks.remove(pos) && player.isAlive()) {
            player.connection.send(new ClientboundForgetLevelChunkPacket(pos));
        }
    }

    public void sendNextChunks(final ServerPlayer player) {
        // 🔧 256bit 诊断：每 10 秒打印一次发送状态（pendingChunks/batchQuota/unacknowledgedBatches）
        //    ⇒ 复测时直接看「服务端是否在发区块」「卡在哪个条件」
        // 🔧 死锁修复第二轮诊断（2026-12-12）：改为无条件打印 + 新增 extWriteBlocked 计数——
        //    「Server Chunks 增长但 Client 零增长」的三大候选：①分带生成占用（tryBeginExternalWrite 失败）
        //    ②Server thread 残余卡点（tick 不跑）③客户端确认限速（unacknowledgedBatches 顶格）。
        if (System.currentTimeMillis() - this.lastStateLogTime > 10_000L) {
            this.lastStateLogTime = System.currentTimeMillis();
            LOGGER.info(
                "[MCRe][256bit-diag] ChunkSender 状态: pendingChunks={}, batchQuota={}, unacknowledgedBatches={}/{}, desiredChunksPerTick={}, playerChunk={}, extWriteBlocked={}",
                this.pendingChunks.size(), String.format("%.2f", this.batchQuota),
                this.unacknowledgedBatches, this.maxUnacknowledgedBatches,
                String.format("%.2f", this.desiredChunksPerTick), player.chunkPosition(),
                this.externalWriteBlockedTotal
            );
        }

        if (this.unacknowledgedBatches < this.maxUnacknowledgedBatches) {
            float maxBatchSize = Math.max(1.0F, this.desiredChunksPerTick);
            this.batchQuota = Math.min(this.batchQuota + this.desiredChunksPerTick, maxBatchSize);
            if (!(this.batchQuota < 1.0F)) {
                if (!this.pendingChunks.isEmpty()) {
                    ServerLevel level = player.level();
                    ChunkMap chunkMap = level.getChunkSource().chunkMap;
                    List<LevelChunk> chunksToSend = this.collectChunksToSend(chunkMap, player.chunkPosition());
                    if (!chunksToSend.isEmpty()) {
                        // 🔧 256bit 诊断：实际发送的区块坐标（下发链追踪）
                        LOGGER.debug("[MCRe][256bit-diag] sendChunk batch: {} 个区块（{} ~ {}）",
                            chunksToSend.size(),
                            chunksToSend.isEmpty() ? "?" : chunksToSend.get(0).getPos(),
                            chunksToSend.isEmpty() ? "?" : chunksToSend.get(chunksToSend.size() - 1).getPos()
                        );
                        ServerGamePacketListenerImpl connection = player.connection;
                        this.unacknowledgedBatches++;
                        connection.send(ClientboundChunkBatchStartPacket.INSTANCE);

                        // 🔧 MCRe：发包会**序列化区块**（PalettedContainer.write 内部 acquire/release，会重建 palette）
                        //   → 与分带生成（worker 线程写同一 LevelChunk）并发会触发
                        //   "Accessing PalettedContainer from multiple threads" 崩溃。
                        //   故收集阶段已申请写入仲裁（拿不到的区块放回队列、下 tick 再发），这里发送完必须释放。
                        try {
                            for (LevelChunk chunk : chunksToSend) {
                                sendChunk(connection, level, chunk);
                            }
                        } finally {
                            for (LevelChunk chunk : chunksToSend) {
                                chunk.endExternalWrite();
                            }
                        }

                        connection.send(new ClientboundChunkBatchFinishedPacket(chunksToSend.size()));
                        this.batchQuota = this.batchQuota - chunksToSend.size();
                    }
                }
            }
        }
    }

    /** 🔧 256bit 坐标链：已就「区块坐标超出协议 long 范围」告警过一次（避免刷屏）。 */
    private static final java.util.concurrent.atomic.AtomicBoolean WARNED_PROTOCOL_RANGE = new java.util.concurrent.atomic.AtomicBoolean();

    private static void sendChunk(final ServerGamePacketListenerImpl connection, final ServerLevel level, final LevelChunk chunk) {
        final ChunkPos pos = chunk.getPos();

        // 🔧 256bit 坐标链：协议已 long 化 ⇒ 远区块照常下发；
        //    只有触及 signed-64-bit 硬边界（理论上不可达）才跳过并告警
        if (pos.x() == Long.MIN_VALUE || pos.z() == Long.MIN_VALUE) {
            if (WARNED_PROTOCOL_RANGE.compareAndSet(false, true)) {
                LOGGER.warn(
                    "[MCRe] Chunk {} reached the signed-64-bit protocol coordinate boundary; it will not be sent to clients.",
                    pos
                );
            }

            return;
        }

        connection.send(new ClientboundLevelChunkWithLightPacket(chunk, level.getLightEngine(), null, null));
        if (SharedConstants.DEBUG_VERBOSE_SERVER_EVENTS) {
            LOGGER.debug("SEN {}", pos);
        }

        level.debugSynchronizers().startTrackingChunk(connection.player, chunk.getPos());
    }

    private List<LevelChunk> collectChunksToSend(final ChunkMap chunkMap, final ChunkPos playerPos) {
        int maxBatchSize = Mth.floor(this.batchQuota);
        List<LevelChunk> chunks;
        if (!this.memoryConnection && this.pendingChunks.size() > maxBatchSize) {
            chunks = this.pendingChunks
                .stream()
                .collect(Comparators.least(maxBatchSize, Comparator.comparingLong(playerPos::distanceSquared)))
                .stream()
                .map(chunkMap::getChunkToSend)
                .filter(Objects::nonNull)
                .toList();
        } else {
            chunks = this.pendingChunks
                .stream()
                .map(chunkMap::getChunkToSend)
                .filter(Objects::nonNull)
                .sorted(Comparator.comparingLong(chunkx -> playerPos.distanceSquared(chunkx.getPos())))
                .toList();
        }

        // 🔧 MCRe：申请写入仲裁（与分带生成的「生成式独占」互斥）
        //   · 拿不到 → 分带正在写这个区块 → **放回 pendingChunks**，本 tick 不发，下 tick 再试
        //   · 拿得到 → 持有仲裁直到发包结束（发送阶段 finally 释放）
        final List<LevelChunk> sendable = new ArrayList<>(chunks.size());

        for (LevelChunk chunk : chunks) {
            if (chunk.tryBeginExternalWrite()) {
                sendable.add(chunk);
            } else {
                this.pendingChunks.add(chunk.getPos());
                this.externalWriteBlockedTotal++;  // 🔧 死锁修复第二轮诊断：分带占用计数
            }
        }

        for (LevelChunk chunk : sendable) {
            this.pendingChunks.remove(chunk.getPos());
        }

        return sendable;
    }

    public void onChunkBatchReceivedByClient(final float desiredChunksPerTick) {
        this.unacknowledgedBatches--;
        if (this.unacknowledgedBatches < 0) {
            this.unacknowledgedBatches = 0;
        }

        this.desiredChunksPerTick = Double.isNaN(desiredChunksPerTick) ? 0.01F : Mth.clamp(desiredChunksPerTick, 0.01F, 64.0F);
        if (this.unacknowledgedBatches == 0) {
            this.batchQuota = 1.0F;
        }

        this.maxUnacknowledgedBatches = 10;
    }

    public boolean isPending(final ChunkPos pos) {
        return this.pendingChunks.contains(pos);
    }
}