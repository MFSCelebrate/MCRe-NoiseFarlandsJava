package net.MinecraftTools.terrain.pipeline.bedrockgen.nether;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.structure.Blueprint;
import net.MinecraftTools.terrain.pipeline.bedrockgen.structure.StructureBox;
import net.MinecraftTools.terrain.pipeline.bedrockgen.structure.StructureGenerator;

/**
 * 🔧 Perlite 逐位转译：下界结构（kinds/Fortress.cpp、Bastion.cpp、RuinedPortal.cpp、NetherFossil.cpp）。
 *
 * <p>逐位要点（照抄 Perlite）：
 * <ul>
 * <li>FortressLayout：MersenneTwister(RegionSeed(uint32 seed, floorDiv(cx,30), floorDiv(cz,30), 30084232))
 *     → Skip(3)；从 Crossing 节点开始按 14 种规格加权生长（5 次尝试；last 重复限制；used 计数到 limit
 *     就从池移除；fits 要求 y0&gt;10 且不与已有节点相交）；Balcony 的两次 NextInt(8) 顺序；
 *     EndFiller 的 extra = NextInt()；最后按 70 - (high-low) - 48 的 bound 平移 dy</li>
 * <li>FortressPiece：14 种房间的逐格填充（nether_brick / nether_brick_fence / nether_brick_stairs /
 *     mob_spawner / lava / soul_sand / nether_wart）与 support 柱</li>
 * <li>Bastion：CenterIn 4 个群系；y = clamp(33+NextInt(12), minY, maxY-17)；27x17x21 大厅蓝图</li>
 * <li>RuinedPortal：9x8x7 蓝图，y = ground(x,z)-1</li>
 * <li>NetherFossil：CenterIn soul_sand_valley；11x6x7 蓝图，y = ground(x,z)</li>
 * </ul>
 */
public final class NetherStructures {
    private NetherStructures() {
    }

    // ═════════════ Fortress 规格 ═════════════

    private static final int BRIDGE = 0;
    private static final int CROSSING = 1;
    private static final int ROOM_CROSSING = 2;
    private static final int ROOM_STAIRS = 3;
    private static final int THRONE = 4;
    private static final int ENTRANCE = 5;
    private static final int CORRIDOR = 6;
    private static final int CORRIDOR_CROSSING = 7;
    private static final int RIGHT_TURN = 8;
    private static final int LEFT_TURN = 9;
    private static final int CORRIDOR_STAIRS = 10;
    private static final int BALCONY = 11;
    private static final int WART_ROOM = 12;
    private static final int END_FILLER = 13;

    private record Spec(int w, int h, int l, int ox, int oy, int weight, int limit, boolean repeat) {
    }

    private static final Spec[] SPECS = {
            new Spec(5, 10, 19, -1, -3, 30, 0, true),
            new Spec(19, 10, 19, -8, -3, 10, 4, false),
            new Spec(7, 9, 7, -2, 0, 10, 4, false),
            new Spec(7, 11, 7, -2, 0, 10, 3, false),
            new Spec(7, 8, 9, -2, 0, 5, 2, false),
            new Spec(13, 14, 13, -5, -3, 5, 1, false),
            new Spec(5, 7, 5, -1, 0, 25, 0, true),
            new Spec(5, 7, 5, -1, 0, 15, 5, false),
            new Spec(5, 7, 5, -1, 0, 5, 10, false),
            new Spec(5, 7, 5, -1, 0, 5, 10, false),
            new Spec(5, 14, 10, -1, -7, 10, 3, true),
            new Spec(9, 7, 9, -3, 0, 7, 2, false),
            new Spec(13, 14, 13, -5, -3, 5, 2, false),
            new Spec(5, 10, 8, -1, -3, 0, 0, false)
    };

    private static final String[] FORTRESS_NAMES = {
            "fortress_bridge", "fortress_crossing", "fortress_room_crossing", "fortress_room_stairs",
            "fortress_throne", "fortress_entrance", "fortress_corridor", "fortress_corridor_crossing",
            "fortress_right_turn", "fortress_left_turn", "fortress_corridor_stairs", "fortress_balcony",
            "fortress_wart_room", "fortress_end_filler"
    };

    private static final class Node {
        final int kind;
        final int direction;
        final int depth;
        final StructureBox box;
        final int extra;

        Node(final int kind, final int direction, final int depth, final StructureBox box, final int extra) {
            this.kind = kind;
            this.direction = direction;
            this.depth = depth;
            this.box = box;
            this.extra = extra;
        }
    }

    private static StructureBox fortressBox(final int kind, final int dir, final long x, final int y,
                                            final long z) {
        final Spec s = SPECS[kind];
        final int by = y + s.oy;
        switch (dir) {
            case 0:
                return new StructureBox(x + s.ox, by, z, x + s.ox + s.w - 1, by + s.h - 1, z + s.l - 1);
            case 1:
                return new StructureBox(x - s.l + 1, by, z + s.ox, x, by + s.h - 1, z + s.ox + s.w - 1);
            case 2:
                return new StructureBox(x + s.ox, by, z - s.l + 1, x + s.ox + s.w - 1, by + s.h - 1, z);
            default:
                return new StructureBox(x, by, z + s.ox, x + s.l - 1, by + s.h - 1, z + s.ox + s.w - 1);
        }
    }

    private static final class LayoutBuilder {
        final BedrockMersenneTwister rng;
        final long x;
        final long z;
        final List<Node> nodes = new ArrayList<>();
        final List<Integer> pending = new ArrayList<>();
        final int[] used = new int[14];
        final List<Integer>[] pools;
        int last = -1;

        @SuppressWarnings("unchecked")
        LayoutBuilder(final BedrockMersenneTwister rng, final long x, final long z) {
            this.rng = rng;
            this.x = x;
            this.z = z;
            this.pools = new List[] {new ArrayList<>(List.of(0, 1, 2, 3, 4, 5)),
                    new ArrayList<>(List.of(6, 7, 8, 9, 10, 11, 12))};
        }

        boolean fits(final StructureBox b) {
            if (b.y0 <= 10) {
                return false;
            }
            for (final Node n : this.nodes) {
                if (n.box.intersects(b)) {
                    return false;
                }
            }
            return true;
        }

        void add(final long px, final int py, final long pz, final int d, final int depth,
                 final boolean castle) {
            final List<Integer> pool = this.pools[castle ? 1 : 0];
            int total = 0;
            boolean hasLimited = false;
            for (final int k : pool) {
                total += SPECS[k].weight;
                hasLimited |= SPECS[k].limit != 0;
            }
            final boolean inRange = Math.abs(px - this.x) <= 112 && Math.abs(pz - this.z) <= 112;
            if (inRange && depth <= 29 && hasLimited) {
                for (int attempt = 0; attempt < 5; ++attempt) {
                    int roll = this.rng.nextInt(total);
                    for (int idx = 0; idx < pool.size(); ++idx) {
                        final int k = pool.get(idx);
                        final Spec s = SPECS[k];
                        roll -= s.weight;
                        if (roll >= 0) {
                            continue;
                        }
                        if (k == this.last && !s.repeat) {
                            break;
                        }
                        final StructureBox b = fortressBox(k, d, px, py, pz);
                        if (!this.fits(b)) {
                            continue;
                        }
                        final int extra = (k == RIGHT_TURN || k == LEFT_TURN)
                                ? (this.rng.nextInt(3) == 0 ? 1 : 0) : 0;
                        this.last = k;
                        if (++this.used[k] == s.limit && s.limit != 0) {
                            pool.remove(idx);
                        }
                        this.pending.add(this.nodes.size());
                        this.nodes.add(new Node(k, d, depth + 1, b, extra));
                        return;
                    }
                }
            }
            final StructureBox b = fortressBox(END_FILLER, d, px, py, pz);
            if (this.fits(b)) {
                final int extra = this.rng.nextInt();
                this.pending.add(this.nodes.size());
                this.nodes.add(new Node(END_FILLER, d, depth + (inRange ? 1 : 0), b, extra));
            }
        }

        void forward(final Node n, final int h, final int v, final boolean c) {
            final StructureBox b = n.box;
            switch (n.direction) {
                case 0:
                    this.add(b.x0 + h, b.y0 + v, b.z1 + 1, 0, n.depth, c);
                    break;
                case 1:
                    this.add(b.x0 - 1, b.y0 + v, b.z0 + h, 1, n.depth, c);
                    break;
                case 2:
                    this.add(b.x0 + h, b.y0 + v, b.z0 - 1, 2, n.depth, c);
                    break;
                default:
                    this.add(b.x1 + 1, b.y0 + v, b.z0 + h, 3, n.depth, c);
                    break;
            }
        }

        void side(final Node n, final int h, final int v, final boolean c, final boolean positive) {
            final StructureBox b = n.box;
            if (n.direction == 0 || n.direction == 2) {
                this.add(positive ? b.x1 + 1 : b.x0 - 1, b.y0 + v, b.z0 + h, positive ? 3 : 1, n.depth, c);
            } else {
                this.add(b.x0 + h, b.y0 + v, positive ? b.z1 + 1 : b.z0 - 1, positive ? 0 : 2, n.depth, c);
            }
        }

        void expand(final Node n) {
            final int d = n.direction;
            switch (n.kind) {
                case BRIDGE -> this.forward(n, 1, 3, false);
                case CROSSING -> {
                    this.forward(n, 8, 3, false);
                    this.side(n, 8, 3, false, false);
                    this.side(n, 8, 3, false, true);
                }
                case ROOM_CROSSING -> {
                    this.forward(n, 2, 0, false);
                    this.side(n, 2, 0, false, false);
                    this.side(n, 2, 0, false, true);
                }
                case ROOM_STAIRS -> this.side(n, 2, 6, false, true);
                case ENTRANCE -> this.forward(n, 5, 3, true);
                case CORRIDOR, CORRIDOR_STAIRS -> this.forward(n, 1, 0, true);
                case CORRIDOR_CROSSING -> {
                    this.forward(n, 1, 0, true);
                    this.side(n, 1, 0, true, false);
                    this.side(n, 1, 0, true, true);
                }
                case RIGHT_TURN -> this.side(n, 1, 0, true, true);
                case LEFT_TURN -> this.side(n, 1, 0, true, false);
                case BALCONY -> {
                    final int h = (d == 1 || d == 2) ? 5 : 1;
                    this.side(n, h, 0, this.rng.nextInt(8) > 0, false);
                    this.side(n, h, 0, this.rng.nextInt(8) > 0, true);
                }
                case WART_ROOM -> {
                    this.forward(n, 5, 3, true);
                    this.forward(n, 5, 11, true);
                }
                default -> {
                }
            }
        }
    }

    /** Layout follows the native weighted bridge/castle pools and shared region stream. */
    public static List<Node> fortressLayout(final long seed, final long cx, final long cz) {
        final BedrockMersenneTwister rng = new BedrockMersenneTwister(
                (int) StructureGenerator.regionSeed(Integer.toUnsignedLong((int) seed), Math.floorDiv(cx, 30),
                        Math.floorDiv(cz, 30), 30084232));
        rng.skip(3); // two candidate offsets, then fortress/bastion selection
        final long x = cx * 16 + 2;
        final long z = cz * 16 + 2;
        final LayoutBuilder builder = new LayoutBuilder(rng, x, z);
        builder.nodes.add(new Node(CROSSING, rng.nextInt(4), 0,
                new StructureBox(x, 64, z, x + 18, 73, z + 18), 0));
        builder.expand(builder.nodes.get(0));
        while (!builder.pending.isEmpty()) {
            final int i = rng.nextInt(builder.pending.size());
            final Node n = builder.nodes.get(builder.pending.get(i));
            builder.pending.remove(i);
            builder.expand(n);
        }
        int low = 64;
        int high = 73;
        for (final Node n : builder.nodes) {
            low = Math.min(low, n.box.y0);
            high = Math.max(high, n.box.y1);
        }
        final int bound = 70 - (high - low) - 48;
        final int dy = 48 + (bound >= 2 ? rng.nextInt(bound) : 0) - low;
        for (final Node n : builder.nodes) {
            n.box.y0 += dy;
            n.box.y1 += dy;
        }
        return builder.nodes;
    }

    private static Blueprint fortressPiece(final int kind, final int extra) {
        final Spec s = SPECS[kind];
        final Blueprint b = new Blueprint(FORTRESS_NAMES[kind], s.w, s.h, s.l);
        final String brick = "nether_brick";
        final String air = "air";
        final String fenceX = "nether_brick_fence";
        final String fenceZ = "nether_brick_fence";
        if (kind == CROSSING) {
            b.fill(7, 3, 0, 11, 4, 18, brick);
            b.fill(0, 3, 7, 18, 4, 11, brick);
            b.fill(7, 5, 0, 11, 7, 18, air);
            b.fill(0, 5, 7, 18, 7, 11, air);
            for (final int edge : new int[] {7, 11}) {
                b.fill(edge, 5, 0, edge, 5, 7, brick);
                b.fill(edge, 5, 11, edge, 5, 18, brick);
                b.fill(0, 5, edge, 6, 5, edge, brick);
                b.fill(12, 5, edge, 18, 5, edge, brick);
            }
            for (final int lo : new int[] {0, 13}) {
                b.fill(7, 2, lo, 11, 2, lo + 5, brick);
                b.fill(lo, 2, 7, lo + 5, 2, 11, brick);
            }
            for (final int lo : new int[] {0, 15}) {
                b.fill(7, 0, lo, 11, 1, lo + 3, brick);
                b.fill(lo, 0, 7, lo + 3, 1, 11, brick);
            }
            support(b, 7, 0, 11, 2);
            support(b, 7, 16, 11, 18);
            support(b, 0, 7, 2, 11);
            support(b, 16, 7, 18, 11);
        } else if (kind == BRIDGE) {
            b.fill(0, 3, 0, 4, 4, 18, brick);
            b.fill(1, 5, 0, 3, 7, 18, air);
            b.fill(0, 5, 0, 0, 5, 18, brick);
            b.fill(4, 5, 0, 4, 5, 18, brick);
            for (final int lo : new int[] {0, 13}) {
                b.fill(0, 2, lo, 4, 2, lo + 5, brick);
            }
            for (final int lo : new int[] {0, 15}) {
                b.fill(0, 0, lo, 4, 1, lo + 3, brick);
            }
            for (final int z : new int[] {1, 4, 14, 17}) {
                for (final int x : new int[] {0, 4}) {
                    b.fill(x, 1, z, x, 4, z, fenceZ);
                }
            }
            support(b, 0, 0, 4, 2);
            support(b, 0, 16, 4, 18);
        } else if (kind == END_FILLER) {
            final BedrockMersenneTwister r = new BedrockMersenneTwister(extra);
            for (int x = 0; x < 5; ++x) {
                for (final int y : new int[] {3, 4}) {
                    b.fill(x, y, 0, x, y, r.nextInt(8), brick);
                }
            }
            for (final int x : new int[] {0, 4}) {
                b.fill(x, 5, 0, x, 5, r.nextInt(8), brick);
            }
            for (int x = 0; x < 5; ++x) {
                b.fill(x, 2, 0, x, 2, r.nextInt(5), brick);
                for (int y = 0; y <= 1; ++y) {
                    b.fill(x, y, 0, x, y, r.nextInt(3), brick);
                }
            }
        } else if (kind == ROOM_CROSSING) {
            b.fill(0, 0, 0, 6, 1, 6, brick);
            b.fill(0, 2, 0, 6, 7, 6, air);
            for (final int x : new int[] {0, 6}) {
                for (final int z : new int[] {0, 6}) {
                    b.fill(x, 2, z, x, 6, z, brick);
                }
            }
            for (final int i : new int[] {0, 6}) {
                b.fill(i, 2, 0, i, 6, 1, brick);
                b.fill(i, 2, 5, i, 6, 6, brick);
                b.fill(0, 2, i, 1, 6, i, brick);
                b.fill(5, 2, i, 6, 6, i, brick);
                b.fill(i, 6, 2, i, 6, 4, brick);
                b.fill(2, 6, i, 4, 6, i, brick);
                b.fill(i, 5, 2, i, 5, 4, fenceZ);
                b.fill(2, 5, i, 4, 5, i, fenceX);
            }
            support(b, 0, 0, 6, 6);
        } else if (kind == ROOM_STAIRS) {
            b.fill(0, 0, 0, 6, 1, 6, brick);
            b.fill(0, 2, 0, 6, 10, 6, air);
            b.fill(0, 2, 0, 1, 8, 6, brick);
            b.fill(5, 2, 0, 6, 8, 6, brick);
            b.fill(2, 2, 6, 4, 8, 6, brick);
            for (int x = 1; x <= 5; ++x) {
                b.fill(x, 2, 2, x, x + 1, 5, brick);
                b.fill(x, x + 2, 2, x, x + 2, 5, "nether_brick_stairs[weirdo_direction=0]");
            }
            b.fill(6, 6, 2, 6, 9, 4, air);
            support(b, 0, 0, 6, 6);
        } else if (kind == THRONE) {
            b.fill(0, 2, 0, 6, 7, 7, air);
            b.fill(1, 0, 0, 5, 1, 7, brick);
            b.fill(1, 2, 1, 5, 2, 7, brick);
            b.fill(1, 3, 2, 5, 3, 7, brick);
            b.fill(1, 4, 3, 5, 4, 7, brick);
            for (final int x : new int[] {1, 5}) {
                b.fill(x, 2, 0, x, 4, 2, brick);
                b.fill(x, 5, 2, x, 5, 3, brick);
            }
            for (final int x : new int[] {0, 6}) {
                b.fill(x, 5, 3, x, 5, 8, brick);
                b.fill(x, 6, 3, x, 6, 8, fenceZ);
            }
            b.fill(1, 5, 8, 5, 5, 8, brick);
            b.fill(1, 6, 8, 5, 6, 8, fenceX);
            b.set(3, 5, 5, "mob_spawner");
            support(b, 1, 0, 5, 7);
        } else if (kind == CORRIDOR_STAIRS) {
            for (int z = 0; z < 10; ++z) {
                final int floor = Math.max(1, 8 - z);
                b.fill(0, 0, z, 4, floor, z, brick);
                b.fill(1, floor + 1, z, 3, floor + 4, z, air);
                b.fill(0, floor + 1, z, 0, floor + 4, z, brick);
                b.fill(4, floor + 1, z, 4, floor + 4, z, brick);
                b.fill(0, floor + 5, z, 4, floor + 5, z, brick);
                if (z <= 7) {
                    b.fill(1, floor + 1, z, 3, floor + 1, z, "nether_brick_stairs[weirdo_direction=3]");
                }
            }
            support(b, 0, 0, 4, 9);
        } else if (kind == ENTRANCE || kind == WART_ROOM) {
            b.fill(0, 3, 0, 12, 4, 12, brick);
            b.fill(0, 5, 0, 12, 13, 12, air);
            for (final int lo : new int[] {0, 11}) {
                b.fill(lo, 5, 0, lo + 1, 12, 12, brick);
                b.fill(0, 5, lo, 12, 12, lo + 1, brick);
            }
            b.fill(0, 11, 0, 12, 12, 12, brick);
            b.fill(5, 5, 0, 7, 8, 1, air);
            b.fill(5, 5, 11, 7, 8, 12, air);
            for (int i = 1; i < 12; i += 2) {
                for (final int a : new int[] {0, 12}) {
                    b.fill(a, 10, i, a, 11, i, fenceZ);
                    b.fill(i, 10, a, i, 11, a, fenceX);
                }
            }
            for (int i = 0; i < 13; ++i) {
                for (final int a : new int[] {0, 12}) {
                    b.set(a, 13, i, i % 2 == 0 ? fenceZ : brick);
                    b.set(i, 13, a, i % 2 == 0 ? fenceX : brick);
                }
            }
            for (final int lo : new int[] {0, 9}) {
                b.fill(lo, 0, 4, lo + 3, 1, 8, brick);
                b.fill(4, 0, lo, 8, 1, lo + 3, brick);
            }
            b.fill(0, 2, 4, 12, 2, 8, brick);
            b.fill(4, 2, 0, 8, 2, 12, brick);
            if (kind == ENTRANCE) {
                b.fill(5, 5, 5, 7, 5, 7, brick);
                b.set(6, 5, 6, "lava");
            } else {
                for (int z = 4; z <= 11; ++z) {
                    final int y = z + 1;
                    b.fill(5, 5, z, 7, y - 1, z, brick);
                    b.fill(5, y, z, 7, y, z, "nether_brick_stairs[weirdo_direction=3]");
                    if (y < 12) {
                        b.fill(5, y + 1, z, 7, 13, z, air);
                    }
                }
                for (final int z : new int[] {9, 10}) {
                    b.fill(2, 5, z, 3, 5, z, brick);
                    b.fill(9, 5, z, 10, 5, z, brick);
                    b.set(4, 5, z, "nether_brick_stairs[weirdo_direction=1]");
                    b.set(8, 5, z, "nether_brick_stairs[weirdo_direction=0]");
                    b.fill(2, 6, z, 10, 7, z, air);
                }
                for (final int x : new int[] {3, 8}) {
                    b.fill(x, 4, 4, x + 1, 4, 8, "soul_sand");
                    b.fill(x, 5, 4, x + 1, 5, 8, "nether_wart[age=3]");
                }
                b.fill(5, 13, 11, 7, 13, 12, air);
            }
            support(b, 4, 0, 8, 2);
            support(b, 4, 10, 8, 12);
            support(b, 0, 4, 2, 8);
            support(b, 10, 4, 12, 8);
        } else if (kind == BALCONY) {
            b.fill(0, 0, 0, 8, 1, 8, brick);
            b.fill(0, 2, 0, 8, 6, 8, air);
            b.fill(0, 6, 0, 8, 6, 4, brick);
            b.fill(0, 2, 0, 0, 5, 4, brick);
            b.fill(8, 2, 0, 8, 5, 4, brick);
            b.fill(0, 2, 8, 8, 2, 8, brick);
            b.fill(0, 3, 8, 8, 3, 8, fenceX);
            b.fill(0, 2, 1, 0, 4, 3, air);
            b.fill(8, 2, 1, 8, 4, 3, air);
            b.fill(0, 2, 5, 0, 4, 7, air);
            b.fill(8, 2, 5, 8, 4, 7, air);
            support(b, 0, 0, 8, 8);
        } else {
            b.fill(0, 0, 0, 4, 1, 4, brick);
            b.fill(0, 2, 0, 4, 5, 4, air);
            b.fill(0, 6, 0, 4, 6, 4, brick);
            b.fill(0, 2, 0, 0, 5, 4, brick);
            b.fill(4, 2, 0, 4, 5, 4, brick);
            for (final int x : new int[] {0, 4}) {
                for (final int z : new int[] {1, 3}) {
                    b.fill(x, 3, z, x, 4, z, fenceZ);
                }
            }
            if (kind == CORRIDOR_CROSSING) {
                b.fill(0, 2, 1, 0, 5, 3, air);
                b.fill(4, 2, 1, 4, 5, 3, air);
            }
            if (kind == RIGHT_TURN || kind == LEFT_TURN) {
                b.fill(0, 2, 4, 4, 5, 4, brick);
                for (final int x : new int[] {1, 3}) {
                    b.fill(x, 3, 4, x, 4, 4, fenceX);
                }
                final int side = kind == RIGHT_TURN ? 4 : 0;
                b.fill(side, 2, 1, side, 5, 3, air);
                if (extra != 0) {
                    b.chest(4 - side + (side == 4 ? 1 : -1), 2, 3, "north", "chests/nether_bridge");
                }
            }
            support(b, 0, 0, 4, 4);
        }
        return b;
    }

    private static void support(final Blueprint b, final int x0, final int z0, final int x1, final int z1) {
        for (int x = x0; x <= x1; ++x) {
            for (int z = z0; z <= z1; ++z) {
                b.support(x, z);
            }
        }
    }

    public static void buildFortress(final StructureGenerator.Start start) {
        final Map<Long, Blueprint> pieces = new HashMap<>();
        for (final Node n : fortressLayout(start.world.seed, start.chunkX, start.chunkZ)) {
            final long key = ((long) n.kind << 32) | (n.extra & 0xFFFFFFFFL);
            Blueprint piece = pieces.get(key);
            if (piece == null) {
                piece = fortressPiece(n.kind, n.extra);
                pieces.put(key, piece);
            }
            start.add(piece, n.direction & 1, n.direction == 1 ? n.box.x1 : n.box.x0, n.box.y0,
                    n.direction == 2 ? n.box.z1 : n.box.z0, n.direction >= 2);
        }
    }

    public static void buildBastion(final StructureGenerator.Start start) {
        if (!start.centerIn("nether_wastes", "soul_sand_valley", "warped_forest", "crimson_forest")) {
            return;
        }
        final int y = Math.max(start.world.minY,
                Math.min(start.world.maxY - 17, 33 + start.random.nextInt(12)));
        final Blueprint b = new Blueprint("bastion_hall", 27, 17, 21);
        b.hollow(0, 0, 0, 26, 15, 20, "polished_blackstone_bricks");
        b.fill(12, 1, 0, 14, 4, 0, "air");
        for (int x = 2; x < 26; x += 6) {
            for (final int z : new int[] {2, 18}) {
                b.fill(x, 1, z, x + 1, 14, z + 1, "blackstone");
            }
        }
        b.fill(4, 1, 5, 22, 1, 15, "polished_blackstone");
        b.fill(10, 2, 8, 16, 2, 12, "gold_block");
        b.chest(3, 2, 4, "south", "chests/bastion_treasure");
        b.chest(23, 2, 16, "north", "chests/bastion_other");
        for (final int x : new int[] {6, 19}) {
            b.mob(x, 2, 8, "minecraft:piglin_brute");
        }
        start.add(b, 0, start.centerX() - 13, y, start.centerZ() - 10);
    }

    public static void buildRuinedPortal(final StructureGenerator.Start start) {
        final Blueprint b = new Blueprint("ruined_portal", 9, 8, 7);
        b.fill(0, 0, 0, 8, 0, 6, "netherrack");
        b.fill(2, 1, 3, 2, 5, 3, "obsidian");
        b.fill(6, 1, 3, 6, 4, 3, "obsidian");
        b.fill(2, 1, 3, 6, 1, 3, "obsidian");
        b.set(6, 3, 3, "crying_obsidian");
        b.set(4, 1, 4, "gold_block");
        b.chest(7, 1, 4, "north", "chests/ruined_portal");
        final long x = start.centerX();
        final long z = start.centerZ();
        start.add(b, 0, x - 4, start.world.ground.at(x, z) - 1, z - 3);
    }

    public static void buildNetherFossil(final StructureGenerator.Start start) {
        if (!start.centerIn("soul_sand_valley")) {
            return;
        }
        final Blueprint b = new Blueprint("nether_fossil", 11, 6, 7);
        b.fill(1, 1, 3, 9, 1, 3, "bone_block[pillar_axis=x]");
        for (int x = 1; x < 10; x += 2) {
            b.fill(x, 1, 1, x, 1, 5, "bone_block[pillar_axis=z]");
            b.fill(x, 1, 1, x, 4, 1, "bone_block");
            b.fill(x, 1, 5, x, 4, 5, "bone_block");
        }
        final long x = start.centerX();
        final long z = start.centerZ();
        start.add(b, 0, x - 5, start.world.ground.at(x, z), z - 3);
    }
}
