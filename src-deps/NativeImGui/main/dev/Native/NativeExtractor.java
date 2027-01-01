package dev.Native;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * 🔧 MCRe：Jar 内嵌 native 解压器——把 {@code /mcre/natives/<平台键>/<库文件>} 解压到
 * {@code <gameDir>/natives/<平台键>/}（Main.main 解析 --gameDir 后调用一次）。
 *
 * <p>为什么解压到游戏目录（而不是 jtracy 那样解压到 tmp 再删）：
 * <ul>
 *   <li>Windows 的 DLL 加载后删不掉；</li>
 *   <li>路径稳定，崩溃报告 / 排查时能直接看到是哪个库；</li>
 *   <li>解压一次后下次启动按文件大小跳过（无 Jar 资源时直接返回 null，不是错误）。</li>
 * </ul>
 *
 * <p>注意：Jar 内资源必须用 {@code getResourceAsStream} 读（不能当文件路径）。
 */
public final class NativeExtractor {
    /** Jar 内资源根（对应 src/resources/mcre/natives/...）。 */
    public static final String RESOURCE_ROOT = "/mcre/natives/";
    /** 游戏目录下的解压子目录名。 */
    public static final String TARGET_DIR = "natives";

    private NativeExtractor() {
    }

    /** 解压目标目录：<gameDir>/natives/<平台键>/。 */
    public static Path targetDirectory(final Path gameDir) {
        return gameDir.resolve(TARGET_DIR).resolve(NativePlatform.key());
    }

    /**
     * 解压单个 native 库。
     *
     * @return 目标文件路径；Jar 内没有该平台的资源时返回 {@code null}（正常：没编 native 也能跑）
     */
    public static Path extract(final Path gameDir, final String baseName) throws IOException {
        final String platform = NativePlatform.key();
        final String fileName = NativePlatform.libraryFileName(baseName);
        final String resource = RESOURCE_ROOT + platform + "/" + fileName;
        try (InputStream in = NativeExtractor.class.getResourceAsStream(resource)) {
            if (in == null) {
                return null; // 该平台没有内嵌 native
            }
            final Path dir = targetDirectory(gameDir);
            Files.createDirectories(dir);
            final Path target = dir.resolve(fileName);
            // 先写临时文件（同目录，保证原子移动同分区）
            final Path temp = Files.createTempFile(dir, baseName + "-", ".tmp");
            try {
                try (OutputStream out = Files.newOutputStream(temp)) {
                    in.transferTo(out);
                }
                // 已存在且大小相同 → 跳过（Windows 上被占用也不会失败）
                if (Files.isRegularFile(target) && Files.size(target) == Files.size(temp)) {
                    Files.deleteIfExists(temp);
                    return target;
                }
                try {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (final AtomicMoveNotSupportedException e) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
                return target;
            } finally {
                Files.deleteIfExists(temp);
            }
        }
    }

    /** 批量解压（返回实际解压/命中的路径列表，缺失的跳过）。 */
    public static java.util.List<Path> extractAll(final Path gameDir, final String... baseNames) throws IOException {
        final java.util.List<Path> out = new java.util.ArrayList<>();
        for (final String baseName : baseNames) {
            final Path p = extract(gameDir, baseName);
            if (p != null) {
                out.add(p);
            }
        }
        return out;
    }
}
