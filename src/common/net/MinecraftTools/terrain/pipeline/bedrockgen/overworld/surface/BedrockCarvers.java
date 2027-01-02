package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.ChunkKey;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockAquiferSampler;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockGenBlocks;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockProtoChunk;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockSeeds;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockWrap;

/**
 * 🔧 Perlite 逐位转译：bedrock/Carvers.cpp（旧版洞穴/峡谷雕刻）。
 *
 * <p>逐位照抄：kCave/kCanyon/kSand/kDirt/kGrassOrMycelium/kGrass 标志表（flags[65536]）；
 * kUnderground/kExtra 两套 CaveSettings；Starts（caveBound 取模）/TunnelLength/TunnelThickness；
 * TunnelSegments 递归分支；CaveSegments；WidthProfile；MakeCanyon；Reaches；HorizontalBounds；
 * CanyonHorizontalBounds；Empty（aquifer barrier）；PlanAt（DecorationSeed + LeadingWords 4）；
 * Carve 主循环（洞穴段 + 峡谷段）。
 */
public final class BedrockCarvers {
    private static final float K_PI = 3.14159274101257324f;
    private static final float K_HALF_PI = 1.57079637050628662f;

    private static final int K_CAVE = 1;
    private static final int K_CANYON = 2;
    private static final int K_SAND = 4;
    private static final int K_DIRT = 8;
    private static final int K_GRASS_OR_MYCELIUM = 16;
    private static final int K_GRASS = 32;

    private static final class CaveSettings {
        final int skipCarveChance;
        final int heightLimit;
        final float yScaleMin;
        final float yScaleMax;
        final float hMin;
        final float hMax;
        final float vMin;
        final float vMax;
        final float floorMin;
        final float floorMax;
        final float widthModifier;
        final int caveBound;
        final int roomChance;
        final int extraTunnels;
        final int skipSegmentChance;
        final int steepChance;

        CaveSettings(final int skipCarveChance, final int heightLimit, final float yScaleMin, final float yScaleMax, final float hMin, final float hMax, final float vMin, final float vMax, final float floorMin, final float floorMax, final float widthModifier, final int caveBound, final int roomChance, final int extraTunnels, final int skipSegmentChance, final int steepChance) {
            this.skipCarveChance = skipCarveChance;
            this.heightLimit = heightLimit;
            this.yScaleMin = yScaleMin;
            this.yScaleMax = yScaleMax;
            this.hMin = hMin;
            this.hMax = hMax;
            this.vMin = vMin;
            this.vMax = vMax;
            this.floorMin = floorMin;
            this.floorMax = floorMax;
            this.widthModifier = widthModifier;
            this.caveBound = caveBound;
            this.roomChance = roomChance;
            this.extraTunnels = extraTunnels;
            this.skipSegmentChance = skipSegmentChance;
            this.steepChance = steepChance;
        }
    }

    private static final CaveSettings K_UNDERGROUND = new CaveSettings(33, 236, 0.1f, 0.9f, 0.7f, 1.4f, 0.8f, 1.3f, -1.0f, -0.4f, 0.0f, 40, 4, 4, 4, 6);
    private static final CaveSettings K_EXTRA = new CaveSettings(66, 103, 0.1f, 0.9f, 0.7f, 1.4f, 0.8f, 1.3f, -1.0f, -0.4f, 0.0f, 40, 4, 4, 4, 6);
    private static final CaveSettings[] K_CARVERS = {K_UNDERGROUND, K_EXTRA};

    /** Segment：洞穴段（照抄 Carvers::Segment）。 */
    public static final class Segment {
        final float[] center = new float[3];
        float horizontalRadius;
        float verticalRadius;
        float floorLevel;
        int step;
        int length;
        float thickness;
    }

    /** Step：峡谷步（照抄 Carvers::Step）。 */
    public static final class Step {
        final float[] center = new float[3];
        float horizontalRadius;
        float verticalRadius;
        int remaining;
    }

    /** Canyon：峡谷（照抄 Carvers::Canyon）。 */
    public static final class Canyon {
        float thickness;
        final float[] widths = new float[320];
        final List<Step> steps = new ArrayList<>();
    }

    /** Plan：一个起始区块的雕刻计划。 */
    public static final class Plan {
        final List<Segment>[] caves;
        Canyon canyon;

        @SuppressWarnings("unchecked")
        Plan() {
            this.caves = new List[] {new ArrayList<>(), new ArrayList<>()};
        }
    }

    private final int levelSeed;
    private final long[] multipliers;
    private final int[] flags = new int[65536];
    private final int sandstone;
    private final int grass;
    private final Map<Long, Plan> planCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<ChunkKey, Plan[]> tileCache = new java.util.concurrent.ConcurrentHashMap<>();

    private static float sin(final float a) {
        return (float) Math.sin(a);
    }

    private static float cos(final float a) {
        return (float) Math.cos(a);
    }

    private static boolean notLess(final float a, final float b) {
        return !(a < b);
    }

    private static boolean notGreater(final float a, final float b) {
        return !(a > b);
    }

    private static float draw(final float lo, final float hi, final BedrockMersenneTwister r) {
        return lo == hi ? lo : lo + (hi - lo) * r.nextFloat();
    }

    private static boolean starts(final CaveSettings s, final int[] w) {
        final int bound = (int) ((w[0] & 0xFFFFFFFFL) % (s.caveBound & 0xFFFFFFFFL));
        final int bound2 = (int) ((w[1] & 0xFFFFFFFFL) % ((bound + 1) & 0xFFFFFFFFL));
        final int count = (int) ((w[2] & 0xFFFFFFFFL) % ((bound2 + 1) & 0xFFFFFFFFL));
        return count != 0 && (w[3] & 0xFFFFFFFFL) % (s.skipCarveChance & 0xFFFFFFFFL) == 0;
    }

    private static int tunnelLength(final BedrockMersenneTwister r) {
        return 112 - r.nextInt(28);
    }

    private static float tunnelThickness(final BedrockMersenneTwister r) {
        final float first = r.nextFloat();
        final float doubled = first + first;
        float t = r.nextFloat() + doubled;
        if (r.nextInt(10) == 0) {
            final float a = r.nextFloat();
            final float b = r.nextFloat();
            t *= b * a * 3.0f + 1.0f;
        }
        return t;
    }

    private static final class Cave {
        float h;
        float v;
        float floor;
    }

    private static final class Tunnel {
        float thickness;
        float yaw;
        float pitch;
        int step;
        int length;
    }

    private static void tunnelSegments(final CaveSettings s, final BedrockMersenneTwister parent, final float[] atIn, final Tunnel t, final Cave cave, final List<Segment> out) {
        // C++ 的 at 是 std::array 按值传递；Java 数组按引用，必须 clone（否则递归与循环共用同一数组被改坏）
        final float[] at = atIn.clone();
        final BedrockMersenneTwister r = new BedrockMersenneTwister(parent.nextU32() >>> 1);
        int branchStep = 0;
        if (t.length != 1) {
            branchStep = (int) ((r.nextU32() & 0xFFFFFFFFL) % ((t.length >> 1) & 0xFFFFFFFFL));
        }
        final float pitchDecay = r.nextInt(s.steepChance) != 0 ? 0.7f : 0.92f;
        if (t.step >= t.length) {
            return;
        }
        branchStep += t.length >> 2;
        float pitchChange = 0.0f;
        float yawChange = 0.0f;
        for (; ; ) {
            final float sine = sin((float) t.step * K_PI / (float) t.length);
            final float width = s.widthModifier + t.thickness;
            final float cp = cos(t.pitch);
            final float sp = sin(t.pitch);
            at[0] += cos(t.yaw) * cp;
            at[1] += sp;
            at[2] += sin(t.yaw) * cp;
            final float decayedPitch = t.pitch * pitchDecay;
            final float decayedPitchChange = 0.9f * pitchChange;
            final float decayedYawChange = 0.75f * yawChange;
            final float pa = r.nextFloat();
            final float pb = r.nextFloat();
            final float ps = r.nextFloat();
            final float ya = r.nextFloat();
            final float yb = r.nextFloat();
            final float ys = r.nextFloat();
            final float radius = sine * width + 1.5f;
            t.pitch = pitchChange * 0.1f + decayedPitch;
            t.yaw += yawChange * 0.1f;
            final float yawDelta = ys * (ya - yb) * 4.0f;
            if (t.thickness > 1.0f && branchStep == t.step) {
                for (final float side : new float[] {-K_HALF_PI, K_HALF_PI}) {
                    final float thickness = r.nextFloat() * 0.5f + 0.5f;
                    final Tunnel branch = new Tunnel();
                    branch.thickness = thickness;
                    branch.yaw = t.yaw + side;
                    branch.pitch = t.pitch / 3.0f;
                    branch.step = branchStep;
                    branch.length = t.length;
                    tunnelSegments(s, r, at, branch, cave, out);
                }
                return;
            }
            if (r.nextInt(s.skipSegmentChance) != 0) {
                final Segment seg = new Segment();
                seg.center[0] = at[0];
                seg.center[1] = at[1];
                seg.center[2] = at[2];
                seg.horizontalRadius = radius;
                seg.verticalRadius = radius;
                seg.floorLevel = cave.floor;
                seg.step = t.step;
                seg.length = t.length;
                seg.thickness = t.thickness;
                out.add(seg);
            }
            if (t.step + 1 >= t.length) {
                return;
            }
            final float pd = ps * (pa - pb);
            pitchChange = decayedPitchChange + (pd + pd);
            yawChange = decayedYawChange + yawDelta;
            t.step++;
        }
    }

    private static void caveSegments(final CaveSettings s, final BedrockMersenneTwister r, final long chunkX, final long chunkZ, final List<Segment> out) {
        out.clear();
        final int bound = r.nextInt(s.caveBound);
        final int bound2 = r.nextInt(bound + 1);
        final int count = r.nextInt(bound2 + 1);
        if (count == 0 || r.nextInt(s.skipCarveChance) != 0) {
            return;
        }
        for (int n = 0; n < count; n++) {
            final long z = r.nextInt(16) + chunkZ * 16L;
            final int y = r.nextInt(s.heightLimit) + 8;
            final long x = r.nextInt(16) + chunkX * 16L;
            final float[] origin = {(float) x, (float) y, (float) z};
            final Cave cave = new Cave();
            cave.h = draw(s.hMin, s.hMax, r);
            cave.v = draw(s.vMin, s.vMax, r);
            cave.floor = draw(s.floorMin, s.floorMax, r);
            int tunnels = 1;
            if (r.nextInt(s.roomChance) == 0) {
                final float thickness = r.nextFloat() * 6.0f + 1.0f;
                final BedrockMersenneTwister room = new BedrockMersenneTwister(r.nextU32() >>> 1);
                final float yScale = draw(s.yScaleMin, s.yScaleMax, room);
                final int length = tunnelLength(room);
                final int step = length >> 1;
                final float radius = sin((float) step * K_PI / (float) length) * (s.widthModifier + thickness) + 1.5f;
                final Segment seg = new Segment();
                seg.center[0] = origin[0];
                seg.center[1] = origin[1];
                seg.center[2] = origin[2];
                seg.horizontalRadius = radius * cave.h;
                seg.verticalRadius = yScale * radius * cave.v;
                seg.floorLevel = cave.floor;
                seg.step = step;
                seg.length = length;
                seg.thickness = thickness;
                out.add(seg);
                tunnels += r.nextInt(s.extraTunnels);
            }
            for (int t = 0; t < tunnels; t++) {
                float yaw = r.nextFloat() * K_PI;
                yaw = yaw + yaw;
                float pitch = r.nextFloat() - 0.5f;
                pitch = (pitch + pitch) * 0.125f;
                final float thickness = tunnelThickness(r);
                final int length = tunnelLength(r);
                final Tunnel tun = new Tunnel();
                tun.thickness = thickness;
                tun.yaw = yaw;
                tun.pitch = pitch;
                tun.step = 0;
                tun.length = length;
                tunnelSegments(s, r, origin, tun, cave, out);
            }
        }
    }

    private static float[] widthProfile(final BedrockMersenneTwister first, final BedrockMersenneTwister second) {
        final float[] w = new float[320];
        final float a = first.nextFloat();
        float value = first.nextFloat() * a + 1.0f;
        w[0] = value * value;
        for (int i = 1; i < 320; i++) {
            final BedrockMersenneTwister r = i < 128 ? first : second;
            if (r.nextInt(3) == 0) {
                final float b = r.nextFloat();
                value = r.nextFloat() * b + 1.0f;
            }
            w[i] = value * value;
        }
        return w;
    }

    private static Canyon makeCanyon(final BedrockMersenneTwister r, final long chunkX, final long chunkZ) {
        if (r.nextInt(100) != 0) {
            return null;
        }
        final long x = r.nextInt(16) + chunkX * 16L;
        final int y = r.nextInt(58) - new BedrockTerrainDims().minY + 10;
        r.skip(2);
        final long z = r.nextInt(16) + chunkZ * 16L;
        float yaw = r.nextFloat() * K_PI;
        float pitch = r.nextFloat() - 0.5f;
        final float first = r.nextFloat() * 3.0f;
        final float thickness = r.nextFloat() * 3.0f + first;
        r.nextFloat();
        final int seed = r.nextU32() >>> 1;
        final BedrockMersenneTwister walk = new BedrockMersenneTwister(seed);
        final int length = 120 - (int) ((walk.nextU32() & 0xFFFFFFFFL) % 30L);
        final BedrockMersenneTwister second = new BedrockMersenneTwister(seed);
        final Canyon canyon = new Canyon();
        canyon.thickness = thickness;
        final float[] widths = widthProfile(walk, second);
        System.arraycopy(widths, 0, canyon.widths, 0, 320);
        final float[] at = {(float) x, (float) y, (float) z};
        yaw *= 2.0f;
        pitch *= 0.25f;
        float pitchChange = 0.0f;
        float yawChange = 0.0f;
        for (int step = 0; step < length; step++) {
            final float sine = sin((float) step * K_PI / (float) length);
            final float baseRadius = sine * thickness + 1.5f;
            final float hd = walk.nextFloat();
            final float vd = walk.nextFloat();
            final float cp = cos(pitch);
            final float sp = sin(pitch);
            at[0] += cos(yaw) * cp;
            at[1] += sp;
            at[2] += sin(yaw) * cp;
            final float decayedPitch = pitch * 0.7f;
            final float decayedPitchChange = pitchChange * 0.8f;
            final float decayedYawChange = yawChange * 0.5f;
            final float pa = walk.nextFloat();
            final float pb = walk.nextFloat();
            final float ps = walk.nextFloat();
            final float ya = walk.nextFloat();
            final float yb = walk.nextFloat();
            final float yawDifference = ya - yb;
            final float yawDelta = walk.nextFloat() * yawDifference * 4.0f;
            if ((walk.nextU32() & 3) != 0) {
                final Step st = new Step();
                st.center[0] = at[0];
                st.center[1] = at[1];
                st.center[2] = at[2];
                st.horizontalRadius = (hd * 0.25f + 0.75f) * baseRadius;
                st.verticalRadius = (vd * 0.25f + 0.75f) * (baseRadius * 4.0f);
                st.remaining = length - step;
                canyon.steps.add(st);
            }
            pitch = decayedPitch + pitchChange * 0.05f;
            yaw += yawChange * 0.05f;
            final float pd = ps * (pa - pb);
            pitchChange = decayedPitchChange + (pd + pd);
            yawChange = decayedYawChange + yawDelta;
        }
        return canyon;
    }

    /** DimensionDefinition 的 minY（默认 -64）。 */
    private static final class BedrockTerrainDims {
        final int minY = -64;
    }

    private static boolean reaches(final Segment s, final long chunkX, final long chunkZ) {
        final float mx = (float) (chunkX * 16L + 8L);
        final float mz = (float) (chunkZ * 16L + 8L);
        final float dx = s.center[0] - mx;
        final float dz = s.center[2] - mz;
        final int remaining = s.length - s.step;
        final float distance = (dz * dz + dx * dx) - (float) (remaining * remaining);
        final float reach = s.thickness + 2.0f + 16.0f;
        if (reach * reach < distance) {
            return false;
        }
        final float margin = s.horizontalRadius + s.horizontalRadius + 16.0f;
        final float fx = (float) BedrockWrap.satCast((float) Math.floor(s.center[0]));
        final float fz = (float) BedrockWrap.satCast((float) Math.floor(s.center[2]));
        return !(mx - margin > fx || fx > mx + margin || mz - margin > fz || fz > mz + margin);
    }

    private static int[] horizontalBounds(final float center, final float radius, final long origin) {
        final int low = (int) Math.max((long) BedrockWrap.satCast((float) Math.floor(center - radius)) - origin - 1, 0);
        final int high = (int) Math.min((long) BedrockWrap.satCast((float) Math.floor(center + radius)) - origin, 15) + 1;
        return new int[] {low, high};
    }

    private static int[] canyonHorizontalBounds(final float center, final float radius, final long origin) {
        final int low = BedrockWrap.satCast((float) Math.floor(center - radius) - (float) origin + -1.0f);
        final int high = BedrockWrap.satCast((float) Math.floor(center + radius) - (float) origin + 1.0f);
        return new int[] {Math.max(low, 0), Math.min(high, 16)};
    }

    private static void empty(final BedrockAquiferSampler aquifer, final BedrockProtoChunk chunk, final int lx, final int y, final int lz) {
        final BedrockAquiferSampler.Substance s = aquifer.at((chunk.x << 4) + lx, y, (chunk.z << 4) + lz);
        if (s.barrier > 0.0f) {
            return;
        }
        chunk.set(lx, y, lz, y >= s.level ? BedrockGenBlocks.AIR : s.lava ? BedrockGenBlocks.LAVA : BedrockGenBlocks.WATER);
    }

    public BedrockCarvers(final int levelSeed) {
        this.levelSeed = levelSeed;
        this.multipliers = BedrockSeeds.largeFeatureMultipliers(levelSeed);
        this.sandstone = BedrockSurfacePalette.SANDSTONE;
        this.grass = BedrockSurfacePalette.GRASS_BLOCK;
        // mark 表（照抄 Carvers 构造）
        mark(K_CAVE | K_CANYON, BedrockSurfacePalette.STONE, BedrockSurfacePalette.DIRT, BedrockSurfacePalette.COARSE_DIRT, BedrockSurfacePalette.PODZOL, BedrockSurfacePalette.GRASS_BLOCK, BedrockSurfacePalette.MYCELIUM, BedrockSurfacePalette.PACKED_ICE, BedrockSurfacePalette.DEEPSLATE, BedrockSurfacePalette.SAND, BedrockSurfacePalette.RED_SAND, BedrockSurfacePalette.GRAVEL, BedrockGenBlocks.TUFF, BedrockSurfacePalette.SUSPICIOUS_SAND, BedrockSurfacePalette.SANDSTONE, BedrockSurfacePalette.RED_SANDSTONE, BedrockGenBlocks.DEEPSLATE_IRON_ORE, BedrockGenBlocks.RAW_IRON, BedrockGenBlocks.COPPER_ORE, BedrockGenBlocks.RAW_COPPER);
        mark(K_CANYON, BedrockGenBlocks.GRANITE, BedrockSurfacePalette.MUD, BedrockSurfacePalette.SNOW_BLOCK, BedrockSurfacePalette.HARDENED_CLAY);
        // 6 色 terracotta：white=25 orange=26 light_gray=33 yellow=29 brown=37 red=39
        mark(K_CANYON, BedrockSurfacePalette.TERRACOTTA[0], BedrockSurfacePalette.TERRACOTTA[1], BedrockSurfacePalette.TERRACOTTA[8], BedrockSurfacePalette.TERRACOTTA[4], BedrockSurfacePalette.TERRACOTTA[12], BedrockSurfacePalette.TERRACOTTA[14]);
        mark(K_SAND, BedrockSurfacePalette.SAND, BedrockSurfacePalette.RED_SAND, BedrockSurfacePalette.SUSPICIOUS_SAND);
        mark(K_DIRT, BedrockSurfacePalette.DIRT, BedrockSurfacePalette.COARSE_DIRT);
        mark(K_GRASS_OR_MYCELIUM, BedrockSurfacePalette.GRASS_BLOCK, BedrockSurfacePalette.MYCELIUM);
        mark(K_GRASS, BedrockSurfacePalette.GRASS_BLOCK);
    }

    private void mark(final int bits, final int... names) {
        for (final int name : names) {
            this.flags[name] |= bits;
        }
    }

    private Plan planAt(final long x, final long z) {
        final int seed = BedrockSeeds.decorationSeed(this.levelSeed, this.multipliers, x, z);
        final int[] words = BedrockMersenneTwister.leadingWords(4, seed);
        final Plan plan = new Plan();
        for (int i = 0; i < 2; i++) {
            if (starts(K_CARVERS[i], words)) {
                final BedrockMersenneTwister r = new BedrockMersenneTwister(seed);
                caveSegments(K_CARVERS[i], r, x, z, plan.caves[i]);
            }
        }
        if ((words[0] & 0xFFFFFFFFL) % 100L == 0) {
            final BedrockMersenneTwister r = new BedrockMersenneTwister(seed);
            plan.canyon = makeCanyon(r, x, z);
        }
        return plan;
    }

    private static final int K_TILE_SHIFT = 3;
    private static final int K_TILE = 1 << K_TILE_SHIFT;

    private Plan[] tileAt(final long tileX, final long tileZ) {
        final Plan[] tile = new Plan[K_TILE * K_TILE];
        for (int x = 0; x < K_TILE; x++) {
            for (int z = 0; z < K_TILE; z++) {
                final Plan plan = planAt(tileX * K_TILE + x, tileZ * K_TILE + z);
                if (!plan.caves[0].isEmpty() || !plan.caves[1].isEmpty() || plan.canyon != null) {
                    tile[x * K_TILE + z] = plan;
                }
            }
        }
        return tile;
    }

    /** Carve：主雕刻（照抄 Carvers::Carve）。 */
    public void carve(final BedrockAquiferSampler aquifer, final BedrockProtoChunk chunk) {
        final long cx = chunk.x;
        final long cz = chunk.z;
        final int minY = chunk.minY;
        final int maxY = chunk.minY + chunk.height - 1;
        final int kReach = 8;
        final long firstX = (cx - kReach) >> K_TILE_SHIFT;
        final long firstZ = (cz - kReach) >> K_TILE_SHIFT;
        final int tilesZ = (int) (((cz + kReach) >> K_TILE_SHIFT) - firstZ + 1);
        final List<Plan[]> tiles = new ArrayList<>();
        final List<Plan> nearby = new ArrayList<>();
        for (long tx = firstX; tx <= ((cx + kReach) >> K_TILE_SHIFT); tx++) {
            for (int tz = 0; tz < tilesZ; tz++) {
                final long ftz = firstZ + tz;
                final ChunkKey key = new ChunkKey(tx, ftz);
                Plan[] tile = this.tileCache.get(key);
                if (tile == null) {
                    tile = tileAt(tx, ftz);
                    this.tileCache.put(key, tile);
                }
                tiles.add(tile);
            }
        }
        for (long x = cx - kReach; x <= cx + kReach; x++) {
            for (long z = cz - kReach; z <= cz + kReach; z++) {
                final Plan[] tile = tiles.get((int) (((x >> K_TILE_SHIFT) - firstX) * tilesZ + ((z >> K_TILE_SHIFT) - firstZ)));
                final int slot = (int) (x & (K_TILE - 1)) * K_TILE + (int) (z & (K_TILE - 1));
                if (tile[slot] != null) {
                    nearby.add(tile[slot]);
                }
            }
        }
        for (int index = 0; index < 2; index++) {
            final int heightCap = K_CARVERS[index].heightLimit;
            for (final Plan plan : nearby) {
                for (final Segment s : plan.caves[index]) {
                    if (!reaches(s, cx, cz)) {
                        continue;
                    }
                    final float x = s.center[0];
                    final float y = s.center[1];
                    final float z = s.center[2];
                    final int top = BedrockWrap.satCast((float) Math.floor(y + s.verticalRadius));
                    final int high = heightCap <= top ? heightCap : Math.max(top, 0) + 1;
                    final int bottom = BedrockWrap.satCast((float) Math.floor(y - s.verticalRadius)) - 1;
                    final int low = bottom > high ? high : Math.max(bottom, 1);
                    final int[] bx = horizontalBounds(x, s.horizontalRadius, cx * 16L);
                    final int[] bz = horizontalBounds(z, s.horizontalRadius, cz * 16L);
                    for (int lx = bx[0]; lx < bx[1]; lx++) {
                        final float dx = (((float) (cx * 16L + lx) + 0.5f) - x) / s.horizontalRadius;
                        final float dx2 = dx * dx;
                        for (int lz = bz[0]; lz < bz[1]; lz++) {
                            final float dz = (((float) (cz * 16L + lz) + 0.5f) - z) / s.horizontalRadius;
                            final float dz2 = dz * dz;
                            if (notGreater(1.0f, dx2 + dz2)) {
                                continue;
                            }
                            for (int ly = high; ly >= low + 1; ly--) {
                                final float dy = (((float) (ly - 1) + 0.5f) - y) / s.verticalRadius;
                                if (notGreater(dy, s.floorLevel) || notLess(dy * dy + dx2 + dz2, 1.0f)) {
                                    continue;
                                }
                                final int wy = ly + minY;
                                final int original = chunk.get(lx, wy, lz);
                                if ((this.flags[original] & K_CAVE) == 0) {
                                    continue;
                                }
                                if (wy + 3 <= maxY - 64 && (this.flags[chunk.get(lx, wy + 1, lz)] & K_SAND) != 0 && (this.flags[chunk.get(lx, wy + 2, lz)] & K_SAND) != 0 && (this.flags[chunk.get(lx, wy + 3, lz)] & K_SAND) != 0) {
                                    chunk.set(lx, wy + 1, lz, this.sandstone);
                                }
                                empty(aquifer, chunk, lx, wy, lz);
                                if ((this.flags[original] & K_GRASS_OR_MYCELIUM) != 0 && (this.flags[chunk.get(lx, wy - 1, lz)] & K_DIRT) != 0) {
                                    chunk.set(lx, wy - 1, lz, original);
                                }
                            }
                        }
                    }
                }
            }
        }
        final float mx = (float) (cx * 16L + 8L);
        final float mz = (float) (cz * 16L + 8L);
        for (final Plan plan : nearby) {
            if (plan.canyon == null) {
                continue;
            }
            final Canyon canyon = plan.canyon;
            final float reach = 2.0f + canyon.thickness + 16.0f;
            for (final Step st : canyon.steps) {
                final float dx = st.center[0] - mx;
                final float dz = st.center[2] - mz;
                final float remaining = (float) st.remaining;
                if ((dz * dz + dx * dx) - remaining * remaining > reach * reach) {
                    break;
                }
                final float margin = st.horizontalRadius + st.horizontalRadius;
                final float x = st.center[0];
                final float z = st.center[2];
                final float y = st.center[1];
                if ((mx - 16.0f) - margin > x || (mz - 16.0f) - margin > z || x > (mx + 16.0f) + margin || z > margin + (16.0f + mz)) {
                    continue;
                }
                final int[] bx = canyonHorizontalBounds(x, st.horizontalRadius, cx * 16L);
                final int[] bz = canyonHorizontalBounds(z, st.horizontalRadius, cz * 16L);
                final int bottom = BedrockWrap.satCast((float) Math.floor(y - st.verticalRadius) + -1.0f);
                final int top = BedrockWrap.satCast((float) Math.floor(y + st.verticalRadius) + 1.0f);
                final int ceiling = chunk.height - 72;
                final int yHigh = ceiling < top ? ceiling : Math.max(top, 1);
                final int yLow = yHigh < bottom ? yHigh : Math.max(bottom, 1);
                for (int lx = bx[0]; lx < bx[1]; lx++) {
                    final float ddx = (((float) (cx * 16L + lx) + 0.5f) - x) / st.horizontalRadius;
                    for (int lz = bz[0]; lz < bz[1]; lz++) {
                        final float ddz = (((float) (cz * 16L + lz) + 0.5f) - z) / st.horizontalRadius;
                        final float horizontal = ddz * ddz + ddx * ddx;
                        if (notLess(horizontal, 1.0f)) {
                            continue;
                        }
                        boolean metGrass = false;
                        for (int ly = yHigh; ly >= yLow + 1; ly--) {
                            final float dy = (((float) (ly - 1) + 0.5f) - y) / st.verticalRadius;
                            final int wi = ly - 2;
                            if (wi < 0 || wi >= 320) {
                                continue;
                            }
                            if (notLess((dy * dy) / 6.0f + canyon.widths[wi] * horizontal, 1.0f)) {
                                continue;
                            }
                            final int wy = ly + minY;
                            final int block = chunk.get(lx, wy, lz);
                            metGrass |= (this.flags[block] & K_GRASS) != 0;
                            if ((this.flags[block] & K_CANYON) == 0) {
                                continue;
                            }
                            empty(aquifer, chunk, lx, wy, lz);
                            if (metGrass && (this.flags[chunk.get(lx, wy - 1, lz)] & K_DIRT) != 0) {
                                chunk.set(lx, wy - 1, lz, this.grass);
                            }
                        }
                    }
                }
            }
        }
    }
}
