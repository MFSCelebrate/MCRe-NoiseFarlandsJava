package dev.Native;

import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

/**
 * 🔧 MCRe：GL 函数地址解析的 FFM upcall stub——把 LWJGL 的 FunctionProvider 暴露给 native
 * （imgui_impl_opengl3 的 gl3w loader 用 imgl3wInit2(proc) 填函数表）。
 *
 * <p>为什么不用 imgui 自带的 loader：它 dlopen("libGL.so.1" / "opengl32.dll")，而改版（Android /
 * MobileGL / Zalith 启动器）的 GL 由 LWJGL 加载（-Dorg.lwjgl.opengl.libname=...libSimpleFPEWrapper.so），
 * 系统库里没有同一份函数表。用 LWJGL 的 FunctionProvider 拿到的地址才和游戏 GL 上下文一致。
 */
public final class ImGuiGlProc {
    private static final Arena ARENA = Arena.ofAuto();
    private static MemorySegment stub;

    private ImGuiGlProc() {
    }

    /** 取得 C 签名 {@code void* (*)(const char*)} 的回调函数指针（惰性创建，进程级存活）。 */
    public static synchronized MemorySegment stub() {
        if (stub != null) {
            return stub;
        }
        try {
            final MethodHandle target = MethodHandles.lookup().findStatic(
                    ImGuiGlProc.class, "resolve",
                    MethodType.methodType(long.class, MemorySegment.class));
            stub = Linker.nativeLinker().upcallStub(
                    target,
                    FunctionDescriptor.of(ValueLayout.JAVA_LONG, ValueLayout.ADDRESS),
                    ARENA);
            return stub;
        } catch (final Throwable t) {
            throw new IllegalStateException("ImGuiGlProc upcall stub failed", t);
        }
    }

    /** native 回调：C 字符串函数名 → LWJGL FunctionProvider 解析地址（找不到返回 0）。 */
    private static long resolve(final MemorySegment nameSeg) {
        try {
            if (nameSeg.address() == 0L) {
                return 0L;
            }
            final String name = nameSeg.getString(0);
            final org.lwjgl.system.FunctionProvider provider = org.lwjgl.opengl.GL.getFunctionProvider();
            if (provider == null) {
                return 0L;
            }
            return provider.getFunctionAddress(name);
        } catch (final Throwable t) {
            return 0L;
        }
    }
}
