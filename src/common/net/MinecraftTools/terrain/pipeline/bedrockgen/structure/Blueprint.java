package net.MinecraftTools.terrain.pipeline.bedrockgen.structure;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockBlocks;

/**
 * 🔧 Perlite 逐位转译：world/level/structure/Blueprint（结构蓝图：逐格状态、箱子、生物、支撑柱）。
 *
 * <p>逐位要点（照抄 Perlite）：
 * <ul>
 * <li>cells 存 1 起的 states 下标（0 = 空）；Set 覆盖时移除同格 chests</li>
 * <li>Chest 写入 "chest[minecraft:cardinal_direction=...]" 并记 Extra；Mob 只记 Extra；Support 记 (x,z)</li>
 * <li>Blocks(turns, mirrorZ)：每个 state 过 TurnState（cardinal_direction / lever_direction /
 *     facing_direction / weirdo_direction 的 4 方向旋转 + mirrorZ 反射），再解析为 bedrock 方块 id</li>
 * </ul>
 */
public final class Blueprint {
    public record Extra(int x, int y, int z, String text) {
    }

    private static final String[] K_NAMES = {"north", "east", "south", "west"};
    private static final String[][] K_DIRECTIONAL_PROPERTIES = {
            {"minecraft:cardinal_direction", "north", "east", "south", "west"},
            {"lever_direction", "north", "east", "south", "west"},
            {"facing_direction", "2", "5", "3", "4"},
            {"weirdo_direction", "3", "0", "2", "1"}
    };

    public final String name;
    public final int sizeX;
    public final int sizeY;
    public final int sizeZ;

    private final int[] cells;
    private final List<String> states = new ArrayList<>();
    private final List<Extra> chests = new ArrayList<>();
    private final List<Extra> mobs = new ArrayList<>();
    private final List<int[]> supports = new ArrayList<>();

    public Blueprint(final String name, final int sizeX, final int sizeY, final int sizeZ) {
        this.name = name;
        this.sizeX = sizeX;
        this.sizeY = sizeY;
        this.sizeZ = sizeZ;
        this.cells = new int[sizeX * sizeY * sizeZ];
    }

    private boolean contains(final int x, final int y, final int z) {
        return x >= 0 && y >= 0 && z >= 0 && x < this.sizeX && y < this.sizeY && z < this.sizeZ;
    }

    private int index(final int x, final int y, final int z) {
        return (y * this.sizeX + x) * this.sizeZ + z;
    }

    public void set(final int x, final int y, final int z, final String state) {
        if (!this.contains(x, y, z)) {
            return;
        }
        int idx = this.states.indexOf(state);
        if (idx < 0) {
            idx = this.states.size();
            this.states.add(state);
        }
        this.cells[this.index(x, y, z)] = idx + 1;
        this.chests.removeIf(e -> e.x() == x && e.y() == y && e.z() == z);
    }

    public void fill(final int x0, final int y0, final int z0, final int x1, final int y1, final int z1,
                     final String state) {
        for (int x = Math.min(x0, x1); x <= Math.max(x0, x1); ++x) {
            for (int y = Math.min(y0, y1); y <= Math.max(y0, y1); ++y) {
                for (int z = Math.min(z0, z1); z <= Math.max(z0, z1); ++z) {
                    this.set(x, y, z, state);
                }
            }
        }
    }

    public void hollow(final int x0, final int y0, final int z0, final int x1, final int y1, final int z1,
                       final String wall) {
        this.hollow(x0, y0, z0, x1, y1, z1, wall, "air");
    }

    public void hollow(final int x0, final int y0, final int z0, final int x1, final int y1, final int z1,
                       final String wall, final String inside) {
        for (int x = x0; x <= x1; ++x) {
            for (int y = y0; y <= y1; ++y) {
                for (int z = z0; z <= z1; ++z) {
                    final boolean edge = x == x0 || x == x1 || y == y0 || y == y1 || z == z0 || z == z1;
                    if (edge) {
                        this.set(x, y, z, wall);
                    } else if (!inside.isEmpty()) {
                        this.set(x, y, z, inside);
                    }
                }
            }
        }
    }

    public void chest(final int x, final int y, final int z, final String facing, final String lootTable) {
        if (!this.contains(x, y, z)) {
            return;
        }
        this.set(x, y, z, "chest[minecraft:cardinal_direction=" + facing + "]");
        this.chests.add(new Extra(x, y, z, lootTable));
    }

    public void mob(final int x, final int y, final int z, final String id) {
        if (this.contains(x, y, z)) {
            this.mobs.add(new Extra(x, y, z, id));
        }
    }

    /** A column of nether brick goes from here down to the ground. */
    public void support(final int x, final int z) {
        if (this.contains(x, 0, z)) {
            this.supports.add(new int[] {x, z});
        }
    }

    public int at(final int x, final int y, final int z) {
        if (!this.contains(x, y, z)) {
            return 0;
        }
        return this.cells[this.index(x, y, z)];
    }

    public List<Extra> chests() {
        final List<Extra> sorted = new ArrayList<>(this.chests);
        sorted.sort(Comparator.comparingInt(Extra::y).thenComparingInt(Extra::x).thenComparingInt(Extra::z));
        return sorted;
    }

    public List<Extra> mobs() {
        return this.mobs;
    }

    public List<int[]> supports() {
        return this.supports;
    }

    /** The blocks of the states once turned clockwise by quarters, after a reflection along z. */
    public int[] blocks(final int turns, final boolean mirrorZ) {
        final int[] blocks = new int[this.states.size()];
        for (int i = 0; i < blocks.length; i++) {
            blocks[i] = resolveState(turnState(this.states.get(i), turns, mirrorZ));
        }
        return blocks;
    }

    /** Turns a position clockwise by quarters around the origin. */
    public static long[] turned(final int turns, final long x, final long z) {
        switch (turns & 3) {
            case 1:
                return new long[] {-z, x};
            case 2:
                return new long[] {-x, -z};
            case 3:
                return new long[] {z, -x};
            default:
                return new long[] {x, z};
        }
    }

    private static String turnState(final String state, final int turns, final boolean mirrorZ) {
        final int open = state.indexOf('[');
        if (open < 0) {
            return state;
        }
        final int equals = state.indexOf('=');
        if (equals < 0) {
            return state;
        }
        final String property = state.substring(open + 1, equals);
        String[] values = null;
        for (final String[] d : K_DIRECTIONAL_PROPERTIES) {
            if (d[0].equals(property)) {
                values = new String[] {d[1], d[2], d[3], d[4]};
                break;
            }
        }
        if (values == null) {
            return state;
        }
        final String value = state.substring(equals + 1, state.length() - 1);
        int direction = -1;
        for (int i = 0; i < 4; i++) {
            if (values[i].equals(value)) {
                direction = i;
                break;
            }
        }
        if (direction < 0) {
            return state;
        }
        if (mirrorZ && direction % 2 == 0) {
            direction = 2 - direction;
        }
        direction = Math.floorMod(direction + turns, 4);
        return state.substring(0, equals + 1) + values[direction] + "]";
    }

    /** "name[k=v;k=v]" 或 "name" → BedrockBlocks id（state 变体）。 */
    public static int resolveState(final String state) {
        final int open = state.indexOf('[');
        if (open < 0) {
            return BedrockBlocks.id(state);
        }
        final String name = state.substring(0, open);
        final String body = state.substring(open + 1, state.length() - 1);
        final StringBuilder key = new StringBuilder();
        for (final String part : body.split(",")) {
            if (part.isEmpty()) {
                continue;
            }
            if (key.length() > 0) {
                key.append(';');
            }
            key.append(part);
        }
        return BedrockBlocks.intern(name, key.toString());
    }
}
