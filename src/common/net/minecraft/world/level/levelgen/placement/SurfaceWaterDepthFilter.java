package net.minecraft.world.level.levelgen.placement;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.Heightmap;

public class SurfaceWaterDepthFilter extends PlacementFilter {
    public static final MapCodec<SurfaceWaterDepthFilter> CODEC = RecordCodecBuilder.mapCodec(
        i -> i.group(Codec.INT.fieldOf("max_water_depth").forGetter(c -> c.maxWaterDepth)).apply(i, SurfaceWaterDepthFilter::new)
    );
    private final int maxWaterDepth;

    private SurfaceWaterDepthFilter(final int maxWaterDepth) {
        this.maxWaterDepth = maxWaterDepth;
    }

    public static SurfaceWaterDepthFilter forMaxDepth(final int maxWaterDepth) {
        return new SurfaceWaterDepthFilter(maxWaterDepth);
    }

    @Override
    protected boolean shouldPlace(final PlacementContext context, final RandomSource random, final BlockPos origin) {
        // 🔧 256bit 坐标链：宽 origin 走 getHeight 的 long 重载
        int yOceanFloor = (int) context.getHeight(Heightmap.Types.OCEAN_FLOOR, origin.getXAsLong(), origin.getZAsLong());
        int ySurfaceFloor = (int) context.getHeight(Heightmap.Types.WORLD_SURFACE, origin.getXAsLong(), origin.getZAsLong());
        return ySurfaceFloor - yOceanFloor <= this.maxWaterDepth;
    }

    @Override
    public PlacementModifierType<?> type() {
        return PlacementModifierType.SURFACE_WATER_DEPTH_FILTER;
    }
}