package net.minecraft.util;

import java.util.function.Consumer;
import java.util.function.Function;
import net.minecraft.world.level.ChunkPos;

public class StaticCache2D<T> {
   private final ChunkPos center;
   private final int radius;
   private final int size;
   private final Object[] cache;

   public static <T> StaticCache2D<T> create(final ChunkPos center, final int radius, final Function<ChunkPos, T> initializer) {
      return new StaticCache2D<>(center, radius, initializer);
   }

   private StaticCache2D(final ChunkPos center, final int radius, final Function<ChunkPos, T> initializer) {
      if (radius < 0) {
         throw new IllegalArgumentException("Cache radius must be nonnegative");
      }

      this.center = center;
      this.radius = radius;
      this.size = Math.addExact(Math.multiplyExact(radius, 2), 1);
      this.cache = new Object[Math.multiplyExact(this.size, this.size)];
      center.offset(-radius, -radius);
      center.offset(radius, radius);

      for (int x = -radius; x <= radius; x++) {
         for (int z = -radius; z <= radius; z++) {
            this.cache[this.getIndex(x, z)] = initializer.apply(center.offset(x, z));
         }
      }
   }

   public void forEach(final Consumer<T> consumer) {
      for (Object o : this.cache) {
         consumer.accept((T)o);
      }
   }

   public T get(final ChunkPos pos) {
      if (this.center.fitsInInt() && pos.fitsInInt()) {
         long dx = pos.x() - this.center.x();
         long dz = pos.z() - this.center.z();
         if (Math.abs(dx) <= this.radius && Math.abs(dz) <= this.radius) {
            return this.getRelative((int)dx, (int)dz);
         }
      } else if (this.center.getChessboardDistance(pos) <= this.radius) {
         return this.getRelative(pos.xExact().subtract(this.center.xExact()).toInt(), pos.zExact().subtract(this.center.zExact()).toInt());
      }

      throw new IllegalArgumentException("Requested out of range value " + pos + " from " + this);
   }

   public T getRelative(final int dx, final int dz) {
      if (dx >= -this.radius && dx <= this.radius && dz >= -this.radius && dz <= this.radius) {
         return (T)this.cache[this.getIndex(dx, dz)];
      } else {
         throw new IllegalArgumentException("Requested out of range offset (" + dx + "," + dz + ") from " + this);
      }
   }

   @Override
   public String toString() {
      return "StaticCache2D[center=" + this.center + ", radius=" + this.radius + "]";
   }

   private int getIndex(final int dx, final int dz) {
      return (dx + this.radius) * this.size + dz + this.radius;
   }
}
