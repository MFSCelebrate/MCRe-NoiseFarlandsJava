package net.minecraft.core;

import com.google.common.collect.AbstractIterator;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import io.netty.buffer.ByteBuf;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import javax.annotation.concurrent.Immutable;
import dev._256bit.IntRefactor256;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Util;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.Validate;
import org.jspecify.annotations.Nullable;

@Immutable
public class BlockPos extends Vec3i {
   public static final Codec<BlockPos> CODEC = Codec.INT_STREAM
      .<BlockPos>flatXmap(
         input -> Util.fixedSize(input, 3).map(ints -> new BlockPos(ints[0], ints[1], ints[2])),
         pos -> pos.fitsInInt()
            ? DataResult.success(IntStream.of(pos.getX(), pos.getY(), pos.getZ()))
            : DataResult.error(() -> "Legacy block coordinate codec cannot encode " + pos)
      )
      .stable();
   public static final StreamCodec<ByteBuf, BlockPos> STREAM_CODEC = new StreamCodec<ByteBuf, BlockPos>() {
      public BlockPos decode(final ByteBuf input) {
         return FriendlyByteBuf.readBlockPos(input);
      }

      public void encode(final ByteBuf output, final BlockPos value) {
         FriendlyByteBuf.writeBlockPos(output, value);
      }
   };
   public static final BlockPos ZERO = new BlockPos(0, 0, 0);

   public BlockPos(final int x, final int y, final int z) {
      super(x, y, z);
   }

   public BlockPos(final Vec3i vec3i) {
      this(vec3i.getX(), vec3i.getY(), vec3i.getZ());
   }

   public static BlockPos of(final long x, final int y, final long z) {
      if ((int)x == x && (int)z == z) {
         return new BlockPos((int)x, y, (int)z);
      }

      // 🔧 性能：long 范围内的宽坐标走 LongBlockPos（零 IntRefactor256 分配 ⇒ 消除「超界后分配悬崖」）
      return new BlockPos.LongBlockPos(x, y, z);
   }

   public static BlockPos of(final IntRefactor256 x, final int y, final IntRefactor256 z) {
      if (x.fitsInLong() && z.fitsInLong()) {
         long longX = x.toLong();
         long longZ = z.toLong();
         if ((int)longX == longX && (int)longZ == longZ) {
            return new BlockPos((int)longX, y, (int)longZ);
         }

         // 🔧 性能：long 范围内 ⇒ LongBlockPos（免 IntRefactor256 分配）
         return new BlockPos.LongBlockPos(longX, y, longZ);
      }

      return new BlockPos.WideBlockPos(x, y, z);
   }

   public final boolean fitsInInt() {
      return !this.hasWideCoordinates();
   }

   /**
    * 🔧 256bit 坐标链：X/Z 是否都能用 signed long 精确表示。
    *
    * <p>用于「long 快路径」判定（超界后每次创建 BlockPos/ChunkPos 的分配开销优化）。
    */
   public final boolean fitsInLong() {
      return true;
   }

   public IntRefactor256 xExact() {
      return IntRefactor256.of(this.getX());
   }

   public IntRefactor256 zExact() {
      return IntRefactor256.of(this.getZ());
   }

   public long getXAsLong() {
       return this.getX();
   }

   public long getZAsLong() {
       return this.getZ();
   }

   /**
    * 🔧 本实例是否为「宽坐标」（X/Z 超出 int 范围）。
    *
    * <p>基类恒 false；{@code WideBlockPos} / 宽态 {@code MutableBlockPos} 覆写为 true。
    * ⚠ 反编译源码缺失此默认实现（子类却带 {@code @Override}）——移植时补回。
    */
   boolean hasWideCoordinates() {
       return false;
   }

   /**
    * 🔧 long → int 饱和窄化（超 int 范围钳到边界，<b>不抛</b>、不镜像）。
    *
    * <p>宽坐标下 {@code getX()/getZ()} 只能给出 int，故用饱和而非 {@code Math.toIntExact}
    * ——后者会抛 {@link ArithmeticException} 直接把整局游戏带走。
    * 需要精确坐标的路径请改用 {@code getXAsLong()/xExact()}。
    */
   static int saturateToInt(final long value) {
      if (value > Integer.MAX_VALUE) {
         return Integer.MAX_VALUE;
      } else if (value < Integer.MIN_VALUE) {
         return Integer.MIN_VALUE;
      } else {
         return (int)value;
      }
   }

   /** 🔧 X 坐标的 double 投影（宽坐标走 256bit → double）。 */
   public double getXAsDouble() {
       return this.getX();
   }

   /** 🔧 Z 坐标的 double 投影（宽坐标走 256bit → double）。 */
   public double getZAsDouble() {
       return this.getZ();
   }

   public BlockPos offsetExact(final int x, final int y, final int z) {
      return x == 0 && y == 0 && z == 0 ? this.immutable() : of((long)this.getX() + x, Math.addExact(this.getY(), y), (long)this.getZ() + z);
   }

   public static BlockPos containing(final double x, final double y, final double z) {
      return of(Mth.lfloor(x), Mth.floor(y), Mth.lfloor(z));
   }

   public static BlockPos containing(final Position pos) {
      return containing(pos.x(), pos.y(), pos.z());
   }

   public static BlockPos min(final BlockPos a, final BlockPos b) {
      return new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()));
   }

   public static BlockPos max(final BlockPos a, final BlockPos b) {
      return new BlockPos(Math.max(a.getX(), b.getX()), Math.max(a.getY(), b.getY()), Math.max(a.getZ(), b.getZ()));
   }

   public BlockPos offset(final int x, final int y, final int z) {
      return x == 0 && y == 0 && z == 0 ? this : of((long)this.getX() + x, this.getY() + y, (long)this.getZ() + z);
   }

   public BlockPos offset(final Vec3i vec) {
      return this.offset(vec.getX(), vec.getY(), vec.getZ());
   }

   public BlockPos subtract(final Vec3i vec) {
      return this.offset(-vec.getX(), -vec.getY(), -vec.getZ());
   }

   public BlockPos multiply(final int scale) {
      if (scale == 1) {
         return this;
      } else {
         return scale == 0 ? ZERO : new BlockPos(this.getX() * scale, this.getY() * scale, this.getZ() * scale);
      }
   }

   public BlockPos above() {
      return this.relative(Direction.UP);
   }

   public BlockPos above(final int steps) {
      return this.relative(Direction.UP, steps);
   }

   public BlockPos below() {
      return this.relative(Direction.DOWN);
   }

   public BlockPos below(final int steps) {
      return this.relative(Direction.DOWN, steps);
   }

   public BlockPos north() {
      return this.relative(Direction.NORTH);
   }

   public BlockPos north(final int steps) {
      return this.relative(Direction.NORTH, steps);
   }

   public BlockPos south() {
      return this.relative(Direction.SOUTH);
   }

   public BlockPos south(final int steps) {
      return this.relative(Direction.SOUTH, steps);
   }

   public BlockPos west() {
      return this.relative(Direction.WEST);
   }

   public BlockPos west(final int steps) {
      return this.relative(Direction.WEST, steps);
   }

   public BlockPos east() {
      return this.relative(Direction.EAST);
   }

   public BlockPos east(final int steps) {
      return this.relative(Direction.EAST, steps);
   }

   public BlockPos relative(final Direction direction) {
      return this.offset(direction.getStepX(), direction.getStepY(), direction.getStepZ());
   }

   public BlockPos relative(final Direction direction, final int steps) {
      return steps == 0
         ? this
         : of(this.getX() + (long)direction.getStepX() * steps, this.getY() + direction.getStepY() * steps, this.getZ() + (long)direction.getStepZ() * steps);
   }

   public BlockPos relative(final Direction.Axis axis, final int steps) {
      if (steps == 0) {
         return this;
      }

      int xStep = axis == Direction.Axis.X ? steps : 0;
      int yStep = axis == Direction.Axis.Y ? steps : 0;
      int zStep = axis == Direction.Axis.Z ? steps : 0;
      return this.offset(xStep, yStep, zStep);
   }

   public BlockPos rotate(final Rotation rotation) {
      return switch (rotation) {
         case CLOCKWISE_90 -> new BlockPos(-this.getZ(), this.getY(), this.getX());
         case CLOCKWISE_180 -> new BlockPos(-this.getX(), this.getY(), -this.getZ());
         case COUNTERCLOCKWISE_90 -> new BlockPos(this.getZ(), this.getY(), -this.getX());
         case NONE -> this;
      };
   }

   public BlockPos cross(final Vec3i upVector) {
      return new BlockPos(
         this.getY() * upVector.getZ() - this.getZ() * upVector.getY(),
         this.getZ() * upVector.getX() - this.getX() * upVector.getZ(),
         this.getX() * upVector.getY() - this.getY() * upVector.getX()
      );
   }

   public BlockPos atY(final int y) {
      return new BlockPos(this.getX(), y, this.getZ());
   }

   public BlockPos immutable() {
      return this;
   }

   public BlockPos.MutableBlockPos mutable() {
      return new BlockPos.MutableBlockPos().set(this);
   }

   private static IntRefactor256 exactX(final Vec3i pos) {
      return pos instanceof BlockPos block ? block.xExact() : IntRefactor256.of(pos.getX());
   }

   private static IntRefactor256 exactZ(final Vec3i pos) {
      return pos instanceof BlockPos block ? block.zExact() : IntRefactor256.of(pos.getZ());
   }

   private boolean equalsWide(final Object other) {
      return this == other
         || other instanceof BlockPos pos
            && pos.hasWideCoordinates()
            && this.getY() == pos.getY()
            && this.xExact().equals(pos.xExact())
            && this.zExact().equals(pos.zExact());
   }

   private int hashWide() {
      return (this.getY() + this.zExact().hashCode() * 31) * 31 + this.xExact().hashCode();
   }

   private int compareWide(final Vec3i pos) {
      int yOrder = Integer.compare(this.getY(), pos.getY());
      if (yOrder != 0) {
         return yOrder;
      }

      int zOrder = this.zExact().compareTo(exactZ(pos));
      return zOrder == 0 ? this.xExact().compareTo(exactX(pos)) : zOrder;
   }

   public Vec3 clampLocationWithin(final Vec3 location) {
      return new Vec3(
         Mth.clamp(location.x, this.getX() + 1.0E-5F, this.getX() + 1.0 - 1.0E-5F),
         Mth.clamp(location.y, this.getY() + 1.0E-5F, this.getY() + 1.0 - 1.0E-5F),
         Mth.clamp(location.z, this.getZ() + 1.0E-5F, this.getZ() + 1.0 - 1.0E-5F)
      );
   }

   public static Iterable<BlockPos> randomInCube(final RandomSource random, final int limit, final BlockPos center, final int sizeToScanInAllDirections) {
      return randomBetweenClosed(
         random,
         limit,
         center.getXAsLong() - sizeToScanInAllDirections,
         center.getY() - sizeToScanInAllDirections,
         center.getZAsLong() - sizeToScanInAllDirections,
         center.getXAsLong() + sizeToScanInAllDirections,
         center.getY() + sizeToScanInAllDirections,
         center.getZAsLong() + sizeToScanInAllDirections
      );
   }

   @Deprecated
   public static Stream<BlockPos> squareOutSouthEast(final BlockPos from) {
      return Stream.of(from, from.south(), from.east(), from.south().east());
   }

   public static Iterable<BlockPos> randomBetweenClosed(
      final RandomSource random, final int limit, final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ
   ) {
      return randomBetweenClosed(random, limit, (long)minX, minY, (long)minZ, (long)maxX, maxY, (long)maxZ);
   }

   public static Iterable<BlockPos> randomBetweenClosed(
      final RandomSource random, final int limit, final long minX, final int minY, final long minZ, final long maxX, final int maxY, final long maxZ
   ) {
      int width = Math.toIntExact(maxX - minX + 1L);
      int height = maxY - minY + 1;
      int depth = Math.toIntExact(maxZ - minZ + 1L);
      return () -> new AbstractIterator<BlockPos>() {
         private final BlockPos.MutableBlockPos nextPos = new BlockPos.MutableBlockPos();
         private int counter = limit;

         protected BlockPos computeNext() {
            if (this.counter <= 0) {
               return (BlockPos)this.endOfData();
            }

            BlockPos next = this.nextPos.set(minX + random.nextInt(width), minY + random.nextInt(height), minZ + random.nextInt(depth));
            this.counter--;
            return next;
         }
      };
   }

   public static Iterable<BlockPos> withinManhattan(final BlockPos origin, final int reachX, final int reachY, final int reachZ) {
      int maxDepth = reachX + reachY + reachZ;
      return () -> new AbstractIterator<BlockPos>() {
         private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
         private int currentDepth;
         private int maxX;
         private int maxY;
         private int x;
         private int y;
         private int mirroredZ;

         protected BlockPos computeNext() {
            if (this.mirroredZ != 0) {
               this.cursor.move(0, 0, -2 * this.mirroredZ);
               this.mirroredZ = 0;
               return this.cursor;
            }

            BlockPos found;
            for (found = null; found == null; this.y++) {
               if (this.y > this.maxY) {
                  this.x++;
                  if (this.x > this.maxX) {
                     this.currentDepth++;
                     if (this.currentDepth > maxDepth) {
                        return (BlockPos)this.endOfData();
                     }

                     this.maxX = Math.min(reachX, this.currentDepth);
                     this.x = -this.maxX;
                  }

                  this.maxY = Math.min(reachY, this.currentDepth - Math.abs(this.x));
                  this.y = -this.maxY;
               }

               int xx = this.x;
               int yy = this.y;
               int zz = this.currentDepth - Math.abs(xx) - Math.abs(yy);
               if (zz <= reachZ) {
                  this.mirroredZ = zz;
                  found = this.cursor.setWithOffset(origin, xx, yy, zz);
               }
            }

            return found;
         }
      };
   }

   public static Optional<BlockPos> findClosestMatch(
      final BlockPos startPos, final int horizontalSearchRadius, final int verticalSearchRadius, final Predicate<BlockPos> predicate
   ) {
      for (BlockPos blockPos : withinManhattan(startPos, horizontalSearchRadius, verticalSearchRadius, horizontalSearchRadius)) {
         if (predicate.test(blockPos)) {
            return Optional.of(blockPos);
         }
      }

      return Optional.empty();
   }

   public static Stream<BlockPos> withinManhattanStream(final BlockPos origin, final int reachX, final int reachY, final int reachZ) {
      return StreamSupport.stream(withinManhattan(origin, reachX, reachY, reachZ).spliterator(), false);
   }

   public static Iterable<BlockPos> betweenClosed(final AABB box) {
      BlockPos startPos = containing(box.minX, box.minY, box.minZ);
      BlockPos endPos = containing(box.maxX, box.maxY, box.maxZ);
      return betweenClosed(startPos, endPos);
   }

   public static Iterable<BlockPos> betweenClosed(final BlockPos a, final BlockPos b) {
      return betweenClosed(
         Math.min(a.getXAsLong(), b.getXAsLong()),
         Math.min(a.getY(), b.getY()),
         Math.min(a.getZAsLong(), b.getZAsLong()),
         Math.max(a.getXAsLong(), b.getXAsLong()),
         Math.max(a.getY(), b.getY()),
         Math.max(a.getZAsLong(), b.getZAsLong())
      );
   }

   public static Stream<BlockPos> betweenClosedStream(final BlockPos a, final BlockPos b) {
      return StreamSupport.stream(betweenClosed(a, b).spliterator(), false);
   }

   public static Stream<BlockPos> betweenClosedStream(final BoundingBox boundingBox) {
      // 🔧 2^35 突破：BoundingBox long 化后 span 域 (int) 强转（结构 span 小）
      return betweenClosedStream(
         (int)Math.min(boundingBox.minX(), boundingBox.maxX()),
         (int)Math.min(boundingBox.minY(), boundingBox.maxY()),
         (int)Math.min(boundingBox.minZ(), boundingBox.maxZ()),
         (int)Math.max(boundingBox.minX(), boundingBox.maxX()),
         (int)Math.max(boundingBox.minY(), boundingBox.maxY()),
         (int)Math.max(boundingBox.minZ(), boundingBox.maxZ())
      );
   }

   public static Stream<BlockPos> betweenClosedStream(final AABB box) {
      return StreamSupport.stream(betweenClosed(box).spliterator(), false);
   }

   public static Stream<BlockPos> betweenClosedStream(final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
      return StreamSupport.stream(betweenClosed(minX, minY, minZ, maxX, maxY, maxZ).spliterator(), false);
   }

   /** 🔧 256bit 坐标链：long 版范围流（AI 行为等超 2^31 格路径——int 版调用前坐标运算溢出 → toIntExact 抛）。 */
   public static Stream<BlockPos> betweenClosedStream(final long minX, final int minY, final long minZ, final long maxX, final int maxY, final long maxZ) {
      return StreamSupport.stream(betweenClosed(minX, minY, minZ, maxX, maxY, maxZ).spliterator(), false);
   }

   public static Iterable<BlockPos> betweenClosed(final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
      return betweenClosed((long)minX, minY, (long)minZ, (long)maxX, maxY, (long)maxZ);
   }

   /**
    * 🔧 256bit 坐标链：long 版范围遍历（公开给方块随机 tick/生长等路径）。
    *
    * <p>int 版的坐标运算（{@code pos.getX() ± 4}）在超 2^31 格时会 int 溢出
    * ⇒ 范围反向 ⇒ {@code Math.toIntExact(maxX - minX + 1)} 抛异常 ⇒ 方块随机 tick 崩溃。
    */
   public static Iterable<BlockPos> betweenClosed(final long minX, final int minY, final long minZ, final long maxX, final int maxY, final long maxZ) {
      int width = Math.toIntExact(maxX - minX + 1L);
      int height = maxY - minY + 1;
      int depth = Math.toIntExact(maxZ - minZ + 1L);
      int end = width * height * depth;
      return () -> new AbstractIterator<BlockPos>() {
         private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
         private int index;

         protected BlockPos computeNext() {
            if (this.index == end) {
               return (BlockPos)this.endOfData();
            }

            int x = this.index % width;
            int slice = this.index / width;
            int y = slice % height;
            int z = slice / height;
            this.index++;
            return this.cursor.setOrCreate(minX + x, minY + y, minZ + z);
         }
      };
   }

   public static Iterable<BlockPos> neighborColumn(final int startX, final int startY, final int startZ, final int endY) {
      int yDirection = endY > startY ? 1 : -1;
      int height = Math.abs(endY - startY) + 1;
      Vec3i[] steps = new Vec3i[]{
         new Vec3i(0, 0, 0), Direction.NORTH.getUnitVec3i(), Direction.EAST.getUnitVec3i(), Direction.SOUTH.getUnitVec3i(), Direction.WEST.getUnitVec3i()
      };
      int stepCount = steps.length * height;
      return () -> new AbstractIterator<BlockPos>() {
         private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
         private int index;

         protected BlockPos computeNext() {
            if (this.index == stepCount) {
               return (BlockPos)this.endOfData();
            }

            int y = this.index % height;
            int stepIndex = this.index / height;
            Vec3i step = steps[stepIndex];
            this.index++;
            return this.cursor.set(startX + step.getX(), startY + y * yDirection, startZ + step.getZ());
         }
      };
   }

   public static Iterable<BlockPos.MutableBlockPos> spiralAround(
      final BlockPos center, final int radius, final Direction firstDirection, final Direction secondDirection
   ) {
      Validate.validState(firstDirection.getAxis() != secondDirection.getAxis(), "The two directions cannot be on the same axis", new Object[0]);
      return () -> new AbstractIterator<BlockPos.MutableBlockPos>() {
         private final Direction[] directions = new Direction[]{firstDirection, secondDirection, firstDirection.getOpposite(), secondDirection.getOpposite()};
         private final BlockPos.MutableBlockPos cursor = center.mutable().move(secondDirection);
         private final int legs = 4 * radius;
         private int leg = -1;
         private int legSize;
         private int legIndex;
         private int lastX = this.cursor.getX();
         private int lastY = this.cursor.getY();
         private int lastZ = this.cursor.getZ();

         protected BlockPos.MutableBlockPos computeNext() {
            this.cursor.set(this.lastX, this.lastY, this.lastZ).move(this.directions[(this.leg + 4) % 4]);
            this.lastX = this.cursor.getX();
            this.lastY = this.cursor.getY();
            this.lastZ = this.cursor.getZ();
            if (this.legIndex >= this.legSize) {
               if (this.leg >= this.legs) {
                  return (BlockPos.MutableBlockPos)this.endOfData();
               }

               this.leg++;
               this.legIndex = 0;
               this.legSize = this.leg / 2 + 1;
            }

            this.legIndex++;
            return this.cursor;
         }
      };
   }

   public static int breadthFirstTraversal(
      final BlockPos startPos,
      final int maxDepth,
      final int maxCount,
      final BiConsumer<BlockPos, Consumer<BlockPos>> neighbourProvider,
      final Function<BlockPos, BlockPos.TraversalNodeStatus> nodeProcessor
   ) {
      record Node(BlockPos pos, int depth) {
      }

      Queue<Node> nodes = new ArrayDeque<>();
      Set<BlockPos> visited = new HashSet<>();
      nodes.add(new Node(startPos, 0));
      int count = 0;

      while (!nodes.isEmpty()) {
         Node node = nodes.poll();
         BlockPos currentPos = node.pos;
         int depth = node.depth;
         if (visited.add(currentPos.immutable())) {
            BlockPos.TraversalNodeStatus next = nodeProcessor.apply(currentPos);
            if (next != BlockPos.TraversalNodeStatus.SKIP) {
               if (next == BlockPos.TraversalNodeStatus.STOP) {
                  break;
               }

               if (++count >= maxCount) {
                  return count;
               }

               if (depth < maxDepth) {
                  neighbourProvider.accept(currentPos, pos -> nodes.add(new Node(pos.immutable(), depth + 1)));
               }
            }
         }
      }

      return count;
   }

   public static Iterable<BlockPos> betweenCornersInDirection(final AABB aabb, final Vec3 direction) {
      return betweenCornersInDirection(containing(aabb.getMinPosition()), containing(aabb.getMaxPosition()), direction);
   }

   public static Iterable<BlockPos> betweenCornersInDirection(final BlockPos firstCorner, final BlockPos secondCorner, final Vec3 direction) {
      return betweenCornersInDirection(
         firstCorner.getXAsLong(),
         firstCorner.getY(),
         firstCorner.getZAsLong(),
         secondCorner.getXAsLong(),
         secondCorner.getY(),
         secondCorner.getZAsLong(),
         direction
      );
   }

   public static Iterable<BlockPos> betweenCornersInDirection(
      final long firstCornerX,
      final int firstCornerY,
      final long firstCornerZ,
      final long secondCornerX,
      final int secondCornerY,
      final long secondCornerZ,
      final Vec3 direction
   ) {
      long minCornerX = Math.min(firstCornerX, secondCornerX);
      int minCornerY = Math.min(firstCornerY, secondCornerY);
      long minCornerZ = Math.min(firstCornerZ, secondCornerZ);
      long maxCornerX = Math.max(firstCornerX, secondCornerX);
      int maxCornerY = Math.max(firstCornerY, secondCornerY);
      long maxCornerZ = Math.max(firstCornerZ, secondCornerZ);
      int diffX = Math.toIntExact(maxCornerX - minCornerX);
      int diffY = maxCornerY - minCornerY;
      int diffZ = Math.toIntExact(maxCornerZ - minCornerZ);
      long startCornerX = direction.x >= 0.0 ? minCornerX : maxCornerX;
      int startCornerY = direction.y >= 0.0 ? minCornerY : maxCornerY;
      long startCornerZ = direction.z >= 0.0 ? minCornerZ : maxCornerZ;
      List<Direction.Axis> axes = Direction.axisStepOrder(direction);
      Direction.Axis firstVisitAxis = axes.get(0);
      Direction.Axis secondVisitAxis = axes.get(1);
      Direction.Axis thirdVisitAxis = axes.get(2);
      Direction firstVisitDir = direction.get(firstVisitAxis) >= 0.0 ? firstVisitAxis.getPositive() : firstVisitAxis.getNegative();
      Direction secondVisitDir = direction.get(secondVisitAxis) >= 0.0 ? secondVisitAxis.getPositive() : secondVisitAxis.getNegative();
      Direction thirdVisitDir = direction.get(thirdVisitAxis) >= 0.0 ? thirdVisitAxis.getPositive() : thirdVisitAxis.getNegative();
      int firstMax = firstVisitAxis.choose(diffX, diffY, diffZ);
      int secondMax = secondVisitAxis.choose(diffX, diffY, diffZ);
      int thirdMax = thirdVisitAxis.choose(diffX, diffY, diffZ);
      return () -> new AbstractIterator<BlockPos>() {
         private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
         private int firstIndex;
         private int secondIndex;
         private int thirdIndex;
         private boolean end;
         private final int firstDirX = firstVisitDir.getStepX();
         private final int firstDirY = firstVisitDir.getStepY();
         private final int firstDirZ = firstVisitDir.getStepZ();
         private final int secondDirX = secondVisitDir.getStepX();
         private final int secondDirY = secondVisitDir.getStepY();
         private final int secondDirZ = secondVisitDir.getStepZ();
         private final int thirdDirX = thirdVisitDir.getStepX();
         private final int thirdDirY = thirdVisitDir.getStepY();
         private final int thirdDirZ = thirdVisitDir.getStepZ();

         protected BlockPos computeNext() {
            if (this.end) {
               return (BlockPos)this.endOfData();
            }

            BlockPos result = this.cursor
               .setOrCreate(
                  startCornerX + this.firstDirX * this.firstIndex + this.secondDirX * this.secondIndex + this.thirdDirX * this.thirdIndex,
                  startCornerY + this.firstDirY * this.firstIndex + this.secondDirY * this.secondIndex + this.thirdDirY * this.thirdIndex,
                  startCornerZ + this.firstDirZ * this.firstIndex + this.secondDirZ * this.secondIndex + this.thirdDirZ * this.thirdIndex
               );
            if (this.thirdIndex < thirdMax) {
               this.thirdIndex++;
            } else if (this.secondIndex < secondMax) {
               this.secondIndex++;
               this.thirdIndex = 0;
            } else if (this.firstIndex < firstMax) {
               this.firstIndex++;
               this.thirdIndex = 0;
               this.secondIndex = 0;
            } else {
               this.end = true;
            }

            return result;
         }
      };
   }

   public static class MutableBlockPos extends BlockPos {
      private @Nullable IntRefactor256 wideX;
      private @Nullable IntRefactor256 wideZ;

      public BlockPos setOrCreate(final long x, final int y, final long z) {
         return (int)x == x && (int)z == z ? this.set((int)x, y, (int)z) : BlockPos.of(x, y, z);
      }

      public MutableBlockPos() {
         this(0, 0, 0);
      }

      public MutableBlockPos(final int x, final int y, final int z) {
         super(x, y, z);
      }

      public MutableBlockPos(final double x, final double y, final double z) {
         this();
         this.set(x, y, z);
      }

      @Override
      boolean hasWideCoordinates() {
         return this.wideX != null;
      }

      @Override
      public int getX() {
         // 🔧 256bit：宽坐标不再抛异常（饱和兜底；精确值请用 getXAsLong()/xExact()）
         return this.wideX == null ? super.getX() : saturateToInt(this.wideX.toLongSaturated());
      }

      @Override
      public int getZ() {
         // 🔧 256bit：宽坐标不再抛异常（饱和兜底；精确值请用 getZAsLong()/zExact()）
         return this.wideZ == null ? super.getZ() : saturateToInt(this.wideZ.toLongSaturated());
      }

      @Override
      public long getXAsLong() {
         // 🔧 全面宽化：宽坐标超 long 域饱和（永不抛）——精确值走 xExact()
         return this.wideX == null ? super.getX() : this.wideX.toLongSaturated();
      }

      @Override
      public long getZAsLong() {
         return this.wideZ == null ? super.getZ() : this.wideZ.toLongSaturated();
      }

      @Override
      public double getXAsDouble() {
         return this.wideX == null ? super.getX() : this.wideX.toDouble();
      }

      @Override
      public double getZAsDouble() {
         return this.wideZ == null ? super.getZ() : this.wideZ.toDouble();
      }

      @Override
      public IntRefactor256 xExact() {
         return this.wideX == null ? super.xExact() : this.wideX;
      }

      @Override
      public IntRefactor256 zExact() {
         return this.wideZ == null ? super.zExact() : this.wideZ;
      }

      @Override
      public boolean equals(final Object other) {
         return this.fitsInInt() ? super.equals(other) : super.equalsWide(other);
      }

      @Override
      public int hashCode() {
         return this.fitsInInt() ? super.hashCode() : super.hashWide();
      }

      @Override
      public int compareTo(final Vec3i pos) {
         return this.fitsInInt() ? super.compareTo(pos) : super.compareWide(pos);
      }

      @Override
      public BlockPos atY(final int y) {
         return this.fitsInInt() ? super.atY(y) : BlockPos.of(this.xExact(), y, this.zExact());
      }

      @Override
      public String toString() {
         return this.fitsInInt() ? super.toString() : this.immutable().toString();
      }

      @Override
      public String toShortString() {
         return this.fitsInInt() ? super.toShortString() : this.immutable().toShortString();
      }

      @Override
      public BlockPos offsetExact(final int x, final int y, final int z) {
         return this.fitsInInt() ? super.offsetExact(x, y, z) : this.immutable().offsetExact(x, y, z);
      }

      @Override
      public BlockPos offset(final int x, final int y, final int z) {
         return this.fitsInInt() ? super.offset(x, y, z).immutable() : this.immutable().offset(x, y, z);
      }

      @Override
      public BlockPos multiply(final int scale) {
         return super.multiply(scale).immutable();
      }

      @Override
      public BlockPos relative(final Direction direction, final int steps) {
         return this.fitsInInt() ? super.relative(direction, steps).immutable() : this.immutable().relative(direction, steps);
      }

      @Override
      public BlockPos relative(final Direction.Axis axis, final int steps) {
         return this.fitsInInt() ? super.relative(axis, steps).immutable() : this.immutable().relative(axis, steps);
      }

      @Override
      public BlockPos rotate(final Rotation rotation) {
         return super.rotate(rotation).immutable();
      }

      public BlockPos.MutableBlockPos set(final int x, final int y, final int z) {
         super.setX(x);
         super.setY(y);
         super.setZ(z);
         this.wideX = null;
         this.wideZ = null;
         return this;
      }

      public BlockPos.MutableBlockPos set(final long x, final int y, final long z) {
         return (int)x == x && (int)z == z ? this.set((int)x, y, (int)z) : this.set(IntRefactor256.of(x), y, IntRefactor256.of(z));
      }

      public BlockPos.MutableBlockPos set(final IntRefactor256 x, final int y, final IntRefactor256 z) {
         if (x.fitsInLong() && z.fitsInLong()) {
            long lx = x.toLong();
            long lz = z.toLong();
            if ((int)lx == lx && (int)lz == lz) {
               return this.set((int)lx, y, (int)lz);
            }
         }

         this.wideX = x;
         this.wideZ = z;
         super.setY(y);
         return this;
      }

      public BlockPos.MutableBlockPos set(final double x, final double y, final double z) {
         return this.set(Mth.lfloor(x), Mth.floor(y), Mth.lfloor(z));
      }

      public BlockPos.MutableBlockPos set(final Vec3i vec) {
         return vec.hasWideCoordinates() ? this.set(BlockPos.exactX(vec), vec.getY(), BlockPos.exactZ(vec)) : this.set(vec.getX(), vec.getY(), vec.getZ());
      }

      public BlockPos.MutableBlockPos set(final AxisCycle transform, final int x, final int y, final int z) {
         return this.set(transform.cycle(x, y, z, Direction.Axis.X), transform.cycle(x, y, z, Direction.Axis.Y), transform.cycle(x, y, z, Direction.Axis.Z));
      }

      public BlockPos.MutableBlockPos setWithOffset(final Vec3i pos, final Direction direction) {
         return this.setWithOffset(pos, direction.getStepX(), direction.getStepY(), direction.getStepZ());
      }

      public BlockPos.MutableBlockPos setWithOffset(final Vec3i pos, final int x, final int y, final int z) {
         return this.setWithOffset(pos, (long)x, y, (long)z);
      }

      private BlockPos.MutableBlockPos setWithOffset(final Vec3i pos, final long x, final int y, final long z) {
         int targetY = pos.getY() + y;
         return pos.hasWideCoordinates()
            ? this.set(BlockPos.exactX(pos).addExact(x), targetY, BlockPos.exactZ(pos).addExact(z))
            : this.set(pos.getX() + x, targetY, pos.getZ() + z);
      }

      public BlockPos.MutableBlockPos setWithOffset(final Vec3i pos, final Vec3i offset) {
         return offset.hasWideCoordinates()
            ? this.set(
               BlockPos.exactX(pos).addExact(BlockPos.exactX(offset)), pos.getY() + offset.getY(), BlockPos.exactZ(pos).addExact(BlockPos.exactZ(offset))
            )
            : this.setWithOffset(pos, offset.getX(), offset.getY(), offset.getZ());
      }

      public BlockPos.MutableBlockPos move(final Direction direction) {
         return this.move(direction, 1);
      }

      public BlockPos.MutableBlockPos move(final Direction direction, final int steps) {
         return this.setWithOffset(this, (long)direction.getStepX() * steps, direction.getStepY() * steps, (long)direction.getStepZ() * steps);
      }

      public BlockPos.MutableBlockPos move(final int x, final int y, final int z) {
         return this.setWithOffset(this, x, y, z);
      }

      public BlockPos.MutableBlockPos move(final Vec3i pos) {
         return this.setWithOffset(this, pos);
      }

      public BlockPos.MutableBlockPos clamp(final Direction.Axis axis, final int minimum, final int maximum) {
         return switch (axis) {
            case X -> this.setX(this.wideX == null ? Mth.clamp(super.getX(), minimum, maximum) : clampWide(this.wideX, minimum, maximum));
            case Y -> this.setY(Mth.clamp(this.getY(), minimum, maximum));
            case Z -> this.setZ(this.wideZ == null ? Mth.clamp(super.getZ(), minimum, maximum) : clampWide(this.wideZ, minimum, maximum));
         };
      }

      private static int clampWide(final IntRefactor256 value, final int minimum, final int maximum) {
         if (value.compareTo(IntRefactor256.of(minimum)) < 0) {
            return minimum;
         } else {
            return value.compareTo(IntRefactor256.of(maximum)) > 0 ? maximum : value.toInt();
         }
      }

      public BlockPos.MutableBlockPos setX(final int x) {
         if (this.wideX != null) {
            return this.set(IntRefactor256.of(x), this.getY(), this.zExact());
         }

         super.setX(x);
         return this;
      }

      public BlockPos.MutableBlockPos setY(final int y) {
         super.setY(y);
         return this;
      }

      public BlockPos.MutableBlockPos setZ(final int z) {
         if (this.wideZ != null) {
            return this.set(this.xExact(), this.getY(), IntRefactor256.of(z));
         }

         super.setZ(z);
         return this;
      }

      @Override
      public BlockPos immutable() {
         return this.fitsInInt() ? new BlockPos(this) : BlockPos.of(this.xExact(), this.getY(), this.zExact());
      }
   }

   public enum TraversalNodeStatus {
      ACCEPT,
      SKIP,
      STOP;
   }

   /**
    * 🔧 性能：<b>long 存储的宽坐标</b>（X/Z 超出 int 但在 signed long 内）。
    *
    * <p>为什么需要：Frost_Nova 原方案里所有宽坐标都存 {@link IntRefactor256}（48 字节对象）
    * ⇒ 超界后<b>每次</b> {@code BlockPos.containing/of} 都要 new 2 个 IntRefactor256
    * ⇒ 实测「int 内 37.6ns → 超界 259.3ns（6.9×）」⇒ 高频路径（碰撞/射线/方块查询）累积成秒级延迟。
    * <p>本变体用两个 long 存储 ⇒ <b>零 IntRefactor256 分配</b>；只有显式请求
    * {@link #xExact()}/{@link #zExact()} 时才构造 IntRefactor256。
    */
   private static final class LongBlockPos extends BlockPos {
      private final long wideX;
      private final long wideZ;

      private LongBlockPos(final long x, final int y, final long z) {
         super(0, y, 0);
         this.wideX = x;
         this.wideZ = z;
      }

      @Override
      boolean hasWideCoordinates() {
         return true;
      }

      @Override
      public int getX() {
         return saturateToInt(this.wideX);
      }

      @Override
      public int getZ() {
         return saturateToInt(this.wideZ);
      }

      @Override
      public long getXAsLong() {
         return this.wideX;
      }

      @Override
      public long getZAsLong() {
         return this.wideZ;
      }

      @Override
      public double getXAsDouble() {
         return this.wideX;
      }

      @Override
      public double getZAsDouble() {
         return this.wideZ;
      }

      @Override
      public IntRefactor256 xExact() {
         return IntRefactor256.of(this.wideX);
      }

      @Override
      public IntRefactor256 zExact() {
         return IntRefactor256.of(this.wideZ);
      }

      @Override
      public BlockPos offsetExact(final int x, final int y, final int z) {
         return this.offsetWide(x, y, z);
      }

      @Override
      public BlockPos offset(final int x, final int y, final int z) {
         return this.offsetWide(x, y, z);
      }

      @Override
      public BlockPos relative(final Direction direction) {
         return this.relative(direction, 1);
      }

      @Override
      public BlockPos relative(final Direction direction, final int steps) {
         return this.offsetWide((long) direction.getStepX() * steps, (long) direction.getStepY() * steps, (long) direction.getStepZ() * steps);
      }

      @Override
      public BlockPos relative(final Direction.Axis axis, final int steps) {
         return switch (axis) {
            case X -> this.offsetWide(steps, 0L, 0L);
            case Y -> this.offsetWide(0L, steps, 0L);
            case Z -> this.offsetWide(0L, 0L, steps);
         };
      }

      private BlockPos offsetWide(final long x, final long y, final long z) {
         return x == 0L && y == 0L && z == 0L ? this : of(this.wideX + x, Math.toIntExact(this.getY() + y), this.wideZ + z);
      }

      @Override
      public BlockPos atY(final int y) {
         return y == this.getY() ? this : new BlockPos.LongBlockPos(this.wideX, y, this.wideZ);
      }

      @Override
      public boolean equals(final Object other) {
         return super.equalsWide(other);
      }

      @Override
      public int hashCode() {
         return super.hashWide();
      }

      @Override
      public int compareTo(final Vec3i pos) {
         return super.compareWide(pos);
      }

      @Override
      public String toString() {
         return "BlockPos{x=" + this.wideX + ", y=" + this.getY() + ", z=" + this.wideZ + "}";
      }

      @Override
      public String toShortString() {
         return this.wideX + ", " + this.getY() + ", " + this.wideZ;
      }
   }

   private static final class WideBlockPos extends BlockPos {
      private final IntRefactor256 wideX;
      private final IntRefactor256 wideZ;

      private WideBlockPos(final IntRefactor256 x, final int y, final IntRefactor256 z) {
         super(0, y, 0);
         this.wideX = x;
         this.wideZ = z;
      }

      @Override
      boolean hasWideCoordinates() {
         return true;
      }

      @Override
      public int getX() {
         // 🔧 256bit：宽坐标不再抛异常（饱和兜底；精确值请用 getXAsLong()/xExact()）
         return saturateToInt(this.wideX.toLongSaturated());
      }

      @Override
      public int getZ() {
         // 🔧 256bit：宽坐标不再抛异常（饱和兜底；精确值请用 getZAsLong()/zExact()）
         return saturateToInt(this.wideZ.toLongSaturated());
      }

      @Override
      public long getXAsLong() {
         // 🔧 全面宽化：宽坐标超 long 域饱和（永不抛）
         return this.wideX.toLongSaturated();
      }

      @Override
      public long getZAsLong() {
         return this.wideZ.toLongSaturated();
      }

      @Override
      public double getXAsDouble() {
         return this.wideX.toDouble();
      }

      @Override
      public double getZAsDouble() {
         return this.wideZ.toDouble();
      }

      @Override
      public IntRefactor256 xExact() {
         return this.wideX;
      }

      @Override
      public IntRefactor256 zExact() {
         return this.wideZ;
      }

      @Override
      public BlockPos offsetExact(final int x, final int y, final int z) {
         return this.offsetWide(x, y, z);
      }

      @Override
      public BlockPos offset(final int x, final int y, final int z) {
         return this.offsetWide(x, y, z);
      }

      @Override
      public BlockPos relative(final Direction direction) {
         return this.relative(direction, 1);
      }

      @Override
      public BlockPos relative(final Direction direction, final int steps) {
         return this.offsetWide((long)direction.getStepX() * steps, (long)direction.getStepY() * steps, (long)direction.getStepZ() * steps);
      }

      @Override
      public BlockPos relative(final Direction.Axis axis, final int steps) {
         return switch (axis) {
            case X -> this.offsetWide(steps, 0L, 0L);
            case Y -> this.offsetWide(0L, steps, 0L);
            case Z -> this.offsetWide(0L, 0L, steps);
         };
      }

      private BlockPos offsetWide(final long x, final long y, final long z) {
         return x == 0L && y == 0L && z == 0L ? this : of(this.wideX.addExact(x), Math.toIntExact(this.getY() + y), this.wideZ.addExact(z));
      }

      @Override
      public BlockPos atY(final int y) {
         return y == this.getY() ? this : new BlockPos.WideBlockPos(this.wideX, y, this.wideZ);
      }

      @Override
      public boolean equals(final Object other) {
         return super.equalsWide(other);
      }

      @Override
      public int hashCode() {
         return super.hashWide();
      }

      @Override
      public int compareTo(final Vec3i pos) {
         return super.compareWide(pos);
      }

      @Override
      public String toString() {
         return "BlockPos{x=" + this.wideX + ", y=" + this.getY() + ", z=" + this.wideZ + "}";
      }

      @Override
      public String toShortString() {
         return this.wideX + ", " + this.getY() + ", " + this.wideZ;
      }
   }
}
