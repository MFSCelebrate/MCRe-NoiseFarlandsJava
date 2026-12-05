package net.minecraft.world.level.levelgen.feature;

import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

public class VoidStartPlatformFeature extends Feature<NoneFeatureConfiguration> {
    private static final BlockPos PLATFORM_OFFSET = new BlockPos(8, 3, 8);
    private static final ChunkPos PLATFORM_ORIGIN_CHUNK = ChunkPos.containing(PLATFORM_OFFSET);
    private static final int PLATFORM_RADIUS = 16;
    private static final int PLATFORM_RADIUS_CHUNKS = 1;

    public VoidStartPlatformFeature(final Codec<NoneFeatureConfiguration> codec) {
        super(codec);
    }

    private static int checkerboardDistance(final int xa, final int za, final int xb, final int zb) {
        return Math.max(Math.abs(xa - xb), Math.abs(za - zb));
    }

    /**
     * 🔧 MCRe「256bit 坐标」：该区块是否处于【绝对原点】（±1 区块）。
     *
     * <p>参照 1.18.1 BigInteger 版的 {@code VoidStartPlatformFeature}：用 Big 绝对坐标判定，
     * 避免 int 截断造成的误判。
     *
     * @param level          生成层级
     * @param currentChunkPos 当前（局部）区块坐标
     * @return true = 处于绝对原点
     */
    private static boolean isAbsoluteOrigin(final WorldGenLevel level, final ChunkPos currentChunkPos) {
        if (!(level.getLevel() instanceof net.minecraft.server.level.ServerLevel serverLevel)) {
            // 非服务端层级（理论上不会发生）⇒ 保守：按原版语义只在原点附近放
            return checkerboardDistance((int)currentChunkPos.x(), (int)currentChunkPos.z(), (int)PLATFORM_ORIGIN_CHUNK.x(), (int)PLATFORM_ORIGIN_CHUNK.z()) <= 1;
        }

        final net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256 absoluteX =
            serverLevel.absoluteChunkX((int)currentChunkPos.x());
        final net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256 absoluteZ =
            serverLevel.absoluteChunkZ((int)currentChunkPos.z());
        final net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256 one =
            net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256.ONE;
        return net.MinecraftTools.Math._256bit_Refactoring.MathHelperRefactor.abs(absoluteX).compareTo(one) <= 0
            && net.MinecraftTools.Math._256bit_Refactoring.MathHelperRefactor.abs(absoluteZ).compareTo(one) <= 0;
    }

    @Override
    public boolean place(final FeaturePlaceContext<NoneFeatureConfiguration> context) {
        WorldGenLevel level = context.level();
        ChunkPos currentChunkPos = ChunkPos.containing(context.origin());
        // 🔧 MCRe「256bit 坐标」：判定「是否绝对原点」必须用【绝对区块坐标】（256 位）——
        //   int 截断会让远坐标（如 X=-2147483536）误判成「原点附近」⇒ 于是在远区块往 (8,y,8) setBlock
        //   ⇒ 触发 vanilla 的「Detected setBlock in a far chunk」保护 ⇒ 每个区块抛异常 ⇒ 服务端延迟飞起 💥
        //   ⇒ 与 1.18.1 BigInteger 版同款：不在绝对原点就直接返回，**绝不 setBlock** ✓
        if (!this.isAbsoluteOrigin(level, currentChunkPos)) {
            return true;
        }

        BlockPos platformOrigin = PLATFORM_OFFSET.atY(context.origin().getY() + PLATFORM_OFFSET.getY());
        BlockPos.MutableBlockPos blockPos = new BlockPos.MutableBlockPos();

        for (int z = (int)currentChunkPos.getMinBlockZ(); z <= (int)currentChunkPos.getMaxBlockZ(); z++) {
            for (int x = (int)currentChunkPos.getMinBlockX(); x <= (int)currentChunkPos.getMaxBlockX(); x++) {
                if (checkerboardDistance(platformOrigin.getX(), platformOrigin.getZ(), x, z) <= 16) {
                    blockPos.set(x, platformOrigin.getY(), z);
                    if (blockPos.equals(platformOrigin)) {
                        level.setBlock(blockPos, Blocks.COBBLESTONE.defaultBlockState(), 2);
                    } else {
                        level.setBlock(blockPos, Blocks.STONE.defaultBlockState(), 2);
                    }
                }
            }
        }

        return true;
    }
}