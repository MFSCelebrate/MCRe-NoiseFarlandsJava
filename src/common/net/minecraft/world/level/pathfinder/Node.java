package net.minecraft.world.level.pathfinder;

import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public class Node {
   public final long x;
   public final int y;
   public final long z;
   private final int hash;
   public int heapIdx = -1;
   public float g;
   public float h;
   public float f;
   public @Nullable Node cameFrom;
   public boolean closed;
   public float walkedDistance;
   public float costMalus;
   public PathType type = PathType.BLOCKED;

   public Node(final long x, final int y, final long z) {
      this.x = x;
      this.y = y;
      this.z = z;
      this.hash = (Long.hashCode(x) * 31 + y) * 31 + Long.hashCode(z);
   }

   public Node cloneAndMove(final long x, final int y, final long z) {
      Node node = new Node(x, y, z);
      node.heapIdx = this.heapIdx;
      node.g = this.g;
      node.h = this.h;
      node.f = this.f;
      node.cameFrom = this.cameFrom;
      node.closed = this.closed;
      node.walkedDistance = this.walkedDistance;
      node.costMalus = this.costMalus;
      node.type = this.type;
      return node;
   }

   public float distanceTo(final Node to) {
      float xd = (float)(to.x - this.x);
      float yd = to.y - this.y;
      float zd = (float)(to.z - this.z);
      return Mth.sqrt(xd * xd + yd * yd + zd * zd);
   }

   public float distanceToXZ(final Node to) {
      float xd = (float)(to.x - this.x);
      float zd = (float)(to.z - this.z);
      return Mth.sqrt(xd * xd + zd * zd);
   }

   public float distanceTo(final BlockPos pos) {
      float xd = (float)(pos.getXAsLong() - this.x);
      float yd = pos.getY() - this.y;
      float zd = (float)(pos.getZAsLong() - this.z);
      return Mth.sqrt(xd * xd + yd * yd + zd * zd);
   }

   public float distanceToSqr(final Node to) {
      float xd = (float)(to.x - this.x);
      float yd = to.y - this.y;
      float zd = (float)(to.z - this.z);
      return xd * xd + yd * yd + zd * zd;
   }

   public float distanceToSqr(final BlockPos pos) {
      float xd = (float)(pos.getXAsLong() - this.x);
      float yd = pos.getY() - this.y;
      float zd = (float)(pos.getZAsLong() - this.z);
      return xd * xd + yd * yd + zd * zd;
   }

   public float distanceManhattan(final Node to) {
      float xd = (float)Math.abs(to.x - this.x);
      float yd = Math.abs(to.y - this.y);
      float zd = (float)Math.abs(to.z - this.z);
      return xd + yd + zd;
   }

   public float distanceManhattan(final BlockPos pos) {
      float xd = (float)Math.abs(pos.getXAsLong() - this.x);
      float yd = Math.abs(pos.getY() - this.y);
      float zd = (float)Math.abs(pos.getZAsLong() - this.z);
      return xd + yd + zd;
   }

   public BlockPos asBlockPos() {
      return BlockPos.of(this.x, this.y, this.z);
   }

   public Vec3 asVec3() {
      return new Vec3(this.x, this.y, this.z);
   }

   @Override
   public boolean equals(final Object o) {
      return o instanceof Node no ? this.hash == no.hash && this.x == no.x && this.y == no.y && this.z == no.z : false;
   }

   @Override
   public int hashCode() {
      return this.hash;
   }

   public boolean inOpenSet() {
      return this.heapIdx >= 0;
   }

   @Override
   public String toString() {
      return "Node{x=" + this.x + ", y=" + this.y + ", z=" + this.z + "}";
   }

   public void writeToStream(final FriendlyByteBuf buffer) {
      buffer.writeBlockPos(this.asBlockPos());
      buffer.writeFloat(this.walkedDistance);
      buffer.writeFloat(this.costMalus);
      buffer.writeBoolean(this.closed);
      buffer.writeEnum(this.type);
      buffer.writeFloat(this.f);
   }

   public static Node createFromStream(final FriendlyByteBuf buffer) {
      BlockPos pos = buffer.readBlockPos();
      Node node = new Node(pos.getXAsLong(), pos.getY(), pos.getZAsLong());
      readContents(buffer, node);
      return node;
   }

   protected static void readContents(final FriendlyByteBuf buffer, final Node node) {
      node.walkedDistance = buffer.readFloat();
      node.costMalus = buffer.readFloat();
      node.closed = buffer.readBoolean();
      node.type = buffer.readEnum(PathType.class);
      node.f = buffer.readFloat();
   }
}
