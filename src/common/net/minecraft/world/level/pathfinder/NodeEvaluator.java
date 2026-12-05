package net.minecraft.world.level.pathfinder;

import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.PathNavigationRegion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;

public abstract class NodeEvaluator {
   protected PathfindingContext currentContext;
   protected Mob mob;
   protected final Map<BlockPos, Node> nodes = new HashMap<>();
   protected int entityWidth;
   protected int entityHeight;
   protected int entityDepth;
   protected boolean canPassDoors = true;
   protected boolean canOpenDoors;
   protected boolean canFloat;
   protected boolean canWalkOverFences;

   public void prepare(final PathNavigationRegion level, final Mob entity) {
      this.currentContext = new PathfindingContext(level, entity);
      this.mob = entity;
      this.nodes.clear();
      this.entityWidth = Mth.floor(entity.getBbWidth() + 1.0F);
      this.entityHeight = Mth.floor(entity.getBbHeight() + 1.0F);
      this.entityDepth = Mth.floor(entity.getBbWidth() + 1.0F);
   }

   public void done() {
      this.currentContext = null;
      this.mob = null;
   }

   protected Node getNode(final BlockPos pos) {
      return this.nodes.computeIfAbsent(pos.immutable(), key -> new Node(key.getXAsLong(), key.getY(), key.getZAsLong()));
   }

   protected Node getNode(final long x, final int y, final long z) {
      return this.getNode(BlockPos.of(x, y, z));
   }

   public abstract Node getStart();

   public abstract Target getTarget(double x, double y, double z);

   protected Target getTargetNodeAt(final double x, final double y, final double z) {
      return new Target(this.getNode(Mth.lfloor(x), Mth.floor(y), Mth.lfloor(z)));
   }

   public abstract int getNeighbors(Node[] neighbors, Node pos);

   public abstract PathType getPathTypeOfMob(PathfindingContext context, long x, int y, long z, Mob mob);

   public abstract PathType getPathType(PathfindingContext context, long x, int y, long z);

   public PathType getPathType(final Mob mob, final BlockPos pos) {
      return this.getPathType(new PathfindingContext(mob.level(), mob), pos.getXAsLong(), pos.getY(), pos.getZAsLong());
   }

   public void setCanPassDoors(final boolean canPassDoors) {
      this.canPassDoors = canPassDoors;
   }

   public void setCanOpenDoors(final boolean canOpenDoors) {
      this.canOpenDoors = canOpenDoors;
   }

   public void setCanFloat(final boolean canFloat) {
      this.canFloat = canFloat;
   }

   public void setCanWalkOverFences(final boolean canWalkOverFences) {
      this.canWalkOverFences = canWalkOverFences;
   }

   public boolean canPassDoors() {
      return this.canPassDoors;
   }

   public boolean canOpenDoors() {
      return this.canOpenDoors;
   }

   public boolean canFloat() {
      return this.canFloat;
   }

   public boolean canWalkOverFences() {
      return this.canWalkOverFences;
   }

   public static boolean isBurningBlock(final BlockState blockState) {
      return blockState.is(BlockTags.FIRE)
         || blockState.is(Blocks.LAVA)
         || blockState.is(Blocks.MAGMA_BLOCK)
         || CampfireBlock.isLitCampfire(blockState)
         || blockState.is(Blocks.LAVA_CAULDRON);
   }
}
