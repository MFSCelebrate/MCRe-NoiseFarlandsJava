package net.MinecraftTools.terrain.pipeline.bedrockgen.nether;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockMersenneTwister;

/**
 * 🔧 Perlite 逐位转译：levelgen/nether/HugeFungus（基岩版巨型菌：树干 + 菌盖 + 垂泪/缠怨藤）。
 *
 * <p>逐位照抄 Perlite 的 GrowHugeFungus：height = 4+NextInt(10)（1/12 概率 ×2）；向下找 nylium
 * （遇岩浆返回）；thick 概率 0.06；capHeight = min(NextInt(1+height/3)+5, height)；逐层 capRadius
 * （每层消耗一次 NextInt(3)，capHeight≥9 且底部 4 层半径 3，thick +1）；内层 0.1 shroomlight /
 * 0.2 hat + vines(10)；外层 0.98（角 0.7）hat + vines(12/14) / 0.02 shroomlight；底部 3 层只填边。
 */
public final class NetherHugeFungus {
    private NetherHugeFungus() {
    }

    public static void growHugeFungus(final NetherView.View v, final BedrockMersenneTwister r, final long x,
                                      int y, final long z, final boolean warped) {
        final NetherView.FeatureBlocks id = v.blocks;
        final int nylium = warped ? id.warpedNylium : id.crimsonNylium;
        int height = 4 + r.nextInt(10);
        if (r.nextInt(12) == 0) {
            height *= 2;
        }
        if (y + height + 1 >= 127) {
            return;
        }
        while (y > 0) {
            final int below = v.get(x, y - 1, z);
            final int here = v.get(x, y, z);
            if (below == id.lava || here == id.lava) {
                return;
            }
            if (below == nylium && v.air(x, y, z)) {
                break;
            }
            --y;
        }
        if (y <= 0) {
            return;
        }
        final boolean thick = r.nextFloat() < 0.06f;
        final int stem = warped ? id.warpedStem : id.crimsonStem;
        final int hat = warped ? id.warpedWart : id.wartBlock;
        final int radius = thick ? 1 : 0;
        for (int dx = -radius; dx <= radius; ++dx) {
            for (int dz = -radius; dz <= radius; ++dz) {
                final boolean corner = thick && Math.abs(dx) == radius && Math.abs(dz) == radius;
                for (int h = 0; h < height; ++h) {
                    if (replaceable(v, id, x + dx, y + h, z + dz) && (!corner || r.nextFloat() < 0.1f)) {
                        v.set(x + dx, y + h, z + dz, stem);
                    }
                }
            }
        }
        // The height of the cap decides how wide its lower layers are.
        final int capHeight = Math.min(r.nextInt(1 + height / 3) + 5, height);
        final int capTop = y + height;
        final int capBottom = capTop - capHeight;
        for (int py = capBottom; py <= capTop; ++py) {
            int capRadius = py < capTop - r.nextInt(3) ? 2 : 1;
            if (capHeight >= 9 && py < capBottom + 4) {
                capRadius = 3;
            }
            if (thick) {
                ++capRadius;
            }
            for (int dx = -capRadius; dx <= capRadius; ++dx) {
                for (int dz = -capRadius; dz <= capRadius; ++dz) {
                    final long px = x + dx;
                    final long pz = z + dz;
                    if (!replaceable(v, id, px, py, pz)) {
                        continue;
                    }
                    final boolean edgeX = Math.abs(dx) == capRadius;
                    final boolean edgeZ = Math.abs(dz) == capRadius;
                    final boolean inner = !edgeX && !edgeZ && py != capTop;
                    if (py < capBottom + 3) {
                        if (inner) {
                            continue;
                        }
                        if (v.get(px, py - 1, pz) == hat) {
                            v.set(px, py, pz, hat);
                        } else if (r.nextFloat() < 0.15f) {
                            v.set(px, py, pz, hat);
                            vines(v, id, r, px, py, pz, 11, warped);
                        }
                        continue;
                    }
                    if (inner) {
                        if (r.nextFloat() < 0.1f) {
                            v.set(px, py, pz, id.shroomlight);
                        } else if (r.nextFloat() < 0.2f) {
                            v.set(px, py, pz, hat);
                            vines(v, id, r, px, py, pz, 10, warped);
                        }
                    } else {
                        final boolean corner = edgeX && edgeZ;
                        if (r.nextFloat() < (corner ? 0.7f : 0.98f)) {
                            v.set(px, py, pz, hat);
                            vines(v, id, r, px, py, pz, corner ? 12 : 14, warped);
                        } else if (r.nextFloat() < 0.02f) {
                            v.set(px, py, pz, id.shroomlight);
                        }
                    }
                }
            }
        }
    }

    private static boolean replaceable(final NetherView.View v, final NetherView.FeatureBlocks id, final long px,
                                       final int py, final long pz) {
        final int block = v.get(px, py, pz);
        return block == 0 || block == id.crimsonRoots || block == id.warpedRoots || block == id.sprouts
                || block == id.crimsonFungus || block == id.warpedFungus;
    }

    private static void vines(final NetherView.View v, final NetherView.FeatureBlocks id,
                              final BedrockMersenneTwister r, final long px, final int py, final long pz,
                              final int chance, final boolean warped) {
        if (warped || r.nextInt(chance) != 0 || !v.air(px, py - 1, pz)) {
            return;
        }
        int len = r.nextInt(5);
        if (r.nextInt(6) == 0) {
            len *= 2;
        }
        if (r.nextInt(5) == 0) {
            len = 1;
        }
        for (int i = 0; i < len && v.air(px, py - 1 - i, pz); ++i) {
            v.set(px, py - 1 - i, pz, id.weepingVines);
        }
    }
}
