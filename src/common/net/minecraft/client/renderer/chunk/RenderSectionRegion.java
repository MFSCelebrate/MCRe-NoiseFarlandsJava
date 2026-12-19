package net.minecraft.client.renderer.chunk;

import net.minecraft.util.Mth;

import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.CardinalLighting;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.FluidState;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jspecify.annotations.Nullable;

@OnlyIn(Dist.CLIENT)
public class RenderSectionRegion implements BlockAndTintGetter {
   public static final int RADIUS = 1;
   public static final int SIZE = RADIUS * 2 + 1;
   private final long minSectionX;
   private final int minSectionY;
   private final long minSectionZ;
   private final SectionCopy[] sections;
   private final BlockAndTintGetter level;
   private final CardinalLighting cardinalLighting;
   private final LevelLightEngine lightEngine;

   public RenderSectionRegion(final BlockAndTintGetter level, final SectionPos minSection, final SectionCopy[] sections) {
      this.level = level;
      ChunkPos minChunk = minSection.chunk();
      this.minSectionX = minChunk.x();
      this.minSectionY = minSection.y();
      this.minSectionZ = minChunk.z();
      this.sections = sections;
      this.cardinalLighting = level.cardinalLighting();
      this.lightEngine = level.getLightEngine();
   }

   @Override
   public BlockState getBlockState(final BlockPos pos) {
      return this.getSection(pos).getBlockState(pos);
   }

   @Override
   public FluidState getFluidState(final BlockPos pos) {
      return this.getBlockState(pos).getFluidState();
   }

   @Override
   public CardinalLighting cardinalLighting() {
      return this.cardinalLighting;
   }

   @Override
   public LevelLightEngine getLightEngine() {
      return this.lightEngine;
   }

   @Override
   public @Nullable BlockEntity getBlockEntity(final BlockPos pos) {
      return this.getSection(pos).getBlockEntity(pos);
   }

   private SectionCopy getSection(final BlockPos pos) {
      int relSectionX = Mth.saturateToInt(SectionPos.blockToSectionCoord(pos.getXAsLong()) - this.minSectionX);
      int relSectionY = SectionPos.blockToSectionCoord(pos.getY()) - this.minSectionY;
      int relSectionZ = Mth.saturateToInt(SectionPos.blockToSectionCoord(pos.getZAsLong()) - this.minSectionZ);
      return this.sections[index(relSectionX, relSectionY, relSectionZ)];
   }

   @Override
   public int getBlockTint(final BlockPos pos, final ColorResolver resolver) {
      return this.level.getBlockTint(pos, resolver);
   }

   @Override
   public int getMinY() {
      return this.level.getMinY();
   }

   @Override
   public int getHeight() {
      return this.level.getHeight();
   }

   static int index(final int relSectionX, final int relSectionY, final int relSectionZ) {
      return relSectionX + (relSectionY + relSectionZ * SIZE) * SIZE;
   }
}
