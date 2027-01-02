package net.MinecraftTools.terrain.pipeline.w14inf.overworld;

import java.util.List;
import java.util.Random;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.GenerationStep;

/**
 * 🔧 20w14inf 管线：维度参数（原版 DimensionGenerator.perform + GeneratedDimension 构造器参数摇取的移植）。
 * <p>维度 id → WorldgenRandom(≡java.util.Random) 摇取全部维度特征。
 * <p>生成器三选一：SURFACE（主世界）/ CAVES（下界）/ FLOATING_ISLANDS（末地浮空岛）。
 */
public final class W14infDimensionParams {

    /** 生成器类型（对应原版 ChunkGeneratorType 三选一） */
    public enum GeneratorKind {
        SURFACE, CAVES, FLOATING_ISLANDS
    }

    /** 维度 id（hash & 0x7FFFFFFF）→ 全部维度参数 */
    public static W14infDimensionParams perform(final int dimensionId) {
        return new W14infDimensionParams(dimensionId);
    }

    public final int dimensionId;
    public final GeneratorKind generatorKind;
    public final int seaLevel;
    public final int biomeSize;
    public final int riverSize;
    public final BlockState defaultBlock;
    public final BlockState defaultFluid;
    /** 超温（下界类似） */
    public final boolean ultraWarm;
    /** 有天花板（下界类似） */
    public final boolean hasCeiling;
    /** 固定时间 */
    public final boolean fixedTime;
    public final float fixedTimeValue;
    /** 自然维度（允许重生） */
    public final boolean naturalDimension;
    /** 末地天空 */
    public final boolean endSky;
    /** 每日 tick 数 */
    public final double ticksPerDay;
    /** 雾色 A/B */
    public final double fogAx, fogAy, fogAz;
    public final double fogBx, fogBy, fogBz;
    /** 有雾 */
    public final boolean foggy;
    /** 太阳/月亮大小 */
    public final float sunSize, moonSize;
    /** 云高度 */
    public final int cloudHeight;

    private W14infDimensionParams(final int id) {
        this.dimensionId = id;
        final Random random = new Random(id);

        // 生成器三选一
        this.generatorKind = switch (random.nextInt(3)) {
            case 0 -> GeneratorKind.SURFACE;
            case 1 -> GeneratorKind.CAVES;
            default -> GeneratorKind.FLOATING_ISLANDS;
        };

        // OverworldGeneratorSettings 随机参数
        this.seaLevel = random.nextInt(128);
        this.biomeSize = random.nextInt(8) + 1;
        this.riverSize = random.nextInt(8) + 1;
        this.defaultBlock = randomGroundBlock(random);
        this.defaultFluid = randomLiquidBlock(random);

        // GeneratedDimension 视觉/环境参数（照抄 20w14inf 构造器摇取序）
        this.ultraWarm = random.nextInt(5) == 0;
        this.hasCeiling = random.nextBoolean();
        this.fixedTime = random.nextBoolean();
        this.fixedTimeValue = random.nextFloat();
        this.naturalDimension = random.nextBoolean();
        this.endSky = random.nextInt(8) == 0;
        this.ticksPerDay = Math.max(100.0, random.nextGaussian() * 3.0 * 24000.0);
        this.fogAx = random.nextDouble();
        this.fogAy = random.nextDouble();
        this.fogAz = random.nextDouble();
        this.fogBx = random.nextDouble();
        this.fogBy = random.nextDouble();
        this.fogBz = random.nextDouble();
        this.foggy = random.nextBoolean();
        this.sunSize = (float) Math.max(5.0, 30.0 * (1.0 + 4.0 * random.nextGaussian()));
        this.moonSize = (float) Math.max(5.0, 20.0 * (1.0 + 4.0 * random.nextGaussian()));
        this.cloudHeight = random.nextInt(255);
    }

    // 🔧 随机方块（照抄 20w14inf 的 randomGroundBlock/randomLiquidBlock）
    private static final List<BlockState> GROUND_BLOCKS = BuiltInRegistries.BLOCK.stream()
        .filter(block -> !block.defaultBlockState().isAir())
        .map(Block::defaultBlockState)
        .filter(state -> state.isCollisionShapeFullBlock(net.minecraft.world.level.EmptyBlockGetter.INSTANCE, BlockPos.ZERO))
        .toList();

    private static BlockState randomGroundBlock(final Random random) {
        if (GROUND_BLOCKS.isEmpty()) {
            return Blocks.STONE.defaultBlockState();
        }
        return GROUND_BLOCKS.get(random.nextInt(GROUND_BLOCKS.size()));
    }

    private static BlockState randomLiquidBlock(final Random random) {
        return random.nextInt(5) != 2
            ? (random.nextBoolean() ? Blocks.WATER : Blocks.LAVA).defaultBlockState()
            : randomGroundBlock(random);
    }
}
