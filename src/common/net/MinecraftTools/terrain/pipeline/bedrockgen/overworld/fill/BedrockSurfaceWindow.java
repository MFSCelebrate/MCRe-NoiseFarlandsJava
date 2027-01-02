package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill;

/**
 * 🔧 Perlite 逐位转译：bedrock/Fill.hpp 的 SurfaceWindow——chunk 周围 5 格范围的初步表面高度。
 *
 * <p>kReach=5、kSide=(2*5+1)*4=44；Tile=16（一个 chunk 的 4x4 四分格高度，x 先 z 后）；
 * heights 布局 = (quartX - originX) * kSide + (quartZ - originZ)。
 */
public final class BedrockSurfaceWindow {
    public static final int K_REACH = 5;
    public static final int K_SIDE = (2 * K_REACH + 1) * 4;

    private final long originX;
    private final long originZ;
    private final int[] heights = new int[K_SIDE * K_SIDE];

    /** TileAt 回调：按 chunk 坐标取 16 项 tile（缺块时调用方负责）。 */
    public interface TileAt {
        int[] tileAt(long chunkX, long chunkZ);
    }

    public BedrockSurfaceWindow(final long chunkX, final long chunkZ, final TileAt tileAt) {
        this.originX = (chunkX - K_REACH) * 4L;
        this.originZ = (chunkZ - K_REACH) * 4L;
        for (int tx = 0; tx <= 2 * K_REACH; ++tx) {
            for (int tz = 0; tz <= 2 * K_REACH; ++tz) {
                final int[] tile = tileAt.tileAt(chunkX - K_REACH + tx, chunkZ - K_REACH + tz);
                for (int x = 0; x < 4; ++x) {
                    System.arraycopy(tile, x * 4, this.heights, (tx * 4 + x) * K_SIDE + tz * 4, 4);
                }
            }
        }
    }

    public int at(final long quartX, final long quartZ) {
        return this.heights[(int) (quartX - this.originX) * K_SIDE + (int) (quartZ - this.originZ)];
    }
}
