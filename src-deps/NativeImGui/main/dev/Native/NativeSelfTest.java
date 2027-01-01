package dev.Native;

import java.nio.file.Path;
import java.util.List;

/**
 * 🔧 MCRe：native 引导自检（脱离游戏主流程的 main）。
 *
 * <p>用法：{@code java --enable-native-access=ALL-UNNAMED -cp ... dev.Native.NativeSelfTest <gameDir>}
 * 打印平台键 / 解压结果 / FFM 自检结果。
 */
public final class NativeSelfTest {
    private NativeSelfTest() {
    }

    public static void main(final String[] args) {
        final Path gameDir = Path.of(args.length > 0 ? args[0] : ".");
        System.out.println("platform=" + NativePlatform.key() + " target=" + NativeExtractor.targetDirectory(gameDir));
        try {
            final List<Path> extracted = NativeExtractor.extractAll(gameDir, NativeBootstrap.LIBRARIES);
            System.out.println("extracted=" + extracted);
        } catch (final Throwable t) {
            System.out.println("extract failed: " + t);
        }
        final String probe = NativeFfm.probe();
        System.out.println(probe == null ? "ffm=OK" : "ffm=FAIL " + probe);
    }
}
