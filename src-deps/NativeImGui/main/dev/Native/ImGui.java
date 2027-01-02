package dev.Native;

import java.io.IOException;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;

/**
 * 🔧 MCRe：Dear ImGui 的 Java FFM 绑定（dev.Native）。
 *
 * <p>底层是 {@code libmcre_imgui.so/.dll/.dylib}（C++ 薄封装 {@code mcre_imgui.h}，见
 * src-deps/NativeImGui/native/）：Jar 内嵌 → {@link NativeExtractor} 解压到 gameDir/natives/ →
 * {@link NativeFfm} 加载 → 按符号名 downcall。
 *
 * <p>用法：{@code ImGui.load(gameDir)} → {@code ImGui.create()} → 每帧
 * {@code setDisplaySize / newFrame / begin / ... / end / render}；OpenGL3 路径用
 * {@code opengl3Init(glsl)} + {@code opengl3Render()}（Vulkan 后端后续补）。
 *
 * <p>线程约束：ImGui 只能在渲染线程调用（同 GL/Vulkan 上下文线程）。
 */
public final class ImGui {
    /** 内嵌库基名（与 NativeBootstrap.LIBRARIES 对应）。 */
    public static final String LIB_NAME = "mcre_imgui";

    private static boolean loaded;
    private static MethodHandle create;
    private static MethodHandle destroy;
    private static MethodHandle isCreated;
    private static MethodHandle setDisplaySize;
    private static MethodHandle getDisplayWidth;
    private static MethodHandle getDisplayHeight;
    private static MethodHandle newFrame;
    private static MethodHandle render;
    private static MethodHandle frameCount;
    private static MethodHandle setMousePos;
    private static MethodHandle setMouseButton;
    private static MethodHandle addMouseWheel;
    private static MethodHandle setKey;
    private static MethodHandle addInputChar;
    private static MethodHandle wantCaptureMouse;
    private static MethodHandle wantCaptureKeyboard;
    private static MethodHandle begin;
    private static MethodHandle end;
    private static MethodHandle text;
    private static MethodHandle button;
    private static MethodHandle sliderFloat;
    private static MethodHandle checkbox;
    private static MethodHandle separator;
    private static MethodHandle sameLine;
    private static MethodHandle demoWindow;
    private static MethodHandle drawListCount;
    private static MethodHandle drawVertexCount;
    private static MethodHandle drawIndexCount;
    private static MethodHandle opengl3Init;
    private static MethodHandle opengl3InitWithProc;
    private static MethodHandle opengl3Shutdown;
    private static MethodHandle opengl3Render;
    private static MethodHandle opengl3Ready;
    private static MethodHandle inputText;
    private static MethodHandle buttonEx;
    private static MethodHandle setNextItemWidth;
    private static MethodHandle setNextWindowSize;
    private static MethodHandle setNextWindowPos;
    private static MethodHandle beginChild;
    private static MethodHandle endChild;
    private static MethodHandle collapsingHeader;
    private static MethodHandle contentRegionAvailX;
    private static MethodHandle setFontScale;
    private static MethodHandle getWindowWidth;
    private static MethodHandle setWindowSize;
    private static MethodHandle setMcFontBitmap;
    private static MethodHandle useMcFont;
    private static MethodHandle addMcUnicodeGlyph;
    private static MethodHandle keyFromGlfw;
    private static MethodHandle vulkanInit;
    private static MethodHandle vulkanShutdown;
    private static MethodHandle vulkanReady;
    private static MethodHandle vulkanRender;

    private ImGui() {
    }

    /** 从 gameDir 解压并加载内嵌库（无该平台资源时返回 false）；失败回退 java.io.tmpdir。 */
    public static synchronized boolean load(final Path gameDir) {
        if (loaded) {
            return true;
        }
        if (tryLoad(gameDir)) {
            return true;
        }
        // 🔧 回退：Android 上 gameDir 在 /storage/emulated/0（FUSE，不可执行）→ dlopen 被拦；改解压到 java.io.tmpdir（应用 cache）
        final String tmp = System.getProperty("java.io.tmpdir");
        return tmp != null && tryLoad(Path.of(tmp));
    }

    private static boolean tryLoad(final Path baseDir) {
        try {
            final Path lib = NativeExtractor.extract(baseDir, LIB_NAME);
            if (lib == null) {
                return false;
            }
            try {
                return loadFrom(lib);
            } catch (final RuntimeException e) {
                return false;
            }
        } catch (final IOException e) {
            return false;
        }
    }

    /** 直接按库文件路径加载（测试 / 自定义路径）。 */
    public static synchronized boolean loadFrom(final Path libPath) {
        if (loaded) {
            return true;
        }
        final SymbolLookup lookup = NativeFfm.loadLibrary(libPath);
        create = NativeFfm.downcall(lookup, "mcre_imgui_create", FunctionDescriptor.of(ValueLayout.JAVA_INT));
        destroy = NativeFfm.downcall(lookup, "mcre_imgui_destroy", FunctionDescriptor.ofVoid());
        isCreated = NativeFfm.downcall(lookup, "mcre_imgui_is_created", FunctionDescriptor.of(ValueLayout.JAVA_INT));
        setDisplaySize = NativeFfm.downcall(lookup, "mcre_imgui_set_display_size",
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));
        getDisplayWidth = NativeFfm.downcall(lookup, "mcre_imgui_get_display_width", FunctionDescriptor.of(ValueLayout.JAVA_FLOAT));
        getDisplayHeight = NativeFfm.downcall(lookup, "mcre_imgui_get_display_height", FunctionDescriptor.of(ValueLayout.JAVA_FLOAT));
        newFrame = NativeFfm.downcall(lookup, "mcre_imgui_new_frame", FunctionDescriptor.ofVoid(ValueLayout.JAVA_FLOAT));
        render = NativeFfm.downcall(lookup, "mcre_imgui_render", FunctionDescriptor.ofVoid());
        frameCount = NativeFfm.downcall(lookup, "mcre_imgui_frame_count", FunctionDescriptor.of(ValueLayout.JAVA_INT));
        setMousePos = NativeFfm.downcall(lookup, "mcre_imgui_set_mouse_pos",
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));
        setMouseButton = NativeFfm.downcall(lookup, "mcre_imgui_set_mouse_button",
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        addMouseWheel = NativeFfm.downcall(lookup, "mcre_imgui_add_mouse_wheel", FunctionDescriptor.ofVoid(ValueLayout.JAVA_FLOAT));
        setKey = NativeFfm.downcall(lookup, "mcre_imgui_set_key", FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        addInputChar = NativeFfm.downcall(lookup, "mcre_imgui_add_input_char", FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT));
        wantCaptureMouse = NativeFfm.downcall(lookup, "mcre_imgui_want_capture_mouse", FunctionDescriptor.of(ValueLayout.JAVA_INT));
        wantCaptureKeyboard = NativeFfm.downcall(lookup, "mcre_imgui_want_capture_keyboard", FunctionDescriptor.of(ValueLayout.JAVA_INT));
        begin = NativeFfm.downcall(lookup, "mcre_imgui_begin",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        end = NativeFfm.downcall(lookup, "mcre_imgui_end", FunctionDescriptor.ofVoid());
        text = NativeFfm.downcall(lookup, "mcre_imgui_text", FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        button = NativeFfm.downcall(lookup, "mcre_imgui_button", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        sliderFloat = NativeFfm.downcall(lookup, "mcre_imgui_slider_float",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));
        checkbox = NativeFfm.downcall(lookup, "mcre_imgui_checkbox",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        separator = NativeFfm.downcall(lookup, "mcre_imgui_separator", FunctionDescriptor.ofVoid());
        sameLine = NativeFfm.downcall(lookup, "mcre_imgui_same_line", FunctionDescriptor.ofVoid());
        demoWindow = NativeFfm.downcall(lookup, "mcre_imgui_demo_window", FunctionDescriptor.ofVoid(ValueLayout.ADDRESS));
        drawListCount = NativeFfm.downcall(lookup, "mcre_imgui_draw_list_count", FunctionDescriptor.of(ValueLayout.JAVA_INT));
        drawVertexCount = NativeFfm.downcall(lookup, "mcre_imgui_draw_vertex_count", FunctionDescriptor.of(ValueLayout.JAVA_INT));
        drawIndexCount = NativeFfm.downcall(lookup, "mcre_imgui_draw_index_count", FunctionDescriptor.of(ValueLayout.JAVA_INT));
        opengl3Init = NativeFfm.downcall(lookup, "mcre_imgui_opengl3_init", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        opengl3InitWithProc = NativeFfm.downcall(lookup, "mcre_imgui_opengl3_init_with_proc",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
        opengl3Shutdown = NativeFfm.downcall(lookup, "mcre_imgui_opengl3_shutdown", FunctionDescriptor.ofVoid());
        opengl3Render = NativeFfm.downcall(lookup, "mcre_imgui_opengl3_render", FunctionDescriptor.ofVoid());
        opengl3Ready = NativeFfm.downcall(lookup, "mcre_imgui_opengl3_ready", FunctionDescriptor.of(ValueLayout.JAVA_INT));
        inputText = NativeFfm.downcall(lookup, "mcre_imgui_input_text",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        buttonEx = NativeFfm.downcall(lookup, "mcre_imgui_button_ex",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));
        setNextItemWidth = NativeFfm.downcall(lookup, "mcre_imgui_set_next_item_width", FunctionDescriptor.ofVoid(ValueLayout.JAVA_FLOAT));
        setNextWindowSize = NativeFfm.downcall(lookup, "mcre_imgui_set_next_window_size",
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_INT));
        setNextWindowPos = NativeFfm.downcall(lookup, "mcre_imgui_set_next_window_pos",
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_INT));
        beginChild = NativeFfm.downcall(lookup, "mcre_imgui_begin_child",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        endChild = NativeFfm.downcall(lookup, "mcre_imgui_end_child", FunctionDescriptor.ofVoid());
        collapsingHeader = NativeFfm.downcall(lookup, "mcre_imgui_collapsing_header",
                FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.JAVA_INT));
        contentRegionAvailX = NativeFfm.downcall(lookup, "mcre_imgui_content_region_avail_x", FunctionDescriptor.of(ValueLayout.JAVA_FLOAT));
        setFontScale = NativeFfm.downcall(lookup, "mcre_imgui_set_font_scale", FunctionDescriptor.ofVoid(ValueLayout.JAVA_FLOAT));
        getWindowWidth = NativeFfm.downcall(lookup, "mcre_imgui_get_window_width", FunctionDescriptor.of(ValueLayout.JAVA_FLOAT));
        setWindowSize = NativeFfm.downcall(lookup, "mcre_imgui_set_window_size",
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_FLOAT, ValueLayout.JAVA_FLOAT));
        setMcFontBitmap = NativeFfm.downcall(lookup, "mcre_imgui_set_mc_font_bitmap",
                FunctionDescriptor.ofVoid(ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        useMcFont = NativeFfm.downcall(lookup, "mcre_imgui_use_mc_font", FunctionDescriptor.ofVoid());
        addMcUnicodeGlyph = NativeFfm.downcall(lookup, "mcre_imgui_add_mc_unicode_glyph",
                FunctionDescriptor.ofVoid(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        keyFromGlfw = NativeFfm.downcall(lookup, "mcre_imgui_key_from_glfw", FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        vulkanInit = NativeFfm.downcall(lookup, "mcre_imgui_vulkan_init", FunctionDescriptor.of(ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.ADDRESS,
                ValueLayout.JAVA_INT, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        vulkanShutdown = NativeFfm.downcall(lookup, "mcre_imgui_vulkan_shutdown", FunctionDescriptor.ofVoid());
        vulkanReady = NativeFfm.downcall(lookup, "mcre_imgui_vulkan_ready", FunctionDescriptor.of(ValueLayout.JAVA_INT));
        vulkanRender = NativeFfm.downcall(lookup, "mcre_imgui_vulkan_render", FunctionDescriptor.of(ValueLayout.JAVA_INT,
                ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.ADDRESS, ValueLayout.JAVA_INT, ValueLayout.JAVA_INT));
        loaded = true;
        return true;
    }

    public static boolean isLoaded() {
        return loaded;
    }

    // ═════════════════ 生命周期 ═════════════════

    public static boolean create() {
        try {
            return ((int) create.invokeExact()) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void destroy() {
        invokeVoid(destroy);
    }

    public static boolean isCreated() {
        try {
            return ((int) isCreated.invokeExact()) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void setDisplaySize(final float w, final float h, final float framebufferScale) {
        try {
            setDisplaySize.invokeExact(w, h, framebufferScale);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static float displayWidth() {
        try {
            return (float) getDisplayWidth.invokeExact();
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static float displayHeight() {
        try {
            return (float) getDisplayHeight.invokeExact();
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    // ═════════════════ 帧 ═════════════════

    public static void newFrame(final float dt) {
        try {
            newFrame.invokeExact(dt);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void render() {
        invokeVoid(render);
    }

    public static int frameCount() {
        try {
            return (int) frameCount.invokeExact();
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    // ═════════════════ 输入 ═════════════════

    public static void setMousePos(final float x, final float y) {
        try {
            setMousePos.invokeExact(x, y);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void setMouseButton(final int button, final boolean down) {
        try {
            setMouseButton.invokeExact(button, down ? 1 : 0);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void addMouseWheel(final float wheelY) {
        try {
            addMouseWheel.invokeExact(wheelY);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void setKey(final int key, final boolean down) {
        try {
            setKey.invokeExact(key, down ? 1 : 0);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void addInputChar(final int codePoint) {
        try {
            addInputChar.invokeExact(codePoint);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static boolean wantCaptureMouse() {
        try {
            return ((int) wantCaptureMouse.invokeExact()) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static boolean wantCaptureKeyboard() {
        try {
            return ((int) wantCaptureKeyboard.invokeExact()) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    // ═════════════════ 窗口 / 控件 ═════════════════

    public static boolean begin(final String title, final int flags) {
        try (Arena arena = Arena.ofConfined()) {
            return ((int) begin.invokeExact(arena.allocateFrom(title), flags)) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void end() {
        invokeVoid(end);
    }

    public static void text(final String s) {
        try (Arena arena = Arena.ofConfined()) {
            text.invokeExact(arena.allocateFrom(s));
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static boolean button(final String label) {
        try (Arena arena = Arena.ofConfined()) {
            return ((int) button.invokeExact(arena.allocateFrom(label))) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** value 指向 4 字节 float（Arena 分配的 MemorySegment）。 */
    public static boolean sliderFloat(final String label, final MemorySegment value, final float min, final float max) {
        try (Arena arena = Arena.ofConfined()) {
            return ((int) sliderFloat.invokeExact(arena.allocateFrom(label), value, min, max)) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** value 指向 4 字节 int（0/1）。 */
    public static boolean checkbox(final String label, final MemorySegment value) {
        try (Arena arena = Arena.ofConfined()) {
            return ((int) checkbox.invokeExact(arena.allocateFrom(label), value)) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void separator() {
        invokeVoid(separator);
    }

    public static void sameLine() {
        invokeVoid(sameLine);
    }

    public static void demoWindow(final MemorySegment openInt) {
        try {
            demoWindow.invokeExact(openInt);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    // ═════════════════ draw data 统计 ═════════════════

    public static int drawListCount() {
        try {
            return (int) drawListCount.invokeExact();
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static int drawVertexCount() {
        try {
            return (int) drawVertexCount.invokeExact();
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static int drawIndexCount() {
        try {
            return (int) drawIndexCount.invokeExact();
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    // ═════════════════ 控件扩展（MCRe UI） ═════════════════

    /** 单行输入框（buf 为 UTF-8 字节缓冲，需在调用间保持有效）。 */
    public static boolean inputText(final String label, final MemorySegment buf, final int bufSize, final int flags) {
        try (Arena arena = Arena.ofConfined()) {
            return ((int) inputText.invokeExact(arena.allocateFrom(label), buf, bufSize, flags)) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static boolean buttonEx(final String label, final float w, final float h) {
        try (Arena arena = Arena.ofConfined()) {
            return ((int) buttonEx.invokeExact(arena.allocateFrom(label), w, h)) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void setNextItemWidth(final float w) {
        try {
            setNextItemWidth.invokeExact(w);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void setNextWindowSize(final float w, final float h, final int cond) {
        try {
            setNextWindowSize.invokeExact(w, h, cond);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void setNextWindowPos(final float x, final float y, final int cond) {
        try {
            setNextWindowPos.invokeExact(x, y, cond);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static boolean beginChild(final String id, final float w, final float h, final int childFlags, final int windowFlags) {
        try (Arena arena = Arena.ofConfined()) {
            return ((int) beginChild.invokeExact(arena.allocateFrom(id), w, h, childFlags, windowFlags)) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void endChild() {
        invokeVoid(endChild);
    }

    public static boolean collapsingHeader(final String label, final int flags) {
        try (Arena arena = Arena.ofConfined()) {
            return ((int) collapsingHeader.invokeExact(arena.allocateFrom(label), flags)) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static float contentRegionAvailX() {
        try {
            return (float) contentRegionAvailX.invokeExact();
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** 全局字体缩放（style.FontScaleMain）。 */
    public static void setFontScale(final float scale) {
        try {
            setFontScale.invokeExact(scale);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** 当前窗口宽（Begin 内调用）。 */
    public static float getWindowWidth() {
        try {
            return (float) getWindowWidth.invokeExact();
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** 当前窗口尺寸（Begin 内调用；w 或 h <= 0 表示自动）。 */
    public static void setWindowSize(final float w, final float h) {
        try {
            setWindowSize.invokeExact(w, h);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** MC 原版默认字体位图（alpha 通道 w×h，16×16 格每格 8×8）+ 256 项 advance 表（像素）。 */
    public static void setMcFontBitmap(final MemorySegment alpha, final int w, final int h, final MemorySegment advances) {
        try {
            setMcFontBitmap.invokeExact(alpha, w, h, advances);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** 注册 MC 位图字体为默认字体（create 之后、首次 newFrame 之前调用）。 */
    public static void useMcFont() {
        try {
            useMcFont.invokeExact();
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** Unicode（Unihex / unicode 页）字形：16 行 × width 列位图（每行 32 字节，0/255）。 */
    public static void addMcUnicodeGlyph(final int codepoint, final int width, final int advanceX, final MemorySegment bitmap16x32) {
        try {
            addMcUnicodeGlyph.invokeExact(codepoint, width, advanceX, bitmap16x32);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** GLFW 键码 → ImGuiKey（0 = 无映射）。 */
    public static int keyFromGlfw(final int glfwKey) {
        try {
            return (int) keyFromGlfw.invokeExact(glfwKey);
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    // ═════════════════ OpenGL3 后端 ═════════════════

    public static boolean opengl3Init(final String glslVersion) {
        try (Arena arena = Arena.ofConfined()) {
            return ((int) opengl3Init.invokeExact(arena.allocateFrom(glslVersion))) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** 用外部 getProcAddress 回调（FFM upcall stub）初始化 GL 函数表（proc 可为 null → 退回默认 loader）。 */
    public static boolean opengl3InitWithProc(final String glslVersion, final MemorySegment proc) {
        try (Arena arena = Arena.ofConfined()) {
            return ((int) opengl3InitWithProc.invokeExact(arena.allocateFrom(glslVersion), proc)) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void opengl3Shutdown() {
        invokeVoid(opengl3Shutdown);
    }

    // ═════════════════ Vulkan 后端（imgui_impl_vulkan，动态渲染） ═════════════════

    public static boolean vulkanInit(final long instance, final long physicalDevice, final long device, final int queueFamily,
                                     final long queue, final int imageCount, final int colorFormat, final int apiVersion) {
        try {
            return ((int) vulkanInit.invokeExact(
                    MemorySegment.ofAddress(instance),
                    MemorySegment.ofAddress(physicalDevice),
                    MemorySegment.ofAddress(device),
                    queueFamily,
                    MemorySegment.ofAddress(queue),
                    imageCount,
                    colorFormat,
                    apiVersion)) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void vulkanShutdown() {
        invokeVoid(vulkanShutdown);
    }

    public static boolean vulkanReady() {
        try {
            return ((int) vulkanReady.invokeExact()) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    /** 在已记录的 cmd buffer 里画 ImGui（image 须处于 TRANSFER_DST_OPTIMAL；内部做完 layout 转换到 PRESENT_SRC）。 */
    public static boolean vulkanRender(final long cmdBuffer, final long image, final long imageView, final int width, final int height) {
        try {
            return ((int) vulkanRender.invokeExact(
                    MemorySegment.ofAddress(cmdBuffer),
                    MemorySegment.ofAddress(image),
                    MemorySegment.ofAddress(imageView),
                    width,
                    height)) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    public static void opengl3Render() {
        invokeVoid(opengl3Render);
    }

    public static boolean opengl3Ready() {
        try {
            return ((int) opengl3Ready.invokeExact()) != 0;
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }

    private static void invokeVoid(final MethodHandle h) {
        try {
            h.invokeExact();
        } catch (final Throwable t) {
            throw new IllegalStateException(t);
        }
    }
}
