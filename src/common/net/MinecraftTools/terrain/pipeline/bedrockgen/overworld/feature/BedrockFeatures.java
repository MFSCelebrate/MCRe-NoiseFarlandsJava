package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature;

import java.util.ArrayList;
import java.util.List;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockRegionView.BlockKinds;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockRegionView.Vec3i;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.feature.BedrockRegionView.View;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;

/**
 * 🔧 Perlite 逐位转译：feature/ 的 13 种 Feature 实现（Ore/Tree/Flower/SedimentDisk/PlantPatch/
 * StackedPlant/Kelp/Seagrass/SeaPickles/HugeMushroom/LeafLitter/MossVegetation/PointedDripstone）。
 * 随机消耗顺序与判定分支逐条照抄 C++。
 */
public final class BedrockFeatures {
    private BedrockFeatures() {
    }

    /** Feature 接口。 */
    public interface Feature {
        void place(View view, Vec3i p, BedrockMersenneTwister random);
    }

    // ---------- Ore ----------
    public static final class Ore implements Feature {
        final int size;
        final float discard;
        final int stoneOre;
        final int deepslateOre;
        final BlockKinds stone = new BlockKinds("stone", "granite", "diorite", "andesite");
        final BlockKinds deepslate = new BlockKinds("deepslate", "tuff");

        public Ore(final String name, final int veinSize, final float discardWhenExposed) {
            this.size = veinSize;
            this.discard = discardWhenExposed;
            this.stoneOre = BedrockBlocks.id("minecraft:" + name);
            this.deepslateOre = BedrockBlocks.id("minecraft:deepslate_" + name);
        }

        @Override
        public void place(final View view, final Vec3i p, final BedrockMersenneTwister random) {
            final BedrockOreVein vein = new BedrockOreVein(random, p.x(), p.y(), p.z(), this.size);
            final List<Vec3i> tested = new ArrayList<>();
            vein.forEach((x, y, z) -> {
                final Vec3i q = new Vec3i(x, y, z);
                if (!View.contains(q)) {
                    return;
                }
                final int old = view.get(q);
                final boolean deep = this.deepslate.contains(old);
                if (!deep && !this.stone.contains(old)) {
                    return;
                }
                if (this.discard > 0) {
                    for (final Vec3i seen : tested) {
                        if (seen.equals(q)) {
                            return;
                        }
                    }
                    tested.add(q);
                }
                if (oreRequiresExposureCheck(random, this.discard)) {
                    for (final int[] d : BedrockRegionView.K_OFFSETS) {
                        if (view.air(q.offset(d[0], d[1], d[2]))) {
                            return;
                        }
                    }
                }
                view.set(q, deep ? this.deepslateOre : this.stoneOre);
            });
        }
    }

    private static boolean oreRequiresExposureCheck(final BedrockMersenneTwister random, final double discardChance) {
        return discardChance > 0.0 && (discardChance >= 1.0 || random.nextFloat() < discardChance);
    }

    // ---------- Tree ----------
    public static final class Tree implements Feature {
        final int minHeight;
        final int maxHeight;
        final boolean conifer;
        final int log;
        final int leaves;
        final int grass;
        final int dirt;
        final BlockKinds soil = new BlockKinds("grass_block", "dirt", "podzol", "coarse_dirt", "moss_block");
        final BlockKinds replaceable;

        public Tree(final String wood, final int shortest, final int tallest, final boolean isConifer) {
            this.minHeight = shortest;
            this.maxHeight = tallest;
            this.conifer = isConifer;
            this.log = BedrockBlocks.id("minecraft:" + wood + "_log");
            this.leaves = BedrockBlocks.id("minecraft:" + wood + "_leaves");
            this.grass = BedrockBlocks.id("grass_block");
            this.dirt = BedrockBlocks.id("dirt");
            this.replaceable = new BlockKinds("air", "short_grass", "fern", "snow_layer", wood + "_leaves");
        }

        @Override
        public void place(final View view, final Vec3i p, final BedrockMersenneTwister random) {
            final int height = this.minHeight + random.nextInt(this.maxHeight - this.minHeight);
            final Vec3i ground = p.down(1);
            if (!this.soil.contains(view.get(ground)) || p.y() + height + 1 >= -64 + 384) {
                return;
            }
            for (int y = 0; y < height; ++y) {
                if (!this.replaceable.contains(view.get(p.up(y)))) {
                    return;
                }
            }
            if (BedrockBlocks.sameKind(view.get(ground), this.grass)) {
                view.set(ground, this.dirt);
            }
            for (int y = 0; y < height; ++y) {
                view.set(p.up(y), this.log);
            }
            for (int y = this.conifer ? Math.max(2, height / 3) : height - 3; y <= height; ++y) {
                final int radius = this.conifer ? Math.min(3, (height - y + 1) / 2) : y >= height - 1 ? 1 : 2;
                for (int dx = -radius; dx <= radius; ++dx) {
                    for (int dz = -radius; dz <= radius; ++dz) {
                        final boolean corner = Math.abs(dx) == radius && Math.abs(dz) == radius;
                        if (corner && (y == height || random.nextBoolean())) {
                            continue;
                        }
                        final Vec3i q = p.offset(dx, y, dz);
                        if (this.replaceable.contains(view.get(q))) {
                            view.set(q, this.leaves);
                        }
                    }
                }
            }
        }
    }

    // ---------- Flower ----------
    public static final class Flower implements Feature {
        final int block;

        public Flower(final String name) {
            this.block = BedrockBlocks.id(name);
        }

        @Override
        public void place(final View view, final Vec3i p, final BedrockMersenneTwister random) {
            if (view.air(p) && BedrockRegionView.canSurvive(view, this.block, p)) {
                view.set(p, this.block);
            }
        }
    }

    // ---------- SedimentDisk ----------
    public static final class SedimentDisk implements Feature {
        final int block;
        final int maxRadius;
        final int depth;
        final boolean keepsGrass;

        public SedimentDisk(final String name, final int largest, final int blocksDeep) {
            this.block = BedrockBlocks.id(name);
            this.maxRadius = largest;
            this.depth = blocksDeep;
            this.keepsGrass = name.equals("clay");
        }

        @Override
        public void place(final View view, final Vec3i p, final BedrockMersenneTwister random) {
            final BlockKinds grass = new BlockKinds("grass_block");
            if (!view.water(p)) {
                return;
            }
            final int radius = 2 + random.nextInt(this.maxRadius - 2);
            for (int dx = -radius; dx <= radius; ++dx) {
                for (int dz = -radius; dz <= radius; ++dz) {
                    if (dx * dx + dz * dz > radius * radius) {
                        continue;
                    }
                    for (int dy = -this.depth; dy <= this.depth; ++dy) {
                        final Vec3i q = p.offset(dx, dy, dz);
                        final int old = view.get(q);
                        if (BedrockBlocks.isTag(old, BedrockBlockTags.TAG_DIRT) || (!this.keepsGrass && grass.contains(old))) {
                            view.set(q, this.block);
                        }
                    }
                }
            }
        }
    }

    // ---------- PlantPatch ----------
    public static final class PlantPatch implements Feature {
        public static final int SOIL_ANY = 0;
        public static final int SOIL_DRY = 1;
        public static final int SOIL_FERTILE = 2;
        final int block;
        final int attempts;
        final int soil;

        public PlantPatch(final int plant, final int tries, final int ground) {
            this.block = plant;
            this.attempts = tries;
            this.soil = ground;
        }

        @Override
        public void place(final View view, final Vec3i p, final BedrockMersenneTwister random) {
            for (int n = 0; n < this.attempts; ++n) {
                final Vec3i q = attempt(n, p, random);
                if (!View.contains(q) || !view.air(q) || (this.soil == SOIL_DRY && !dry(view, q.down(1))) || (this.soil == SOIL_FERTILE && !fertile(view, q.down(1))) || !BedrockRegionView.canSurvive(view, this.block, q)) {
                    continue;
                }
                view.set(q, this.block);
            }
        }
    }

    private static Vec3i attempt(final int n, final Vec3i p, final BedrockMersenneTwister random) {
        if (n == 0) {
            return p;
        }
        final int dx = BedrockRegionView.spread(random, 8);
        final int dz = BedrockRegionView.spread(random, 8);
        final int dy = BedrockRegionView.spread(random, 4);
        return p.offset(dx, dy, dz);
    }

    private static boolean fertile(final View view, final Vec3i ground) {
        final BlockKinds grass = new BlockKinds("grass_block");
        final int block = view.get(ground);
        return BedrockBlocks.isTag(block, BedrockBlockTags.TAG_DIRT) || BedrockBlocks.isTag(block, BedrockBlockTags.TAG_MUD) || grass.contains(block);
    }

    private static boolean dry(final View view, final Vec3i ground) {
        final int block = view.get(ground);
        return BedrockBlocks.isTag(block, BedrockBlockTags.TAG_SAND) || BedrockBlocks.isTag(block, BedrockBlockTags.TAG_DIRT) || BedrockBlocks.nameOf(BedrockBlocks.runtime(block)).contains("terracotta");
    }

    // ---------- StackedPlant ----------
    public static final class StackedPlant implements Feature {
        final int block;
        final int attempts;
        final int minHeight;
        final int heightRange;
        final boolean needsSoil;

        public StackedPlant(final String name, final int tries, final int shortest, final int range, final boolean fertile) {
            this.block = BedrockBlocks.id(name);
            this.attempts = tries;
            this.minHeight = shortest;
            this.heightRange = range;
            this.needsSoil = fertile;
        }

        @Override
        public void place(final View view, final Vec3i p, final BedrockMersenneTwister random) {
            for (int n = 0; n < this.attempts; ++n) {
                final Vec3i q = attempt(n, p, random);
                if (!View.contains(q) || !view.air(q) || (this.needsSoil && !fertile(view, q.down(1)))) {
                    continue;
                }
                final int height = this.minHeight + random.nextInt(this.heightRange);
                for (int y = 0; y < height; ++y) {
                    final Vec3i at = q.up(y);
                    if (!View.contains(at) || !view.air(at) || !BedrockRegionView.canSurvive(view, this.block, at)) {
                        break;
                    }
                    view.set(at, this.block);
                }
            }
        }
    }

    // ---------- Kelp ----------
    public static final class Kelp implements Feature {
        final int[] byAge = new int[26];

        public Kelp() {
            final int kelp = BedrockBlocks.id("kelp");
            for (int age = 0; age < 26; ++age) {
                this.byAge[age] = BedrockBlocks.flooded(BedrockBlocks.with(kelp, "kelp_age", String.valueOf(age)));
            }
        }

        @Override
        public void place(final View view, final Vec3i p, final BedrockMersenneTwister random) {
            final Vec3i q = new Vec3i(p.x(), view.surface(p.x(), p.z()), p.z());
            if (!view.water(q) || !BedrockRegionView.canSurvive(view, this.byAge[0], q)) {
                return;
            }
            int depth = 0;
            while (view.water(q.up(depth))) {
                ++depth;
            }
            if (depth < 4) {
                return;
            }
            final int length = Math.min(depth - 1, 3 + random.nextInt(depth - 3));
            random.skip(4);
            for (int i = 0; i < length; ++i) {
                final int age = Math.max(0, Math.min(25, 25 - length + i));
                view.set(q.up(i), this.byAge[age]);
            }
        }
    }

    // ---------- Seagrass ----------
    public static final class Seagrass implements Feature {
        final int single;
        final int lower;
        final int upper;

        public Seagrass() {
            final int sg = BedrockBlocks.id("seagrass");
            this.single = BedrockBlocks.flooded(BedrockBlocks.with(sg, "sea_grass_type", "default"));
            this.lower = BedrockBlocks.flooded(BedrockBlocks.with(sg, "sea_grass_type", "double_bot"));
            this.upper = BedrockBlocks.flooded(BedrockBlocks.with(sg, "sea_grass_type", "double_top"));
        }

        @Override
        public void place(final View view, final Vec3i p, final BedrockMersenneTwister random) {
            final BlockKinds plants = new BlockKinds("kelp", "seagrass");
            final Vec3i q = new Vec3i(p.x(), view.surface(p.x(), p.z()), p.z());
            if (!view.water(q) || !BedrockRegionView.canSurvive(view, this.single, q)) {
                if (plants.contains(view.get(q))) {
                    random.skip(4);
                }
                return;
            }
            final boolean tall = random.nextFloat() < 0.3f && view.water(q.up(1));
            random.skip(4);
            view.set(q, tall ? this.lower : this.single);
            if (tall) {
                view.set(q.up(1), this.upper);
            }
        }
    }

    // ---------- SeaPickles ----------
    public static final class SeaPickles implements Feature {
        final int[] clusters = new int[4];

        public SeaPickles() {
            final int sp = BedrockBlocks.id("sea_pickle");
            for (int extra = 0; extra < 4; ++extra) {
                this.clusters[extra] = BedrockBlocks.flooded(BedrockBlocks.with(sp, "cluster_count", String.valueOf(extra)));
            }
        }

        @Override
        public void place(final View view, final Vec3i p, final BedrockMersenneTwister random) {
            final Vec3i q = new Vec3i(p.x(), view.surface(p.x(), p.z()), p.z());
            if (view.water(q) && BedrockRegionView.canSurvive(view, this.clusters[0], q)) {
                view.set(q, this.clusters[random.nextInt(4)]);
            }
        }
    }

    // ---------- HugeMushroom ----------
    public static final class HugeMushroom implements Feature {
        final int brownCap = BedrockBlocks.id("brown_mushroom_block");
        final int redCap = BedrockBlocks.id("red_mushroom_block");
        final int stem = BedrockBlocks.id("mushroom_stem");

        @Override
        public void place(final View view, final Vec3i p, final BedrockMersenneTwister random) {
            final int height = 4 + random.nextInt(3);
            final boolean red = random.nextBoolean();
            if (!view.solid(p.down(1))) {
                return;
            }
            for (int y = 0; y < height; ++y) {
                if (!view.air(p.up(y))) {
                    return;
                }
            }
            for (int y = 0; y < height; ++y) {
                view.set(p.up(y), this.stem);
            }
            final int radius = red ? 2 : 3;
            for (int dx = -radius; dx <= radius; ++dx) {
                for (int dz = -radius; dz <= radius; ++dz) {
                    final Vec3i q = p.offset(dx, height, dz);
                    if ((Math.abs(dx) != radius || Math.abs(dz) != radius) && view.air(q)) {
                        view.set(q, red ? this.redCap : this.brownCap);
                    }
                }
            }
        }
    }

    // ---------- LeafLitter ----------
    public static final class LeafLitter implements Feature {
        final int[][] blocks = new int[4][4];

        public LeafLitter() {
            final int litter = BedrockBlocks.id("leaf_litter");
            final String[] directions = {"south", "west", "north", "east"};
            for (int growth = 0; growth < 4; ++growth) {
                for (int d = 0; d < 4; ++d) {
                    this.blocks[growth][d] = BedrockBlocks.with(BedrockBlocks.with(litter, "growth", String.valueOf(growth)), "minecraft:cardinal_direction", directions[d]);
                }
            }
        }

        @Override
        public void place(final View view, final Vec3i p, final BedrockMersenneTwister random) {
            final BlockKinds soil = new BlockKinds("grass_block", "podzol");
            final int growth = random.nextInt(4);
            final int litter = this.blocks[growth][random.nextInt(4)];
            final int below = view.get(p.down(1));
            if ((view.air(p) || BedrockBlocks.sameKind(view.get(p), litter)) && (BedrockBlocks.isTag(below, BedrockBlockTags.TAG_DIRT) || soil.contains(below))) {
                view.set(p, litter);
            }
        }
    }

    // ---------- MossVegetation ----------
    public static final class MossVegetation implements Feature {
        final int moss = BedrockBlocks.id("moss_block");
        final int carpet = BedrockBlocks.id("moss_carpet");
        final int shortGrass = BedrockBlocks.id("short_grass");
        final int tallGrassLower = BedrockBlocks.idWith("tall_grass", "upper_block_bit", "false");
        final int tallGrassUpper = BedrockBlocks.idWith("tall_grass", "upper_block_bit", "true");
        final int azalea = BedrockBlocks.id("azalea");
        final int floweringAzalea = BedrockBlocks.id("flowering_azalea");

        @Override
        public void place(final View view, final Vec3i p, final BedrockMersenneTwister random) {
            if (!view.air(p) || !BedrockBlocks.sameKind(view.get(p.down(1)), this.moss)) {
                return;
            }
            final int n = random.nextInt(20);
            if (n < 8) {
                view.set(p, this.carpet);
            } else if (n < 15) {
                view.set(p, this.shortGrass);
            } else if (n >= 17) {
                view.set(p, n < 19 ? this.azalea : this.floweringAzalea);
            } else if (view.air(p.up(1))) {
                view.set(p, this.tallGrassLower);
                view.set(p.up(1), this.tallGrassUpper);
            }
        }
    }

    // ---------- PointedDripstone ----------
    public static final class PointedDripstone implements Feature {
        final int rock = BedrockBlocks.id("dripstone_block");
        final BlockKinds host = new BlockKinds("stone", "deepslate", "tuff");
        final int[][] spikes = new int[2][3];

        public PointedDripstone() {
            final String[] thickness = {"tip", "frustum", "base"};
            for (int hanging = 0; hanging < 2; ++hanging) {
                for (int part = 0; part < 3; ++part) {
                    this.spikes[hanging][part] = BedrockBlocks.with(BedrockBlocks.with(BedrockBlocks.id("pointed_dripstone"), "hanging", String.valueOf(hanging == 1)), "dripstone_thickness", thickness[part]);
                }
            }
        }

        @Override
        public void place(final View view, final Vec3i p, final BedrockMersenneTwister random) {
            final boolean floor = view.solid(p.down(1));
            final boolean ceiling = view.solid(p.up(1));
            if (!floor && !ceiling) {
                return;
            }
            final int wanted = 1 + random.nextInt(3);
            final int up = floor && (!ceiling || random.nextBoolean()) ? 1 : -1;
            int length = 0;
            while (length < wanted) {
                final Vec3i q = p.up(up * length);
                if (!(View.contains(q) && (view.air(q) || view.water(q)))) {
                    break;
                }
                ++length;
            }
            if (length == 0) {
                return;
            }
            if (this.host.contains(view.get(p.down(up)))) {
                view.set(p.down(up), this.rock);
            }
            for (int i = 0; i < length; ++i) {
                view.set(p.up(up * i), this.spikes[up < 0 ? 1 : 0][length - 1 - i]);
            }
        }
    }
}
