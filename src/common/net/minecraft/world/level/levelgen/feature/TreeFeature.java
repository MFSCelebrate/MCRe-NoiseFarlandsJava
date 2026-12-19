package net.minecraft.world.level.levelgen.feature;

import net.minecraft.util.Mth;

import com.google.common.collect.Iterables;
import com.google.common.collect.Lists;
import com.google.common.collect.Sets;
import com.mojang.serialization.Codec;
import java.util.Iterator;
import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.BiConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelSimulatedReader;
import net.minecraft.world.level.LevelWriter;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
import net.minecraft.world.level.levelgen.feature.foliageplacers.FoliagePlacer;
import net.minecraft.world.level.levelgen.feature.treedecorators.TreeDecorator;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.DiscreteVoxelShape;

public class TreeFeature extends Feature<TreeConfiguration> {
   private static final @Block.UpdateFlags int BLOCK_UPDATE_FLAGS = 19;

   public TreeFeature(final Codec<TreeConfiguration> codec) {
      super(codec);
   }

   public static boolean isVine(final LevelSimulatedReader level, final BlockPos pos) {
      return level.isStateAtPosition(pos, state -> state.is(Blocks.VINE));
   }

   public static boolean isAirOrLeaves(final LevelSimulatedReader level, final BlockPos pos) {
      return level.isStateAtPosition(pos, state -> state.isAir() || state.is(BlockTags.LEAVES));
   }

   private static void setBlockKnownShape(final LevelWriter level, final BlockPos pos, final BlockState blockState) {
      level.setBlock(pos, blockState, 19);
   }

   public static boolean validTreePos(final LevelSimulatedReader level, final BlockPos pos) {
      return level.isStateAtPosition(pos, state -> state.isAir() || state.is(BlockTags.REPLACEABLE_BY_TREES));
   }

   private boolean doPlace(
      final WorldGenLevel level,
      final RandomSource random,
      final BlockPos origin,
      final BiConsumer<BlockPos, BlockState> rootSetter,
      final BiConsumer<BlockPos, BlockState> trunkSetter,
      final FoliagePlacer.FoliageSetter foliageSetter,
      final TreeConfiguration config
   ) {
      int treeHeight = config.trunkPlacer.getTreeHeight(random);
      int foliageHeight = config.foliagePlacer.foliageHeight(random, treeHeight, config);
      int trunkHeight = treeHeight - foliageHeight;
      int leafRadius = config.foliagePlacer.foliageRadius(random, trunkHeight);
      BlockPos trunkOrigin = config.rootPlacer.<BlockPos>map(rootPlacer -> rootPlacer.getTrunkOrigin(origin, random)).orElse(origin);
      int minY = Math.min(origin.getY(), trunkOrigin.getY());
      int maxY = Math.max(origin.getY(), trunkOrigin.getY()) + treeHeight + 1;
      if (minY >= level.getMinY() + 1 && maxY <= level.getMaxY() + 1) {
         OptionalInt minClippedHeight = config.minimumSize.minClippedHeight();
         int clippedTreeHeight = this.getMaxFreeTreeHeight(level, treeHeight, trunkOrigin, config);
         if (clippedTreeHeight >= treeHeight || !minClippedHeight.isEmpty() && clippedTreeHeight >= minClippedHeight.getAsInt()) {
            if (config.rootPlacer.isPresent() && !config.rootPlacer.get().placeRoots(level, rootSetter, random, origin, trunkOrigin, config)) {
               return false;
            }

            List<FoliagePlacer.FoliageAttachment> foliageAttachments = config.trunkPlacer
               .placeTrunk(level, trunkSetter, random, clippedTreeHeight, trunkOrigin, config);
            foliageAttachments.forEach(
               foliageAttachment -> config.foliagePlacer
                  .createFoliage(level, foliageSetter, random, config, clippedTreeHeight, foliageAttachment, foliageHeight, leafRadius)
            );
            return true;
         } else {
            return false;
         }
      } else {
         return false;
      }
   }

   private int getMaxFreeTreeHeight(final WorldGenLevel level, final int maxTreeHeight, final BlockPos treePos, final TreeConfiguration config) {
      BlockPos.MutableBlockPos blockPos = new BlockPos.MutableBlockPos();

      for (int y = 0; y <= maxTreeHeight + 1; y++) {
         int r = config.minimumSize.getSizeAtHeight(maxTreeHeight, y);

         for (int x = -r; x <= r; x++) {
            for (int z = -r; z <= r; z++) {
               blockPos.setWithOffset(treePos, x, y, z);
               if (!config.trunkPlacer.isFree(level, blockPos) || !config.ignoreVines && isVine(level, blockPos)) {
                  return y - 2;
               }
            }
         }
      }

      return maxTreeHeight;
   }

   @Override
   protected void setBlock(final LevelWriter level, final BlockPos pos, final BlockState blockState) {
      setBlockKnownShape(level, pos, blockState);
   }

   @Override
   public final boolean place(final FeaturePlaceContext<TreeConfiguration> context) {
      final WorldGenLevel level = context.level();
      RandomSource random = context.random();
      BlockPos origin = context.origin();
      TreeConfiguration config = context.config();
      Set<BlockPos> rootPositions = Sets.newHashSet();
      Set<BlockPos> trunks = Sets.newHashSet();
      final Set<BlockPos> foliage = Sets.newHashSet();
      Set<BlockPos> decorations = Sets.newHashSet();
      BiConsumer<BlockPos, BlockState> rootSetter = (pos, state) -> {
         rootPositions.add(pos.immutable());
         level.setBlock(pos, state, 19);
      };
      BiConsumer<BlockPos, BlockState> trunkSetter = (pos, state) -> {
         trunks.add(pos.immutable());
         level.setBlock(pos, state, 19);
      };
      FoliagePlacer.FoliageSetter foliageSetter = new FoliagePlacer.FoliageSetter() {
         @Override
         public void set(final BlockPos pos, final BlockState state) {
            foliage.add(pos.immutable());
            level.setBlock(pos, state, 19);
         }

         @Override
         public boolean isSet(final BlockPos pos) {
            return foliage.contains(pos);
         }
      };
      BiConsumer<BlockPos, BlockState> decorationSetter = (pos, state) -> {
         decorations.add(pos.immutable());
         level.setBlock(pos, state, 19);
      };
      boolean result = this.doPlace(level, random, origin, rootSetter, trunkSetter, foliageSetter, config);
      if (result && (!trunks.isEmpty() || !foliage.isEmpty())) {
         if (!config.decorators.isEmpty()) {
            TreeDecorator.Context decoratorContext = new TreeDecorator.Context(level, decorationSetter, random, trunks, foliage, rootPositions);
            config.decorators.forEach(decorator -> decorator.place(decoratorContext));
         }

         TreeFeature.TreeBounds bounds = TreeFeature.TreeBounds.enclosing(Iterables.concat(rootPositions, trunks, foliage, decorations));
         DiscreteVoxelShape shape = updateLeaves(level, bounds, trunks, decorations, rootPositions);
         StructureTemplate.updateShapeAtEdge(level, 3, shape, BlockPos.of(bounds.minX(), bounds.minY(), bounds.minZ()));
         return true;
      } else {
         return false;
      }
   }

   private static DiscreteVoxelShape updateLeaves(
      final LevelAccessor level,
      final TreeFeature.TreeBounds bounds,
      final Set<BlockPos> logs,
      final Set<BlockPos> decorationSet,
      final Set<BlockPos> rootPositions
   ) {
      DiscreteVoxelShape shape = new BitSetDiscreteVoxelShape(
         Mth.saturateToInt(bounds.maxX() - bounds.minX() + 1L), bounds.maxY() - bounds.minY() + 1, Mth.saturateToInt(bounds.maxZ() - bounds.minZ() + 1L)
      );
      int maxDistance = 7;
      List<Set<BlockPos>> toCheck = Lists.newArrayList();

      for (int i = 0; i < 7; i++) {
         toCheck.add(Sets.newHashSet());
      }

      for (BlockPos pos : Lists.newArrayList(Sets.union(decorationSet, rootPositions))) {
         if (bounds.isInside(pos)) {
            shape.fill(bounds.localX(pos), pos.getY() - bounds.minY(), bounds.localZ(pos));
         }
      }

      BlockPos.MutableBlockPos neighborPos = new BlockPos.MutableBlockPos();
      int smallestDistance = 0;
      toCheck.get(0).addAll(logs);

      while (true) {
         while (smallestDistance >= 7 || !toCheck.get(smallestDistance).isEmpty()) {
            if (smallestDistance >= 7) {
               return shape;
            }

            Iterator<BlockPos> iterator = toCheck.get(smallestDistance).iterator();
            BlockPos pos = iterator.next();
            iterator.remove();
            if (bounds.isInside(pos)) {
               if (smallestDistance != 0) {
                  BlockState state = level.getBlockState(pos);
                  setBlockKnownShape(level, pos, state.setValue(BlockStateProperties.DISTANCE, smallestDistance));
               }

               shape.fill(bounds.localX(pos), pos.getY() - bounds.minY(), bounds.localZ(pos));

               for (Direction direction : Direction.values()) {
                  neighborPos.setWithOffset(pos, direction);
                  if (bounds.isInside(neighborPos)) {
                     int xInShape = bounds.localX(neighborPos);
                     int yInShape = neighborPos.getY() - bounds.minY();
                     int zinShape = bounds.localZ(neighborPos);
                     if (!shape.isFull(xInShape, yInShape, zinShape)) {
                        BlockState currentState = level.getBlockState(neighborPos);
                        OptionalInt distance = LeavesBlock.getOptionalDistanceAt(currentState);
                        if (!distance.isEmpty()) {
                           int newDistance = Math.min(distance.getAsInt(), smallestDistance + 1);
                           if (newDistance < 7) {
                              toCheck.get(newDistance).add(neighborPos.immutable());
                              smallestDistance = Math.min(smallestDistance, newDistance);
                           }
                        }
                     }
                  }
               }
            }
         }

         smallestDistance++;
      }
   }

   public static List<BlockPos> getLowestTrunkOrRootOfTree(final TreeDecorator.Context context) {
      List<BlockPos> blockPositions = Lists.newArrayList();
      List<BlockPos> roots = context.roots();
      List<BlockPos> logs = context.logs();
      if (roots.isEmpty()) {
         blockPositions.addAll(logs);
      } else if (!logs.isEmpty() && roots.get(0).getY() == logs.get(0).getY()) {
         blockPositions.addAll(logs);
         blockPositions.addAll(roots);
      } else {
         blockPositions.addAll(roots);
      }

      return blockPositions;
   }

   private record TreeBounds(long minX, int minY, long minZ, long maxX, int maxY, long maxZ) {
      private static TreeFeature.TreeBounds enclosing(final Iterable<BlockPos> blocks) {
         Iterator<BlockPos> iterator = blocks.iterator();
         BlockPos first = iterator.next();
         long minX = first.getXAsLong();
         long maxX = minX;
         int minY = first.getY();
         int maxY = minY;
         long minZ = first.getZAsLong();
         long maxZ = minZ;

         while (iterator.hasNext()) {
            BlockPos pos = iterator.next();
            minX = Math.min(minX, pos.getXAsLong());
            maxX = Math.max(maxX, pos.getXAsLong());
            minY = Math.min(minY, pos.getY());
            maxY = Math.max(maxY, pos.getY());
            minZ = Math.min(minZ, pos.getZAsLong());
            maxZ = Math.max(maxZ, pos.getZAsLong());
         }

         return new TreeFeature.TreeBounds(minX, minY, minZ, maxX, maxY, maxZ);
      }

      private boolean isInside(final BlockPos pos) {
         long x = pos.getXAsLong();
         long z = pos.getZAsLong();
         return x >= this.minX && x <= this.maxX && pos.getY() >= this.minY && pos.getY() <= this.maxY && z >= this.minZ && z <= this.maxZ;
      }

      private int localX(final BlockPos pos) {
         return Mth.saturateToInt(pos.getXAsLong() - this.minX);
      }

      private int localZ(final BlockPos pos) {
         return Mth.saturateToInt(pos.getZAsLong() - this.minZ);
      }
   }
}
