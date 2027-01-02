package net.MinecraftTools.terrain.pipeline.bedrockgen.nether;

import java.util.ArrayList;
import java.util.List;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.BedrockReposition;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockBlocks;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockLegacyOctave;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockNoiseMath;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockLegacyRandom;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface.BedrockPerlinSimplex;

/**
 * 🔧 Perlite 逐位转译：levelgen/nether/NetherSurface（基岩版下界地表：基岩层 + 各群系材料）。
 *
 * <p>逐位要点（照抄 Perlite）：
 * <ul>
 * <li>ChunkRandom：MersenneTwister(chunkX*341873128712 + chunkZ*132897987541 低 32 位)——注意不是
 *     Random.hpp 的 ChunkSeed 常量</li>
 * <li>DrawBedrock：floor 256 个 2+NextInt(4)、roof 256 个 1+NextInt(5)（先 floor 后 roof）</li>
 * <li>Wastes：WastesNoise（minecraft:surface -6 / soul_sand_layer、gravel_layer -8，patch -0.012），
 *     depth 用 PerlinSimplex（SkippedSimplex：跳过 44×259 words、4 层、scale 0.0625），
 *     surfaceDepth = wastesDepth*2.75 + 3 + positional.At(x,0,z).NextDouble()*0.25</li>
 * <li>Crimson/Warped Forest：ApplyForestSurface（顶 nylium，roof 层 y=127-roofThickness，floor 判
 *     y+1 为空气或岩浆）；ForestTop 用 adjustment（跳过 74×259、3 层）的 Sum3d</li>
 * <li>SoulSandValley/BasaltDeltas：ApplyCappedSurface，材料由 4 个 LegacyOctave materials（种子
 *     MersenneTwister(seed+i)）在 (x/16, 32, z/16) 比较决定；beach 采 (x/2, 109, z/2) &gt; 0</li>
 * <li>每列最后盖基岩：底部 layers.floor[index]、顶部 layers.roof[index]</li>
 * </ul>
 *
 * <p>🔧 ARMv7 逐位一致计算：全部算术/转换走 {@link BedrockNoiseMath}（useDArchitectureMathCalculate = ARMv7 时
 * 委托 ARMv7_MathHelper 的 VFP / VCVT / 整数溢出路径与链条；关闭时原 Java 语义逐位不变）。
 */
public final class NetherSurface {
    public static final int K_HEIGHT = 128;
    public static final int K_SEA_LEVEL = 32;

    private static final double[] K_PATCH_OCTAVES = {
            1.0, 1.0, 1.0, 1.0, 0.0, 0.0, 0.0, 0.0, 0.013333333333333334
    };

    private final NetherPositionalSeed positional;
    private final NetherWastesNoise wastesDepth;
    private final NetherWastesNoise soulSandLayer;
    private final NetherWastesNoise gravelLayer;
    private final List<BedrockLegacyOctave> materials = new ArrayList<>(4);
    private final BedrockPerlinSimplex depth;
    private final BedrockPerlinSimplex adjustment;

    private final int netherrack;
    private final int lava;
    private final int bedrock;
    private final int gravel;
    private final int soulSand;
    private final int soulSoil;
    private final int basalt;
    private final int blackstone;
    private final int crimsonNylium;
    private final int warpedNylium;
    private final int wartBlock;

    public static final class BedrockLayers {
        public final int[] floor = new int[256];
        public final int[] roof = new int[256];
    }

    public NetherSurface(final long seed) {
        this.positional = new NetherPositionalSeed(new BedrockLegacyRandom(seed));
        this.wastesDepth = new NetherWastesNoise(this.positional.named("minecraft:surface"), -6,
                0.9381732587751008, new double[] {1.0, 1.0, 1.0});
        this.soulSandLayer = new NetherWastesNoise(this.positional.named("minecraft:soul_sand_layer"), -8,
                1.0569606747151457, K_PATCH_OCTAVES);
        this.gravelLayer = new NetherWastesNoise(this.positional.named("minecraft:gravel_layer"), -8,
                1.0569606747151457, K_PATCH_OCTAVES);
        this.depth = skippedSimplex(seed, 44, 4);
        this.adjustment = skippedSimplex(seed, 74, 3);
        for (int i = 0; i < 4; i++) {
            this.materials.add(new BedrockLegacyOctave(
                    new BedrockMersenneTwister(BedrockNoiseMath.iadd((int) seed, i))));
        }
        this.netherrack = BedrockBlocks.id("netherrack");
        this.lava = BedrockBlocks.id("lava");
        this.bedrock = BedrockBlocks.id("bedrock");
        this.gravel = BedrockBlocks.id("gravel");
        this.soulSand = BedrockBlocks.id("soul_sand");
        this.soulSoil = BedrockBlocks.id("soul_soil");
        this.basalt = BedrockBlocks.id("basalt");
        this.blackstone = BedrockBlocks.id("blackstone");
        this.crimsonNylium = BedrockBlocks.id("crimson_nylium");
        this.warpedNylium = BedrockBlocks.id("warped_nylium");
        this.wartBlock = BedrockBlocks.id("nether_wart_block");
    }

    private static BedrockPerlinSimplex skippedSimplex(final long seed, final int octavesBefore, final int levels) {
        final BedrockMersenneTwister random = new BedrockMersenneTwister((int) seed);
        random.skip(BedrockNoiseMath.imul(octavesBefore, 259));
        return new BedrockPerlinSimplex(random, levels, false);
    }

    /** ChunkRandom：chunkX*341873128712 + chunkZ*132897987541（uint32 低 32 位）。 */
    public static BedrockMersenneTwister chunkRandom(final long chunkX, final long chunkZ) {
        return new BedrockMersenneTwister((int) BedrockNoiseMath.ladd(
                BedrockNoiseMath.lmul(chunkX, 341873128712L),
                BedrockNoiseMath.lmul(chunkZ, 132897987541L)));
    }

    /** DrawBedrock：前 256 抽为 floor（2..5），后 256 抽为 roof（1..5）。 */
    public static BedrockLayers drawBedrock(final BedrockMersenneTwister random) {
        final BedrockLayers layers = new BedrockLayers();
        for (int i = 0; i < 256; i++) {
            layers.floor[i] = BedrockNoiseMath.iadd(2, random.nextInt(4));
        }
        for (int i = 0; i < 256; i++) {
            layers.roof[i] = BedrockNoiseMath.iadd(1, random.nextInt(5));
        }
        return layers;
    }

    public static void applyForestSurface(final int[] substrate, final int[] out, final int offset,
                                          final int foundation, final int lavaBlock, final int top,
                                          final int roofThickness) {
        for (int y = 0; y < K_HEIGHT; y++) {
            final boolean roof = y == BedrockNoiseMath.isub(127, roofThickness);
            final int y1 = BedrockNoiseMath.iadd(y, 1);
            final boolean floor = y1 < K_HEIGHT && (substrate[y1] == 0 || substrate[y1] == lavaBlock);
            out[offset + y] = substrate[y] == foundation && (roof || floor) ? top : substrate[y];
        }
    }

    public static void applyCappedSurface(final int[] substrate, final int[] out, final int offset,
                                          final int foundation, final int floorBlock, final int ceiling,
                                          final int floorDepth, final int ceilingDepth, final boolean beach,
                                          final int gravelBlock, final int seaLevel) {
        System.arraycopy(substrate, 0, out, offset, K_HEIGHT);
        for (int y = 1; y < K_HEIGHT; y++) {
            if (substrate[y] == foundation && substrate[BedrockNoiseMath.isub(y, 1)] != foundation) {
                for (int d = 0; d < ceilingDepth && BedrockNoiseMath.iadd(y, d) < K_HEIGHT
                        && substrate[BedrockNoiseMath.iadd(y, d)] == foundation; ++d) {
                    out[offset + BedrockNoiseMath.iadd(y, d)] = ceiling;
                }
            } else if (substrate[y] != foundation && substrate[BedrockNoiseMath.isub(y, 1)] == foundation) {
                for (int d = 1; d <= floorDepth && BedrockNoiseMath.isub(y, d) >= 0
                        && substrate[BedrockNoiseMath.isub(y, d)] == foundation; ++d) {
                    final int yy = BedrockNoiseMath.isub(y, d);
                    out[offset + yy] = beach && yy >= BedrockNoiseMath.isub(seaLevel, 5) && yy <= seaLevel
                            ? gravelBlock : floorBlock;
                }
            }
        }
    }

    private static int capDepth(final float baseDepth, final BedrockMersenneTwister random) {
        return Math.max(0, (int) BedrockNoiseMath.add(baseDepth,
                BedrockNoiseMath.mul(random.nextFloat(), 0.25f)));
    }

    /** 🔧 偏移缩放：surface 变换生效时用 surfaceBlockX/Z 采样，恒等时走原 (double)(long) 表达式。 */
    private static float surfaceAt(final NetherWastesNoise noise, final long x, final long z) {
        if (BedrockReposition.hasSurfaceTransform()) {
            return noise.atDouble(BedrockReposition.surfaceBlockX(x), BedrockReposition.surfaceBlockZ(z));
        }
        return noise.at(x, z);
    }

    /** Soul sand and gravel patches near the lava sea. */
    private void buildWastes(final long x, final long z, final int[] blocks, final int offset) {
        final double patch = -0.012;
        final double wd = BedrockNoiseMath.f2d(surfaceAt(this.wastesDepth, x, z));
        final double pos = this.positional.at((int) x, 0, (int) z).nextDouble();
        final int surfaceDepth = (int) BedrockNoiseMath.dadd(BedrockNoiseMath.dadd(
                BedrockNoiseMath.dmul(wd, 2.75), 3.0), BedrockNoiseMath.dmul(pos, 0.25));
        final boolean hole = surfaceDepth <= 0;
        final boolean soulSand = BedrockNoiseMath.f2d(surfaceAt(this.soulSandLayer, x, z)) >= patch;
        final boolean gravel = BedrockNoiseMath.f2d(surfaceAt(this.gravelLayer, x, z)) >= patch;
        int rockAbove = 0; // counts the block itself; lava does not end the run
        for (int y = 127; y >= 0; --y) {
            final int idx = offset + y;
            final int block = blocks[idx];
            if (block == 0) {
                rockAbove = 0;
                continue;
            }
            if (block == this.lava) {
                continue;
            }
            rockAbove = BedrockNoiseMath.iadd(rockAbove, 1);
            final boolean nearSea = BedrockNoiseMath.iadd(y, rockAbove) < 35;
            if (rockAbove == 1 && y < 32 && hole) {
                blocks[idx] = this.lava;
            } else if (rockAbove <= BedrockNoiseMath.iadd(1, surfaceDepth) && soulSand) {
                if (!hole && BedrockNoiseMath.iadd(y, rockAbove) >= 30 && nearSea) {
                    blocks[idx] = this.soulSand;
                }
            } else if (rockAbove == 1 && y >= 31 && nearSea && gravel && (y >= 32 || !hole)) {
                blocks[idx] = this.gravel;
            }
        }
    }

    private int forestTop(final long x, final long z, final boolean crimson) {
        final float wx;
        final float wz;
        if (BedrockReposition.hasSurfaceTransform()) {
            wx = BedrockReposition.surfaceBlockX(x);
            wz = BedrockReposition.surfaceBlockZ(z);
        } else {
            wx = BedrockNoiseMath.l2f(x);
            wz = BedrockNoiseMath.l2f(z);
        }
        if (crimson) {
            final float wart = BedrockNoiseMath.mul(this.adjustment.sum3d(wx, 0.0f, wz), 1.0f / 7.0f);
            if (wart >= -0.75f && wart < -0.5f) {
                return this.wartBlock;
            }
        }
        final float bare = BedrockNoiseMath.mul(this.adjustment.sum3d(
                BedrockNoiseMath.mul(wx, 0.1f), 0.0f, BedrockNoiseMath.mul(wz, 0.1f)), 1.0f / 7.0f);
        return bare >= 0.4f && bare < 1.0f ? this.netherrack
                : crimson ? this.crimsonNylium : this.warpedNylium;
    }

    /** Build：blocks 布局 (x*16 + z)*128 + y。 */
    public void build(final long chunkX, final long chunkZ, final NetherClimate.BiomeGrid biomes,
                      final int[] blocks) {
        final BedrockMersenneTwister random = chunkRandom(chunkX, chunkZ);
        final BedrockLayers layers = drawBedrock(random);
        final float[] depthNoise = this.depth.region(chunkX, chunkZ, 0.0625f);
        final int[] substrate = new int[K_HEIGHT];
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                final int index = x * 16 + z;
                final int offset = index * K_HEIGHT;
                final long wx = BedrockNoiseMath.ladd(BedrockNoiseMath.lmul(chunkX, 16L),
                        BedrockNoiseMath.i2l(x));
                final long wz = BedrockNoiseMath.ladd(BedrockNoiseMath.lmul(chunkZ, 16L),
                        BedrockNoiseMath.i2l(z));
                final float baseDepth = BedrockNoiseMath.add(
                        BedrockNoiseMath.div(depthNoise[z * 16 + x], 3.0f), 3.0f);
                final int floorDepth = capDepth(baseDepth, random);
                System.arraycopy(blocks, offset, substrate, 0, K_HEIGHT);
                final NetherClimate.Biome biome = biomes.at(x, z);
                switch (biome) {
                    case WASTES -> this.buildWastes(wx, wz, blocks, offset);
                    case CRIMSON_FOREST, WARPED_FOREST -> applyForestSurface(substrate, blocks, offset,
                            this.netherrack, this.lava,
                            this.forestTop(wx, wz, biome == NetherClimate.Biome.CRIMSON_FOREST),
                            layers.roof[index]);
                    case SOUL_SAND_VALLEY, BASALT_DELTAS -> {
                        final int ceilingDepth = capDepth(baseDepth, random);
                        final boolean deltas = biome == NetherClimate.Biome.BASALT_DELTAS;
                        final float fx = BedrockReposition.hasSurfaceTransform()
                                ? BedrockReposition.surfaceBlockX(wx) : BedrockNoiseMath.l2f(wx);
                        final float fz = BedrockReposition.hasSurfaceTransform()
                                ? BedrockReposition.surfaceBlockZ(wz) : BedrockNoiseMath.l2f(wz);
                        final float nx = BedrockNoiseMath.div(fx, 16.0f);
                        final float nz = BedrockNoiseMath.div(fz, 16.0f);
                        final float ny = BedrockNoiseMath.i2f(K_SEA_LEVEL);
                        final boolean firstFloor =
                                this.materials.get(0).sample(nx, ny, nz) >= this.materials.get(1).sample(nx, ny, nz);
                        final boolean firstCeiling =
                                this.materials.get(2).sample(nx, ny, nz) >= this.materials.get(3).sample(nx, ny, nz);
                        final boolean beach = !deltas && this.materials.get(0).sample(
                                BedrockNoiseMath.div(nx, 2.0f), 109.0f,
                                BedrockNoiseMath.div(nz, 2.0f)) > 0.0f;
                        final int first = deltas ? this.basalt : this.soulSand;
                        final int second = deltas ? this.blackstone : this.soulSoil;
                        applyCappedSurface(substrate, blocks, offset, this.netherrack,
                                firstFloor ? first : second, deltas || firstCeiling ? first : second,
                                floorDepth, ceilingDepth, beach, this.gravel, K_SEA_LEVEL);
                    }
                }
                for (int y = 0; y < layers.floor[index]; y++) {
                    blocks[offset + y] = this.bedrock;
                }
                for (int y = BedrockNoiseMath.isub(K_HEIGHT, layers.roof[index]); y < K_HEIGHT; y++) {
                    blocks[offset + y] = this.bedrock;
                }
            }
        }
    }
}
