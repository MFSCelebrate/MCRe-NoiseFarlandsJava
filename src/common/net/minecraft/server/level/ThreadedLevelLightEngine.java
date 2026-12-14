package net.minecraft.server.level;

import com.mojang.datafixers.util.Pair;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectList;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntSupplier;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Util;
import net.minecraft.util.thread.ConsecutiveExecutor;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import test.DebugAssertions.OwnerThreadAssertion;

public class ThreadedLevelLightEngine extends LevelLightEngine implements AutoCloseable {
   public static final int DEFAULT_BATCH_SIZE = 1000;
   private static final Logger LOGGER = LogUtils.getLogger();
   private final ConsecutiveExecutor consecutiveExecutor;
   private final ObjectList<Pair<ThreadedLevelLightEngine.TaskType, Runnable>> lightTasks = new ObjectArrayList();
   private final List<CompletableFuture<Map<ChunkPos, BandLightChanges>>> bandRelights = new ArrayList<>();
   private final ChunkMap chunkMap;
   private final ChunkTaskDispatcher taskDispatcher;
   private final int taskPerBatch = 1000;
   private final AtomicBoolean scheduled = new AtomicBoolean();

   public ThreadedLevelLightEngine(
      final LightChunkGetter lightChunkGetter,
      final ChunkMap chunkMap,
      final boolean hasSkyLight,
      final ConsecutiveExecutor consecutiveExecutor,
      final ChunkTaskDispatcher taskDispatcher
   ) {
      super(lightChunkGetter, true, hasSkyLight);
      this.chunkMap = chunkMap;
      this.taskDispatcher = taskDispatcher;
      this.consecutiveExecutor = consecutiveExecutor;
   }

   @Override
   public void close() {
   }

   @Override
   public int runLightUpdates() {
      throw (UnsupportedOperationException)Util.pauseInIde(new UnsupportedOperationException("Ran automatically on a different thread!"));
   }

   @Override
   public void checkBlock(final BlockPos pos) {
      BlockPos immutable = pos.immutable();
      this.addTask(
         ChunkPos.containing(immutable),
         ThreadedLevelLightEngine.TaskType.PRE_UPDATE,
         Util.name(() -> super.checkBlock(immutable), () -> "checkBlock " + immutable)
      );
   }

   protected void updateChunkStatus(final ChunkPos pos) {
      this.addTask(pos, () -> 0, ThreadedLevelLightEngine.TaskType.PRE_UPDATE, Util.name(() -> {
         super.clearColumnLightData(pos);
      }, () -> "updateChunkStatus " + pos + " true"));
   }

   @Override
   public void updateSectionStatus(final SectionPos pos, final boolean sectionEmpty) {
      this.addTask(
         pos.chunk(),
         () -> 0,
         ThreadedLevelLightEngine.TaskType.PRE_UPDATE,
         Util.name(() -> super.updateSectionStatus(pos, sectionEmpty), () -> "updateSectionStatus " + pos + " " + sectionEmpty)
      );
   }

   @Override
   public void propagateLightSources(final ChunkPos pos) {
      this.addTask(pos, ThreadedLevelLightEngine.TaskType.PRE_UPDATE, Util.name(() -> super.propagateLightSources(pos), () -> "propagateLight " + pos));
   }

   @Override
   public void setLightEnabled(final ChunkPos pos, final boolean enable) {
      this.addTask(
         pos, ThreadedLevelLightEngine.TaskType.PRE_UPDATE, Util.name(() -> super.setLightEnabled(pos, enable), () -> "enableLight " + pos + " " + enable)
      );
   }

   @Override
   public void queueSectionData(final LightLayer layer, final SectionPos pos, final @Nullable DataLayer data) {
      this.addTask(
         pos.chunk(),
         () -> 0,
         ThreadedLevelLightEngine.TaskType.PRE_UPDATE,
         Util.name(() -> super.queueSectionData(layer, pos, data), () -> "queueData " + pos)
      );
   }

   private void addTask(final ChunkPos pos, final ThreadedLevelLightEngine.TaskType type, final Runnable runnable) {
      this.addTask(pos, this.chunkMap.getChunkQueueLevel(pos), type, runnable);
   }

   private void addTask(final ChunkPos pos, final IntSupplier level, final ThreadedLevelLightEngine.TaskType type, final Runnable runnable) {
      this.taskDispatcher.submit(() -> {
         this.lightTasks.add(Pair.of(type, runnable));
         if (this.lightTasks.size() >= 1000) {
            this.runUpdate();
         }
      }, pos, level);
   }

   @Override
   public void retainData(final ChunkPos pos, final boolean retain) {
      this.addTask(pos, () -> 0, ThreadedLevelLightEngine.TaskType.PRE_UPDATE, Util.name(() -> super.retainData(pos, retain), () -> "retainData " + pos));
   }

   public CompletableFuture<ChunkAccess> initializeLight(final ChunkAccess chunk, final boolean lighted) {
      ChunkPos pos = chunk.getPos();
      this.addTask(pos, ThreadedLevelLightEngine.TaskType.PRE_UPDATE, Util.name(() -> {
         for (var entry : chunk.windowedAllSections().entrySet()) {
            if (!entry.getValue().hasOnlyAir()) {
               super.updateSectionStatus(SectionPos.of(pos, entry.getKey()), false);
            }
         }
      }, () -> "initializeLight: " + pos));
      return CompletableFuture.supplyAsync(() -> {
         super.setLightEnabled(pos, lighted);
         super.retainData(pos, false);
         return chunk;
      }, r -> this.addTask(pos, ThreadedLevelLightEngine.TaskType.POST_UPDATE, r));
   }

   public CompletableFuture<ChunkAccess> lightChunk(final ChunkAccess centerChunk, final boolean lighted) {
      ChunkPos pos = centerChunk.getPos();
      centerChunk.setLightCorrect(false);
      this.addTask(pos, ThreadedLevelLightEngine.TaskType.PRE_UPDATE, Util.name(() -> {
         if (!lighted) {
            super.propagateLightSources(pos);
         }

         if (SharedConstants.DEBUG_VERBOSE_SERVER_EVENTS) {
            LOGGER.debug("LIT {}", pos);
         }
      }, () -> "lightChunk " + pos + " " + lighted));
      return CompletableFuture.supplyAsync(() -> {
         centerChunk.setLightCorrect(true);
         return centerChunk;
      }, r -> this.addTask(pos, ThreadedLevelLightEngine.TaskType.POST_UPDATE, r));
   }

   public CompletableFuture<Map<ChunkPos, BandLightChanges>> lightGeneratedSections(
      final ChunkAccess chunk, final int minSectionY, final int maxSectionY
   ) {
      ChunkPos pos = chunk.getPos();
      CompletableFuture<Map<ChunkPos, BandLightChanges>> updated = new CompletableFuture<>();
      this.addTask(pos, ThreadedLevelLightEngine.TaskType.PRE_UPDATE, Util.name(() -> {
         try {
            this.updateGeneratedSectionLight(chunk, minSectionY, maxSectionY);
            this.bandRelights.add(updated);
         } catch (RuntimeException e) {
            updated.completeExceptionally(e);
         }
      }, () -> "lightGeneratedSections " + pos));
      return updated;
   }

   public void tryScheduleUpdate() {
      if ((!this.lightTasks.isEmpty() || super.hasLightWork()) && this.scheduled.compareAndSet(false, true)) {
         this.consecutiveExecutor.schedule(() -> {
            this.runUpdate();
            this.scheduled.set(false);
         });
      }
   }

   private void runUpdate() {
      OwnerThreadAssertion.assertExclusiveOwner(this, "ThreadedLevelLightEngine.runUpdate 光照 drain");

      try {
         this.runUpdateTasks();
      } finally {
         OwnerThreadAssertion.releaseExclusiveOwner(this);
      }
   }

   private void runUpdateTasks() {
      int totalSize = Math.min(this.lightTasks.size(), 1000);
      ObjectListIterator<Pair<ThreadedLevelLightEngine.TaskType, Runnable>> iterator = this.lightTasks.iterator();

      int count;
      for (count = 0; iterator.hasNext() && count < totalSize; count++) {
         Pair<ThreadedLevelLightEngine.TaskType, Runnable> task = (Pair<ThreadedLevelLightEngine.TaskType, Runnable>)iterator.next();
         if (task.getFirst() == ThreadedLevelLightEngine.TaskType.PRE_UPDATE) {
            task.getSecond().run();
         }
      }

      iterator.back(count);
      if (this.bandRelights.isEmpty()) {
         super.runLightUpdates();
      } else {
         Map<ChunkPos, BandLightChanges> published = new HashMap<>();
         super.runLightUpdates((layer, section) -> {
            BandLightChanges changes = published.computeIfAbsent(section.chunk(), key -> new BandLightChanges());
            (layer == LightLayer.SKY ? changes.skySections() : changes.blockSections()).add(section.y());
         });
         // 只在两种光照都已发布后完成任务，重发方可用同一次更新的绝对 sectionY。
         Map<ChunkPos, BandLightChanges> changes = Map.copyOf(published);
         this.bandRelights.forEach(future -> future.complete(changes));
         this.bandRelights.clear();
      }

      for (int var5 = 0; iterator.hasNext() && var5 < totalSize; var5++) {
         Pair<ThreadedLevelLightEngine.TaskType, Runnable> task = (Pair<ThreadedLevelLightEngine.TaskType, Runnable>)iterator.next();
         if (task.getFirst() == ThreadedLevelLightEngine.TaskType.POST_UPDATE) {
            task.getSecond().run();
         }

         iterator.remove();
      }
   }

   public CompletableFuture<?> waitForPendingTasks(final ChunkPos pos) {
      return CompletableFuture.runAsync(() -> {}, r -> this.addTask(pos, ThreadedLevelLightEngine.TaskType.POST_UPDATE, r));
   }

   public record BandLightChanges(LongOpenHashSet skySections, LongOpenHashSet blockSections) {
      private BandLightChanges() {
         this(new LongOpenHashSet(), new LongOpenHashSet());
      }
   }

   private enum TaskType {
      PRE_UPDATE,
      POST_UPDATE;
   }
}
