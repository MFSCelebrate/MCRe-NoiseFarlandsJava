package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 🔧 Perlite 逐位转译：bedrock/BlockTraits 的简化 Blocks 目录（与提取器 stub 语义对齐）。
 *
 * <p>stub 语义要点（与 C++ 提取器 stub 一致，feature 逻辑对照基准）：
 * <ul>
 * <li>注册表：name 前缀化为 minecraft:xxx；id 从 1 起（0 = minecraft:air）；With 的状态变体走
 *     Intern(name, states) 的独立 key（name|k=v 拼接），但 States(id) 恒空 → With 恒等返回原 id</li>
 * <li>traits 只解析 base 段（block_traits.txt 的 S/U/T/R 指令；perms 不应用）；tags 来自 TagMembers</li>
 * <li>support 来自 SupportOf（名字表 + tags + hasPlacement）；full = support == 2</li>
 * <li>fluid/liquid：name == water/lava 或 flooded 位</li>
 * </ul>
 */
public final class BedrockBlocks {
    public static final int AIR = 0;
    public static final int FLOODED_BIT = 0x8000;

    // support 枚举（照 C++ Support）
    public static final int SUPPORT_ANYWHERE = 0;
    public static final int SUPPORT_SUGAR_CANE = 1;
    public static final int SUPPORT_CACTUS = 2;
    public static final int SUPPORT_CACTUS_FLOWER = 3;
    public static final int SUPPORT_MUSHROOM = 4;
    public static final int SUPPORT_STURDY_FLOOR = 5;
    public static final int SUPPORT_SEAGRASS = 6;
    public static final int SUPPORT_SOLID_FLOOR = 7;
    public static final int SUPPORT_KELP = 8;
    public static final int SUPPORT_PROPAGULE = 9;
    public static final int SUPPORT_SNOW_LAYER = 10;
    public static final int SUPPORT_ANY_FLOOR = 11;
    public static final int SUPPORT_SPORE_BLOSSOM = 12;
    public static final int SUPPORT_STURDY_CEILING = 13;
    public static final int SUPPORT_PALE_HANGING_MOSS = 14;
    public static final int SUPPORT_WATERLILY = 15;
    public static final int SUPPORT_BIG_DRIPLEAF = 16;
    public static final int SUPPORT_WALL_CORAL = 17;
    public static final int SUPPORT_CORAL = 18;
    public static final int SUPPORT_PLACED = 19;

    private static final Map<String, Integer> IDS = new HashMap<>();
    private static final List<String> NAMES = new java.util.concurrent.CopyOnWriteArrayList<>();
    private static final Map<String, Integer> STATE_IDS = new HashMap<>();
    /** 🔧 2027-01-02：state 变体 id → stateKey（末地下界装饰的连接态方块：chorus_plant / iron_bars）。 */
    private static final Map<Integer, String> STATE_KEY_OF = new HashMap<>();
    private static int nextId = 1;

    // 解析结果
    private static final Map<String, int[]> BASE_TRAITS = new HashMap<>(); // name → [solid, support, transparent, replaceable, hasPlacement, placement, denied]
    private static final Map<String, List<int[]>> PLACEMENTS = new HashMap<>(); // 规则名 → list of {facesMask, nameListIndex}（用列表存名字）
    private static final Map<String, List<String>> PLACEMENT_BLOCKS = new HashMap<>();
    private static final Map<String, List<String>> DENIED_BLOCKS = new HashMap<>();
    private static final Map<String, Integer> PLACEMENT_INDEX = new HashMap<>();
    private static final List<int[]> PLACEMENT_FACES = new ArrayList<>();
    private static final List<List<String>> PLACEMENT_NAMES = new ArrayList<>();
    private static final List<List<String>> DENIED_NAMES = new ArrayList<>();

    private static final Map<String, int[]> TAGS = new HashMap<>(); // name → tags 位
    private static final Map<Integer, int[]> ENTRY_CACHE = new java.util.concurrent.ConcurrentHashMap<>();

    static {
        NAMES.add("minecraft:air"); // id 0
        // 预注册 Build 链的方块 id（与 C++ stub 的共享表一致：GenBlocks 1-11 + SurfacePalette 12-49）
        final String[] preload = {"stone", "deepslate", "water", "lava", "bedrock", "copper_ore", "raw_copper_block", "granite", "deepslate_iron_ore", "raw_iron_block", "tuff", "sand", "red_sand", "suspicious_sand", "sandstone", "red_sandstone", "gravel", "ice", "packed_ice", "blue_ice", "snow", "coarse_dirt", "grass_block", "hardened_clay", "white_terracotta", "orange_terracotta", "magenta_terracotta", "light_blue_terracotta", "yellow_terracotta", "lime_terracotta", "pink_terracotta", "gray_terracotta", "light_gray_terracotta", "cyan_terracotta", "purple_terracotta", "blue_terracotta", "brown_terracotta", "green_terracotta", "red_terracotta", "black_terracotta", "polished_granite", "diorite", "polished_diorite", "andesite", "polished_andesite", "mud", "dirt", "mycelium", "podzol"};
        for (final String n : preload) {
            intern(n);
        }
        loadTraits();
    }

    private BedrockBlocks() {
    }

    private static void loadTraits() {
        try (InputStream in = BedrockBlocks.class.getResourceAsStream("/bedrockgen/block_traits.txt")) {
            if (in == null) {
                throw new IllegalStateException("block_traits.txt missing");
            }
            final List<String> lines = new ArrayList<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (!line.isEmpty()) {
                        lines.add(line);
                    }
                }
            }
            // 第一遍：# 规则行
            for (final String l : lines) {
                if (!l.startsWith("#")) {
                    continue;
                }
                final boolean denied = l.startsWith("#!");
                final String rest = l.substring(denied ? 2 : 1);
                final int bar = rest.indexOf('|');
                final String ruleName = bar < 0 ? rest : rest.substring(0, bar);
                final String rhs = bar < 0 ? "" : rest.substring(bar + 1);
                final int idx = PLACEMENT_INDEX.size();
                PLACEMENT_INDEX.put(ruleName, idx);
                if (denied) {
                    final List<String> names = new ArrayList<>();
                    for (final String n : rhs.split(",")) {
                        if (!n.isEmpty()) {
                            names.add(n);
                        }
                    }
                    DENIED_NAMES.add(names);
                    PLACEMENT_NAMES.add(new ArrayList<>());
                    PLACEMENT_FACES.add(new int[0]);
                } else {
                    final List<String> names = new ArrayList<>();
                    final List<Integer> faces = new ArrayList<>();
                    for (final String group : rhs.split(";")) {
                        final int colon = group.indexOf(':');
                        if (colon < 0) {
                            continue;
                        }
                        int mask = 0;
                        for (final String f : group.substring(0, colon).split(",")) {
                            mask |= faceBit(f);
                        }
                        for (final String n : group.substring(colon + 1).split(",")) {
                            if (!n.isEmpty()) {
                                names.add(n);
                                faces.add(mask);
                            }
                        }
                    }
                    PLACEMENT_NAMES.add(names);
                    PLACEMENT_FACES.add(faces.stream().mapToInt(Integer::intValue).toArray());
                    DENIED_NAMES.add(new ArrayList<>());
                }
            }
            // 第二遍：方块行
            for (final String l : lines) {
                if (l.startsWith("#")) {
                    continue;
                }
                final int bar = l.indexOf('|');
                final String name = bar < 0 ? l : l.substring(0, bar);
                final String[] parts = (bar < 0 ? "" : l.substring(bar + 1)).split(";", -1);
                final int[] traits = {-1, -1, -1, -1, 0, -1, -1}; // solid support transparent replaceable hasPlacement placement denied
                if (parts.length > 0) {
                    for (final String tok : parts[0].split(" ")) {
                        if (!tok.isEmpty()) {
                            applyTraits(traits, tok);
                        }
                    }
                }
                BASE_TRAITS.put(name, traits);
            }
            // tags
            for (int t = 0; t < BedrockBlockTags.TAG_COUNT; t++) {
                for (final String member : BedrockBlockTags.MEMBERS[t]) {
                    TAGS.computeIfAbsent(member, k -> new int[1])[0] |= 1 << t;
                }
            }
        } catch (final Exception e) {
            throw new IllegalStateException("failed to load block traits", e);
        }
    }

    private static int faceBit(final String f) {
        return switch (f) {
            case "down" -> 1;
            case "up" -> 2;
            case "north" -> 4;
            case "south" -> 8;
            case "east" -> 16;
            default -> 32; // west
        };
    }

    /** ApplyTraits（照 C++ 的 S/U/C/B/L/T/R/P 指令；只保留 feature 需要的 S/U/T/R/P）。 */
    private static void applyTraits(final int[] t, final String token) {
        final char k = token.charAt(0);
        final String v = token.substring(1);
        switch (k) {
            case 'S' -> t[0] = v.equals("1") ? 1 : 0;
            case 'U' -> t[1] = Integer.parseInt(v);
            case 'T' -> t[2] = v.equals("1") ? 1 : 0;
            case 'R' -> t[3] = v.equals("1") ? 1 : 0;
            case 'P' -> {
                t[4] = 1;
                final int slash = v.indexOf('/');
                final String rules = slash < 0 ? v : v.substring(0, slash);
                if (!rules.isEmpty()) {
                    final Integer idx = PLACEMENT_INDEX.get(rules);
                    t[5] = idx != null ? idx : -1;
                }
                if (slash >= 0) {
                    final String denied = v.substring(slash + 1);
                    final Integer idx = PLACEMENT_INDEX.get(denied);
                    t[6] = idx != null ? idx : -1;
                }
            }
            default -> {
            }
        }
    }

    public static String qualify(final String name) {
        return name.indexOf(':') < 0 ? "minecraft:" + name : name;
    }

    /** Intern(name)：前缀化 + 已存在返回；否则分配 nextId。 */
    public static synchronized int intern(final String nameIn) {
        final String name = qualify(nameIn);
        final Integer existing = IDS.get(name);
        if (existing != null) {
            return existing;
        }
        final int id = nextId++;
        IDS.put(name, id);
        NAMES.add(name);
        return id;
    }

    /** Intern(name, states)：state 变体（与 stub 的 key 序列化一致；feature 的 With 在 stub 语义下恒等）。 */
    public static synchronized int intern(final String nameIn, final String stateKey) {
        final String name = qualify(nameIn);
        final String key = name + "|" + stateKey;
        final Integer existing = STATE_IDS.get(key);
        if (existing != null) {
            return existing;
        }
        final int id = nextId++;
        STATE_IDS.put(key, id);
        STATE_KEY_OF.put(id, stateKey);
        NAMES.add(name);
        return id;
    }

    /** 🔧 2027-01-02：state 变体 id 的 stateKey（"k=v;k=v"）；无 state 返回 null。 */
    public static String stateKeyOf(final int id) {
        return STATE_KEY_OF.get(id);
    }

    public static String nameOf(final int id) {
        return id >= 0 && id < NAMES.size() ? NAMES.get(id) : "minecraft:air";
    }

    /** Blocks::Id(name)（无状态 → intern）。 */
    public static int id(final String name) {
        return intern(name);
    }

    /** Blocks::IdWith（C++ stub 语义：States 恒空 → states 循环无操作 → Intern(name, 空) 返回原 id）。 */
    public static int idWith(final String name, final String key, final String value) {
        return intern(name);
    }

    /** Blocks::With（stub 的 States 恒空 → With 恒等返回原 id）。 */
    public static int with(final int id, final String key, final String value) {
        return id;
    }

    public static int flooded(final int id) {
        return id | FLOODED_BIT;
    }

    public static int runtime(final int id) {
        return id & ~FLOODED_BIT;
    }

    public static boolean isAir(final int id) {
        return nameOf(runtime(id)).equals("minecraft:air");
    }

    public static boolean sameKind(final int a, final int b) {
        return nameOf(runtime(a)).equals(nameOf(runtime(b)));
    }

    public static boolean isTag(final int id, final int tag) {
        final int[] tags = TAGS.get(nameOf(runtime(id)));
        return tags != null && (tags[0] & (1 << tag)) != 0;
    }

    /** Entry 的简化字段：{solid, full, support, liquid, fluid(0 none 1 water 2 lava), replaceable, upper, placement, denied}。 */
    public static int[] entry(final int id) {
        final int rt = runtime(id);
        final int[] cached = ENTRY_CACHE.get(rt);
        if (cached != null) {
            return cached;
        }
        final String name = nameOf(rt);
        final int[] traits = BASE_TRAITS.get(name);
        final boolean known = traits != null;
        final int[] tags = TAGS.get(name);
        final int tagBits = tags == null ? 0 : tags[0];
        final int supportBase = known ? traits[1] : -1;
        final int support;
        if (supportBase == 1) {
            support = -1; // Top（未用）
        } else if (supportBase == 2) {
            support = -1;
        } else {
            support = -1;
        }
        final int resolvedSupport = supportOf(name, tagBits, known && traits[4] == 1);
        final boolean facesAll = (known ? traits[1] : -1) == 2;
        final int solid = !known || traits[0] != 0 ? 1 : 0;
        final boolean flooded = (id & FLOODED_BIT) != 0;
        final int fluid = name.equals("minecraft:water") || flooded ? 1 : name.equals("minecraft:lava") ? 2 : 0;
        final int liquid = name.equals("minecraft:water") || name.equals("minecraft:lava") ? 1 : 0;
        final int replaceable = known && traits[3] == 1 ? 1 : 0;
        final int placement = known ? traits[5] : -1;
        final int denied = known ? traits[6] : -1;
        final int[] out = {solid, facesAll ? 1 : 0, resolvedSupport, liquid, fluid, replaceable, -1, placement, denied};
        ENTRY_CACHE.put(rt, out);
        return out;
    }

    private static int supportOf(final String name, final int tags, final boolean hasPlacement) {
        final Integer byName = SUPPORT_BY_NAME.get(name);
        if (byName != null) {
            return byName;
        }
        if ((tags & (1 << BedrockBlockTags.TAG_LEAVES)) != 0) {
            return SUPPORT_ANYWHERE;
        }
        if ((tags & (1 << BedrockBlockTags.TAG_WALL_CORALS)) != 0) {
            return SUPPORT_WALL_CORAL;
        }
        if ((tags & (1 << BedrockBlockTags.TAG_CORALS)) != 0) {
            return SUPPORT_CORAL;
        }
        if (hasPlacement) {
            return SUPPORT_PLACED;
        }
        return SUPPORT_ANYWHERE;
    }

    private static final Map<String, Integer> SUPPORT_BY_NAME = new HashMap<>();

    static {
        SUPPORT_BY_NAME.put("minecraft:reeds", SUPPORT_SUGAR_CANE);
        SUPPORT_BY_NAME.put("minecraft:cactus", SUPPORT_CACTUS);
        SUPPORT_BY_NAME.put("minecraft:cactus_flower", SUPPORT_CACTUS_FLOWER);
        SUPPORT_BY_NAME.put("minecraft:brown_mushroom", SUPPORT_MUSHROOM);
        SUPPORT_BY_NAME.put("minecraft:red_mushroom", SUPPORT_MUSHROOM);
        SUPPORT_BY_NAME.put("minecraft:leaf_litter", SUPPORT_STURDY_FLOOR);
        SUPPORT_BY_NAME.put("minecraft:seagrass", SUPPORT_SEAGRASS);
        SUPPORT_BY_NAME.put("minecraft:sea_pickle", SUPPORT_SOLID_FLOOR);
        SUPPORT_BY_NAME.put("minecraft:kelp", SUPPORT_KELP);
        SUPPORT_BY_NAME.put("minecraft:mangrove_propagule", SUPPORT_PROPAGULE);
        SUPPORT_BY_NAME.put("minecraft:snow_layer", SUPPORT_SNOW_LAYER);
        SUPPORT_BY_NAME.put("minecraft:moss_carpet", SUPPORT_ANY_FLOOR);
        SUPPORT_BY_NAME.put("minecraft:pale_moss_carpet", SUPPORT_ANY_FLOOR);
        SUPPORT_BY_NAME.put("minecraft:spore_blossom", SUPPORT_SPORE_BLOSSOM);
        SUPPORT_BY_NAME.put("minecraft:hanging_roots", SUPPORT_STURDY_CEILING);
        SUPPORT_BY_NAME.put("minecraft:pale_hanging_moss", SUPPORT_PALE_HANGING_MOSS);
        SUPPORT_BY_NAME.put("minecraft:waterlily", SUPPORT_WATERLILY);
        SUPPORT_BY_NAME.put("minecraft:big_dripleaf", SUPPORT_BIG_DRIPLEAF);
        SUPPORT_BY_NAME.put("minecraft:melon_block", SUPPORT_ANYWHERE);
        SUPPORT_BY_NAME.put("minecraft:pumpkin", SUPPORT_ANYWHERE);
        SUPPORT_BY_NAME.put("minecraft:carved_pumpkin", SUPPORT_ANYWHERE);
        SUPPORT_BY_NAME.put("minecraft:bubble_column", SUPPORT_ANYWHERE);
    }

    /** PlacedOn(block, neighbour, face)：规则里 faces 含 face 且 blocks 含 neighbour 名字。 */
    public static boolean placedOn(final int block, final int neighbour, final int faceBit) {
        final int[] e = entry(block);
        final int idx = e[7];
        if (idx < 0) {
            return false;
        }
        final String neighbourName = nameOf(runtime(neighbour));
        final List<String> names = PLACEMENT_NAMES.get(idx);
        final int[] faces = PLACEMENT_FACES.get(idx);
        for (int i = 0; i < names.size(); i++) {
            if ((faces[i] & faceBit) != 0 && names.get(i).equals(neighbourName)) {
                return true;
            }
        }
        return false;
    }

    /** DeniedOn(block, neighbour)。 */
    public static boolean deniedOn(final int block, final int neighbour) {
        final int[] e = entry(block);
        final int idx = e[8];
        if (idx < 0) {
            return false;
        }
        final String neighbourName = nameOf(runtime(neighbour));
        return DENIED_NAMES.get(idx).contains(neighbourName);
    }
}
