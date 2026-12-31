package net.MinecraftTools.terrain.pipeline.bedrockgen;

import java.lang.reflect.Field;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.MinecraftTools.terrain.pipeline.bedrockgen.feature.BedrockBlocks;

/**
 * 🔧 阶段 5：Perlite 方块 id → MCRe BlockState 映射（反射 Blocks 字段名 = 方块名大写）。
 *
 * <p>特殊映射（Perlite 名与 Java 字段名不同）：deadbush→DEAD_BUSH、melon_block→MELON、
 * reeds→SUGAR_CANE、snow→SNOW_BLOCK、hardened_clay→TERRACOTTA、grass_block→GRASS_BLOCK。
 * 映射失败回落 AIR（缓存）。
 */
public final class BedrockBlockStateMapper {
    private static final Map<String, BlockState> CACHE = new ConcurrentHashMap<>();
    private static final Map<String, String> SPECIAL = Map.of(
        "deadbush", "DEAD_BUSH",
        "melon_block", "MELON",
        "reeds", "SUGAR_CANE",
        "snow", "SNOW_BLOCK",
        "hardened_clay", "TERRACOTTA"
    );

    private BedrockBlockStateMapper() {
    }

    /** 按 Perlite 方块 id 取 MCRe BlockState（air=0 → Blocks.AIR）。 */
    public static BlockState stateFor(final int bedrockId) {
        if (bedrockId == 0) {
            return Blocks.AIR.defaultBlockState();
        }
        return CACHE.computeIfAbsent(BedrockBlocks.nameOf(BedrockBlocks.runtime(bedrockId)), BedrockBlockStateMapper::resolve);
    }

    private static BlockState resolve(final String name) {
        final String bare = name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name;
        final String field = SPECIAL.getOrDefault(bare, bare.toUpperCase(Locale.ROOT));
        try {
            final Field f = Blocks.class.getField(field);
            if (f.get(null) instanceof final Block block) {
                return block.defaultBlockState();
            }
        } catch (final Exception ignored) {
        }
        return Blocks.AIR.defaultBlockState();
    }
}
