package net.minecraft.world.level.lighting;

import com.google.common.annotations.VisibleForTesting;
import java.util.Objects;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import org.jspecify.annotations.Nullable;

public final class SkyLightEngine extends LightEngine<SkyLightSectionStorage.SkyDataLayerStorageMap, SkyLightSectionStorage> {
   private static final long REMOVE_TOP_SKY_SOURCE_ENTRY = LightEngine.QueueEntry.decreaseAllDirections(15);
   private static final long REMOVE_SKY_SOURCE_ENTRY = LightEngine.QueueEntry.decreaseSkipOneDirection(15, Direction.UP);
   private static final long ADD_SKY_SOURCE_ENTRY = LightEngine.QueueEntry.increaseSkipOneDirection(15, false, Direction.UP);
   private final ChunkSkyLightSources emptyChunkSources;

   public SkyLightEngine(final LightChunkGetter chunkSource) {
      this(chunkSource, new SkyLightSectionStorage(chunkSource));
   }

   @VisibleForTesting
   SkyLightEngine(final LightChunkGetter chunkSource, final SkyLightSectionStorage storage) {
      super(chunkSource, storage);
      this.emptyChunkSources = new ChunkSkyLightSources(chunkSource.getLevel());
   }

   private static boolean isSourceLevel(final int value) {
      return value == 15;
   }

   private int getLowestSourceY(final BlockPos pos, final int defaultValue) {
      ChunkSkyLightSources sources = this.getChunkSources(ChunkPos.containing(pos));
      short local = SectionPos.sectionRelativePos(pos);
      return sources == null ? defaultValue : sources.getLowestSourceY(SectionPos.sectionRelativeX(local), SectionPos.sectionRelativeZ(local));
   }

   private @Nullable ChunkSkyLightSources getChunkSources(final ChunkPos pos) {
      LightChunk chunk = this.chunkSource.getChunkForLighting(pos);
      return chunk != null ? chunk.getSkyLightSources() : null;
   }

   @Override
   protected void checkNode(final BlockPos blockNode) {
      SectionPos sectionNode = SectionPos.of(blockNode);
      int lowestSourceY = this.storage.lightOnInSection(sectionNode) ? this.getLowestSourceY(blockNode, Integer.MAX_VALUE) : Integer.MAX_VALUE;
      if (lowestSourceY != Integer.MAX_VALUE) {
         this.updateSourcesInColumn(blockNode, sectionNode, lowestSourceY);
      }
      this.checkLightAtBlock(blockNode, sectionNode, lowestSourceY);
   }

   void checkLightAtBlock(final BlockPos blockNode, final SectionPos sectionNode, final int lowestSourceY) {
      if (this.storage.storingLightForSection(sectionNode)) {
         boolean isSource = blockNode.getY() >= lowestSourceY;
         if (isSource) {
            this.enqueueDecrease(blockNode, REMOVE_SKY_SOURCE_ENTRY);
            this.enqueueIncrease(blockNode, ADD_SKY_SOURCE_ENTRY);
         } else {
            int oldLevel = this.storage.getStoredLevel(blockNode);
            if (oldLevel > 0) {
               this.storage.setStoredLevel(blockNode, 0);
               this.enqueueDecrease(blockNode, LightEngine.QueueEntry.decreaseAllDirections(oldLevel));
            } else {
               this.enqueueDecrease(blockNode, PULL_LIGHT_IN_ENTRY);
            }
         }
      }
   }

   private void updateSourcesInColumn(final BlockPos column, final SectionPos section, final int lowestSourceY) {
      this.removeSourcesBelow(column, section.withY(0), lowestSourceY);
      this.addSourcesAbove(column, section.withY(0), lowestSourceY);
   }

   private void removeSourcesBelow(final BlockPos column, final SectionPos section, final int lowestSourceY) {
      if (lowestSourceY == ChunkSkyLightSources.NEGATIVE_INFINITY) {
         return;
      }
      int startY = lowestSourceY - 1;
      int startSectionY = SectionPos.blockToSectionCoord(startY);

      for (int sectionY : this.storage.sectionYs(section).headSet(startSectionY, true).descendingSet()) {
         int sectionBottomY = SectionPos.sectionToBlockCoord(sectionY);
         for (int y = Math.min(sectionBottomY + 15, startY); y >= sectionBottomY; y--) {
            BlockPos blockNode = column.atY(y);
            if (!isSourceLevel(this.storage.getStoredLevel(blockNode))) {
               return;
            }

            this.storage.setStoredLevel(blockNode, 0);
            this.enqueueDecrease(blockNode, y == startY ? REMOVE_TOP_SKY_SOURCE_ENTRY : REMOVE_SKY_SOURCE_ENTRY);
         }
      }
   }

   private int highestNeighborSourceY(final BlockPos column) {
      return Math.max(
         Math.max(this.getLowestSourceY(column.west(), Integer.MIN_VALUE), this.getLowestSourceY(column.east(), Integer.MIN_VALUE)),
         Math.max(this.getLowestSourceY(column.north(), Integer.MIN_VALUE), this.getLowestSourceY(column.south(), Integer.MIN_VALUE))
      );
   }

   private void addSourcesAbove(final BlockPos column, final SectionPos section, final int lowestSourceY) {
      int neighborLowestSourceY = this.highestNeighborSourceY(column);
      int sourceSectionY = SectionPos.blockToSectionCoord(lowestSourceY);
      for (int sectionY : this.storage.sectionYs(section).tailSet(sourceSectionY, true)) {
         int sectionBottomY = SectionPos.sectionToBlockCoord(sectionY);
         for (int y = Math.max(sectionBottomY, lowestSourceY); y <= sectionBottomY + 15; y++) {
            BlockPos blockNode = column.atY(y);
            if (isSourceLevel(this.storage.getStoredLevel(blockNode))) {
               return;
            }

            this.storage.setStoredLevel(blockNode, 15);
            if (y < neighborLowestSourceY || y == lowestSourceY) {
               this.enqueueIncrease(blockNode, ADD_SKY_SOURCE_ENTRY);
            }
         }
      }
   }

   void refreshSources(final ChunkPos pos, final ChunkSkyLightSources sources) {
      this.refreshSources(pos, sources, Integer.MIN_VALUE, Integer.MAX_VALUE);
   }

   /**
    * 🔧 MCRe 分带生成性能修复：只刷新 [minSectionY, maxSectionY] 内的光照层。
    * <p>原版 refreshSources 扫整列所有光照层（底世界 34 段 + 分带 34 段 = 68 段 × 4096 = 27.8 万次操作 / 每个带任务）——
    * 分带只新增带内段，带外段光照此前已算好，无需重刷。
    */
   void refreshSources(final ChunkPos pos, final ChunkSkyLightSources sources, final int minSectionY, final int maxSectionY) {
      SectionPos column = SectionPos.of(pos, 0);
      BlockPos origin = column.origin();
      int[] neighborSourceYs = new int[16 * 16];
      for (int z = 0; z < 16; z++) {
         for (int x = 0; x < 16; x++) {
            neighborSourceYs[x + z * 16] = this.highestNeighborSourceY(origin.offsetExact(x, 0, z));
         }
      }

      // 新建的层可能原本是 0 或 15，不能遇到与目标相等的一格就停止。
      for (int sectionY : this.storage.sectionYs(column)) {
         if (sectionY < minSectionY || sectionY > maxSectionY) {
            continue;
         }
         DataLayer layer = this.storage.getDataLayer(column.withY(sectionY), true);
         int firstY = SectionPos.sectionToBlockCoord(sectionY);
         for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
               int lowestSourceY = sources.getLowestSourceY(x, z);
               int neighborLowestSourceY = neighborSourceYs[x + z * 16];
               for (int localY = 0; localY < 16; localY++) {
                  int y = firstY + localY;
                  int oldLevel = layer.get(x, localY, z);
                  if (y < lowestSourceY && isSourceLevel(oldLevel)) {
                     BlockPos block = origin.offsetExact(x, y, z);
                     this.storage.setStoredLevel(block, 0);
                     this.enqueueDecrease(block, REMOVE_TOP_SKY_SOURCE_ENTRY);
                  } else if (y >= lowestSourceY) {
                     boolean propagates = y < neighborLowestSourceY || y == lowestSourceY;
                     if (isSourceLevel(oldLevel) && !propagates) {
                        continue;
                     }
                     BlockPos block = origin.offsetExact(x, y, z);
                     if (!isSourceLevel(oldLevel)) {
                        this.storage.setStoredLevel(block, 15);
                     }
                     if (propagates) {
                        this.enqueueIncrease(block, ADD_SKY_SOURCE_ENTRY);
                     }
                  }
               }
            }
         }
      }
   }

   @Override
   protected void propagateIncrease(final BlockPos fromNode, final long increaseData, final int fromLevel) {
      BlockState fromState = null;

      for (Direction propagationDirection : PROPAGATION_DIRECTIONS) {
         if (LightEngine.QueueEntry.shouldPropagateInDirection(increaseData, propagationDirection)) {
            BlockPos toNode = fromNode.relative(propagationDirection);
            if (this.storage.storingLightForSection(SectionPos.of(toNode))) {
               int toLevel = this.storage.getStoredLevel(toNode);
               int maxPossibleNewToLevel = fromLevel - 1;
               if (maxPossibleNewToLevel > toLevel) {
                  BlockState toState = this.getState(toNode);
                  int newToLevel = fromLevel - this.getOpacity(toState);
                  if (newToLevel > toLevel) {
                     if (fromState == null) {
                        fromState = LightEngine.QueueEntry.isFromEmptyShape(increaseData) ? Blocks.AIR.defaultBlockState() : this.getState(fromNode);
                     }

                     if (!this.shapeOccludes(fromState, toState, propagationDirection)) {
                        this.storage.setStoredLevel(toNode, newToLevel);
                        if (newToLevel > 1) {
                           this.enqueueIncrease(
                              toNode, LightEngine.QueueEntry.increaseSkipOneDirection(newToLevel, isEmptyShape(toState), propagationDirection.getOpposite())
                           );
                        }

                        this.propagateFromEmptySections(fromNode, toNode, propagationDirection, newToLevel, true);
                     }
                  }
               }
            }
         }
      }
   }

   @Override
   protected void propagateDecrease(final BlockPos fromNode, final long decreaseData) {
      int oldFromLevel = LightEngine.QueueEntry.getFromLevel(decreaseData);

      for (Direction propagationDirection : PROPAGATION_DIRECTIONS) {
         if (LightEngine.QueueEntry.shouldPropagateInDirection(decreaseData, propagationDirection)) {
            BlockPos toNode = fromNode.relative(propagationDirection);
            if (this.storage.storingLightForSection(SectionPos.of(toNode))) {
               int toLevel = this.storage.getStoredLevel(toNode);
               if (toLevel != 0) {
                  if (toLevel <= oldFromLevel - 1) {
                     this.storage.setStoredLevel(toNode, 0);
                     this.enqueueDecrease(toNode, LightEngine.QueueEntry.decreaseSkipOneDirection(toLevel, propagationDirection.getOpposite()));
                     this.propagateFromEmptySections(fromNode, toNode, propagationDirection, toLevel, false);
                  } else {
                     this.enqueueIncrease(toNode, LightEngine.QueueEntry.increaseOnlyOneDirection(toLevel, false, propagationDirection.getOpposite()));
                  }
               }
            }
         }
      }
   }

   private void propagateFromEmptySections(
      final BlockPos fromNode, final BlockPos toNode, final Direction propagationDirection, final int toLevel, final boolean increase
   ) {
      short local = SectionPos.sectionRelativePos(toNode);
      if (SectionPos.sectionRelative(fromNode.getY()) != 0
         || !crossedSectionEdge(propagationDirection, SectionPos.sectionRelativeX(local), SectionPos.sectionRelativeZ(local))) {
         return;
      }

      SectionPos fromSection = SectionPos.of(fromNode);
      SectionPos toSection = SectionPos.of(toNode);
      Integer belowGap = this.storage.sectionYs(fromSection.withY(0)).lower(fromSection.y());
      var destinationYs = this.storage.sectionYs(toSection.withY(0)).headSet(toSection.y(), false);
      if (belowGap != null) {
         destinationYs = destinationYs.tailSet(belowGap, false);
      }

      for (int sectionY : destinationYs.descendingSet()) {
         int sectionMinY = SectionPos.sectionToBlockCoord(sectionY);
         for (int localY = 15; localY >= 0; localY--) {
            BlockPos blockNode = toNode.atY(sectionMinY + localY);
            int oldLevel = this.storage.getStoredLevel(blockNode);
            if (increase && oldLevel < toLevel) {
               this.storage.setStoredLevel(blockNode, toLevel);
               if (toLevel > 1) {
                  this.enqueueIncrease(blockNode, LightEngine.QueueEntry.increaseSkipOneDirection(toLevel, true, propagationDirection.getOpposite()));
               }
            } else if (!increase && oldLevel != 0 && oldLevel <= toLevel) {
               this.storage.setStoredLevel(blockNode, 0);
               this.enqueueDecrease(blockNode, LightEngine.QueueEntry.decreaseSkipOneDirection(oldLevel, propagationDirection.getOpposite()));
            }
         }
      }
   }

   private static boolean crossedSectionEdge(final Direction propagationDirection, final int x, final int z) {
      return switch (propagationDirection) {
         case NORTH -> z == 15;
         case SOUTH -> z == 0;
         case WEST -> x == 15;
         case EAST -> x == 0;
         default -> false;
      };
   }

   @Override
   public void setLightEnabled(final ChunkPos pos, final boolean enable) {
      super.setLightEnabled(pos, enable);
      if (enable) {
         ChunkSkyLightSources sources = Objects.requireNonNullElse(this.getChunkSources(pos), this.emptyChunkSources);
         int highestSourceY = sources.getHighestLowestSourceY();
         int lowestFullySourceSectionY = highestSourceY == ChunkSkyLightSources.NEGATIVE_INFINITY
            ? Integer.MIN_VALUE
            : SectionPos.blockToSectionCoord(highestSourceY - 1) + 1;
         SectionPos zeroNode = SectionPos.of(pos, 0);

         for (int sectionY : this.storage.sectionYs(zeroNode).tailSet(lowestFullySourceSectionY, true)) {
            DataLayer dataLayer = this.storage.getDataLayerToWrite(zeroNode.withY(sectionY));
            if (dataLayer != null && dataLayer.isEmpty()) {
               dataLayer.fill(15);
            }
         }
      }
   }

   @Override
   public void propagateLightSources(final ChunkPos pos) {
      SectionPos zeroNode = SectionPos.of(pos, 0);
      this.storage.setLightEnabled(zeroNode, true);
      ChunkSkyLightSources sources = Objects.requireNonNullElse(this.getChunkSources(pos), this.emptyChunkSources);
      ChunkSkyLightSources northSources = Objects.requireNonNullElse(this.getChunkSources(pos.offset(0L, -1L)), this.emptyChunkSources);
      ChunkSkyLightSources southSources = Objects.requireNonNullElse(this.getChunkSources(pos.offset(0L, 1L)), this.emptyChunkSources);
      ChunkSkyLightSources westSources = Objects.requireNonNullElse(this.getChunkSources(pos.offset(-1L, 0L)), this.emptyChunkSources);
      ChunkSkyLightSources eastSources = Objects.requireNonNullElse(this.getChunkSources(pos.offset(1L, 0L)), this.emptyChunkSources);
      BlockPos origin = zeroNode.origin();

      for (int sectionY : this.storage.sectionYs(zeroNode).descendingSet()) {
         SectionPos sectionNode = zeroNode.withY(sectionY);
         DataLayer dataLayer = this.storage.getDataLayerToWrite(sectionNode);
         if (dataLayer != null) {
            int sectionMinY = SectionPos.sectionToBlockCoord(sectionY);
            int sectionMaxY = sectionMinY + 15;
            boolean sourcesBelow = false;

            for (int z = 0; z < 16; z++) {
               for (int x = 0; x < 16; x++) {
                  int lowestSourceY = sources.getLowestSourceY(x, z);
                  if (lowestSourceY <= sectionMaxY) {
                     int northLowestSourceY = z == 0 ? northSources.getLowestSourceY(x, 15) : sources.getLowestSourceY(x, z - 1);
                     int southLowestSourceY = z == 15 ? southSources.getLowestSourceY(x, 0) : sources.getLowestSourceY(x, z + 1);
                     int westLowestSourceY = x == 0 ? westSources.getLowestSourceY(15, z) : sources.getLowestSourceY(x - 1, z);
                     int eastLowestSourceY = x == 15 ? eastSources.getLowestSourceY(0, z) : sources.getLowestSourceY(x + 1, z);
                     int neighborLowestSourceY = Math.max(Math.max(northLowestSourceY, southLowestSourceY), Math.max(westLowestSourceY, eastLowestSourceY));

                     for (int y = sectionMaxY; y >= Math.max(sectionMinY, lowestSourceY); y--) {
                        dataLayer.set(x, SectionPos.sectionRelative(y), z, 15);
                        if (y == lowestSourceY || y < neighborLowestSourceY) {
                           BlockPos blockNode = origin.offsetExact(x, y, z);
                           this.enqueueIncrease(
                              blockNode,
                              LightEngine.QueueEntry.increaseSkySourceInDirections(
                                 y == lowestSourceY, y < northLowestSourceY, y < southLowestSourceY, y < westLowestSourceY, y < eastLowestSourceY
                              )
                           );
                        }
                     }

                     if (lowestSourceY < sectionMinY) {
                        sourcesBelow = true;
                     }
                  }
               }
            }

            if (!sourcesBelow) {
               break;
            }
         }
      }
   }
}
