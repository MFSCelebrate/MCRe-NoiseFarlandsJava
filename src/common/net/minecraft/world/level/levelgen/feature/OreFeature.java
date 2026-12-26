package net.minecraft.world.level.levelgen.feature;

import com.mojang.serialization.Codec;
import java.util.BitSet;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.util.BitSetCacheUtil;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.BulkSectionAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.configurations.OreConfiguration;

public class OreFeature extends Feature<OreConfiguration> {
   public OreFeature(final Codec<OreConfiguration> codec) {
      super(codec);
   }

   @Override
   public boolean place(final FeaturePlaceContext<OreConfiguration> context) {
      RandomSource random = context.random();
      BlockPos origin = context.origin();
      WorldGenLevel level = context.level();
      OreConfiguration config = context.config();
      float dir = random.nextFloat() * (float) Math.PI;
      float spreadXY = config.size / 8.0F;
      int maxRadius = Mth.ceil((config.size / 16.0F * 2.0F + 1.0F) / 2.0F);
      long originX = origin.getXAsLong();
      long originZ = origin.getZAsLong();
      // 🔧 全面宽化（2^59 区块 far chunk 修复）：**绝对坐标全程 long，double 只做 [0,1) 小数几何**——
      //    旧版 x0 = originX + sin(dir)*spreadXY 在 [2^62,2^63) 的 double ULP=1024：
      //    originX 本身被量化（−144 格）+ sin 偏移被吞 ⇒ 矿脉整体折叠到 −9 区块的镜像位置
      //    ⇒ 写入距 center 9 区块 > writeRadius 8 ⇒ far chunk 拒绝 × 4096/矿脉（180MB 日志 + 卡线程）。
      //    新式：ox0 = long 基准 + dx0 = [0,1) 小数偏移（sin 分量），合成 = ox0 + dx0（long + 小 double 精确）。
      //    doPlace 的 lerp/半径几何全部作用在**小数域**，方块坐标 = (ox0 + int 局部) 恒精确。
      final double sinOff = Math.sin(dir) * spreadXY;
      final double cosOff = Math.cos(dir) * spreadXY;
      final long ox0 = originX + Mth.lfloor(sinOff);
      final double dx0 = sinOff - Math.floor(sinOff);
      final long ox1 = originX + Mth.lfloor(-sinOff);
      final double dx1 = -sinOff - Math.floor(-sinOff);
      final long oz0 = originZ + Mth.lfloor(cosOff);
      final double dz0 = cosOff - Math.floor(cosOff);
      final long oz1 = originZ + Mth.lfloor(-cosOff);
      final double dz1 = -cosOff - Math.floor(-cosOff);
      int spreadY = 2;
      double y0 = origin.getY() + random.nextInt(3) - 2;
      double y1 = origin.getY() + random.nextInt(3) - 2;
      long xStart = originX - Mth.ceil(spreadXY) - maxRadius;
      int yStart = origin.getY() - 2 - maxRadius;
      long zStart = originZ - Mth.ceil(spreadXY) - maxRadius;
      int sizeXZ = 2 * (Mth.ceil(spreadXY) + maxRadius);
      int sizeY = 2 * (2 + maxRadius);

      for (long xprobe = xStart; xprobe <= xStart + sizeXZ; xprobe++) {
         for (long zprobe = zStart; zprobe <= zStart + sizeXZ; zprobe++) {
            if (yStart <= level.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, BlockPos.of(xprobe, 0, zprobe))) {
               return this.doPlace(level, random, config, ox0, dx0, ox1, dx1, oz0, dz0, oz1, dz1, y0, y1, xStart, yStart, zStart, sizeXZ, sizeY);
            }
         }
      }

      return false;
   }

   protected boolean doPlace(
      final WorldGenLevel level,
      final RandomSource random,
      final OreConfiguration config,
      final long ox0,
      final double dx0,
      final long ox1,
      final double dx1,
      final long oz0,
      final double dz0,
      final long oz1,
      final double dz1,
      final double y0,
      final double y1,
      final long xStart,
      final int yStart,
      final long zStart,
      final int sizeXZ,
      final int sizeY
   ) {
      int placed = 0;
      BitSet tested = BitSetCacheUtil.getCachedOrNewBitSet(sizeXZ * sizeY * sizeXZ);
      BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
      int size = config.size;
      // 🔧 全面宽化：data[0]/[2] 存「long 基准 + 小数偏移」的对（基准 long 精确，偏移 [0,1) double）——
      //    lerp 在小数域（dx0↔dx1）+ 双线性去重在小数域 + 半径几何在小数域——绝对量级从不进 double。
      final long[] baseX = new long[size];
      final long[] baseZ = new long[size];
      double[] data = new double[size * 4];

      for (int i = 0; i < size; i++) {
         float step = (float)i / size;
         // 小数域 lerp：跨 0 边界时基准借位（dx0−dx1 可能 <0 或 >1）
         double lerpedDx = Mth.lerp((double)step, dx0, dx1);
         double lerpedDz = Mth.lerp((double)step, dz0, dz1);
         long lerpedBx = ox0 + Mth.lfloor(lerpedDx);
         long lerpedBz = oz0 + Mth.lfloor(lerpedDz);
         baseX[i] = lerpedBx;
         baseZ[i] = lerpedBz;
         data[i * 4 + 0] = lerpedDx - Math.floor(lerpedDx);   // 小数域 xx
         data[i * 4 + 1] = Mth.lerp((double)step, y0, y1);    // Y 高度域小量级，double 安全
         data[i * 4 + 2] = lerpedDz - Math.floor(lerpedDz);   // 小数域 zz
         double ss = random.nextDouble() * size / 16.0;
         double r = ((Mth.sin((float) Math.PI * step) + 1.0F) * ss + 1.0) / 2.0;
         data[i * 4 + 3] = r;
      }

      for (int i1 = 0; i1 < size - 1; i1++) {
         if (!(data[i1 * 4 + 3] <= 0.0)) {
            for (int i2 = i1 + 1; i2 < size; i2++) {
               if (!(data[i2 * 4 + 3] <= 0.0)) {
                  // 去重距离：Δ基准（long 精确）+ Δ小数（double）——合成小量级差
                  double dx = (baseX[i1] - baseX[i2]) + (data[i1 * 4 + 0] - data[i2 * 4 + 0]);
                  double dy = data[i1 * 4 + 1] - data[i2 * 4 + 1];
                  double dz = (baseZ[i1] - baseZ[i2]) + (data[i1 * 4 + 2] - data[i2 * 4 + 2]);
                  double dr = data[i1 * 4 + 3] - data[i2 * 4 + 3];
                  if (dr * dr > dx * dx + dy * dy + dz * dz) {
                     if (dr > 0.0) {
                        data[i2 * 4 + 3] = -1.0;
                     } else {
                        data[i1 * 4 + 3] = -1.0;
                     }
                  }
               }
            }
         }
      }

      try (BulkSectionAccess sectionGetter = new BulkSectionAccess(level)) {
         for (int i = 0; i < size; i++) {
            double r = data[i * 4 + 3];
            if (!(r < 0.0)) {
               // 🔧 全面宽化：vein 中心 = long 基准 + 小数偏移；方块坐标 = base + [−r, +r] 局部（long 精确）
               final long baseXi = baseX[i];
               final long baseZi = baseZ[i];
               final double xx = data[i * 4 + 0];   // 小数域 [0,1)
               final double yy = data[i * 4 + 1];
               final double zz = data[i * 4 + 2];
               final int xLocalMin = Mth.floor(-r) - 1;   // 局部范围（含跨基准借位余量）
               final int xLocalMax = Mth.ceil(r) + 1;
               final int zLocalMin = Mth.floor(-r) - 1;
               final int zLocalMax = Mth.ceil(r) + 1;
               final int yMin = Math.max(Mth.floor(yy - r), yStart);
               final int yMax = Math.max(Mth.floor(yy + r), yMin);

               for (int xLocal = xLocalMin; xLocal <= xLocalMax; xLocal++) {
                  final long x = baseXi + xLocal;
                  // 局部域几何：方块相对 vein 中心的小量级差
                  //   原版：(x + 0.5 − (baseX + xx)) / r = (xLocal + 0.5 − xx) / r（baseX 整数消去）
                  //   —— xx 是中心相对 baseX 的小数余量 [0,1)，基准借位已在 lerp 处并入 baseX
                  final double xd = (xLocal + 0.5 - xx) / r;
                  if (xd * xd < 1.0) {
                     for (int y = yMin; y <= yMax; y++) {
                        double yd = (y + 0.5 - yy) / r;
                        if (xd * xd + yd * yd < 1.0) {
                           for (int zLocal = zLocalMin; zLocal <= zLocalMax; zLocal++) {
                              final long z = baseZi + zLocal;
                              final double zd = (zLocal + 0.5 - zz) / r;
                              if (xd * xd + yd * yd + zd * zd < 1.0 && !level.isOutsideBuildHeight(y)) {
                                 int bitSetIndex = (int)(x - xStart) + (y - yStart) * sizeXZ + (int)(z - zStart) * sizeXZ * sizeY; // x/z 基准+局部，long 差精确 → int 索引（vein 尺寸内小量级）
                                 if (!tested.get(bitSetIndex)) {
                                    tested.set(bitSetIndex);
                                    BlockPos orePos = cursor.setOrCreate(x, y, z);
                                    if (level.ensureCanWrite(orePos)) {
                                       LevelChunkSection section = sectionGetter.getSection(orePos);
                                       if (section != null) {
                                          // 🔧 256bit 坐标链：long 循环变量的局部坐标显式取低 4 位（语义清晰防患）
                                          int sectionRelativeX = SectionPos.sectionRelative((int) (x & 15));
                                          int sectionRelativeY = SectionPos.sectionRelative(y);
                                          int sectionRelativeZ = SectionPos.sectionRelative((int) (z & 15));
                                          BlockState blockState = section.getBlockState(sectionRelativeX, sectionRelativeY, sectionRelativeZ);

                                          for (OreConfiguration.TargetBlockState targetState : config.targetStates) {
                                             if (canPlaceOre(blockState, sectionGetter::getBlockState, random, config, targetState, orePos)) {
                                                section.setBlockState(sectionRelativeX, sectionRelativeY, sectionRelativeZ, targetState.state, false);
                                                placed++;
                                                break;
                                             }
                                          }
                                       }
                                    }
                                 }
                              }
                           }
                        }
                     }
                  }
               }
            }
         }
      }

      return placed > 0;
   }

   public static boolean canPlaceOre(
      final BlockState orePosState,
      final Function<BlockPos, BlockState> blockGetter,
      final RandomSource random,
      final OreConfiguration config,
      final OreConfiguration.TargetBlockState targetState,
      final BlockPos orePos
   ) {
      if (!targetState.target.test(orePosState, random)) {
         return false;
      } else {
         return shouldSkipAirCheck(random, config.discardChanceOnAirExposure) ? true : !isAdjacentToAir(blockGetter, orePos);
      }
   }

   protected static boolean shouldSkipAirCheck(final RandomSource random, final float discardChanceOnAirExposure) {
      if (discardChanceOnAirExposure <= 0.0F) {
         return true;
      } else {
         return discardChanceOnAirExposure >= 1.0F ? false : random.nextFloat() >= discardChanceOnAirExposure;
      }
   }
}
