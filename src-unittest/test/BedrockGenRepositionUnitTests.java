package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.BedrockReposition;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.noise.BedrockLegacyBlendedNoise;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.random.BedrockXoroshiro;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface.BedrockPerlinSimplex;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.surface.BedrockSurfacePass;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockTerrain;

/**
 * 🔧 MCRe：WorldReposition 偏移缩放桥（BedrockReposition）单元测试——验证 bedrockgen 各采样入口
 * 过变换后与「世界坐标平移/缩放后的恒等采样」逐位一致，以及 Y 梯度开关 / 海平面 inverseY 语义。
 *
 * <p>注意：BedrockReposition 是静态状态——每个测试结束必须 reset()，否则会污染同 JVM 的位型参考值测试。
 */
public class BedrockGenRepositionUnitTests {

    private static final BedrockXoroshiro.BedrockPositionalFactory FACTORY = new BedrockXoroshiro.BedrockPositionalFactory(1, 2);

    private static float[] depthRegion(final BedrockSurfacePass pass, final long cx, final long cz) throws Exception {
        final Field f = BedrockSurfacePass.class.getDeclaredField("depth");
        f.setAccessible(true);
        return ((BedrockPerlinSimplex) f.get(pass)).region(cx, cz);
    }

    private static void assertColumnEquals(final String tag, final BedrockTerrain.ClimateColumn a, final BedrockTerrain.ClimateColumn b) {
        assertEquals(a.temperature, b.temperature, tag + ".temperature");
        assertEquals(a.humidity, b.humidity, tag + ".humidity");
        assertEquals(a.continents, b.continents, tag + ".continents");
        assertEquals(a.erosion, b.erosion, tag + ".erosion");
        assertEquals(a.weirdness, b.weirdness, tag + ".weirdness");
        assertEquals(a.offset, b.offset, tag + ".offset");
    }

    /** shift（x+1600 / z+3200 = 100 / 200 chunk）：世界原点采样的结果 == 恒等时采样 (1600, 3200)。 */
    @Test
    public void shiftMatchesIdentity() throws Exception {
        final BedrockTerrain terrain = new BedrockTerrain(FACTORY);
        final BedrockTerrain.ClimateColumn baseCol = terrain.column(1600, 3200);
        final float[] baseEo = terrain.erosionAndOffsetBlock(1600, 3200);
        final float[] baseEoQuart = terrain.erosionAndOffset(800, 1600);
        final int basePrelim = terrain.preliminarySurface(400, 800);
        final BedrockLegacyBlendedNoise.TerrainBuffers b0 = new BedrockLegacyBlendedNoise.TerrainBuffers();
        final float[] out0 = new float[terrain.densityCornerCount()];
        terrain.densityCorners(100, 200, b0, out0);
        final BedrockSurfacePass pass = new BedrockSurfacePass(1L, new BedrockXoroshiro(1L).forkPositional());
        final float[] depthBase = depthRegion(pass, 100, 200);
        try {
            BedrockReposition.set(c -> c + 1600, null, c -> c + 3200, c -> c + 1600, c -> c + 3200, false, null);
            assertColumnEquals("shift", terrain.column(0, 0), baseCol);
            final float[] eo = terrain.erosionAndOffsetBlock(0, 0);
            assertEquals(baseEo[0], eo[0], "shift.erosion");
            assertEquals(baseEo[1], eo[1], "shift.offset");
            // quart 400,800 对应方块 (1600,3200) → 平移后 (3200,6400) → quart (800,1600)
            assertEquals(baseEoQuart[1], terrain.erosionAndOffset(400, 800)[1], "shift.erosionAndOffset(quart)");
            assertEquals(basePrelim, terrain.preliminarySurface(0, 0), "shift.preliminarySurface");
            final BedrockLegacyBlendedNoise.TerrainBuffers b1 = new BedrockLegacyBlendedNoise.TerrainBuffers();
            final float[] out1 = new float[terrain.densityCornerCount()];
            terrain.densityCorners(0, 0, b1, out1);
            assertTrue(Arrays.equals(out0, out1), "shift.densityCorners");
            assertTrue(Arrays.equals(depthBase, depthRegion(pass, 0, 0)), "shift.surfaceDepthRegion");
        } finally {
            BedrockReposition.reset();
        }
    }

    /** scale（x * 2）：column(4, 0) 的 quart = 2 == 恒等 column(8, 0)。 */
    @Test
    public void scaleMatchesIdentity() {
        final BedrockTerrain terrain = new BedrockTerrain(FACTORY);
        final BedrockTerrain.ClimateColumn c8 = terrain.column(8, 0);
        try {
            BedrockReposition.set(c -> c * 2.0, null, null, null, null, false, null);
            assertColumnEquals("scale", terrain.column(4, 0), c8);
        } finally {
            BedrockReposition.reset();
        }
    }

    /** Y 梯度：enabledYClampedGradientOffset 关闭 → depth 通道不变；开启 → 用 reposition(Y)。 */
    @Test
    public void yGradientGating() {
        final BedrockTerrain terrain = new BedrockTerrain(FACTORY);
        final BedrockTerrain.ClimateColumn col = terrain.column(0, 0);
        final long[] p64 = col.point(64);
        final long[] p128 = col.point(128);
        try {
            BedrockReposition.set(null, c -> c + 64.0, null, null, null, false, null);
            assertTrue(Arrays.equals(p64, terrain.column(0, 0).point(64)), "yGradient off: point(64) unchanged");
            BedrockReposition.set(null, c -> c + 64.0, null, null, null, true, null);
            assertTrue(Arrays.equals(p128, terrain.column(0, 0).point(64)), "yGradient on: point(64) == identity point(128)");
            assertEquals(64.0f, BedrockReposition.gradientY(0), "gradientY(0)");
        } finally {
            BedrockReposition.reset();
        }
    }

    /** 海平面 inverseY：y * 2 → inverseY(63) = 31；恒等 → 63。 */
    @Test
    public void seaLevelInverseY() {
        final BedrockTerrain terrain = new BedrockTerrain(FACTORY);
        try {
            BedrockReposition.set(null, c -> c * 2.0, null, null, null, true, y -> (int) (y / 2));
            assertEquals(31, terrain.seaLevel(), "seaLevel inverseY(63)");
            BedrockReposition.reset();
            assertEquals(63, terrain.seaLevel(), "seaLevel identity");
        } finally {
            BedrockReposition.reset();
        }
    }

    /** reset 后与初始恒等完全一致（逐位）。 */
    @Test
    public void resetRestoresIdentity() {
        final BedrockTerrain terrain = new BedrockTerrain(FACTORY);
        final BedrockLegacyBlendedNoise.TerrainBuffers b0 = new BedrockLegacyBlendedNoise.TerrainBuffers();
        final float[] out0 = new float[terrain.densityCornerCount()];
        terrain.densityCorners(100, 200, b0, out0);
        try {
            BedrockReposition.set(c -> c + 1600, c -> c + 64.0, c -> c + 3200, c -> c + 1600, c -> c + 3200, true, y -> y);
            BedrockReposition.reset();
            final BedrockLegacyBlendedNoise.TerrainBuffers b1 = new BedrockLegacyBlendedNoise.TerrainBuffers();
            final float[] out1 = new float[terrain.densityCornerCount()];
            terrain.densityCorners(100, 200, b1, out1);
            assertTrue(Arrays.equals(out0, out1), "reset identity densityCorners");
            assertTrue(!BedrockReposition.hasMainTransform() && !BedrockReposition.hasSurfaceTransform(), "reset clears flags");
        } finally {
            BedrockReposition.reset();
        }
    }
}
