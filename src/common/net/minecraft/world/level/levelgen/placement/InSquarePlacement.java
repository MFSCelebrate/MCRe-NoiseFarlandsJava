package net.minecraft.world.level.levelgen.placement;

import com.mojang.serialization.MapCodec;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;

public class InSquarePlacement extends PlacementModifier {
    private static final InSquarePlacement INSTANCE = new InSquarePlacement();
    public static final MapCodec<InSquarePlacement> CODEC = MapCodec.unit(() -> INSTANCE);

    public static InSquarePlacement spread() {
        return INSTANCE;
    }

    @Override
    public Stream<BlockPos> getPositions(final PlacementContext context, final RandomSource random, final BlockPos origin) {
        // 🔧 256bit 坐标链：宽 origin 的 getX() 是饱和 int，+ random 必然溢出成镜像坐标
        //    ⇒ far chunk 写入被拒（feature 全灭 + 日志刷屏）。改 XAsLong 保持宽态。
        long x = random.nextInt(16) + origin.getXAsLong();
        long z = random.nextInt(16) + origin.getZAsLong();
        return Stream.of(BlockPos.of(x, origin.getY(), z));
    }

    @Override
    public PlacementModifierType<?> type() {
        return PlacementModifierType.IN_SQUARE;
    }
}