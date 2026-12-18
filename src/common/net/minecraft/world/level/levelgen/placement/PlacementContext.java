package net.minecraft.world.level.levelgen.placement;

import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.WorldGenerationContext;

public class PlacementContext extends WorldGenerationContext {
   private final WorldGenLevel level;
   private final ChunkGenerator generator;
   private final Optional<PlacedFeature> topFeature;

   public PlacementContext(final WorldGenLevel level, final ChunkGenerator generator, final Optional<PlacedFeature> topFeature) {
      super(generator, level);
      this.level = level;
      this.generator = generator;
      this.topFeature = topFeature;
   }

   public int getHeight(final Heightmap.Types type, final int x, final int z) {
      return this.level.getHeight(type, x, z);
   }

   /** 🔧 256bit 坐标链：宽 XZ 的高度图查询（委托 WorldGenLevel 的 long 版；运行时 WorldGenRegion 真宽）。 */
   public int getHeight(final Heightmap.Types type, final long x, final long z) {
      return this.level.getHeight(type, x, z);
   }

   public int getHeight(final Heightmap.Types type, final BlockPos pos) {
      return this.level.getHeight(type, pos);
   }

   public CarvingMask getCarvingMask(final ChunkPos pos) {
           // 🔧 2^35 突破：宽区块坐标查询（原 (int) 强转在 2^31 区块外镜像 ⇒ carving mask 错区块）
           return ((ProtoChunk)this.level.getChunk(pos.x(), pos.z())).getOrCreateCarvingMask();
       }

   public BlockState getBlockState(final BlockPos pos) {
      return this.level.getBlockState(pos);
   }

   public int getMinY() {
      return this.level.getMinY();
   }

   public WorldGenLevel getLevel() {
      return this.level;
   }

   public Optional<PlacedFeature> topFeature() {
      return this.topFeature;
   }

   public ChunkGenerator generator() {
      return this.generator;
   }
}
