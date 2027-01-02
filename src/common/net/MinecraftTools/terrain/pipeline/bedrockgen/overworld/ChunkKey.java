package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld;

/**
 * 🔧 chunk 坐标精确键（record：equals/hashCode 自动）。
 *
 * <p>原 key 编码 `(x << 32) ^ (z & 0xFFFFFFFFL)` 在 chunk 坐标超 2^31（方块 2^35+）时
 * x 高位丢失 → 碰撞。record 对任意 long x/z 精确无碰撞。
 */
public record ChunkKey(long x, long z) {
}
