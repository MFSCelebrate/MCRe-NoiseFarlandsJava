package net.minecraft.core;

public final class QuartPos {
    public static final int BITS = 2;
    public static final int SIZE = 4;
    public static final int MASK = 3;
    private static final int SECTION_TO_QUARTS_BITS = 2;

    private QuartPos() {
    }

    public static int fromBlock(final int blockCoord) {
        return blockCoord >> 2;
    }

    /**
     * 🔧 256bit 坐标链：long 版四分位换算（超 int 范围不截断）。
     *
     * <p>int 版保留给 vanilla 语义路径；long 版供 NoiseChunk / Blender 等 256bit 链路使用。
     */
    public static long fromBlock(final long blockCoord) {
        return blockCoord >> 2;
    }

    public static int quartLocal(final int blockCoord) {
        return blockCoord & 3;
    }

    public static int toBlock(final int quart) {
        return quart << 2;
    }

    /** 🔧 256bit 坐标链：long 版四分位换算（超 int 范围不截断）。 */
    public static long toBlock(final long quart) {
        return quart << 2;
    }

    public static int fromSection(final int section) {
        return section << 2;
    }

    /** 🔧 256bit 坐标链：long 版节→四分位换算。 */
    public static long fromSection(final long section) {
        return section << 2;
    }

    public static int toSection(final int quart) {
        return quart >> 2;
    }

    /** 🔧 256bit 坐标链：long 版四分位→节换算。 */
    public static long toSection(final long quart) {
        return quart >> 2;
    }
}