package net.MinecraftTools.terrain.pipeline.bedrockgen.fill;

/**
 * 🔧 Perlite 逐位转译：bedrock/Fill.hpp 的 ProtoChunk（生成中的区块：稠密方块 id 底向上 +
 * 最高实心方块之上的高度）。
 *
 * <p>blocks 布局 = (y - minY) * 256 + (lz << 4 | lx)；tops 初始 = minY（int16 域语义）。
 */
public final class BedrockProtoChunk {
    public final int x;
    public final int z;
    public final int minY;
    public final int height;
    public final int[] blocks; // uint16 值域，int 承载
    public final int[] tops;   // 256 项

    public BedrockProtoChunk(final int x, final int z, final int minY, final int height) {
        this.x = x;
        this.z = z;
        this.minY = minY;
        this.height = height;
        this.blocks = new int[height * 256];
        this.tops = new int[256];
        java.util.Arrays.fill(this.tops, minY);
    }

    public int get(final int lx, final int y, final int lz) {
        if (y < this.minY || y >= this.minY + this.height) {
            return 0;
        }
        return this.blocks[(y - this.minY) * 256 + ((lz << 4) | lx)];
    }

    public void set(final int lx, final int y, final int lz, final int b) {
        if (y < this.minY || y >= this.minY + this.height) {
            return;
        }
        this.blocks[(y - this.minY) * 256 + ((lz << 4) | lx)] = b;
    }

    /** 🔧 宽化：chunkX * 16 在 2^27 区块处 int 溢出（2^31）→ long 返回。 */
    public long minX() {
        return (long) this.x * 16L;
    }

    public long minZ() {
        return (long) this.z * 16L;
    }
}
