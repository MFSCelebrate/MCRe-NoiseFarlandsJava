package net.MinecraftTools.terrain.pipeline.w14inf.overworld;

import java.nio.charset.StandardCharsets;

/**
 * 🔧 20w14inf 管线：维度哈希（原版 DimHash 逐字移植）。
 * <p>书页文字/世界种子的 SHA-256 → int → 按位与 0x7FFFFFFF（值域 [0, 2^31)）。
 * 盐值 ":why_so_salty#LazyCrypto" 是原版硬编码（Mojang 彩蛋）。
 */
public final class DimHash20w14inf {

    private DimHash20w14inf() {
    }

    public static int getHash(final String string) {
        return com.google.common.hash.Hashing.sha256()
            .hashString(string + ":why_so_salty#LazyCrypto", StandardCharsets.UTF_8)
            .asInt() & 2147483647;
    }
}
