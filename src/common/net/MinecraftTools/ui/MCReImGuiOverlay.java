package net.MinecraftTools.ui;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vulkan.VulkanDevice;

import dev.Native.ImGui;
import dev.Native.ImGuiGlProc;
import dev._256bit.FloatRefactor256;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * 🔧 MCRe：ImGui 覆盖层 —— <b>Main Window (MCRe)</b>（可折叠 / 无关闭 / 无 resize 三角）：
 * <pre>
 * Main Window (MCRe)
 *   [InputText "Search"]
 *   ┌ 滚动区域 ────────────────┐
 *   │ ▶ Player（CollapsingHeader，默认收起）
 *   │     展开后：☐ Position Window
 *   └──────────────────────────┘
 *
 * Player Position（勾选 Position Window 后显示）
 *   X: [输入框]  Y: [输入框]  Z: [输入框]
 *   [              Teleport              ]（占满宽）
 * </pre>
 *
 * <p><b>Teleport</b>：三个输入框是「单轴 256bit 高精度浮点坐标」字符串（十进制 / 科学记数法）。
 * 点击后：解析 → 清空三个输入框 → 在服务端线程用「帧架构精确位置」传送
 * （{@code ServerPlayer.teleportToExact(FloatRefactor256 x/y/z)}，而不是改 Entity 的 double 坐标）。
 *
 * <p>接入：{@code GameRenderer.render} 末尾调用 {@link #render}；{@code MouseHandler}/{@code KeyboardHandler}
 * 调用 {@link #onMouseButton}/{@link #onScroll}/{@link #onKey}/{@link #onChar}（返回 true = ImGui 已捕获，吞掉游戏输入）。
 * 鼠标被游戏抓取（无 Screen、游戏进行中）时不喂 ImGui 输入（光标锁在屏幕中心会误点窗口）。
 */
public final class MCReImGuiOverlay {
    private static final int SEARCH_BUF_SIZE = 128;
    private static final int COORD_BUF_SIZE = 256;

    /** ImGuiCond_Once = 1 << 1。 */
    private static final int COND_ONCE = 2;
    /** VK_API_VERSION_1_3 = (1 << 22) | (3 << 12)。 */
    private static final int VK_API_VERSION_1_3 = (1 << 22) | (3 << 12);

    private static boolean initialized;
    private static boolean failed;
    /** Vulkan 后端是否已 init（需要 swapchain 信息，首次 renderVulkan 时做）。 */
    private static boolean vulkanInited;

    /** 进程级缓冲区（InputText 的 char* / CheckBox 的 int*）——Arena 必须存活到进程结束。 */
    private static Arena bufferArena;
    private static MemorySegment searchBuf;
    private static MemorySegment xBuf;
    private static MemorySegment yBuf;
    private static MemorySegment zBuf;
    private static MemorySegment positionWindowFlag;

    private MCReImGuiOverlay() {
    }

    // ═════════════════ 生命周期 ═════════════════

    private static boolean ensureInit(final Minecraft mc) {
        if (initialized) {
            return true;
        }
        if (failed) {
            return false;
        }
        try {
            if (!ImGui.load(mc.gameDirectory.toPath())) {
                failed = true;
                return false;
            }
            if (!ImGui.isCreated() && !ImGui.create()) {
                failed = true;
                return false;
            }
            if (!isVulkanBackend()) {
                // GL 后端：用 LWJGL 的 FunctionProvider 解析 GL 函数地址（Android/MobileGL 必需）；失败退回默认 loader
                boolean glOk = ImGui.opengl3InitWithProc("#version 330", ImGuiGlProc.stub());
                if (!glOk) {
                    glOk = ImGui.opengl3Init("#version 330");
                }
                if (!glOk) {
                    failed = true;
                    return false;
                }
            }
            // Vulkan 后端：在首次 renderVulkan（拿到 swapchain 信息后）再 init
            bufferArena = Arena.ofShared();
            searchBuf = bufferArena.allocate(SEARCH_BUF_SIZE);
            xBuf = bufferArena.allocate(COORD_BUF_SIZE);
            yBuf = bufferArena.allocate(COORD_BUF_SIZE);
            zBuf = bufferArena.allocate(COORD_BUF_SIZE);
            positionWindowFlag = bufferArena.allocate(ValueLayout.JAVA_INT);
            initialized = true;
            return true;
        } catch (final Throwable t) {
            failed = true;
            return false;
        }
    }

    // ═════════════════ 渲染 ═════════════════

    /** 是否 Vulkan 后端（Vulkan 路径由 VulkanGpuSurface.blitFromTexture 驱动）。 */
    private static boolean isVulkanBackend() {
        final GpuDevice device = RenderSystem.tryGetDevice();
        return device != null && device.backend() instanceof VulkanDevice;
    }

    /** OpenGL 路径：Minecraft.runTick 的 windowSurface.blitFromTexture 之后调用（Vulkan 后端直接 return）。 */
    public static void render(final DeltaTracker deltaTracker) {
        final Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null) {
            return;
        }
        if (isVulkanBackend()) {
            return; // Vulkan：见 renderVulkan（VulkanGpuSurface 里调用）
        }
        // 🔧 只在「已进入世界」且「打开了除 HUD 外的 GUI（暂停页 / 聊天框 / 背包…）」时显示：
        //    主界面（标题页）不显示 → 不会在世界外传送玩家；无 Screen 的 HUD 阶段也不显示
        if (!isActive(mc)) {
            return;
        }
        if (!ensureInit(mc)) {
            return;
        }
        try {
            drawFrame(mc, deltaTracker);
            ImGui.render();
            ImGui.opengl3Render();
        } catch (final Throwable t) {
            // 渲染期异常：停用覆盖层（避免每帧刷异常拖垮游戏）
            failed = true;
        }
    }

    /**
     * Vulkan 路径：VulkanGpuSurface.blitFromTexture 里，blit 之后、PRESENT_SRC 转换之前调用。
     *
     * @return true = 已由本方法完成 layout 转换到 PRESENT_SRC_KHR（调用方跳过自己的最终 barrier）
     */
    public static boolean renderVulkan(final long cmdBuffer, final long image, final long imageView,
                                       final int width, final int height, final int imageCount, final int colorFormat) {
        final Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.getWindow() == null || !isActive(mc)) {
            return false;
        }
        if (!ensureInit(mc)) {
            return false;
        }
        try {
            if (!vulkanInited) {
                if (!initVulkan(imageCount, colorFormat)) {
                    return false;
                }
                vulkanInited = true;
            }
            drawFrame(mc, mc.getDeltaTracker());
            ImGui.render();
            return ImGui.vulkanRender(cmdBuffer, image, imageView, width, height);
        } catch (final Throwable t) {
            failed = true;
            return false;
        }
    }

    /** Vulkan 后端初始化（从 VulkanDevice 取 instance/physicalDevice/device/queue）。 */
    private static boolean initVulkan(final int imageCount, final int colorFormat) {
        final GpuDevice gpu = RenderSystem.tryGetDevice();
        if (gpu == null || !(gpu.backend() instanceof VulkanDevice vk)) {
            return false;
        }
        final long instance = vk.instance().vkInstance().address();
        final long physicalDevice = vk.vkDevice().getPhysicalDevice().address();
        final long device = vk.vkDevice().address();
        final int queueFamily = vk.graphicsQueue().queueFamilyIndex();
        final long queue = vk.graphicsQueue().vkQueue().address();
        return ImGui.vulkanInit(instance, physicalDevice, device, queueFamily, queue, imageCount, colorFormat, VK_API_VERSION_1_3);
    }

    /** 一帧公共部分：display size / 鼠标 / newFrame / 建 UI（GL 与 Vulkan 共用）。 */
    private static void drawFrame(final Minecraft mc, final DeltaTracker deltaTracker) {
        final var window = mc.getWindow();
        // 🔧 改用物理像素坐标（2340x1080 等）：与基岩版开发者 ImGui 尺寸观感一致；framebuffer scale = 1
        final int fbW = window.getWidth();
        final int fbH = window.getHeight();
        if (fbW <= 0 || fbH <= 0) {
            return;
        }
        ImGui.setDisplaySize(fbW, fbH, 1.0f);
        // 字体随分辨率缩放（1080p → 1.5x ≈ 19.5px，贴近截图里的文字大小）
        ImGui.setFontScale(Math.max(1.0f, fbH / 720.0f));

        // 鼠标：GUI 缩放坐标 → 物理像素坐标（getScaledXPos 是 guiScaled 域）
        final float scaleX = (float) fbW / (float) Math.max(1, window.getGuiScaledWidth());
        final float scaleY = (float) fbH / (float) Math.max(1, window.getGuiScaledHeight());
        // 被游戏抓取时（无 Screen、光标锁在屏幕中心）不喂位置 → 避免窗口在中心被误 hover/误点
        final MouseHandler mouse = mc.mouseHandler;
        if (mouse != null && !mouse.isMouseGrabbed()) {
            ImGui.setMousePos((float) (mouse.getScaledXPos(window) * scaleX), (float) (mouse.getScaledYPos(window) * scaleY));
        } else {
            ImGui.setMousePos(-Float.MAX_VALUE, -Float.MAX_VALUE);
        }

        float dt = deltaTracker == null ? 1.0f / 60.0f : deltaTracker.getRealtimeDeltaTicks() / 20.0f;
        if (!(dt > 0.0f) || dt > 0.25f) {
            dt = 1.0f / 60.0f;
        }
        ImGui.newFrame(dt);
        buildUi(mc, fbW, fbH);
    }

    private static void buildUi(final Minecraft mc, final int fbW, final int fbH) {
        // ---------- Main Window (MCRe) ----------
        // 🔧 默认尺寸对齐基岩版开发者窗口（2340x1080 下约 316 x 794）：宽 13.5% 屏宽 / 高 73.5% 屏高
        final float winW = fbW * 0.135f;
        final float winH = fbH * 0.735f;
        ImGui.setNextWindowSize(winW, winH, COND_ONCE);
        ImGui.setNextWindowPos(fbW * 0.037f, fbH * 0.085f, COND_ONCE);
        // 🔧 所有 ImGui 窗口均可自定义大小（去掉 NoResize，恢复右下角 resize 三角）
        if (ImGui.begin("Main Window (MCRe)", 0)) {
            // 搜索框（标签 = Search，同基岩版开发者窗口样式）
            ImGui.setNextItemWidth(ImGui.contentRegionAvailX() * 0.62f);
            ImGui.inputText("Search", searchBuf, SEARCH_BUF_SIZE, 0);

            // 滚动区域
            if (ImGui.beginChild("##scroll", 0.0f, 0.0f, 0, 0)) {
                final String query = readString(searchBuf).trim().toLowerCase(Locale.ROOT);
                if (query.isEmpty() || "player".contains(query)) {
                    if (ImGui.collapsingHeader("Player", 0)) {
                        ImGui.checkbox("Position Window", positionWindowFlag);
                    }
                }
            }
            ImGui.endChild();
        }
        ImGui.end();

        // ---------- Player Position（勾选 Position Window 后显示） ----------
        if (positionWindowFlag.get(ValueLayout.JAVA_INT, 0) != 0) {
            if (ImGui.begin("Player Position", 0)) {
                ImGui.inputText("X", xBuf, COORD_BUF_SIZE, 0);
                ImGui.inputText("Y", yBuf, COORD_BUF_SIZE, 0);
                ImGui.inputText("Z", zBuf, COORD_BUF_SIZE, 0);
                final float buttonWidth = ImGui.contentRegionAvailX();
                if (ImGui.buttonEx("Teleport", buttonWidth, 0.0f)) {
                    teleport(mc);
                }
            }
            ImGui.end();
        }
    }

    // ═════════════════ 输入（MouseHandler / KeyboardHandler 调用） ═════════════════

    /** 鼠标按键：喂给 ImGui；返回 true = ImGui 捕获（吞掉游戏输入）。 */
    public static boolean onMouseButton(final int button, final boolean pressed) {
        if (!activeNow() || !interactive()) {
            return false;
        }
        try {
            ImGui.setMouseButton(button, pressed);
            return ImGui.wantCaptureMouse();
        } catch (final Throwable t) {
            return false;
        }
    }

    /** 滚轮：喂给 ImGui；返回 true = ImGui 捕获。 */
    public static boolean onScroll(final double wheelY) {
        if (!activeNow() || !interactive()) {
            return false;
        }
        try {
            ImGui.addMouseWheel((float) wheelY);
            return ImGui.wantCaptureMouse();
        } catch (final Throwable t) {
            return false;
        }
    }

    /** 键盘（GLFW 键码 + action：0=release 1=press 2=repeat）：返回 true = ImGui 捕获。 */
    public static boolean onKey(final int glfwKey, final int action) {
        if (!activeNow()) {
            return false;
        }
        try {
            if (action != 2) {
                final int imguiKey = ImGui.keyFromGlfw(glfwKey);
                if (imguiKey != 0) {
                    ImGui.setKey(imguiKey, action == 1);
                }
            }
            return ImGui.wantCaptureKeyboard();
        } catch (final Throwable t) {
            return false;
        }
    }

    /** 字符输入：返回 true = ImGui 捕获。 */
    public static boolean onChar(final int codepoint) {
        if (!activeNow()) {
            return false;
        }
        try {
            ImGui.addInputChar(codepoint);
            return ImGui.wantCaptureKeyboard();
        } catch (final Throwable t) {
            return false;
        }
    }

    /** 输入/显示是否生效：已初始化 + 已进世界 + 打开了 Screen。 */
    private static boolean activeNow() {
        return initialized && isActive(Minecraft.getInstance());
    }

    /** 交互条件：鼠标未被游戏抓取（有 Screen 打开 / 光标自由）。 */
    private static boolean interactive() {
        final Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.mouseHandler != null && !mc.mouseHandler.isMouseGrabbed();
    }

    /** 显示条件：已进入世界（level/player 非空）且打开了 Screen（暂停页 / 聊天框等，HUD 不算）。 */
    private static boolean isActive(final Minecraft mc) {
        return mc != null && mc.level != null && mc.player != null && mc.gui.screen() != null;
    }

    // ═════════════════ Teleport（帧架构精确位置） ═════════════════

    private static void teleport(final Minecraft mc) {
        final String xs = readString(xBuf).trim();
        final String ys = readString(yBuf).trim();
        final String zs = readString(zBuf).trim();

        final FloatRefactor256 fx;
        final FloatRefactor256 fy;
        final FloatRefactor256 fz;
        try {
            fx = parseCoord(xs);
            fy = parseCoord(ys);
            fz = parseCoord(zs);
        } catch (final RuntimeException e) {
            return; // 解析失败：不清空、不传送
        }

        // 传送时三个输入框都还原成 0
        resetCoord(xBuf);
        resetCoord(yBuf);
        resetCoord(zBuf);

        final MinecraftServer server = mc.getSingleplayerServer();
        if (server == null || mc.player == null) {
            return;
        }
        final UUID uuid = mc.player.getUUID();
        server.execute(() -> {
            ServerPlayer sp = null;
            for (final ServerPlayer p : server.getPlayerList().getPlayers()) {
                if (p.getUUID().equals(uuid)) {
                    sp = p;
                    break;
                }
            }
            if (sp == null) {
                return;
            }
            // 帧架构精确位置传送：落点精确搬进 237 位尾数（PrecisePosition.setExact），不走 double 量化
            sp.teleportToExact(sp.level(), fx, fy, fz, Set.of(), sp.getYRot(), sp.getXRot(), true);
        });
    }

    /** 十进制 / 科学记数法 → FloatRefactor256（整数走 BigInteger 精确路径，同 /tp 命令的 toExact 语义）。 */
    private static FloatRefactor256 parseCoord(final String s) {
        if (s.isEmpty()) {
            throw new NumberFormatException("empty coordinate");
        }
        final BigDecimal value = new BigDecimal(s);
        final BigDecimal stripped = value.stripTrailingZeros();
        if (stripped.scale() <= 0) {
            return FloatRefactor256.of(stripped.toBigIntegerExact());
        }
        return FloatRefactor256.of(value);
    }

    // ═════════════════ 缓冲区工具 ═════════════════

    private static String readString(final MemorySegment buf) {
        final byte[] bytes = buf.toArray(ValueLayout.JAVA_BYTE);
        int len = 0;
        while (len < bytes.length && bytes[len] != 0) {
            len++;
        }
        return new String(bytes, 0, len, StandardCharsets.UTF_8);
    }

    private static void resetCoord(final MemorySegment buf) {
        buf.set(ValueLayout.JAVA_BYTE, 0, (byte) '0');
        buf.set(ValueLayout.JAVA_BYTE, 1, (byte) 0);
    }
}
