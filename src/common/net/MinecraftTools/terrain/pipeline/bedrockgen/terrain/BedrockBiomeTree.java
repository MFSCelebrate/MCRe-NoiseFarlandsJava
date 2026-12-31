package net.MinecraftTools.terrain.pipeline.bedrockgen.terrain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * 🔧 Perlite 逐位转译：bedrock/Biomes.hpp 的 BiomeTree——六维气候盒的 R-tree。
 *
 * <p>蓝本注释：「Nearest climate entry by squared distance to its box, searched over a six-way R-tree
 * built the way the game builds it, so equal distances resolve to the same entry.」——构建方式与游戏
 * 一致，等距时解析到同一 entry（Find/Descend 的遍历顺序 + 距离比较逐行照抄）。
 *
 * <p>构建：Arena::Build 的递归桶划分（kDims=6、kBranching=6，按每个维度的中心 Order 排序分桶、
 * 选桶体积和最小的维度，再按 absolute 中心排序子桶）；Listing 先序展开后重建 nodes 与 children。
 */
public final class BedrockBiomeTree {
    public static final int K_DIMS = 6;
    public static final int K_BRANCHING = 6;

    /** Point：六通道 int64（temperature/humidity/continents/erosion/depth/weirdness ×10000）。 */
    public static long[] point(final long... v) {
        final long[] p = new long[K_DIMS];
        System.arraycopy(v, 0, p, 0, Math.min(v.length, K_DIMS));
        return p;
    }

    /** Entry：biome（kBiomeTable 索引）+ 网络 id + 六维盒。 */
    public static final class Entry {
        public final int biome;
        public final int id;
        public final long[] low = new long[K_DIMS];
        public final long[] high = new long[K_DIMS];

        Entry(final int biome, final int id) {
            this.biome = biome;
            this.id = id;
        }
    }

    /** Nearest：命中的节点与距离。 */
    public static final class Nearest {
        public final int node;
        public final long distance;

        Nearest(final int node, final long distance) {
            this.node = node;
            this.distance = distance;
        }
    }

    private static final class Node {
        final long[] low = new long[K_DIMS];
        final long[] high = new long[K_DIMS];
        int entry = -1; // -1 = 内部节点
        int childrenStart;
        int childrenLen;
    }

    private final List<Entry> entries = new ArrayList<>();
    private final List<Node> nodes = new ArrayList<>();
    private final List<Integer> children = new ArrayList<>();

    public BedrockBiomeTree(final List<Entry> e) {
        this.entries.addAll(e);
        // Arena 初始化
        final List<long[]> spaces = new ArrayList<>(); // low[0..5], high[6..11] 拼接
        final List<Integer> arenaEntries = new ArrayList<>();
        final List<List<Integer>> arenaChildren = new ArrayList<>();
        for (int i = 0; i < this.entries.size(); i++) {
            final Entry entry = this.entries.get(i);
            final long[] sp = new long[K_DIMS * 2];
            System.arraycopy(entry.low, 0, sp, 0, K_DIMS);
            System.arraycopy(entry.high, 0, sp, K_DIMS, K_DIMS);
            spaces.add(sp);
            arenaEntries.add(i);
            arenaChildren.add(new ArrayList<>());
        }
        final List<Integer> all = new ArrayList<>();
        for (int i = 0; i < this.entries.size(); i++) {
            all.add(i);
        }
        final int root = build(spaces, arenaEntries, arenaChildren, all); // 单根索引
        // Listing（先序，depth + entry）
        final List<long[]> listing = new ArrayList<>(); // {nodeIndexInArena, depth, entry}
        listing(root, 0, spaces, arenaEntries, arenaChildren, listing);
        // 重建 nodes 与 members
        final List<List<Integer>> members = new ArrayList<>();
        for (int i = 0; i < listing.size(); i++) {
            members.add(new ArrayList<>());
        }
        final List<Integer> path = new ArrayList<>();
        for (int index = 0; index < listing.size(); index++) {
            final long[] row = listing.get(index);
            final int arenaIndex = (int) row[0];
            final int depth = (int) row[1];
            final int entry = (int) row[2];
            while (path.size() > depth) {
                path.remove(path.size() - 1);
            }
            if (!path.isEmpty()) {
                members.get(path.get(path.size() - 1)).add(index);
            }
            final Node n = new Node();
            if (entry < 0) {
                Arrays.fill(n.low, Long.MAX_VALUE);
                Arrays.fill(n.high, Long.MIN_VALUE);
                n.entry = -1;
            } else {
                System.arraycopy(this.entries.get(entry).low, 0, n.low, 0, K_DIMS);
                System.arraycopy(this.entries.get(entry).high, 0, n.high, 0, K_DIMS);
                n.entry = entry;
            }
            this.nodes.add(n);
            path.add(index);
        }
        // 自底向上合并子节点盒
        for (int index = this.nodes.size(); index-- > 0; ) {
            for (final int c : members.get(index)) {
                final Node n = this.nodes.get(index);
                final Node child = this.nodes.get(c);
                for (int d = 0; d < K_DIMS; d++) {
                    n.low[d] = Math.min(n.low[d], child.low[d]);
                    n.high[d] = Math.max(n.high[d], child.high[d]);
                }
            }
        }
        // children 平铺
        for (int i = 0; i < this.nodes.size(); i++) {
            final Node n = this.nodes.get(i);
            n.childrenStart = this.children.size();
            n.childrenLen = members.get(i).size();
            this.children.addAll(members.get(i));
        }
        // 抑制未使用告警（arenaEntries 与 spaces 已在 build 内消化）
        assert arenaEntries.size() == spaces.size();
    }

    private static long[] merged(final List<long[]> spaces, final List<Integer> kids) {
        final long[] s = new long[K_DIMS * 2];
        Arrays.fill(s, 0, K_DIMS, Long.MAX_VALUE);
        Arrays.fill(s, K_DIMS, K_DIMS * 2, Long.MIN_VALUE);
        for (final int k : kids) {
            final long[] sp = spaces.get(k);
            for (int d = 0; d < K_DIMS; d++) {
                s[d] = Math.min(s[d], sp[d]);
                s[K_DIMS + d] = Math.max(s[K_DIMS + d], sp[K_DIMS + d]);
            }
        }
        return s;
    }

    private static long center(final long[] space, final int d, final boolean absolute) {
        final long v = (space[d] + space[K_DIMS + d]) / 2;
        return absolute ? (v < 0 ? -v : v) : v;
    }

    /** Order：从 dimension 起步的六维中心比较（轮转其余轴）。 */
    private static int order(final long[] a, final long[] b, final int dimension, final boolean absolute) {
        for (int step = 0; step < K_DIMS; step++) {
            final int axis = (dimension + step) % K_DIMS;
            final long ca = center(a, axis, absolute);
            final long cb = center(b, axis, absolute);
            if (ca != cb) {
                return ca < cb ? -1 : 1;
            }
        }
        return 0;
    }

    private static long volume(final long[] s) {
        long v = 0;
        for (int d = 0; d < K_DIMS; d++) {
            final long w = s[K_DIMS + d] - s[d];
            v += w < 0 ? -w : w;
        }
        return v;
    }

    private static int inner(final List<long[]> spaces, final List<Integer> arenaEntries, final List<List<Integer>> arenaChildren, final List<Integer> kids) {
        final long[] sp = merged(spaces, kids);
        spaces.add(sp);
        arenaEntries.add(-1);
        arenaChildren.add(new ArrayList<>(kids));
        return spaces.size() - 1;
    }

    private static List<List<Integer>> buckets(final List<Integer> ids) {
        final double n = ids.size();
        final int perBucket = (int) StrictMath.pow(K_BRANCHING, Math.floor(StrictMath.log(n - 0.01) / StrictMath.log(K_BRANCHING)));
        final List<List<Integer>> out = new ArrayList<>();
        List<Integer> current = new ArrayList<>();
        for (final int id : ids) {
            current.add(id);
            if (current.size() >= perBucket) {
                out.add(current);
                current = new ArrayList<>();
            }
        }
        if (!current.isEmpty()) {
            out.add(current);
        }
        return out;
    }

    private static int build(final List<long[]> spaces, final List<Integer> arenaEntries, final List<List<Integer>> arenaChildren, List<Integer> ids) {
        if (ids.size() == 1) {
            return ids.get(0);
        }
        if (ids.size() <= K_BRANCHING) {
            return inner(spaces, arenaEntries, arenaChildren, new ArrayList<>(ids));
        }
        boolean have = false;
        long bestCost = 0;
        List<List<Integer>> bestBuckets = null;
        int bestDim = 0;
        for (int d = 0; d < K_DIMS; d++) {
            final int dim = d;
            // stable_sort by Order(spaces[a], spaces[b], d, false) < 0（Java sort 稳定）
            ids.sort((a, b) -> order(spaces.get(a), spaces.get(b), dim, false));
            final List<List<Integer>> buckets = buckets(ids);
            long cost = 0;
            for (final List<Integer> b : buckets) {
                cost += volume(merged(spaces, b));
            }
            if (!have || bestCost > cost) {
                have = true;
                bestCost = cost;
                bestBuckets = buckets;
                bestDim = d;
            }
        }
        final List<long[]> bs = new ArrayList<>();
        for (final List<Integer> b : bestBuckets) {
            bs.add(merged(spaces, b));
        }
        final List<Integer> ranked = new ArrayList<>();
        for (int i = 0; i < bs.size(); i++) {
            ranked.add(i);
        }
        final int bd = bestDim;
        ranked.sort((a, b) -> order(bs.get(a), bs.get(b), bd, true));
        final List<Integer> kids = new ArrayList<>();
        for (final int index : ranked) {
            kids.add(build(spaces, arenaEntries, arenaChildren, new ArrayList<>(bestBuckets.get(index))));
        }
        return inner(spaces, arenaEntries, arenaChildren, kids);
    }

    private static void listing(final int id, final int depth, final List<long[]> spaces, final List<Integer> arenaEntries, final List<List<Integer>> arenaChildren, final List<long[]> out) {
        out.add(new long[] {id, depth, arenaEntries.get(id)});
        for (final int c : arenaChildren.get(id)) {
            listing(c, depth + 1, spaces, arenaEntries, arenaChildren, out);
        }
    }

    /** Overworld()：从 BedrockClimateBoxes 构建的主世界树。 */
    public static BedrockBiomeTree overworld() {
        final List<Entry> e = new ArrayList<>();
        for (int i = 0; i < BedrockClimateBoxes.BOXES.length; i++) {
            final int[] box = BedrockClimateBoxes.BOXES[i];
            final Entry entry = new Entry(box[12], BedrockBiomeTable.id(box[12]));
            for (int d = 0; d < K_DIMS; d++) {
                entry.low[d] = box[2 * d];
                entry.high[d] = box[2 * d + 1];
            }
            e.add(entry);
        }
        return new BedrockBiomeTree(e);
    }

    /** Find：带前次的增量查找（照抄）。 */
    public Nearest find(final long[] target, final Nearest previous) {
        Nearest best = null;
        boolean have = false;
        if (previous != null) {
            best = new Nearest(previous.node, distance(this.nodes.get(previous.node), target));
            have = true;
        }
        final Nearest[] bestHolder = {best};
        final boolean[] haveHolder = {have};
        descend(0, target, bestHolder, haveHolder);
        return bestHolder[0];
    }

    private void descend(final int parent, final long[] target, final Nearest[] bestHolder, final boolean[] haveHolder) {
        final Node node = this.nodes.get(parent);
        for (int i = 0; i < node.childrenLen; i++) {
            final int child = this.children.get(node.childrenStart + i);
            final Node c = this.nodes.get(child);
            final long d = distance(c, target);
            if (haveHolder[0] && d >= bestHolder[0].distance) {
                continue;
            }
            if (c.entry != -1) {
                bestHolder[0] = new Nearest(child, d);
                haveHolder[0] = true;
            } else {
                descend(child, target, bestHolder, haveHolder);
            }
        }
    }

    private static long distance(final Node node, final long[] target) {
        long sum = 0;
        for (int d = 0; d < K_DIMS; d++) {
            final long v = target[d];
            final long gap = v >= node.high[d] ? v - node.high[d] : v <= node.low[d] ? node.low[d] - v : 0;
            sum += gap * gap;
        }
        return sum;
    }

    public int entriesCount() {
        return this.entries.size();
    }

    public Entry entryOf(final Nearest n) {
        return this.entries.get(this.nodes.get(n.node).entry);
    }

    public int biomeId(final Nearest n) {
        return entryOf(n).id;
    }
}
