package net.minecraft.world.level.levelgen.feature.treedecorators;

import net.minecraft.util.Mth;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.stateproviders.BlockStateProvider;

public class PlaceOnGroundDecorator extends TreeDecorator {
   public static final MapCodec<PlaceOnGroundDecorator> CODEC = RecordCodecBuilder.mapCodec(
      i -> i.group(
            ExtraCodecs.POSITIVE_INT.optionalFieldOf("tries", 128).forGetter(p -> p.tries),
            ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("radius", 2).forGetter(p -> p.radius),
            ExtraCodecs.NON_NEGATIVE_INT.optionalFieldOf("height", 1).forGetter(p -> p.height),
            BlockStateProvider.CODEC.fieldOf("block_state_provider").forGetter(p -> p.blockStateProvider)
         )
         .apply(i, PlaceOnGroundDecorator::new)
   );
   private final int tries;
   private final int radius;
   private final int height;
   private final BlockStateProvider blockStateProvider;

   public PlaceOnGroundDecorator(final int tries, final int radius, final int height, final BlockStateProvider blockStateProvider) {
      this.tries = tries;
      this.radius = radius;
      this.height = height;
      this.blockStateProvider = blockStateProvider;
   }

   @Override
   protected TreeDecoratorType<?> type() {
      return TreeDecoratorType.PLACE_ON_GROUND;
   }

   @Override
   public void place(final TreeDecorator.Context context) {
      List<BlockPos> blockPositions = TreeFeature.getLowestTrunkOrRootOfTree(context);
      if (!blockPositions.isEmpty()) {
         BlockPos origin = blockPositions.getFirst();
         int minY = origin.getY();
         long minX = origin.getXAsLong();
         long maxX = minX;
         long minZ = origin.getZAsLong();
         long maxZ = minZ;

         for (BlockPos position : blockPositions) {
            if (position.getY() == minY) {
               minX = Math.min(minX, position.getXAsLong());
               maxX = Math.max(maxX, position.getXAsLong());
               minZ = Math.min(minZ, position.getZAsLong());
               maxZ = Math.max(maxZ, position.getZAsLong());
            }
         }

         RandomSource random = context.random();
         long originX = minX - this.radius;
         long originZ = minZ - this.radius;
         int width = Mth.saturateToInt(maxX - minX + 2L * this.radius + 1L);
         int depth = Mth.saturateToInt(maxZ - minZ + 2L * this.radius + 1L);
         BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

         for (int i = 0; i < this.tries; i++) {
            pos.set(originX + random.nextInt(width), random.nextIntBetweenInclusive(minY - this.height, minY + this.height), originZ + random.nextInt(depth));
            this.attemptToPlaceBlockAbove(context, pos);
         }
      }
   }

   private void attemptToPlaceBlockAbove(final TreeDecorator.Context context, final BlockPos pos) {
      BlockPos abovePos = pos.above();
      if (context.level().isStateAtPosition(abovePos, state -> state.isAir() || state.is(Blocks.VINE))
         && context.checkBlock(pos, BlockBehaviour.BlockStateBase::isSolidRender)
         && context.level().getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos).getY() <= abovePos.getY()) {
         context.setBlock(abovePos, this.blockStateProvider.getState(context.level(), context.random(), abovePos));
      }
   }
}
