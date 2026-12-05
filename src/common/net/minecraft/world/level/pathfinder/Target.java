package net.minecraft.world.level.pathfinder;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;

public class Target extends Node {
   private float bestHeuristic = Float.MAX_VALUE;
   private Node bestNode;
   private boolean reached;

   public Target(final Node node) {
      super(node.x, node.y, node.z);
   }

   public Target(final long x, final int y, final long z) {
      super(x, y, z);
   }

   public void updateBest(final float heuristic, final Node node) {
      if (heuristic < this.bestHeuristic) {
         this.bestHeuristic = heuristic;
         this.bestNode = node;
      }
   }

   public Node getBestNode() {
      return this.bestNode;
   }

   public void setReached() {
      this.reached = true;
   }

   public boolean isReached() {
      return this.reached;
   }

   public static Target createFromStream(final FriendlyByteBuf buffer) {
      BlockPos pos = buffer.readBlockPos();
      Target node = new Target(pos.getXAsLong(), pos.getY(), pos.getZAsLong());
      readContents(buffer, node);
      return node;
   }
}
