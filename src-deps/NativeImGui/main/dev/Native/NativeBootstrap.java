package dev.Native;

import java.nio.file.Path;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 🔧 MCRe：启动期 native 引导——{@code Main.main} 解析完 {@code --gameDir} 后调用一次：
 * <ol>
 *   <li>把 Jar 内嵌的 native 库解压到 {@code <gameDir>/natives/<平台键>/}（缺失跳过，不报错）；</li>
 *   <li>FFM 可用性自检（{@link NativeFfm#probe()}）——失败只告警，绝不阻断启动。</li>
 * </ol>
 *
 * <p>内嵌库基名列表见 {@link #LIBRARIES}：编译产物放 {@code src/resources/mcre/natives/<平台键>/}，
 * 打包时自动进 modified.jar。
 */
public final class NativeBootstrap {
    private static final Logger LOGGER = LoggerFactory.getLogger("MCRe-Native");

    /** 计划内嵌的 native 库基名（例：mcre_imgui → libmcre_imgui.so / mcre_imgui.dll）。 */
    public static final String[] LIBRARIES = {"mcre_imgui"};

    private static volatile boolean ffmAvailable;
    private static volatile Path nativesDirectory;

    private NativeBootstrap() {
    }

    /** 启动引导（幂等；任何异常都吞掉只告警）。 */
    public static void bootstrap(final Path gameDir) {
        try {
            nativesDirectory = NativeExtractor.targetDirectory(gameDir);
            final List<Path> extracted = NativeExtractor.extractAll(gameDir, LIBRARIES);
            LOGGER.info("MCRe natives: platform={} extracted={}/{} dir={}",
                    NativePlatform.key(), extracted.size(), LIBRARIES.length, nativesDirectory);
        } catch (final Throwable t) {
            LOGGER.warn("MCRe native extract failed (non-fatal)", t);
        }
        final String probe = NativeFfm.probe();
        ffmAvailable = probe == null;
        if (probe == null) {
            LOGGER.info("MCRe FFM available (java.lang.foreign Linker OK)");
        } else {
            LOGGER.warn("MCRe FFM unavailable: {}", probe);
        }
    }

    /** FFM 是否可用（bootstrap 后有效）。 */
    public static boolean ffmAvailable() {
        return ffmAvailable;
    }

    /** 解压目标目录（bootstrap 后有效，可能为 null）。 */
    public static Path nativesDirectory() {
        return nativesDirectory;
    }
}
