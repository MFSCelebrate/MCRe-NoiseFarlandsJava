package net.minecraft.world.level.levelgen.placement;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.util.valueproviders.ConstantInt;
import net.minecraft.util.valueproviders.IntProvider;
import net.minecraft.util.valueproviders.IntProviders;
import net.minecraft.util.valueproviders.TrapezoidInt;

public class RandomOffsetPlacement extends PlacementModifier {
    public static final MapCodec<RandomOffsetPlacement> CODEC = RecordCodecBuilder.mapCodec(
        i -> i.group(
                IntProviders.codec(-16, 16).fieldOf("xz_spread").forGetter(c -> c.xzSpread),
                IntProviders.codec(-16, 16).fieldOf("y_spread").forGetter(c -> c.ySpread)
            )
            .apply(i, RandomOffsetPlacement::new)
    );
    private final IntProvider xzSpread;
    private final IntProvider ySpread;

    public static RandomOffsetPlacement of(final IntProvider xzSpread, final IntProvider ySpread) {
        return new RandomOffsetPlacement(xzSpread, ySpread);
    }

    public static RandomOffsetPlacement ofTriangle(final int xzRange, final int yRange) {
        return new RandomOffsetPlacement(TrapezoidInt.triangle(xzRange), TrapezoidInt.triangle(yRange));
    }

    public static RandomOffsetPlacement vertical(final IntProvider ySpread) {
        return new RandomOffsetPlacement(ConstantInt.of(0), ySpread);
    }

    public static RandomOffsetPlacement horizontal(final IntProvider xzSpread) {
        return new RandomOffsetPlacement(xzSpread, ConstantInt.of(0));
    }

    private RandomOffsetPlacement(final IntProvider xzSpread, final IntProvider ySpread) {
        this.xzSpread = xzSpread;
        this.ySpread = ySpread;
    }

    @Override
    public Stream<BlockPos> getPositions(final PlacementContext context, final RandomSource random, final BlockPos origin) {
        // 🔧 256bit 坐标链：宽 origin 走 XAsLong（spread 是小值，long 加法不溢出）
        long scatterX = origin.getXAsLong() + this.xzSpread.sample(random);
        int scatterY = origin.getY() + this.ySpread.sample(random);
        long scatterZ = origin.getZAsLong() + this.xzSpread.sample(random);
        return Stream.of(BlockPos.of(scatterX, scatterY, scatterZ));
    }

    @Override
    public PlacementModifierType<?> type() {
        return PlacementModifierType.RANDOM_OFFSET;
    }
}