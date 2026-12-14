package net.ModMetadata;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import net.minecraft.WorldVersion;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.pack.PackFormat;
import net.minecraft.world.level.storage.DataVersion;
import org.jspecify.annotations.Nullable;

/**
 * 版本字段由代码定义。构建时间从交付 JAR 读取，不作为编译输入。
 *
 * @author MCRe Ultimate Scaler
 * @since 2026-08-03
 */
public final class ModMetadata {

    // ==================== 原版 version.json 字段（硬编码） ====================
    private static final String ID = "26.2";
    private static final String NAME = "26.2 [FloatRefactor256/Permanent]";
    private static final int WORLD_VERSION = 4903;
    private static final String SERIES_ID = "main";
    public static final int PROTOCOL_VERSION = 776; // ← 改为 public
    private static final int RESOURCE_MAJOR = 88;
    private static final int RESOURCE_MINOR = 0;
    private static final int DATA_MAJOR = 107;
    private static final int DATA_MINOR = 1;
    private static final @Nullable Date BUILD_TIME = loadBuildTime();
    private static final boolean STABLE = true;

    // ==================== MCRe Mod 扩展字段（硬编码） ====================
    private static final String MOD_ID = "MCRe_NoiseFarlandsJava";
    private static final String MOD_VERSION = "256bit";
    private static final String DISPLAY_NAME = "MCRe NoiseFarlandsJava";
    private static final List<String> AUTHORS = List.of("MFSCelebrate_", "More.....");
    private static final String DESCRIPTION = "A Farlands Mod, designed to fully overcome the limitations of 32-bit and 64-bit integers.";
    private static final Map<String, String> DEPENDENCIES = Map.of("minecraft", "26.2");
    private static final boolean IS_64BIT_READY = false;

    public static @Nullable Date getBuildTime() {
        return BUILD_TIME == null ? null : new Date(BUILD_TIME.getTime());
    }

    private static @Nullable Date loadBuildTime() {
        try (InputStream input = ModMetadata.class.getResourceAsStream("/META-INF/mcre/build-info.properties")) {
            if (input == null) {
                return null;
            }

            Properties metadata = new Properties();
            metadata.load(input);
            String buildTime = metadata.getProperty("buildTime");
            return buildTime == null ? null : Date.from(Instant.parse(buildTime));
        } catch (IOException | DateTimeParseException | IllegalArgumentException exception) {
            LogUtils.getLogger().warn("无法读取 MCRe 的构建时间", exception);
            return null;
        }
    }
    
    // ==================== 对外暴露的 WorldVersion 单例 ====================
    public static final WorldVersion VERSION = new WorldVersion() {
        @Override
        public DataVersion dataVersion() {
            return new DataVersion(WORLD_VERSION, SERIES_ID); // 这里还是用 int 常量
        }

        // ... 其他方法保持不变

        @Override
        public String id() {
            return ID;
        }

        @Override
        public String name() {
            return NAME;
        }

        @Override
        public int protocolVersion() {
            return PROTOCOL_VERSION;
        }

        @Override
        public PackFormat packVersion(PackType packType) {
            return switch (packType) {
                case CLIENT_RESOURCES -> PackFormat.of(RESOURCE_MAJOR, RESOURCE_MINOR);
                case SERVER_DATA -> PackFormat.of(DATA_MAJOR, DATA_MINOR);
            };
        }

        @Override
        public @Nullable Date buildTime() {
            return getBuildTime();
        }

        @Override
        public boolean stable() {
            return STABLE;
        }

        @Override
        public String toString() {
            return String.format("MCRe_WorldVersion{id='%s', name='%s', modId='%s', 64bit=%s}",
                    id(), name(), MOD_ID, IS_64BIT_READY);
        }
    };

    // ==================== 可选：获取 Mod 元数据（非 WorldVersion 部分） ====================
    public static String getModId() {
        return MOD_ID;
    }

    public static String getModVersion() {
        return MOD_VERSION;
    }

    public static String getDisplayName() {
        return DISPLAY_NAME;
    }

    public static List<String> getAuthors() {
        return AUTHORS;
    }

    public static String getDescription() {
        return DESCRIPTION;
    }

    public static Map<String, String> getDependencies() {
        return DEPENDENCIES;
    }

    public static boolean is64BitReady() {
        return IS_64BIT_READY;
    }

    // 私有构造，防止实例化
    private ModMetadata() {}
}
