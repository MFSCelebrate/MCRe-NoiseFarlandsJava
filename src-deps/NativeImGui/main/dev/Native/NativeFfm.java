package dev.Native;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 🔧 MCRe：FFM（java.lang.foreign，JDK 22+ 正式，我们是 Java 25）最小加载层。
 *
 * <p>不用 JNI：{@link SymbolLookup#libraryLookup(Path, Arena)} 按路径加载 .so/.dll/.dylib，
 * {@link Linker#downcallHandle} 按 C 符号名直接调用。要求 JVM 带
 * {@code --enable-native-access=ALL-UNNAMED}（版本元数据 26.2-Permanent*.json 已带）。
 *
 * <p>生命周期：加载库用的 Arena 是静态的 {@link #LIBRARY_ARENA}（进程级，永不 close）——
 * 用 confined arena 提前关闭会把库卸载掉。
 */
public final class NativeFfm {
    /** 进程级 Arena（所有已加载库共用；不 close，库活到进程结束）。 */
    private static final Arena LIBRARY_ARENA = Arena.ofShared();
    private static final Map<String, SymbolLookup> LOADED = new ConcurrentHashMap<>();

    private NativeFfm() {
    }

    public static Linker linker() {
        return Linker.nativeLinker();
    }

    /** 加载动态库（按绝对路径；重复调用返回同一个 lookup）。 */
    public static SymbolLookup loadLibrary(final Path libPath) {
        final Path abs = libPath.toAbsolutePath();
        return LOADED.computeIfAbsent(abs.toString(), k -> {
            try {
                return SymbolLookup.libraryLookup(abs, LIBRARY_ARENA);
            } catch (final IllegalArgumentException e) {
                throw new IllegalStateException("FFM libraryLookup failed: " + abs, e);
            }
        });
    }

    /** 查符号并建 downcall 句柄；找不到符号抛 IllegalArgumentException。 */
    public static MethodHandle downcall(final SymbolLookup lookup, final String symbol, final FunctionDescriptor descriptor) {
        final MemorySegment address = lookup.find(symbol)
                .orElseThrow(() -> new IllegalArgumentException("FFM symbol not found: " + symbol));
        return Linker.nativeLinker().downcallHandle(address, descriptor);
    }

    /** 默认查找（libc / libSystem 等已加载符号）。 */
    public static SymbolLookup defaultLookup() {
        return Linker.nativeLinker().defaultLookup();
    }

    /**
     * FFM 自检（不依赖任何自研 native）：libc strlen("mcre-ffm-probe") == 14。
     *
     * @return {@code null} 表示通过；否则返回错误描述（不抛异常）
     */
    public static String probe() {
        try {
            final Linker linker = Linker.nativeLinker();
            final SymbolLookup libc = linker.defaultLookup();
            final MethodHandle strlen = linker.downcallHandle(
                    libc.find("strlen").orElseThrow(() -> new IllegalStateException("strlen not found")),
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS));
            try (Arena arena = Arena.ofConfined()) {
                final MemorySegment s = arena.allocateFrom("mcre-ffm-probe");
                final long len = (long) strlen.invoke(s);
                if (len != 14L) {
                    return "strlen mismatch: " + len;
                }
            }
            return null;
        } catch (final Throwable t) {
            return t.getClass().getSimpleName() + ": " + t.getMessage();
        }
    }

    /** FFM 是否可用（probe 通过）。 */
    public static boolean available() {
        return probe() == null;
    }
}
