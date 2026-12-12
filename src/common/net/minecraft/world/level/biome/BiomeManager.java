package net.minecraft.world.level.biome;

import com.google.common.hash.Hashing;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.util.LinearCongruentialGenerator;
import net.minecraft.util.Mth;

public class BiomeManager {
   public static final int CHUNK_CENTER_QUART = QuartPos.fromBlock(8);
   private static final int ZOOM_BITS = 2;
   private static final int ZOOM = 4;
   private static final int ZOOM_MASK = 3;
   private final BiomeManager.NoiseBiomeSource noiseBiomeSource;
   private final long biomeZoomSeed;

   public BiomeManager(final BiomeManager.NoiseBiomeSource noiseBiomeSource, final long seed) {
      this.noiseBiomeSource = noiseBiomeSource;
      this.biomeZoomSeed = seed;
   }

   public static long obfuscateSeed(final long seed) {
      return Hashing.sha256().hashLong(seed).asLong();
   }

   public BiomeManager withDifferentSource(final BiomeManager.NoiseBiomeSource biomeSource) {
      return new BiomeManager(biomeSource, this.biomeZoomSeed);
   }

   public Holder<Biome> getBiome(final BlockPos pos) {
      long absX = pos.getXAsLong() - 2L;
      int absY = pos.getY() - 2;
      long absZ = pos.getZAsLong() - 2L;
      // 🔧 256bit 坐标链（宽化生成）：quart 全程 long（原 saturateToInt 会把 2^33 外折叠到边界群系）
      long parentX = absX >> 2;
      int parentY = absY >> 2;
      long parentZ = absZ >> 2;
      double fractX = (absX & 3L) / 4.0;
      double fractY = (absY & 3) / 4.0;
      double fractZ = (absZ & 3L) / 4.0;
      int minI = 0;
      double minFiddledDistance = Double.POSITIVE_INFINITY;

      for (int i = 0; i < 8; i++) {
         boolean xEven = (i & 4) == 0;
         boolean yEven = (i & 2) == 0;
         boolean zEven = (i & 1) == 0;
         long cornerX = xEven ? parentX : parentX + 1;
         int cornerY = yEven ? parentY : parentY + 1;
         long cornerZ = zEven ? parentZ : parentZ + 1;
         double distanceX = xEven ? fractX : fractX - 1.0;
         double distanceY = yEven ? fractY : fractY - 1.0;
         double distanceZ = zEven ? fractZ : fractZ - 1.0;
         double next = getFiddledDistance(this.biomeZoomSeed, cornerX, cornerY, cornerZ, distanceX, distanceY, distanceZ);
         if (minFiddledDistance > next) {
            minI = i;
            minFiddledDistance = next;
         }
      }

      long biomeX = (minI & 4) == 0 ? parentX : parentX + 1;
      int biomeY = (minI & 2) == 0 ? parentY : parentY + 1;
      long biomeZ = (minI & 1) == 0 ? parentZ : parentZ + 1;
      return this.noiseBiomeSource.getNoiseBiome(biomeX, biomeY, biomeZ);
   }

   public Holder<Biome> getNoiseBiomeAtPosition(final double x, final double y, final double z) {
      // 🔧 256bit 坐标链（宽化生成）：quart 真值 long（原 saturateToInt 折叠到边界群系）
      long quartX = Mth.lfloor(x) >> 2;
      int quartY = QuartPos.fromBlock(Mth.floor(y));
      long quartZ = Mth.lfloor(z) >> 2;
      return this.getNoiseBiomeAtQuart(quartX, quartY, quartZ);
   }

   public Holder<Biome> getNoiseBiomeAtPosition(final BlockPos blockPos) {
      long quartX = blockPos.getXAsLong() >> 2;
      int quartY = QuartPos.fromBlock(blockPos.getY());
      long quartZ = blockPos.getZAsLong() >> 2;
      return this.getNoiseBiomeAtQuart(quartX, quartY, quartZ);
   }

   public Holder<Biome> getNoiseBiomeAtQuart(final long quartX, final long quartY, final long quartZ) {
      return this.noiseBiomeSource.getNoiseBiome(quartX, quartY, quartZ);
   }

   private static double getFiddledDistance(
      final long seed, final long xRandom, final int yRandom, final long zRandom, final double distanceX, final double distanceY, final double distanceZ
   ) {
      long rval = seed;
      rval = LinearCongruentialGenerator.next(rval, xRandom);
      rval = LinearCongruentialGenerator.next(rval, yRandom);
      rval = LinearCongruentialGenerator.next(rval, zRandom);
      rval = LinearCongruentialGenerator.next(rval, xRandom);
      rval = LinearCongruentialGenerator.next(rval, yRandom);
      rval = LinearCongruentialGenerator.next(rval, zRandom);
      double fiddleX = getFiddle(rval);
      rval = LinearCongruentialGenerator.next(rval, seed);
      double fiddleY = getFiddle(rval);
      rval = LinearCongruentialGenerator.next(rval, seed);
      double fiddleZ = getFiddle(rval);
      return Mth.square(distanceZ + fiddleZ) + Mth.square(distanceY + fiddleY) + Mth.square(distanceX + fiddleX);
   }

   private static double getFiddle(final long rval) {
      double uniform = Math.floorMod(rval >> 24, 1024) / 1024.0;
      return (uniform - 0.5) * 0.9;
   }

   public interface NoiseBiomeSource {
      /** 🔧 256bit 坐标链（宽化生成）：quart long 化。 */
      Holder<Biome> getNoiseBiome(final long quartX, final long quartY, final long quartZ);
   }
}
