package net.minecraft.server.level;

import com.google.common.annotations.VisibleForTesting;
import java.util.function.Consumer;
import net.minecraft.world.level.ChunkPos;

public interface ChunkTrackingView {
   ChunkTrackingView EMPTY = new ChunkTrackingView() {
      @Override
      public boolean contains(final int chunkX, final int chunkZ, final boolean includeNeighbors) {
         return false;
      }

      @Override
      public void forEach(final Consumer<ChunkPos> consumer) {
      }
   };

   static ChunkTrackingView of(final ChunkPos center, final int radius) {
      return new ChunkTrackingView.Positioned(center, radius);
   }

   static void difference(final ChunkTrackingView from, final ChunkTrackingView to, final Consumer<ChunkPos> onEnter, final Consumer<ChunkPos> onLeave) {
      if (!from.equals(to)) {
         if (from instanceof ChunkTrackingView.Positioned last && to instanceof ChunkTrackingView.Positioned next && last.squareIntersects(next)) {
            last.forEach(pos -> {
               if (!next.contains(pos)) {
                  onLeave.accept(pos);
               }
            });
            next.forEach(pos -> {
               if (!last.contains(pos)) {
                  onEnter.accept(pos);
               }
            });
         } else {
            from.forEach(onLeave);
            to.forEach(onEnter);
         }
      }
   }

   default boolean contains(final ChunkPos pos) {
      return this.contains(pos, true);
   }

   default boolean contains(final ChunkPos pos, final boolean includeNeighbors) {
      return pos.fitsInInt() && this.contains((int)pos.x(), (int)pos.z(), includeNeighbors);
   }

   default boolean contains(final int x, final int z) {
      return this.contains(x, z, true);
   }

   boolean contains(int chunkX, int chunkZ, boolean includeNeighbors);

   void forEach(Consumer<ChunkPos> consumer);

   default boolean isInViewDistance(final int chunkX, final int chunkZ) {
      return this.contains(chunkX, chunkZ, false);
   }

   /** 🔧 2^35 突破：long 区块坐标版。 */
   default boolean isInViewDistance(final long chunkX, final long chunkZ) {
      return this.contains(new ChunkPos(chunkX, chunkZ), false);
   }

   static boolean isInViewDistance(final int centerX, final int centerZ, final int viewDistance, final int chunkX, final int chunkZ) {
      return isWithinDistance(centerX, centerZ, viewDistance, chunkX, chunkZ, false);
   }

   /** 🔧 2^35 突破：long 区块坐标版（int 版参数在 2^31 区块处调用方已镜像）。 */
   static boolean isInViewDistance(final long centerX, final long centerZ, final int viewDistance, final long chunkX, final long chunkZ) {
      return isWithinDistance(Math.abs(chunkX - centerX), Math.abs(chunkZ - centerZ), viewDistance, false);
   }

   static boolean isWithinDistance(
      final int centerX, final int centerZ, final int viewDistance, final int chunkX, final int chunkZ, final boolean includeNeighbors
   ) {
      return isWithinDistance(Math.abs((long)chunkX - centerX), Math.abs((long)chunkZ - centerZ), viewDistance, includeNeighbors);
   }

   private static boolean isWithinDistance(final long xDistance, final long zDistance, final int viewDistance, final boolean includeNeighbors) {
      int bufferRange = includeNeighbors ? 2 : 1;
      long deltaX = Math.max(0L, xDistance - bufferRange);
      long deltaZ = Math.max(0L, zDistance - bufferRange);
      return deltaX < viewDistance && deltaZ < viewDistance && deltaX * deltaX + deltaZ * deltaZ < (long)viewDistance * viewDistance;
   }

   record Positioned(ChunkPos center, int viewDistance) implements ChunkTrackingView {
      @VisibleForTesting
      boolean squareIntersects(final ChunkTrackingView.Positioned other) {
         return this.center.getChessboardDistance(other.center) <= (long)this.viewDistance + other.viewDistance + 2L;
      }

      @Override
      public boolean contains(final int chunkX, final int chunkZ, final boolean includeNeighbors) {
         return this.center.fitsInInt()
            ? ChunkTrackingView.isWithinDistance((int)this.center.x(), (int)this.center.z(), this.viewDistance, chunkX, chunkZ, includeNeighbors)
            : this.contains(new ChunkPos(chunkX, chunkZ), includeNeighbors);
      }

      @Override
      public boolean contains(final ChunkPos pos, final boolean includeNeighbors) {
         return ChunkTrackingView.isWithinDistance(this.center.getXDistance(pos), this.center.getZDistance(pos), this.viewDistance, includeNeighbors);
      }

      @Override
      public void forEach(final Consumer<ChunkPos> consumer) {
         long extent = this.viewDistance + 1L;

         for (long dx = -extent; dx <= extent; dx++) {
            for (long dz = -extent; dz <= extent; dz++) {
               if (ChunkTrackingView.isWithinDistance(Math.abs(dx), Math.abs(dz), this.viewDistance, true)) {
                  consumer.accept(this.center.offset(dx, dz));
               }
            }
         }
      }
   }
}
