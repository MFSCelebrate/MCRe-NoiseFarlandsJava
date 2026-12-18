package net.minecraft.client.color.block;

import it.unimi.dsi.fastutil.ints.Int2ObjectArrayMap;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.ToIntFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jspecify.annotations.Nullable;

@OnlyIn(Dist.CLIENT)
public class BlockTintCache {
   private static final int MAX_CACHE_ENTRIES = 256;
   private final ThreadLocal<BlockTintCache.LatestCacheInfo> latestChunkOnThread = ThreadLocal.withInitial(BlockTintCache.LatestCacheInfo::new);
   private final Map<ChunkPos, BlockTintCache.CacheData> cache = new LinkedHashMap<>();
   private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
   private final ToIntFunction<BlockPos> source;

   public BlockTintCache(final ToIntFunction<BlockPos> source) {
      this.source = source;
   }

   public int getColor(final BlockPos pos) {
      BlockTintCache.LatestCacheInfo chunkInfo = this.latestChunkOnThread.get();
      if (chunkInfo.key == null || !chunkInfo.key.contains(pos) || chunkInfo.cache == null || chunkInfo.cache.isInvalidated()) {
         chunkInfo.key = ChunkPos.containing(pos);
         chunkInfo.cache = this.findOrCreateChunkCache(chunkInfo.key);
      }

      int[] layer = chunkInfo.cache.getLayer(pos.getY());
      short local = SectionPos.sectionRelativePos(pos);
      int x = SectionPos.sectionRelativeX(local);
      int z = SectionPos.sectionRelativeZ(local);
      int index = z << 4 | x;
      int cached = layer[index];
      if (cached != -1) {
         return cached;
      }

      int calculated = this.source.applyAsInt(pos);
      layer[index] = calculated;
      return calculated;
   }

   public void invalidateForChunk(final int chunkX, final int chunkZ) {
           this.invalidateForChunk((long)chunkX, (long)chunkZ);
       }

       /** 🔧 2^35 突破：宽区块坐标版（原 int 在 2^31 区块外溢出 ⇒ tint 缓存清错位置）。 */
       public void invalidateForChunk(final long chunkX, final long chunkZ) {
           try {
         this.lock.writeLock().lock();

         for (int offsetX = -1; offsetX <= 1; offsetX++) {
            for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
               ChunkPos key = new ChunkPos((long)chunkX + offsetX, (long)chunkZ + offsetZ);
               BlockTintCache.CacheData removed = this.cache.remove(key);
               if (removed != null) {
                  removed.invalidate();
               }
            }
         }
      } finally {
         this.lock.writeLock().unlock();
      }
   }

   public void invalidateAll() {
      try {
         this.lock.writeLock().lock();
         this.cache.values().forEach(BlockTintCache.CacheData::invalidate);
         this.cache.clear();
      } finally {
         this.lock.writeLock().unlock();
      }
   }

   private BlockTintCache.CacheData findOrCreateChunkCache(final ChunkPos key) {
      this.lock.readLock().lock();

      try {
         BlockTintCache.CacheData existing = this.cache.get(key);
         if (existing != null) {
            return existing;
         }
      } finally {
         this.lock.readLock().unlock();
      }

      this.lock.writeLock().lock();

      try {
         BlockTintCache.CacheData existingNow = this.cache.get(key);
         if (existingNow != null) {
            return existingNow;
         }

         BlockTintCache.CacheData newCache = new BlockTintCache.CacheData();
         if (this.cache.size() >= 256) {
            BlockTintCache.CacheData cacheData = this.cache.remove(this.cache.keySet().iterator().next());
            if (cacheData != null) {
               cacheData.invalidate();
            }
         }

         this.cache.put(key, newCache);
         return newCache;
      } finally {
         this.lock.writeLock().unlock();
      }
   }

   @OnlyIn(Dist.CLIENT)
   private static class CacheData {
      private final Int2ObjectArrayMap<int[]> cache = new Int2ObjectArrayMap(16);
      private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
      private static final int BLOCKS_PER_LAYER = Mth.square(16);
      private volatile boolean invalidated;

      public int[] getLayer(final int y) {
         this.lock.readLock().lock();

         try {
            int[] existing = (int[])this.cache.get(y);
            if (existing != null) {
               return existing;
            }
         } finally {
            this.lock.readLock().unlock();
         }

         this.lock.writeLock().lock();

         try {
            return (int[])this.cache.computeIfAbsent(y, n -> this.allocateLayer());
         } finally {
            this.lock.writeLock().unlock();
         }
      }

      private int[] allocateLayer() {
         int[] newCache = new int[BLOCKS_PER_LAYER];
         Arrays.fill(newCache, -1);
         return newCache;
      }

      public boolean isInvalidated() {
         return this.invalidated;
      }

      public void invalidate() {
         this.invalidated = true;
      }
   }

   @OnlyIn(Dist.CLIENT)
   private static class LatestCacheInfo {
      private @Nullable ChunkPos key;
      private BlockTintCache.@Nullable CacheData cache;
   }
}
