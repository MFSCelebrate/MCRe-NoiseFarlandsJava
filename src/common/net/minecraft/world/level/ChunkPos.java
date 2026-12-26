package net.minecraft.world.level;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import io.netty.buffer.ByteBuf;
import java.util.Objects;
import java.util.Spliterators.AbstractSpliterator;
import java.util.function.Consumer;
import java.util.stream.LongStream;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import dev._256bit.IntRefactor256;
import net.minecraft.client.gui.screens.worldselection.WorldMainSettingScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.level.chunk.status.ChunkPyramid;
import org.jspecify.annotations.Nullable;

public final class ChunkPos {
   public static final Codec<ChunkPos> CODEC = Codec.LONG_STREAM
      .<ChunkPos>flatXmap(
         input -> Util.fixedSize(input, 2).map(longs -> new ChunkPos(longs[0], longs[1])),
         pos -> pos.wideX == null && pos.wideZ == null
            ? DataResult.success(LongStream.of(pos.x, pos.z))
            : DataResult.error(() -> "Legacy chunk codec cannot encode " + pos)
      )
      .stable();
   public static final StreamCodec<ByteBuf, ChunkPos> STREAM_CODEC = new StreamCodec<ByteBuf, ChunkPos>() {
      public ChunkPos decode(final ByteBuf input) {
         return FriendlyByteBuf.readChunkPos(input);
      }

      public void encode(final ByteBuf output, final ChunkPos value) {
         FriendlyByteBuf.writeChunkPos(output, value);
      }
   };
   public static final ChunkPos ZERO = new ChunkPos(0L, 0L);
   public static final ChunkPos INVALID_CHUNK_POS = new ChunkPos(1875066L, 1875066L);
   public static final int REGION_BITS = 5;
   public static final int REGION_SIZE = 32;
   private static final int REGION_MASK = 31;
   public static final int REGION_MAX_INDEX = 31;
   private static final int HASH_A = 1664525;
   private static final int HASH_C = 1013904223;
   private static final long HASH_Z_XOR = -559038737L;
   private static final long MAX_SQUARE_ROOT = 3037000499L;
   private final long x;
   private final long z;
   private final @Nullable IntRefactor256 wideX;
   private final @Nullable IntRefactor256 wideZ;

   public ChunkPos(final long x, final long z) {
      this(x, z, null, null);
   }

   public ChunkPos(final IntRefactor256 x, final IntRefactor256 z) {
      this(x.toLong(), z.toLong(), wideCoordinate(x), wideCoordinate(z));
   }

   private ChunkPos(final long x, final long z, final @Nullable IntRefactor256 wideX, final @Nullable IntRefactor256 wideZ) {
      this.x = x;
      this.z = z;
      this.wideX = wideX;
      this.wideZ = wideZ;
   }

   private static @Nullable IntRefactor256 wideCoordinate(final IntRefactor256 value) {
      return value.fitsInLong() ? null : value;
   }

   public long x() {
      // 🔧 全面宽化：宽坐标超 long 域饱和（永不抛）——精确值走 xExact()
      return this.wideX == null ? this.x : this.wideX.toLongSaturated();
   }

   public long z() {
      return this.wideZ == null ? this.z : this.wideZ.toLongSaturated();
   }

   public IntRefactor256 xExact() {
      return coordinate(this.x, this.wideX);
   }

   public IntRefactor256 zExact() {
      return coordinate(this.z, this.wideZ);
   }

   public boolean fitsInInt() {
      return this.wideX == null && this.wideZ == null && (int)this.x == this.x && (int)this.z == this.z;
   }

   public boolean fitsInIntBlockCoordinates() {
      int min = -134217728;
      int max = 134217727;
      return this.wideX == null && this.wideZ == null && this.x >= -134217728L && this.x <= 134217727L && this.z >= -134217728L && this.z <= 134217727L;
   }

   private static IntRefactor256 coordinate(final long lowWord, final @Nullable IntRefactor256 wide) {
      return wide == null ? IntRefactor256.of(lowWord) : wide;
   }

   public static ChunkPos containing(final BlockPos pos) {
      if (pos.fitsInInt()) {
         return new ChunkPos(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
      }

      // 🔧 性能：long 范围内直接用 long 移位（免 IntRefactor256 分配 ⇒ 消除超界后的分配悬崖）
      if (pos.fitsInLong()) {
         return new ChunkPos(pos.getXAsLong() >> 4, pos.getZAsLong() >> 4);
      }

      return containing(pos.xExact(), pos.zExact());
   }

   public static ChunkPos containing(final IntRefactor256 blockX, final IntRefactor256 blockZ) {
      return new ChunkPos(SectionPos.blockToSectionCoord(blockX), SectionPos.blockToSectionCoord(blockZ));
   }

   public static ChunkPos minFromRegion(final int regionX, final int regionZ) {
      return new ChunkPos((long)regionX << 5, (long)regionZ << 5);
   }

   public static ChunkPos maxFromRegion(final int regionX, final int regionZ) {
      return new ChunkPos(((long)regionX << 5) + 31L, ((long)regionZ << 5) + 31L);
   }

   private static boolean fixChunkOutOfBoundsMode() {
      WorldMainSettingScreen.FarLandsConfigData config = WorldMainSettingScreen.FarLandsConfigData.activeConfig;
      return config != null && config.fixChunkOutOfBounds;
   }

   public boolean isValid() {
      return true;
   }

   public static boolean isValid(final long x, final long z) {
      return true;
   }

   public boolean isChunkPosValid() {
      return fixChunkOutOfBoundsMode() ? true : this.isValid();
   }

   public static boolean isChunkPosValid(final int x, final int z) {
      return fixChunkOutOfBoundsMode() ? true : Mth.absMax(x, z) <= ChunkPyramid.MAX_CHUNK_COORDINATE_VALUE;
   }

   @Override
   public boolean equals(final Object obj) {
      // 🔧 全面宽化（2^59 区块 ticket 断链修复）：宽/窄双形态必须按【坐标值】等价——
      //    旧版要求 wideX/wideZ 也相等 ⇒ 同一坐标的窄形态与宽形态互不相等 ⇒
      //    ticket 图（HashMap<ChunkPos,...>）里玩家位置查不到 ⇒ PLAYER_LOADING 落不到玩家区块
      //    ⇒ 区块停在 FULL 以下（生成但不加载）⇒ 不下发 + /setblock 报未加载。
      //    统一按 long 值比较（wide 载体只是 256bit 精度扩展，坐标语义相同）；
      //    真 256bit 精确比较走 xExact().equals(other.xExact())。
      if (this == obj) {
         return true;
      }
      if (!(obj instanceof ChunkPos other)) {
         return false;
      }
      if (this.x != other.x || this.z != other.z) {
         return false;
      }
      // long 值相同时才需要看 wide 载体（都在 long 域外才有区别）
      if (this.wideX == null && this.wideZ == null && other.wideX == null && other.wideZ == null) {
         return true;
      }
      return this.xExact().equals(other.xExact()) && this.zExact().equals(other.zExact());
   }

   @Override
   public int hashCode() {
      // 🔧 全面宽化：hashCode 与 equals 的「按值等价」契约对齐——
      //    窄形态与宽形态（同坐标值）必须同 hash：一律用 long 值 hash（wide 载体不参与）。
      //    256bit 值超出 long 的两个不同坐标可能同 hash——equals 的 xExact 比较兜底正确性。
      return hash(this.x, this.z);
   }

   public static int hash(final long x, final long z) {
      long xTransform = 1664525L * x + 1013904223L;
      long zTransform = 1664525L * (z ^ -559038737L) + 1013904223L;
      return (int)(xTransform ^ zTransform ^ xTransform >>> 32 ^ zTransform >>> 32);
   }

   public long getMiddleBlockX() {
      return this.getBlockX(8L);
   }

   public long getMiddleBlockZ() {
      return this.getBlockZ(8L);
   }

   public long getMinBlockX() {
      return this.getBlockX(0L);
   }

   public long getMinBlockZ() {
      return this.getBlockZ(0L);
   }

   public long getMaxBlockX() {
      return this.getBlockX(15L);
   }

   public long getMaxBlockZ() {
      return this.getBlockZ(15L);
   }

   public long getRegionX() {
      // 🔧 全面宽化：宽坐标超 long 域饱和（永不抛）
      return this.wideX == null ? this.x >> 5 : this.wideX.shiftRight(5).toLongSaturated();
   }

   public long getRegionZ() {
      return this.wideZ == null ? this.z >> 5 : this.wideZ.shiftRight(5).toLongSaturated();
   }

   public ChunkPos region() {
      return this.wideX == null && this.wideZ == null
         ? new ChunkPos(this.x >> 5, this.z >> 5)
         : new ChunkPos(this.xExact().shiftRight(5), this.zExact().shiftRight(5));
   }

   public long getRegionLocalX() {
      return this.x & 31L;
   }

   public long getRegionLocalZ() {
      return this.z & 31L;
   }

   public BlockPos getBlockAt(final int x, final int y, final int z) {
      return new BlockPos((int)this.getBlockX(x), y, (int)this.getBlockZ(z));
   }

   public long getBlockX(final long offset) {
      return blockCoordinateAsLong(this.x, this.wideX, offset);
   }

   public long getBlockZ(final long offset) {
      return blockCoordinateAsLong(this.z, this.wideZ, offset);
   }

   public IntRefactor256 getBlockXExact(final int relativeBlock) {
      return SectionPos.sectionToBlockCoord(this.xExact(), relativeBlock);
   }

   public IntRefactor256 getBlockZExact(final int relativeBlock) {
      return SectionPos.sectionToBlockCoord(this.zExact(), relativeBlock);
   }

   private static long blockCoordinateAsLong(final long section, final @Nullable IntRefactor256 wide, final long offset) {
      if (wide == null && section >= -576460752303423488L && section <= 576460752303423487L) {
         return Math.addExact(section << 4, offset);
      }

      IntRefactor256 targetSection = coordinate(section, wide).addExact(offset >> 4);
      // 🔧 全面宽化（2^63 边界崩溃修复）：toLongExact 在 256bit 值超 signed long 时抛 ArithmeticException
      //    （玩家 X≈2^63 时区块→方块坐标压线爆栈——Render Frame 崩溃）。
      //    返回类型 long 是接口契约，超域饱和（永不抛，三坐标类统一原则）；
      //    精确值走 getBlockXExact（IntRefactor256），消费方可选宽路径。
      return SectionPos.sectionToBlockCoord(targetSection, (int)offset & 15).toLongSaturated();
   }

   public BlockPos getMiddleBlockPosition(final int y) {
      return new BlockPos((int)this.getMiddleBlockX(), y, (int)this.getMiddleBlockZ());
   }

   public boolean contains(final BlockPos pos) {
      return pos.fitsInInt()
         ? this.wideX == null
            && this.wideZ == null
            && this.x == SectionPos.blockToSectionCoord(pos.getX())
            && this.z == SectionPos.blockToSectionCoord(pos.getZ())
         : this.equals(containing(pos));
   }

   @Override
   public String toString() {
      return "["
         + (this.wideX == null ? Long.toString(this.x) : this.wideX.toString())
         + ", "
         + (this.wideZ == null ? Long.toString(this.z) : this.wideZ.toString())
         + "]";
   }

   public BlockPos getWorldPosition() {
      return new BlockPos((int)this.getMinBlockX(), 0, (int)this.getMinBlockZ());
   }

   public long getChessboardDistance(final ChunkPos pos) {
      return Math.max(this.getXDistance(pos), this.getZDistance(pos));
   }

   public long getXDistance(final ChunkPos pos) {
      return absoluteDifference(this.x, this.wideX, pos.x, pos.wideX);
   }

   public long getZDistance(final ChunkPos pos) {
      return absoluteDifference(this.z, this.wideZ, pos.z, pos.wideZ);
   }

   public long getChessboardDistance(final long x, final long z) {
      return Math.max(absoluteDifference(this.x, this.wideX, x, null), absoluteDifference(this.z, this.wideZ, z, null));
   }

   public long distanceSquared(final ChunkPos pos) {
      long dx = absoluteDifference(this.x, this.wideX, pos.x, pos.wideX);
      long dz = absoluteDifference(this.z, this.wideZ, pos.z, pos.wideZ);
      if (dx <= 3037000499L && dz <= 3037000499L) {
         long squared = dx * dx + dz * dz;
         return squared < 0L ? Long.MAX_VALUE : squared;
      } else {
         return Long.MAX_VALUE;
      }
   }

   private static long absoluteDifference(final long a, final @Nullable IntRefactor256 wideA, final long b, final @Nullable IntRefactor256 wideB) {
      if (wideA == null && wideB == null) {
         long delta = Math.max(a, b) - Math.min(a, b);
         return delta < 0L ? Long.MAX_VALUE : delta;
      } else {
         IntRefactor256 left = coordinate(a, wideA);
         IntRefactor256 right = coordinate(b, wideB);
         IntRefactor256 delta = left.compareTo(right) >= 0 ? left.subtract(right) : right.subtract(left);
         return !delta.isNegative() && delta.fitsInLong() ? delta.toLong() : Long.MAX_VALUE;
      }
   }

   public ChunkPos offset(final long dx, final long dz) {
      return dx == 0L && dz == 0L
         ? this
         : new ChunkPos(this.x + dx, this.z + dz, shiftedCoordinate(this.x, this.wideX, dx), shiftedCoordinate(this.z, this.wideZ, dz));
   }

   private static @Nullable IntRefactor256 shiftedCoordinate(final long low, final @Nullable IntRefactor256 wide, final long offset) {
      if (offset == 0L) {
         return wide;
      }

      long sum = low + offset;
      return wide == null && ((low ^ sum) & (offset ^ sum)) >= 0L ? null : wideCoordinate(coordinate(low, wide).addExact(offset));
   }

   public static Stream<ChunkPos> rangeClosed(final ChunkPos center, final long radius) {
      if (radius < 0L) {
         throw new IllegalArgumentException("Chunk radius must be nonnegative");
      } else {
         return rangeClosed(center.offset(-radius, -radius), center.offset(radius, radius));
      }
   }

   public static Stream<ChunkPos> rangeClosed(final ChunkPos from, final ChunkPos to) {
      long xDistance = absoluteDifference(from.x, from.wideX, to.x, to.wideX);
      long zDistance = absoluteDifference(from.z, from.wideZ, to.z, to.wideZ);
      long xSize = xDistance == Long.MAX_VALUE ? Long.MAX_VALUE : xDistance + 1L;
      long zSize = zDistance == Long.MAX_VALUE ? Long.MAX_VALUE : zDistance + 1L;
      long size = xSize > Long.MAX_VALUE / zSize ? Long.MAX_VALUE : xSize * zSize;
      final long xStep = direction(from.x, from.wideX, to.x, to.wideX);
      final long zStep = direction(from.z, from.wideZ, to.z, to.wideZ);
      return StreamSupport.stream(new AbstractSpliterator<ChunkPos>(size, 1296) {
         private @Nullable ChunkPos pos;

         @Override
         public boolean tryAdvance(final Consumer<? super ChunkPos> action) {
            if (this.pos == null) {
               this.pos = from;
            } else {
               if (this.pos.equals(to)) {
                  return false;
               }

               if (this.pos.x == to.x && Objects.equals(this.pos.wideX, to.wideX)) {
                  IntRefactor256 nextWideZ = ChunkPos.shiftedCoordinate(this.pos.z, this.pos.wideZ, zStep);
                  this.pos = new ChunkPos(from.x, this.pos.z + zStep, from.wideX, nextWideZ);
               } else {
                  this.pos = this.pos.offset(xStep, 0L);
               }
            }

            action.accept(this.pos);
            return true;
         }
      }, false);
   }

   private static int direction(final long a, final @Nullable IntRefactor256 wideA, final long b, final @Nullable IntRefactor256 wideB) {
      return wideA == null && wideB == null ? Long.compare(b, a) : coordinate(b, wideB).compareTo(coordinate(a, wideA));
   }
}
