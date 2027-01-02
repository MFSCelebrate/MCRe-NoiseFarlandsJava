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
import net.minecraft.client.renderer.fog.FogRenderer;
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
    /** Player Position 窗口默认宽度已扩大 7 倍（只做一次，之后用户可自由 resize）。 */
    private static boolean playerPosWidthExpanded;
    private static int playerPosWidthFrames;
    /** Vulkan 后端是否已 init（需要 swapchain 信息，首次 renderVulkan 时做）。 */
    private static boolean vulkanInited;

    /** 进程级缓冲区（InputText 的 char* / CheckBox 的 int*）——Arena 必须存活到进程结束。 */
    private static Arena bufferArena;
    private static MemorySegment searchBuf;
    private static MemorySegment xBuf;
    private static MemorySegment yBuf;
    private static MemorySegment zBuf;
    private static MemorySegment positionWindowFlag;
    private static MemorySegment playerSpeedBuf;
    private static MemorySegment removeFogFlag;
    /** 上次应用的 Player Speed 值（外部改变 abilities 时用于同步滑块）。 */
    private static float lastPlayerSpeedApplied = Float.NaN;
    /** 上次应用的 Remove Fog 状态。 */
    private static boolean lastRemoveFogApplied;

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
            // 🔧 MC 原版默认字体：ascii.png 位图 + Font advance 表 → 自定义位图字体 loader（失败保持默认字体）
            setupMcFont(mc);
            // Vulkan 后端：在首次 renderVulkan（拿到 swapchain 信息后）再 init
            bufferArena = Arena.ofShared();
            searchBuf = bufferArena.allocate(SEARCH_BUF_SIZE);
            xBuf = bufferArena.allocate(COORD_BUF_SIZE);
            yBuf = bufferArena.allocate(COORD_BUF_SIZE);
            zBuf = bufferArena.allocate(COORD_BUF_SIZE);
            positionWindowFlag = bufferArena.allocate(ValueLayout.JAVA_INT);
            playerSpeedBuf = bufferArena.allocate(ValueLayout.JAVA_FLOAT);
            removeFogFlag = bufferArena.allocate(ValueLayout.JAVA_INT);
            initialized = true;
            return true;
        } catch (final Throwable t) {
            failed = true;
            return false;
        }
    }

    /**
     * 🔧 MC 原版默认字体：把 MC 的 ascii.png 位图（16×16 格，每格 8×8）与 Font 的 advance 表交给 ImGui 的
     * 自定义位图字体 loader（mcre_imgui_use_mc_font）→ 字距与 MC 原版一致、像素风、缩放后不变形。
     * 失败时保持 ImGui 默认字体（不影响功能）。
     */
    private static void setupMcFont(final Minecraft mc) {
        try {
            final var resource = mc.getResourceManager().getResource(
                    net.minecraft.resources.Identifier.withDefaultNamespace("textures/font/ascii.png"));
            if (resource.isEmpty()) {
                return;
            }
            final java.awt.image.BufferedImage img;
            try (java.io.InputStream in = resource.get().open()) {
                img = javax.imageio.ImageIO.read(in);
            }
            if (img == null) {
                return;
            }
            final int w = img.getWidth();
            final int h = img.getHeight();
            final byte[] alpha = new byte[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    alpha[y * w + x] = (byte) ((img.getRGB(x, y) >>> 24) & 0xFF);
                }
            }
            final int[] advances = new int[256];
            final net.minecraft.client.gui.Font font = mc.font;
            for (int c = 0; c < 256; c++) {
                advances[c] = font.width(String.valueOf((char) c));
            }
            try (Arena arena = Arena.ofConfined()) {
                final MemorySegment alphaSeg = arena.allocate(alpha.length);
                MemorySegment.copy(alpha, 0, alphaSeg, ValueLayout.JAVA_BYTE, 0, alpha.length);
                final MemorySegment advSeg = arena.allocate(ValueLayout.JAVA_INT, advances.length);
                MemorySegment.copy(advances, 0, advSeg, ValueLayout.JAVA_INT, 0, advances.length);
                ImGui.setMcFontBitmap(alphaSeg, w, h, advSeg);
                // 🔧 Unicode：Unihex（unifont hex，16×16 位图）与 Unicode 页（unicode_page_XX.png）字形
                loadUnihexGlyphs(mc, arena);
                loadUnicodePages(mc, arena);
                ImGui.useMcFont();
            }
        } catch (final Throwable t) {
            // 保持 ImGui 默认字体
        }
    }

    /**
     * 🔧 Unihex（unifont hex）字形：扫描 font/*.json 的 unihex 定义 → hex_file（zip 或裸 hex）→
     * 每行 codepoint:hexdata（32/64/96/128 位十六进制 = 8/16/24/32 列 × 16 行）→ 16×32 位图注入。
     * advance = 列数/2 + 1（MC UnihexProvider.Glyph.getAdvance）。
     */
    private static void loadUnihexGlyphs(final Minecraft mc, final Arena arena) {
        try {
            final var manager = mc.getResourceManager();
            final var jsonResources = manager.listResources("font", id -> id.getPath().endsWith(".json"));
            final java.util.LinkedHashSet<String> hexFiles = new java.util.LinkedHashSet<>();
            for (final var entry : jsonResources.entrySet()) {
                try (java.io.InputStream in = entry.getValue().open()) {
                    final String json = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                    if (json.contains("\"unihex\"")) {
                        int idx = 0;
                        while ((idx = json.indexOf("\"hex_file\"", idx)) >= 0) {
                            final int colon = json.indexOf(':', idx);
                            final int q1 = json.indexOf('"', colon + 1);
                            final int q2 = json.indexOf('"', q1 + 1);
                            if (q1 > 0 && q2 > q1) {
                                hexFiles.add(json.substring(q1 + 1, q2));
                            }
                            idx = q2 > 0 ? q2 : idx + 9;
                        }
                    }
                } catch (final Throwable ignored) {
                }
            }
            if (hexFiles.isEmpty()) {
                // 🔧 兜底：listResources 为空（散列资源/无目录枚举）时按固定路径 getResource 直查
                hexFiles.add("minecraft:font/unifont.zip");
                hexFiles.add("minecraft:font/unifont.hex");
            }
            final MemorySegment bitmapSeg = arena.allocate(16 * 32);
            for (final String ref : hexFiles) {
                final String[] parts = ref.split(":", 2);
                final String ns = parts.length == 2 ? parts[0] : "minecraft";
                final String path = parts.length == 2 ? parts[1] : ref;
                final var resource = manager.getResource(net.minecraft.resources.Identifier.fromNamespaceAndPath(ns, path));
                if (resource.isEmpty()) {
                    continue;
                }
                try (java.io.InputStream in = resource.get().open()) {
                    final java.io.BufferedInputStream bin = new java.io.BufferedInputStream(in);
                    bin.mark(4);
                    final int b0 = bin.read();
                    final int b1 = bin.read();
                    bin.reset();
                    if (b0 == 'P' && b1 == 'K') {
                        try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(bin)) {
                            java.util.zip.ZipEntry ze;
                            while ((ze = zip.getNextEntry()) != null) {
                                if (ze.getName().endsWith(".hex")) {
                                    parseUnihexStream(zip, bitmapSeg);
                                }
                            }
                        }
                    } else {
                        parseUnihexStream(bin, bitmapSeg);
                    }
                }
            }
        } catch (final Throwable t) {
            // 无 unihex 资源：跳过
        }
    }

    /** 解析 unifont hex 流（codepoint:hexdata 每行）。 */
    private static void parseUnihexStream(final java.io.InputStream in, final MemorySegment bitmapSeg) throws java.io.IOException {
        final java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.US_ASCII));
        final byte[] bitmap = new byte[16 * 32];
        String line;
        while ((line = reader.readLine()) != null) {
            final int colon = line.indexOf(':');
            if (colon <= 0) {
                continue;
            }
            final int cp;
            try {
                cp = Integer.parseInt(line.substring(0, colon).trim(), 16);
            } catch (final NumberFormatException e) {
                continue;
            }
            final String hex = line.substring(colon + 1).trim();
            final int digits = hex.length();
            if (digits != 32 && digits != 64 && digits != 96 && digits != 128) {
                continue;
            }
            final int width = digits / 4;
            java.util.Arrays.fill(bitmap, (byte) 0);
            for (int row = 0; row < 16; row++) {
                for (int col = 0; col < width; col++) {
                    final int hexIdx = row * (width / 4) + (col >> 2);
                    final int nibble = Character.digit(hex.charAt(hexIdx), 16);
                    if (nibble >= 0 && ((nibble >> (3 - (col & 3))) & 1) != 0) {
                        bitmap[row * 32 + col] = (byte) 255;
                    }
                }
            }
            MemorySegment.copy(bitmap, 0, bitmapSeg, ValueLayout.JAVA_BYTE, 0, bitmap.length);
            ImGui.addMcUnicodeGlyph(cp, width, width / 2 + 1, bitmapSeg);
        }
    }

    /**
     * 🔧 Unicode 页位图（旧版 unicode_page_XX.png：每页 256 字符，16×16 格，每格 16×16 像素）。
     * 26.2 资源可能没有（被 Unihex 取代）→ listResources 为空直接跳过。
     */
    private static void loadUnicodePages(final Minecraft mc, final Arena arena) {
        try {
            final var manager = mc.getResourceManager();
            final MemorySegment bitmapSeg = arena.allocate(16 * 32);
            final byte[] bitmap = new byte[16 * 32];
            boolean any = false;
            // ① listResources 枚举（普通目录资源包 / 散列 LinkFS 虚拟目录树都支持）
            final var pages = manager.listResources("textures/font", id -> id.getPath().contains("unicode_page_"));
            for (final var entry : pages.entrySet()) {
                final String path = entry.getKey().getPath();
                final int us = path.indexOf("unicode_page_");
                final int ue = path.indexOf('.', us);
                if (us < 0 || ue < 0) {
                    continue;
                }
                final int page;
                try {
                    page = Integer.parseInt(path.substring(us + "unicode_page_".length(), ue), 16);
                } catch (final NumberFormatException e) {
                    continue;
                }
                final java.awt.image.BufferedImage img;
                try (java.io.InputStream in = entry.getValue().open()) {
                    img = javax.imageio.ImageIO.read(in);
                }
                if (img != null) {
                    processUnicodePage(page, img, bitmapSeg, bitmap);
                    any = true;
                }
            }
            // ② 兜底：listResources 为空时按固定路径 getResource 直查（不依赖目录遍历）
            if (!any) {
                for (int page = 0; page < 256; page++) {
                    final var res = manager.getResource(net.minecraft.resources.Identifier.fromNamespaceAndPath("minecraft",
                            String.format(java.util.Locale.ROOT, "textures/font/unicode_page_%02x.png", page)));
                    if (res.isEmpty()) {
                        continue;
                    }
                    final java.awt.image.BufferedImage img;
                    try (java.io.InputStream in = res.get().open()) {
                        img = javax.imageio.ImageIO.read(in);
                    }
                    if (img != null) {
                        processUnicodePage(page, img, bitmapSeg, bitmap);
                    }
                }
            }
        } catch (final Throwable t) {
            // 无 unicode 页资源：跳过
        }
    }

    /** 解析一页 unicode_page_XX（16×16 格，每格 16×16 像素 → 每非空字符一个 16×32 位图字形）。 */
    private static void processUnicodePage(final int page, final java.awt.image.BufferedImage img,
                                           final MemorySegment bitmapSeg, final byte[] bitmap) {
        final int cellW = Math.max(1, img.getWidth() / 16);
        final int cellH = Math.max(1, img.getHeight() / 16);
        for (int idx = 0; idx < 256; idx++) {
            final int cx = (idx & 15) * cellW;
            final int cy = (idx >> 4) * cellH;
            java.util.Arrays.fill(bitmap, (byte) 0);
            boolean any = false;
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    final int sx = cx + Math.min(x * cellW / 16, cellW - 1);
                    final int sy = cy + Math.min(y * cellH / 16, cellH - 1);
                    final int a = (img.getRGB(sx, sy) >>> 24) & 0xFF;
                    if (a > 0) {
                        bitmap[y * 32 + x] = (byte) 255;
                        any = true;
                    }
                }
            }
            if (!any) {
                continue;
            }
            MemorySegment.copy(bitmap, 0, bitmapSeg, ValueLayout.JAVA_BYTE, 0, bitmap.length);
            ImGui.addMcUnicodeGlyph(page * 256 + idx, 16, 9, bitmapSeg);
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
        // ---------- MCRe Quick Config ----------
        // 🔧 默认尺寸对齐基岩版开发者窗口（2340x1080 下约 316 x 794）：宽 13.5% 屏宽 / 高 73.5% 屏高
        final float winW = fbW * 0.135f;
        final float winH = fbH * 0.735f;
        ImGui.setNextWindowSize(winW, winH, COND_ONCE);
        ImGui.setNextWindowPos(fbW * 0.037f, fbH * 0.085f, COND_ONCE);
        // 🔧 所有 ImGui 窗口均可自定义大小（去掉 NoResize，恢复右下角 resize 三角）
        if (ImGui.begin("MCRe Quick Config", 0)) {
            // 搜索框（标签 = Search，同基岩版开发者窗口样式）
            ImGui.setNextItemWidth(ImGui.contentRegionAvailX() * 0.62f);
            ImGui.inputText("Search", searchBuf, SEARCH_BUF_SIZE, 0);

            // 滚动区域
            if (ImGui.beginChild("##scroll", 0.0f, 0.0f, 0, 0)) {
                final String query = readString(searchBuf).trim().toLowerCase(Locale.ROOT);
                if (query.isEmpty() || "player".contains(query)) {
                    if (ImGui.collapsingHeader("Player", 0)) {
                        ImGui.checkbox("Teleport Window (快捷传送)", positionWindowFlag);

                        // Player Speed (玩家速度)：abilities.flyingSpeed（0..0.25，默认 0.05），满宽滑块
                        if (mc.player != null) {
                            final float curSpeed = mc.player.getAbilities().getFlyingSpeed();
                            if (curSpeed != lastPlayerSpeedApplied) {
                                lastPlayerSpeedApplied = curSpeed;
                                playerSpeedBuf.set(ValueLayout.JAVA_FLOAT, 0, curSpeed);
                            }
                            ImGui.setNextItemWidth(ImGui.contentRegionAvailX());
                            if (ImGui.sliderFloat("Player Speed (玩家速度)", playerSpeedBuf, 0.0f, 0.25f)) {
                                final float v = playerSpeedBuf.get(ValueLayout.JAVA_FLOAT, 0);
                                lastPlayerSpeedApplied = v;
                                applyPlayerSpeed(mc, v);
                            }
                        }

                        // Remove Fog (移除雾效)：客户端层不绘制任何雾效（FogRenderer.fogEnabled=false → emptyBuffer）
                        ImGui.checkbox("Remove Fog (移除雾效)", removeFogFlag);
                        final boolean removeFog = removeFogFlag.get(ValueLayout.JAVA_INT, 0) != 0;
                        if (removeFog != lastRemoveFogApplied) {
                            lastRemoveFogApplied = removeFog;
                            FogRenderer.setFogEnabled(!removeFog);
                        }
                    }
                }
            }
            ImGui.endChild();
        }
        ImGui.end();

        // ---------- Player Position（勾选 Teleport Window 后显示） ----------
        if (positionWindowFlag.get(ValueLayout.JAVA_INT, 0) != 0) {
            if (ImGui.begin("Player Position", 0)) {
                // 🔧 默认横向大小扩大 7 倍：等 ImGui 自动适配完成（AutoFit 2 帧）后取默认宽 × 7，只做一次
                if (!playerPosWidthExpanded) {
                    playerPosWidthFrames++;
                    if (playerPosWidthFrames >= 3) {
                        final float w = ImGui.getWindowWidth();
                        if (w > 0.0f) {
                            ImGui.setWindowSize(w * 7.0f, 0.0f);
                            playerPosWidthExpanded = true;
                        }
                    }
                }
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

    /** 应用玩家飞行速度（abilities.flyingSpeed）：客户端本地（移动预测）+ 单人服务端同步包。 */
    private static void applyPlayerSpeed(final Minecraft mc, final float speed) {
        if (mc.player == null) {
            return;
        }
        mc.player.getAbilities().setFlyingSpeed(speed);
        final MinecraftServer server = mc.getSingleplayerServer();
        if (server != null) {
            final UUID uuid = mc.player.getUUID();
            server.execute(() -> {
                for (final ServerPlayer sp : server.getPlayerList().getPlayers()) {
                    if (sp.getUUID().equals(uuid)) {
                        sp.getAbilities().setFlyingSpeed(speed);
                        sp.onUpdateAbilities();
                        break;
                    }
                }
            });
        }
    }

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
