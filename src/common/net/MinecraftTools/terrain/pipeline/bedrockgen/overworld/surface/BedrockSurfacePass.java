package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.BedrockReposition;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockGenBlocks;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockProtoChunk;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockSurfaceWindow;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNormalNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockSeeds;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockBiomeTable;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockBiomeVolume;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockTerrain;

/**
 * 🔧 Perlite 逐位转译：bedrock/Surface.cpp 的 SurfacePass（表面处理：基岩底 + 各列 top/filler/海床
 * + 沼泽/冰海/恶地三套 builder + 冰山 + 黏土带）。
 *
 * <p>逐位照抄：depth=HashOf("minecraft:surface") 4 层 newOrder=true；swamp=Seeded(LevelSeed32,2,false)；
 * frozenMajor=Seeded(3456,3)/frozenMinor=Seeded(2345,1)；iceberg/badlands 噪声=Level32Factory 派生；
 * bands=GenerateBands(LevelSeed32)；biomes[256] 按网络 id 索引（只填 generated 的生物群系）。
 */
public final class BedrockSurfacePass {
    /** BiomeSurface.Builder。 */
    public enum Builder {
        None, Overworld, Swamp, FrozenOcean, Badlands
    }

    /** BiomeSurface：一个生物群系的表面规格。 */
    public static final class BiomeSurface {
        public Builder builder = Builder.None;
        public float temperature;
        public boolean partiallyFrozen;
        public boolean pillars;
        public boolean hasForest;
        public int top;
        public int mid;
        public int seaFloor;
        public int foundation;
    }

    private static final int K_SEA_FLOOR_DEPTH = 3;
    private static final int K_PUDDLE_DEPTH = 1;
    private static final int K_NO_WATER = 0x800003e8;

    private final BedrockPerlinSimplex depth;
    private final BedrockPerlinSimplex swamp;
    private final BedrockPerlinSimplex frozenMajor;
    private final BedrockPerlinSimplex frozenMinor;
    private final BedrockNormalNoise icebergSurface;
    private final BedrockNormalNoise icebergPillar;
    private final BedrockNormalNoise icebergRoof;
    private final BedrockXoroshiro.BedrockPositionalFactory icebergFactory;
    private final BedrockNormalNoise clayBandsOffset;
    private final BedrockNormalNoise badlandsSurface;
    private final BedrockNormalNoise badlandsPillar;
    private final BedrockNormalNoise badlandsRoof;
    private final byte[] bands;
    private final BiomeSurface[] biomes = new BiomeSurface[256];

    public BedrockSurfacePass(final long seed, final BedrockXoroshiro.BedrockPositionalFactory factory) {
        final BedrockXoroshiro depthRandom = factory.hashOf("minecraft:surface");
        this.depth = new BedrockPerlinSimplex(depthRandom, 4, true);
        this.swamp = new BedrockPerlinSimplex(new BedrockMersenneTwister(BedrockSeeds.levelSeed32(seed)), 2, false);
        this.frozenMajor = new BedrockPerlinSimplex(new BedrockMersenneTwister(3456), 3, false);
        this.frozenMinor = new BedrockPerlinSimplex(new BedrockMersenneTwister(2345), 1, false);
        final BedrockXoroshiro.BedrockPositionalFactory lf = level32Factory(seed);
        this.icebergSurface = makeNoise(lf, "minecraft:iceberg_surface", -6, 3);
        this.icebergPillar = makeNoise(lf, "minecraft:iceberg_pillar", -6, 4);
        this.icebergRoof = makeNoise(lf, "minecraft:iceberg_pillar_roof", -3, 1);
        this.icebergFactory = level32Factory(seed);
        this.clayBandsOffset = makeNoise(level32Factory(seed), "minecraft:clay_bands_offset", -8, 1);
        this.badlandsSurface = makeNoise(level32Factory(seed), "minecraft:badlands_surface", -6, 3);
        this.badlandsPillar = makeNoise(level32Factory(seed), "minecraft:badlands_pillar", -2, 4);
        this.badlandsRoof = makeNoise(level32Factory(seed), "minecraft:badlands_pillar_roof", -8, 1);
        this.bands = BedrockSurfaceBands.generateBands(BedrockSeeds.levelSeed32(seed));
        for (int i = 0; i < BedrockBiomeTable.COUNT; i++) {
            if (BedrockBiomeTable.generated(i)) {
                this.biomes[BedrockBiomeTable.id(i)] = surfaceOf(BedrockBiomeTable.name(i), BedrockBiomeTable.generated(i));
            }
        }
    }

    private static BedrockXoroshiro.BedrockPositionalFactory level32Factory(final long seed) {
        final BedrockXoroshiro x = new BedrockXoroshiro(BedrockSeeds.levelSeed32(seed));
        return x.forkPositional();
    }

    private static BedrockNormalNoise makeNoise(final BedrockXoroshiro.BedrockPositionalFactory f, final String name, final int octave, final int count) {
        final BedrockXoroshiro r = f.hashOf(name);
        final double[] a = new double[count];
        java.util.Arrays.fill(a, 1.0);
        return new BedrockNormalNoise(r, octave, a);
    }

    /** SurfaceOf：由 BiomeTraits 选 builder/温度/materials（照抄 Surface.cpp）。 */
    private static BiomeSurface surfaceOf(final String name, final boolean generated) {
        final BedrockBiomeTraits t = new BedrockBiomeTraits(name, generated);
        final BiomeSurface s = new BiomeSurface();
        s.builder = t.badlands ? Builder.Badlands : t.swamp ? Builder.Swamp : t.ocean && t.snow ? Builder.FrozenOcean : Builder.Overworld;
        s.partiallyFrozen = t.ocean && t.snow;
        s.pillars = name.equals("eroded_badlands");
        s.hasForest = name.equals("wooded_badlands");
        s.temperature = t.snow ? -0.2f : name.equals("desert") || t.badlands ? 2.0f : name.contains("savanna") ? 1.2f : name.contains("jungle") ? 0.95f : name.contains("taiga") ? 0.25f : 0.8f;
        final boolean peak = name.equals("snowy_slopes") || name.equals("frozen_peaks") || name.equals("jagged_peaks");
        s.top = t.badlands ? BedrockSurfacePalette.RED_SAND
            : t.sand ? BedrockSurfacePalette.SAND
            : t.stone ? BedrockSurfacePalette.STONE
            : name.equals("mushroom_fields") ? BedrockSurfacePalette.MYCELIUM
            : name.equals("mangrove_swamp") ? BedrockSurfacePalette.MUD
            : name.startsWith("old_growth") && name.contains("taiga") ? BedrockSurfacePalette.PODZOL
            : peak ? BedrockSurfacePalette.SNOW_BLOCK
            : BedrockSurfacePalette.GRASS_BLOCK;
        s.mid = t.badlands ? BedrockSurfacePalette.HARDENED_CLAY
            : t.sand ? BedrockSurfacePalette.SANDSTONE
            : t.stone ? BedrockSurfacePalette.STONE
            : name.equals("mangrove_swamp") ? BedrockSurfacePalette.MUD
            : BedrockSurfacePalette.DIRT;
        s.seaFloor = t.sand ? BedrockSurfacePalette.SAND : BedrockSurfacePalette.GRAVEL;
        s.foundation = BedrockSurfacePalette.STONE;
        return s;
    }

    /** TemperatureAt：冰海的部分冻结判定（frozenMajor/minor 噪声）。 */
    private float temperatureAt(final BiomeSurface surface, final long x, final long z) {
        if (!surface.partiallyFrozen) {
            return surface.temperature;
        }
        // 🔧 MCRe：偏移缩放——表面噪声走 surface 变换（对应主线 repositionSurface，受 surfaceNoiseOffset 开关控制）
        final float fx = BedrockReposition.surfaceBlockX(x);
        final float fz = BedrockReposition.surfaceBlockZ(z);
        final float major = this.frozenMajor.sum2d(fx * 0.05f, fz * 0.05f);
        final float minor = this.frozenMinor.sum2d(fx * 0.2f, fz * 0.2f);
        final boolean thawed = major + minor < 0.3f && this.frozenMinor.sum2d(fx * 0.09f, fz * 0.09f) < 0.8f;
        return thawed ? 0.2f : surface.temperature;
    }

    /** 列视图（ProtoChunk 的本地坐标包装）。 */
    private static final class Column {
        final BedrockProtoChunk chunk;
        final int x;
        final int z;

        Column(final BedrockProtoChunk chunk, final int x, final int z) {
            this.chunk = chunk;
            this.x = x;
            this.z = z;
        }

        int get(final int y) {
            return this.chunk.get(this.x, y, this.z);
        }

        void set(final int y, final int b) {
            this.chunk.set(this.x, y, this.z, b);
        }

        int getLocal(final int y) {
            return this.get(y + this.chunk.minY);
        }

        void setLocal(final int y, final int b) {
            this.set(y + this.chunk.minY, b);
        }

        int maxY() {
            return this.chunk.minY + this.chunk.height - 1;
        }
    }

    /** Site：一列的表面处理状态。 */
    private static final class Site {
        final BiomeSurface surface;
        final Column column;
        final long x;
        final long z;
        final int top;
        final int lowerBound;
        final int seaLevel;
        final float temperature;
        final float depth;

        Site(final BiomeSurface surface, final Column column, final long x, final long z, final int top, final int lowerBound, final int seaLevel, final float temperature, final float depth) {
            this.surface = surface;
            this.column = column;
            this.x = x;
            this.z = z;
            this.top = top;
            this.lowerBound = lowerBound;
            this.seaLevel = seaLevel;
            this.temperature = temperature;
            this.depth = depth;
        }
    }

    /** SolidifyAbove：沙/红沙/砾石的上方固化（照抄）。 */
    private static void solidifyAbove(final Column c, final int y, final int foundation) {
        final int above = y + 1;
        if (above > c.maxY()) {
            return;
        }
        final int b = c.get(above);
        if (b == BedrockSurfacePalette.SAND) {
            c.set(above, BedrockSurfacePalette.SANDSTONE);
        } else if (b == BedrockSurfacePalette.RED_SAND) {
            c.set(above, BedrockSurfacePalette.RED_SANDSTONE);
        } else if (b == BedrockSurfacePalette.GRAVEL) {
            c.set(above, foundation);
        }
    }

    /** BuildDefault：默认表面（run/waterLevel/topNext/midNext/seaFloor 分支，照抄）。 */
    private static void buildDefault(final Column c, final BiomeSurface m, final int startY, final int lowerBound, final int runDepth, final float temperature, final BedrockMersenneTwister random) {
        final int foundation = m.foundation;
        int topVar = m.top;
        int midVar = m.mid;
        int run = -1;
        int water = K_NO_WATER;
        for (int y = startY; y >= lowerBound + 1; y--) {
            final int block = c.get(y);
            if (block == BedrockSurfacePalette.BEDROCK) {
                continue;
            }
            if (run >= 0 && (block == BedrockSurfacePalette.AIR || BedrockSurfacePalette.isLiquid(block))) {
                solidifyAbove(c, y, foundation);
            }
            if (block == BedrockSurfacePalette.AIR) {
                run = -1;
                water = K_NO_WATER;
                continue;
            }
            final int waterLevel = water;
            if (!BedrockSurfacePalette.isFoundation(block)) {
                if (BedrockSurfacePalette.isLiquid(block) || block == BedrockSurfacePalette.PACKED_ICE || block == BedrockSurfacePalette.BLUE_ICE) {
                    water = Math.max(water, y + 1);
                }
                continue;
            }
            if (run == -1) {
                int topNext;
                int midNext;
                if (runDepth > 0) {
                    final boolean inRange = !(y < waterLevel - 4 || y > waterLevel + 1);
                    topNext = inRange ? m.top : topVar;
                    midNext = inRange ? m.mid : midVar;
                } else {
                    topNext = BedrockSurfacePalette.AIR;
                    midNext = foundation;
                }
                if (y < waterLevel && topNext == BedrockSurfacePalette.AIR) {
                    topNext = temperature < 0.15f ? BedrockSurfacePalette.ICE : BedrockSurfacePalette.WATER;
                }
                run = runDepth;
                if (y >= waterLevel - 1) {
                    c.set(y, topNext);
                    midVar = midNext;
                    topVar = topNext;
                } else if (y < waterLevel - (K_SEA_FLOOR_DEPTH + runDepth) || y == lowerBound + 1) {
                    c.set(y, m.seaFloor);
                    midVar = foundation;
                    topVar = BedrockSurfacePalette.AIR;
                } else {
                    c.set(y, midNext);
                    midVar = midNext;
                    topVar = topNext;
                }
            } else if (run > 0) {
                c.set(y, midVar);
                run--;
                if (run == 0 && BedrockSurfacePalette.isSand(midVar)) {
                    run = random.nextInt(4) + Math.max(y - waterLevel, 0);
                    midVar = BedrockSurfacePalette.SANDSTONE;
                }
            } else {
                c.set(y, foundation);
            }
        }
    }

    /** Build：表面处理主入口（照抄 SurfacePass::Build）。 */
    public void build(final BedrockTerrain terrain, final BedrockProtoChunk chunk, final BedrockBiomeVolume volume, final BedrockSurfaceWindow preliminary) {
        final int minY = chunk.minY;
        final int maxY = chunk.minY + chunk.height - 1;
        final int seaLevel = terrain.seaLevel();
        final float[] depthRegion = this.depth.region(chunk.x, chunk.z);
        final BedrockMersenneTwister random = new BedrockMersenneTwister(BedrockSeeds.chunkSeed(chunk.x, chunk.z));
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                final int layers = random.nextInt(4) + 2;
                for (int o = 0; o < layers; o++) {
                    chunk.set(lx, minY + o, lz, BedrockSurfacePalette.BEDROCK);
                }
            }
        }
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                final int top = chunk.tops[(lz << 4) | lx];
                final BiomeSurface surface = this.biomes[volume.idAt(lx, top, lz)];
                if (surface == null || surface.builder == Builder.None) {
                    continue;
                }
                final long x = chunk.minX() + lx;
                final long z = chunk.minZ() + lz;
                final int prelim = preliminary.at(x >> 2, z >> 2);
                final Site site = new Site(surface, new Column(chunk, lx, lz), x, z, top, prelim == BedrockTerrain.K_SURFACE_NOT_FOUND ? minY : Math.min(Math.max(prelim - 8, minY), maxY), seaLevel, temperatureAt(surface, x, z), depthRegion[lz * 16 + lx]);
                final Runnable buildDefaultRun = () -> {
                    final int runDepth = BedrockWrapHelper.satCast(random.nextFloat() * 0.25f + (site.depth / 3.0f + 3.0f));
                    buildDefault(site.column, surface, Math.min(maxY, top), site.lowerBound, runDepth, site.temperature, random);
                };
                switch (surface.builder) {
                    case Swamp -> {
                        if (this.swamp.sum2d(BedrockReposition.surfaceBlockX(x) * 0.25f, BedrockReposition.surfaceBlockZ(z) * 0.25f) > 0.0f && top <= seaLevel) {
                            for (int y = top - 1; y >= seaLevel - K_PUDDLE_DEPTH; y--) {
                                if (site.column.get(y) != BedrockSurfacePalette.WATER) {
                                    site.column.set(y, BedrockSurfacePalette.WATER);
                                    break;
                                }
                            }
                        }
                        buildDefaultRun.run();
                    }
                    case FrozenOcean -> {
                        if (buildIceberg(site)) {
                            buildDefaultRun.run();
                        }
                    }
                    case Badlands -> buildBadlands(site, random);
                    default -> buildDefaultRun.run();
                }
            }
        }
    }

    /** BuildIceberg：冰山（冰海 builder 内）。 */
    private boolean buildIceberg(final Site site) {
        final Column column = site.column;
        final BedrockProtoChunk chunk = column.chunk;
        final int minY = chunk.minY;
        final int top = site.top;
        final float fx = BedrockReposition.surfaceBlockX(site.x);
        final float fz = BedrockReposition.surfaceBlockZ(site.z);
        final float temp = site.temperature;
        final float sv = Math.abs(this.icebergSurface.value(fx, 0.0f, fz) * 8.25f);
        final float pv = this.icebergPillar.value(fx * 1.28f, 0.0f, fz * 1.28f) * 15.0f;
        final float d = sv < pv ? sv : pv;
        if (!(d > 1.8f)) {
            return false;
        }
        final int sea = site.seaLevel - minY;
        final float roof = Math.abs(this.icebergRoof.value(fx * 1.17f, 0.0f, fz * 1.17f) * 1.5f) * 40.0f;
        float height = d * d * 1.2f;
        final float ceiling = (float) Math.ceil(roof) + 14.0f;
        if (ceiling <= height) {
            height = ceiling;
        }
        if (temp > 0.1f) {
            height += -2.0f;
        }
        final boolean solid = 2.0f < height;
        final float underwater = solid ? ((float) sea - height) - 7.0f : 0.0f;
        final float topF = solid ? (float) sea + height : 0.0f;
        final BedrockXoroshiro r = this.icebergFactory.atWide(site.x, 0, site.z);
        final int maxSnow = r.nextInt(4) + 2;
        final int snowFloor = r.nextInt(10) + sea + 18;
        final float hmLocal = (float) (top - minY);
        final float start = topF + 1.0f;
        final int first = BedrockWrapHelper.satCast(hmLocal <= start ? start : hmLocal);
        final int lower = site.lowerBound - minY;
        final int topLimit = BedrockWrapHelper.satCast(topF);
        final int underwaterLimit = BedrockWrapHelper.satCast(underwater);
        int snowCount = 0;
        for (int y = first; y >= lower; y--) {
            if (y >= chunk.height) {
                continue;
            }
            final int b = column.getLocal(y);
            boolean placed = false;
            if (b == BedrockSurfacePalette.AIR && y < topLimit) {
                placed = r.nextFloat() > 0.01f;
            } else if (underwater != 0.0f && b == BedrockSurfacePalette.WATER && underwaterLimit < y && y < sea) {
                placed = r.nextFloat() > 0.15f;
            }
            if (!placed) {
                continue;
            }
            if (maxSnow < snowCount || y <= snowFloor) {
                column.setLocal(y, BedrockSurfacePalette.PACKED_ICE);
            } else {
                column.setLocal(y, BedrockSurfacePalette.SNOW_BLOCK);
                snowCount++;
            }
        }
        return true;
    }

    /** BuildBadlands：恶地（柱 + 黏土带 + 沙/草分支，照抄）。 */
    private void buildBadlands(final Site site, final BedrockMersenneTwister random) {
        final Column column = site.column;
        final BiomeSurface surface = site.surface;
        final BedrockProtoChunk chunk = column.chunk;
        final int minY = chunk.minY;
        final float fx = BedrockReposition.surfaceBlockX(site.x);
        final float fz = BedrockReposition.surfaceBlockZ(site.z);
        float pillarTop = 0.0f;
        if (surface.pillars) {
            final float sv = Math.abs(this.badlandsSurface.value(fx, 0.0f, fz) * 8.25f);
            final float pv = this.badlandsPillar.value(fx * 0.2f, 0.0f, fz * 0.2f) * 15.0f;
            final float d = pv <= sv ? pv : sv;
            if (0.0f < d) {
                final float roof = Math.abs(this.badlandsRoof.value(fx * 0.75f, 0.0f, fz * 0.75f) * 1.5f) * 50.0f;
                float t = d * d * 2.5f;
                final float ceiling = (float) Math.ceil(roof) + 24.0f;
                if (ceiling <= t) {
                    t = ceiling;
                }
                pillarTop = t + 64.0f;
            }
        }
        final float depthThird = site.depth / 3.0f;
        final float randomValue = random.nextFloat();
        final float cosine = (float) Math.cos(3.14159274101257324f * depthThird);
        final int height = chunk.height;
        final int lower = site.lowerBound - minY;
        final int sea = site.seaLevel - minY;
        boolean liquidTop = false;
        for (int y = height; y >= lower + 1; y--) {
            final int b = column.getLocal(y - 1);
            if (BedrockSurfacePalette.isLiquid(b)) {
                liquidTop = true;
                break;
            }
            if (b != BedrockSurfacePalette.AIR) {
                break;
            }
        }
        if (liquidTop) {
            return;
        }
        final int runDepth = BedrockWrapHelper.satCast(randomValue * 0.25f + (depthThird + 3.0f));
        final int bandOffset = BedrockWrapHelper.satCast((float) Math.round(this.clayBandsOffset.value(fx, 0.0f, fz) * 4.0f));
        final int pillarFloor = BedrockWrapHelper.satCast(pillarTop) - (pillarTop < (float) BedrockWrapHelper.satCast(pillarTop) ? 1 : 0) - minY;
        int run = -1;
        int count = 0;
        int midVar = surface.mid;
        boolean inSand = false;
        boolean stop = false;
        for (int y = height - 1; y >= lower; y--) {
            int b = column.getLocal(y);
            if (b == BedrockSurfacePalette.BEDROCK) {
                break;
            }
            final boolean wasAir = b == BedrockSurfacePalette.AIR;
            final boolean filled = y <= pillarFloor && !stop && wasAir;
            if (filled) {
                b = BedrockSurfacePalette.STONE;
                column.setLocal(y, b);
                stop = false;
            } else {
                stop = stop || !wasAir;
            }
            if (count >= 15) {
                continue;
            }
            if (b == BedrockSurfacePalette.AIR) {
                run = -1;
            } else if (b == BedrockSurfacePalette.STONE) {
                if (run == -1) {
                    final int candidate = sea + 1 < y ? midVar : surface.mid;
                    if (sea - 4 <= y) {
                        midVar = candidate;
                    }
                    if (runDepth < 1) {
                        midVar = surface.foundation;
                    }
                    run = Math.max(y - sea, 0) + runDepth;
                    inSand = false;
                    final int placed;
                    if (y < sea - 1) {
                        placed = midVar == BedrockSurfacePalette.TERRACOTTA[0] ? BedrockSurfacePalette.TERRACOTTA[1] : midVar;
                    } else if (!surface.hasForest || y <= sea + 33 + runDepth * 2) {
                        if (y <= sea + 10 + runDepth) {
                            inSand = true;
                            placed = surface.top;
                        } else {
                            final boolean inBands = y <= sea + 192 && sea < y;
                            final int band = inBands && cosine <= 0.0f ? bandColor(this.bands, y, bandOffset) : inBands ? 16 : 1;
                            placed = band < 16 ? BedrockSurfacePalette.TERRACOTTA[band] : BedrockSurfacePalette.HARDENED_CLAY;
                        }
                    } else {
                        placed = cosine <= 0.0f ? BedrockSurfacePalette.GRASS_BLOCK : BedrockSurfacePalette.COARSE_DIRT;
                    }
                    column.setLocal(y, placed);
                } else if (run > 0) {
                    run--;
                    column.setLocal(y, inSand ? BedrockSurfacePalette.TERRACOTTA[1] : bandColorColored(this.bands, y, bandOffset));
                }
                if (!filled) {
                    count++;
                }
            }
        }
    }

    private static int bandColor(final byte[] bands, final int y, final int bandOffset) {
        int i = (y + 192 + bandOffset) % 192;
        if (i < 0) {
            i += 192;
        }
        return bands[i] & 0xFF;
    }

    private static int bandColorColored(final byte[] bands, final int y, final int bandOffset) {
        final int band = bandColor(bands, y, bandOffset);
        return band < 16 ? BedrockSurfacePalette.TERRACOTTA[band] : BedrockSurfacePalette.HARDENED_CLAY;
    }

    /** SatCast 转发（surface 内部用）。 */
    private static final class BedrockWrapHelper {
        static int satCast(final float v) {
            return net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockWrap.satCast(v);
        }
    }
}
