package dev.Native;

import java.util.Locale;

/**
 * 🔧 MCRe：运行平台判定（os.name / os.arch）——决定 Jar 内嵌 native 的资源子目录与动态库文件名。
 *
 * <p>目录键 = {@code <os>-<arch>}：{@code linux-aarch64}（Android 启动器 / 手机）、{@code linux-x64}、
 * {@code windows-x64}、{@code macos-aarch64}、{@code macos-x64}。
 * <p>Jar 内资源布局：{@code src/resources/mcre/natives/<平台键>/<库文件名>}（打包进 modified.jar）。
 */
public final class NativePlatform {
    public static final String OS_LINUX = "linux";
    public static final String OS_WINDOWS = "windows";
    public static final String OS_MACOS = "macos";
    public static final String OS_ANDROID = "android";

    private NativePlatform() {
    }

    /** 归一化 OS 名：android / linux / windows / macos。 */
    public static String osName() {
        final String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        final String version = System.getProperty("os.version", "").toLowerCase(Locale.ROOT);
        // 🔧 Android（Zalith Launcher 等）：os.name=Linux 但 os.version=Android-14 → 要用 bionic 构建的 .so（不是 glibc）
        if (version.contains("android") || os.contains("android")) {
            return OS_ANDROID;
        }
        if (os.contains("win")) {
            return OS_WINDOWS;
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return OS_MACOS;
        }
        return OS_LINUX;
    }

    /** 归一化架构名：aarch64 / x64 / x86（其余原样）。 */
    public static String archName() {
        final String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        return switch (arch) {
            case "aarch64", "arm64" -> "aarch64";
            case "amd64", "x86_64", "x64" -> "x64";
            case "x86", "i386", "i686" -> "x86";
            default -> arch;
        };
    }

    /** 平台键（资源子目录名）：linux-aarch64 / windows-x64 / macos-aarch64 ... */
    public static String key() {
        return osName() + "-" + archName();
    }

    /** 动态库文件名：lib<name>.so / <name>.dll / lib<name>.dylib。 */
    public static String libraryFileName(final String baseName) {
        final String os = osName();
        if (OS_WINDOWS.equals(os)) {
            return baseName + ".dll";
        }
        if (OS_MACOS.equals(os)) {
            return "lib" + baseName + ".dylib";
        }
        return "lib" + baseName + ".so";
    }
}
