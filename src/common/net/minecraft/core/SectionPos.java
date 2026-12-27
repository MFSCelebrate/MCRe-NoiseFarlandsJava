package net.minecraft.core;

import io.netty.buffer.ByteBuf;
import java.util.Objects;
import java.util.Spliterators.AbstractSpliterator;
import java.util.function.Consumer;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import dev._256bit.IntRefactor256;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityAccess;
import org.jspecify.annotations.Nullable;

public final class SectionPos implements Comparable<SectionPos> {
   public static final int SECTION_BITS = 4;
   public static final int SECTION_SIZE = 16;
   public static final int SECTION_BLOCK_COUNT = 4096;
   public static final int SECTION_MASK = 15;
   public static final int SECTION_HALF_SIZE = 8;
   public static final int SECTION_MAX_INDEX = 15;
   private static final IntRefactor256 MIN_WIDE_SECTION = IntRefactor256.MIN_VALUE.shiftRight(4);
   private static final IntRefactor256 MAX_WIDE_SECTION = IntRefactor256.MAX_VALUE.shiftRight(4);
   private static final int RELATIVE_X_SHIFT = 8;
   private static final int RELATIVE_Y_SHIFT = 0;
   private static final int RELATIVE_Z_SHIFT = 4;
   public static final StreamCodec<ByteBuf, SectionPos> STREAM_CODEC = new StreamCodec<ByteBuf, SectionPos>() {
      public SectionPos decode(final ByteBuf input) {
         return SectionPos.of(input.readInt(), input.readInt(), input.readInt());
      }

      public void encode(final ByteBuf output, final SectionPos value) {
         // ⚠ 2^35 边界：网络协议 int 域——2^31 区块外截断（原版协议格式）
         int x = (int)value.x();
         int z = (int)value.z();
         output.writeInt(x);
         output.writeInt(value.y);
         output.writeInt(z);
      }
   };
   // 🔧 2^35 突破：x/z 字段 long 化（原 int 窄模式容量仅 ±2^31 区块 = ±2^35 格——
   //    超域坐标走 wideChunk 载体且 x() 走 toIntExact 抛 ⇒ 下游全炸。long 化后窄模式
   //    容量 ±2^63 区块，wideChunk 保留供 2^63+ 极远场景）
   private final long x;
   private final int y;
   private final long z;
   private final @Nullable ChunkPos wideChunk;

   private SectionPos(final int x, final int y, final int z) {
      this((long)x, y, (long)z, null);
   }

   /** 🔧 2^35 突破：long 坐标主构造。 */
   private SectionPos(final long x, final int y, final long z) {
      this(x, y, z, null);
   }

   private SectionPos(final int x, final int y, final int z, final @Nullable ChunkPos wideChunk) {
      this((long)x, y, (long)z, wideChunk);
   }

   private SectionPos(final long x, final int y, final long z, final @Nullable ChunkPos wideChunk) {
      this.x = x;
      this.y = y;
      this.z = z;
      this.wideChunk = wideChunk;
   }

   public static SectionPos of(final int x, final int y, final int z) {
      return new SectionPos(x, y, z);
   }

   /** 🔧 2^35 突破：long 区块坐标版（窄模式 x/z int 字段装不下 2^31 区块 ⇒ 走 ChunkPos 宽分支）。 */
   public static SectionPos of(final long x, final int y, final long z) {
      return of(new ChunkPos(x, z), y);
   }

   public static SectionPos of(final BlockPos pos) {
      int y = blockToSectionCoord(pos.getY());
      return pos.fitsInInt() ? new SectionPos(blockToSectionCoord(pos.getX()), y, blockToSectionCoord(pos.getZ())) : of(ChunkPos.containing(pos), y);
   }

   public static SectionPos of(final ChunkPos pos, final int sectionY) {
      return pos.fitsInInt() ? new SectionPos((int)pos.x(), sectionY, (int)pos.z()) : new SectionPos(0, sectionY, 0, pos);
   }

   public static SectionPos of(final EntityAccess entity) {
      // 🔧 全面宽化（2^59 区块 far chunk 修复）：**禁止经 double**——
      //    旧实现「Mth.lfloor(entityImpl.getX())」在 [2^62, 2^63) 的 double ULP=1024，
      //    量化误差最高 ±512 格 ⇒ 区块中心偏 −9 区块（writeRadius=8 之外）⇒
      //    feature 写入（long 精确 origin）全部落入 far chunk ⇒ 4096 次拒绝/矿脉刷爆日志 + 卡线程。
      //    精确路径：precise 256 位坐标 → blockToSectionCoord（shiftRight 4）→ 宽 ChunkPos 载体；
      //    无 precise 的实体走 blockPosition()（缓存 BlockPos，世界域 long 精确）。
      if (entity instanceof final Entity entityImpl) {
         final net.MinecraftTools.precision.PrecisePosition precise = entityImpl.getPrecisePosition();
         if (precise != null) {
            // toBigInteger 返回自研库类型——toByteArray(补码) 桥接 java.math 后进 IntRefactor256
            final IntRefactor256 blockX256 = IntRefactor256.of(new java.math.BigInteger(precise.exactX().toBigInteger().toByteArray()));
            final IntRefactor256 blockZ256 = IntRefactor256.of(new java.math.BigInteger(precise.exactZ().toBigInteger().toByteArray()));
            // 🔧 双重除修复（2026-12-27 ticket 中心错位破案）：containing(256,256) 内部就是
            //    blockToSectionCoord（方块→区块），必须传【方块坐标】——旧版先手动除成区块坐标
            //    再传 ⇒ containing 再除一次 ⇒ 玩家 section 从 (-38,4,-18) 缩到 (-3,4,-2) ⇒
            //    玩家 ticket/tracking view 中心错位（生成围绕错误中心 + 玩家周围区块降级无法交互）。
            //    ⚠ 2^59 far chunk 场景当时未暴露：大坐标双重除后仍是大数，feature 写入宽化目的"看似"达成。
            final int sectionY = SectionPos.blockToSectionCoord((int) entityImpl.getY());
            return of(ChunkPos.containing(blockX256, blockZ256), sectionY);
         }
         return of(entityImpl.blockPosition());
      }
      return of(entity.blockPosition());
   }

   public static SectionPos of(final Position pos) {
      // 🔧 2^35 突破：原 (int)(lfloor>>4) 在 2^31 区块处溢出镜像（相机 section 错位 ⇒ 渲染失效/卡死）；
      //    委托 of(BlockPos)——其 fitsInInt 分支 + ChunkPos.containing 宽分支已正确处理
      return of(BlockPos.containing(pos.x(), pos.y(), pos.z()));
   }

   public static SectionPos bottomOf(final ChunkAccess chunk) {
      return of(chunk.getPos(), chunk.getMinSectionY());
   }

   public static int posToSectionCoord(final double pos) {
      return (int)Mth.clamp(blockToSectionCoord(Mth.lfloor(pos)), -2147483648L, 2147483647L);
   }

   /** 🔧 2^35 突破：long 域版（不 clamp 到 int——2^31 区块边界处 clamp 会把 2147483648 钳成 2147483647）。 */
   public static long posToSectionCoordLong(final double pos) {
      return blockToSectionCoord(Mth.lfloor(pos));
   }

   public static int blockToSectionCoord(final int blockCoord) {
      return blockCoord >> 4;
   }

   public static int blockToSectionCoord(final double coord) {
      return posToSectionCoord(coord);
   }

   public static long blockToSectionCoord(final long blockCoord) {
      return blockCoord >> 4;
   }

   public static IntRefactor256 blockToSectionCoord(final IntRefactor256 blockCoord) {
      return blockCoord.shiftRight(4);
   }

   public static int sectionRelative(final long blockCoord) {
      // 🔧 网格世界修复：宽坐标（2^31 格外）的局部相对坐标——原 int 版经 getX() 饱和后 & 15 错位
      return (int)(blockCoord & 15);
   }

   public static int sectionRelative(final int blockCoord) {
      return blockCoord & 15;
   }

   public static int sectionRelative(final IntRefactor256 blockCoord) {
      // 🔧 256bit：取低 4 位而非 toInt() 截断（宽坐标下局部坐标依然正确）
      return (int)(blockCoord.toLongSaturated() & 15L);
   }

   public static short sectionRelativePos(final BlockPos pos) {
      boolean narrow = pos.fitsInInt();
      int x = narrow ? sectionRelative(pos.getX()) : sectionRelative(pos.xExact());
      int y = sectionRelative(pos.getY());
      int z = narrow ? sectionRelative(pos.getZ()) : sectionRelative(pos.zExact());
      return (short)(x << 8 | z << 4 | y << 0);
   }

   public static int sectionRelativeX(final short relative) {
      return relative >>> 8 & 15;
   }

   public static int sectionRelativeY(final short relative) {
      return relative >>> 0 & 15;
   }

   public static int sectionRelativeZ(final short relative) {
      return relative >>> 4 & 15;
   }

   public int relativeToBlockX(final short relative) {
      return this.minBlockX() + sectionRelativeX(relative);
   }

   public int relativeToBlockY(final short relative) {
      return this.minBlockY() + sectionRelativeY(relative);
   }

   public int relativeToBlockZ(final short relative) {
      return this.minBlockZ() + sectionRelativeZ(relative);
   }

   public BlockPos relativeToBlockPos(final short relative) {
      return this.origin().offsetExact(sectionRelativeX(relative), sectionRelativeY(relative), sectionRelativeZ(relative));
   }

   public static int sectionToBlockCoord(final int sectionCoord) {
      return sectionCoord << 4;
   }

   public static int sectionToBlockCoord(final int sectionCoord, final int offset) {
      return sectionToBlockCoord(sectionCoord) + offset;
   }

   public static long sectionToBlockCoordLong(final long sectionCoord) {
      return sectionCoord << 4;
   }

   public static long sectionToBlockCoordLong(final long sectionCoord, final long offset) {
      return (sectionCoord << 4) + offset;
   }

   public static IntRefactor256 sectionToBlockCoord(final IntRefactor256 sectionCoord, final int relativeBlock) {
      if (relativeBlock < 0 || relativeBlock >= 16) {
         throw new IllegalArgumentException("Block index must be inside the section");
      } else if (sectionCoord.compareTo(MIN_WIDE_SECTION) >= 0 && sectionCoord.compareTo(MAX_WIDE_SECTION) <= 0) {
         IntRefactor256 origin = sectionCoord.shiftLeft(4);
         return relativeBlock == 0 ? origin : origin.add(IntRefactor256.of(relativeBlock));
      } else {
         throw new ArithmeticException("Section is outside the signed 256-bit block range");
      }
   }

   public long x() {
      // 🔧 2^35 突破：wide 分支不再 toIntExact（返回 long——窄/宽统一）
      return this.wideChunk == null ? this.x : this.wideChunk.x();
   }

   public int y() {
      return this.y;
   }

   public long z() {
      // 🔧 2^35 突破：wide 分支不再 toIntExact（返回 long——窄/宽统一）
      return this.wideChunk == null ? this.z : this.wideChunk.z();
   }

   public boolean fitsInInt() {
      return this.wideChunk == null;
   }

   public int getX() {
      // 🔧 2^35 突破：饱和（对照 BlockPos.getX()——精确值请用 xExact()）
      return Mth.saturateToInt(this.x());
   }

   public int getY() {
      return this.y;
   }

   public int getZ() {
      // 🔧 2^35 突破：饱和（对照 BlockPos.getZ()）
      return Mth.saturateToInt(this.z());
   }

   public IntRefactor256 xExact() {
      return this.wideChunk == null ? IntRefactor256.of(this.x) : this.wideChunk.xExact();
   }

   public IntRefactor256 zExact() {
      return this.wideChunk == null ? IntRefactor256.of(this.z) : this.wideChunk.zExact();
   }

   public SectionPos withY(final int sectionY) {
      return sectionY == this.y ? this : new SectionPos(this.x, sectionY, this.z, this.wideChunk);
   }

   @Override
   public boolean equals(final Object other) {
      // 🔧 全面宽化（2^59 区块 ticket 断链修复）：宽窄形态按【坐标值】等价——
      //    旧版要求 wideChunk 也相等（Objects.equals(null, IntRefactor256) = false）
      //    ⇒ 同一坐标的窄形态与宽形态互不相等 ⇒ ticket 追踪/playersPerChunk/LoadingChunkTracker
      //    按 ChunkPos 查不到 ⇒ PLAYER_LOADING 落不到玩家区块 ⇒ 区块停在 FULL 以下（生成但不加载）。
      //    统一按 long x/y/z 值比较（wideChunk 只是精度载体，坐标语义相同即等价）；
      //    真 256bit 精确比较走 xExact().equals(other.xExact())。
      if (this == other) {
         return true;
      }
      if (!(other instanceof SectionPos pos)) {
         return false;
      }
      if (this.y != pos.y || this.x != pos.x || this.z != pos.z) {
         return false;
      }
      // long 值相同时才需要看 wide 载体（都在 long 域外才有区别）
      if (this.wideChunk == null && pos.wideChunk == null) {
         return true;
      }
      return this.xExact().equals(pos.xExact()) && this.zExact().equals(pos.zExact());
   }

   @Override
   public int hashCode() {
      // 🔧 全面宽化：hashCode 与 equals 的「按值等价」契约对齐——
      //    窄形态与宽形态（同坐标值）必须同 hash：一律用 long 坐标计算（wideChunk 不参与）。
      //    256bit 值超出 long 的两个不同坐标可能同 hash——equals 的 xExact 比较兜底正确性。
      final long x = this.x();
      final long z = this.z();
      return (int) ((this.y + z * 31L) * 31 + x);
   }

   public int compareTo(final SectionPos pos) {
      int yOrder = Integer.compare(this.y, pos.y);
      if (yOrder != 0) {
         return yOrder;
      } else if (this.wideChunk == null && pos.wideChunk == null) {
         int zOrder = Long.compare(this.z, pos.z);
         return zOrder == 0 ? Long.compare(this.x, pos.x) : zOrder;
      } else {
         int zOrder = this.zExact().compareTo(pos.zExact());
         return zOrder == 0 ? this.xExact().compareTo(pos.xExact()) : zOrder;
      }
   }

   @Override
   public String toString() {
      String xText = this.wideChunk == null ? Long.toString(this.x) : this.xExact().toString();
      String zText = this.wideChunk == null ? Long.toString(this.z) : this.zExact().toString();
      return "SectionPos{x=" + xText + ", y=" + this.y + ", z=" + zText + "}";
   }

   public int minBlockX() {
      // ⚠ 2^35 边界：返回 int——2^31 区块外的 block 截断（精确值 sectionToBlockCoordLong）
      return (int)sectionToBlockCoordLong(this.x());
   }

   public int minBlockY() {
      return sectionToBlockCoord(this.y());
   }

   public int minBlockZ() {
      // ⚠ 2^35 边界：同 minBlockX
      return (int)sectionToBlockCoordLong(this.z());
   }

   public int maxBlockX() {
      // ⚠ 2^35 边界：同 minBlockX
      return (int)sectionToBlockCoordLong(this.x(), 15);
   }

   public int maxBlockY() {
      return sectionToBlockCoord(this.y(), 15);
   }

   public int maxBlockZ() {
      // ⚠ 2^35 边界：同 minBlockX
      return (int)sectionToBlockCoordLong(this.z(), 15);
   }

   public BlockPos origin() {
      return this.wideChunk == null
         ? BlockPos.of(this.minBlockXLong(), sectionToBlockCoord(this.y()), this.minBlockZLong())
         : BlockPos.of(this.wideChunk.getBlockXExact(0), sectionToBlockCoord(this.y()), this.wideChunk.getBlockZExact(0));
   }

   public long minBlockXLong() {
      return this.wideChunk == null ? (long)this.x << 4 : this.wideChunk.getMinBlockX();
   }

   public long minBlockYLong() {
      return (long)this.y() << 4;
   }

   public long minBlockZLong() {
      return this.wideChunk == null ? (long)this.z << 4 : this.wideChunk.getMinBlockZ();
   }

   public long centerXLong() {
      return this.wideChunk == null ? ((long)this.x << 4) + 8L : this.wideChunk.getMiddleBlockX();
   }

   public long centerYLong() {
      return ((long)this.y() << 4) + 8L;
   }

   public long centerZLong() {
      return this.wideChunk == null ? ((long)this.z << 4) + 8L : this.wideChunk.getMiddleBlockZ();
   }

   public BlockPos center() {
      return this.origin().offset(8, 8, 8);
   }

   public ChunkPos chunk() {
      return this.wideChunk == null ? new ChunkPos(this.x, this.z) : this.wideChunk;
   }

   public SectionPos offset(final int x, final int y, final int z) {
      int sectionY = Math.addExact(this.y, y);
      if (x == 0 && z == 0) {
         return this.withY(sectionY);
      }

      if (this.wideChunk != null) {
         return of(this.wideChunk.offset(x, z), sectionY);
      }

      long sectionX = (long)this.x + x;
      long sectionZ = (long)this.z + z;
      return (int)sectionX == sectionX && (int)sectionZ == sectionZ
         ? new SectionPos((int)sectionX, sectionY, (int)sectionZ)
         : of(new ChunkPos(sectionX, sectionZ), sectionY);
   }

   public Stream<BlockPos> blocksInside() {
      return BlockPos.betweenClosedStream(this.minBlockX(), this.minBlockY(), this.minBlockZ(), this.maxBlockX(), this.maxBlockY(), this.maxBlockZ());
   }

   public static Stream<SectionPos> cube(final SectionPos center, final int radius) {
      // 🔧 2^35 突破：long 域 center（betweenClosedStream long 版 ✓）
      long x = center.x();
      int y = center.y();
      long z = center.z();
      return betweenClosedStream(x - radius, y - radius, z - radius, x + radius, y + radius, z + radius);
   }

   public static Stream<SectionPos> aroundChunk(final ChunkPos center, final int radius, final int minSection, final int maxSection) {
      int x = (int)center.x();
      int z = (int)center.z();
      return betweenClosedStream(x - radius, minSection, z - radius, x + radius, maxSection, z + radius);
   }

   /** 🔧 2^35 突破：long 坐标版（Cursor3D long 构造已就位）。 */
   public static Stream<SectionPos> betweenClosedStream(final long minX, final int minY, final long minZ, final long maxX, final int maxY, final long maxZ) {
      return StreamSupport.stream(new AbstractSpliterator<SectionPos>(java.lang.Math.multiplyHigh(maxX - minX + 1, 1) >= 0 ? (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1) : Long.MAX_VALUE, 64) {
         private final Cursor3D cursor = new Cursor3D(minX, minY, minZ, maxX, maxY, maxZ);

         @Override
         public boolean tryAdvance(final Consumer<? super SectionPos> action) {
            if (this.cursor.advance()) {
               action.accept(new SectionPos(this.cursor.nextX(), this.cursor.nextY(), this.cursor.nextZ()));
               return true;
            } else {
               return false;
            }
         }
      }, false);
   }

   public static Stream<SectionPos> betweenClosedStream(final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
      return StreamSupport.stream(new AbstractSpliterator<SectionPos>((maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1), 64) {
         private final Cursor3D cursor = new Cursor3D(minX, minY, minZ, maxX, maxY, maxZ);

         @Override
         public boolean tryAdvance(final Consumer<? super SectionPos> action) {
            if (this.cursor.advance()) {
               // 🔧 网格世界修复：Cursor3D x/z 已 long 化——本流的输入域是 int（aroundChunk 强转），强转安全
               action.accept(new SectionPos((int)this.cursor.nextX(), this.cursor.nextY(), (int)this.cursor.nextZ()));
               return true;
            } else {
               return false;
            }
         }
      }, false);
   }

   public static void aroundAndAtBlockPos(final BlockPos blockPos, final Consumer<SectionPos> sectionConsumer) {
      if (blockPos.fitsInInt()) {
         aroundAndAtBlockPos(blockPos.getX(), blockPos.getY(), blockPos.getZ(), sectionConsumer);
      } else {
         SectionPos center = of(blockPos);
         short local = sectionRelativePos(blockPos);
         int x = sectionRelativeX(local);
         int y = sectionRelativeY(local);
         int z = sectionRelativeZ(local);

         for (int dx = x == 0 ? -1 : 0; dx <= (x == 15 ? 1 : 0); dx++) {
            for (int dy = y == 0 ? -1 : 0; dy <= (y == 15 ? 1 : 0); dy++) {
               for (int dz = z == 0 ? -1 : 0; dz <= (z == 15 ? 1 : 0); dz++) {
                  sectionConsumer.accept(center.offset(dx, dy, dz));
               }
            }
         }
      }
   }

   public static void aroundAndAtBlockPos(final int blockX, final int blockY, final int blockZ, final Consumer<SectionPos> sectionConsumer) {
      int minSectionX = (int)blockToSectionCoord(blockX - 1L);
      int maxSectionX = (int)blockToSectionCoord(blockX + 1L);
      int minSectionY = (int)blockToSectionCoord(blockY - 1L);
      int maxSectionY = (int)blockToSectionCoord(blockY + 1L);
      int minSectionZ = (int)blockToSectionCoord(blockZ - 1L);
      int maxSectionZ = (int)blockToSectionCoord(blockZ + 1L);
      if (minSectionX == maxSectionX && minSectionY == maxSectionY && minSectionZ == maxSectionZ) {
         sectionConsumer.accept(of(minSectionX, minSectionY, minSectionZ));
      } else {
         for (int sectionX = minSectionX; sectionX <= maxSectionX; sectionX++) {
            for (int sectionY = minSectionY; sectionY <= maxSectionY; sectionY++) {
               for (int sectionZ = minSectionZ; sectionZ <= maxSectionZ; sectionZ++) {
                  sectionConsumer.accept(of(sectionX, sectionY, sectionZ));
               }
            }
         }
      }
   }
}
