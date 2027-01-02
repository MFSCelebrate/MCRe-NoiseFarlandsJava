package net.MinecraftTools.terrain.pipeline;

import java.lang.reflect.Field;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockBlocks;

/**
 * 🔧 阶段 5：Perlite 方块 id → MCRe BlockState 映射（反射 Blocks 字段名 = 方块名大写）。
 *
 * <p>特殊映射（Perlite 名与 Java 字段名不同）：deadbush→DEAD_BUSH、melon_block→MELON、
 * reeds→SUGAR_CANE、snow→SNOW_BLOCK、hardened_clay→TERRACOTTA、magma→MAGMA_BLOCK、
 * quartz_ore→NETHER_QUARTZ_ORE。映射失败回落 AIR（缓存）。
 *
 * <p>🔧 2027-01-02：支持 state 变体（BedrockBlocks.intern(name, stateKey)）——stateKey 形如
 * "connection_north=true;connection_east=false"（基岩版命名），映射到 Java 属性时去掉
 * "connection_" 前缀（chorus_plant / iron_bars 的 north/east/south/west/up/down）。
 */
public final class BedrockBlockStateMapper {
    private static final Map<String, BlockState> CACHE = new ConcurrentHashMap<>();
    private static final Map<String, String> SPECIAL = Map.of(
        "deadbush", "DEAD_BUSH",
        "melon_block", "MELON",
        "reeds", "SUGAR_CANE",
        "snow", "SNOW_BLOCK",
        "hardened_clay", "TERRACOTTA",
        "magma", "MAGMA_BLOCK",
        "quartz_ore", "NETHER_QUARTZ_ORE",
        "mob_spawner", "SPAWNER"
    );

    private BedrockBlockStateMapper() {
    }

    /** 按 Perlite 方块 id 取 MCRe BlockState（air=0 → Blocks.AIR）。 */
    public static BlockState stateFor(final int bedrockId) {
        if (bedrockId == 0) {
            return Blocks.AIR.defaultBlockState();
        }
        final int runtime = BedrockBlocks.runtime(bedrockId);
        final String name = BedrockBlocks.nameOf(runtime);
        final String stateKey = BedrockBlocks.stateKeyOf(runtime);
        final String cacheKey = stateKey == null ? name : name + "|" + stateKey;
        return CACHE.computeIfAbsent(cacheKey, k -> resolve(name, stateKey));
    }

    private static BlockState resolve(final String name, final String stateKey) {
        final String bare = name.startsWith("minecraft:") ? name.substring("minecraft:".length()) : name;
        final String field = SPECIAL.getOrDefault(bare, bare.toUpperCase(Locale.ROOT));
        BlockState state;
        try {
            final Field f = Blocks.class.getField(field);
            if (f.get(null) instanceof final Block block) {
                state = block.defaultBlockState();
            } else {
                return Blocks.AIR.defaultBlockState();
            }
        } catch (final Exception ignored) {
            return Blocks.AIR.defaultBlockState();
        }
        if (stateKey != null) {
            state = applyState(state, stateKey);
        }
        return state;
    }

    /** stateKey "k=v;k=v" → 逐个设置属性（connection_ 前缀去掉）。 */
    private static BlockState applyState(final BlockState state, final String stateKey) {
        BlockState result = state;
        for (final String part : stateKey.split(";")) {
            final int eq = part.indexOf('=');
            if (eq < 0) {
                continue;
            }
            String key = part.substring(0, eq).trim();
            String value = part.substring(eq + 1).trim();
            if (key.startsWith("connection_")) {
                key = key.substring("connection_".length());
            } else if (key.equals("minecraft:cardinal_direction") || key.equals("cardinal_direction")) {
                key = "facing";
            } else if (key.equals("weirdo_direction")) {
                // 基岩版楼梯朝向值：3=north 0=east 2=south 1=west
                key = "facing";
                value = switch (value) {
                    case "3" -> "north";
                    case "0" -> "east";
                    case "2" -> "south";
                    case "1" -> "west";
                    default -> value;
                };
            } else if (key.equals("pillar_axis")) {
                key = "axis";
            }
            result = setProperty(result, key, value);
        }
        return result;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static BlockState setProperty(final BlockState state, final String key, final String value) {
        for (final Property<?> property : state.getProperties()) {
            if (property.getName().equals(key)) {
                final Optional<?> parsed = ((Property) property).getValue(value);
                if (parsed.isPresent()) {
                    return state.setValue((Property) property, (Comparable) parsed.get());
                }
                return state;
            }
        }
        return state;
    }
}
