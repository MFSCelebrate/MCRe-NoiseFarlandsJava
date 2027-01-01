package dev.Native;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.file.Path;

/**
 * 🔧 MCRe：ImGui FFM 绑定自检（脱离游戏的 main，headless——不需要 GL 上下文）。
 *
 * <p>用法：{@code java --enable-native-access=ALL-UNNAMED -cp ... dev.Native.ImGuiSelfTest <gameDir>}
 * 流程：解压 Jar 资源 → FFM 加载 libmcre_imgui → CreateContext → 3 帧（begin/text/slider/checkbox/button/end/render）
 * → 打印 draw data 统计（顶点/索引 > 0 即通）→ DestroyContext。
 */
public final class ImGuiSelfTest {
    private ImGuiSelfTest() {
    }

    public static void main(final String[] args) {
        final Path gameDir = Path.of(args.length > 0 ? args[0] : ".");
        System.out.println("platform=" + NativePlatform.key() + " gameDir=" + gameDir);
        if (!ImGui.load(gameDir)) {
            System.out.println("ImGui load failed (no native resource for this platform?)");
            return;
        }
        System.out.println("loaded=true create=" + ImGui.create());
        if (!ImGui.isCreated()) {
            return;
        }
        ImGui.setDisplaySize(1280.0f, 720.0f, 1.0f);
        try (Arena arena = Arena.ofConfined()) {
            final MemorySegment value = arena.allocate(ValueLayout.JAVA_FLOAT);
            value.set(ValueLayout.JAVA_FLOAT, 0, 0.5f);
            final MemorySegment flag = arena.allocate(ValueLayout.JAVA_INT);
            flag.set(ValueLayout.JAVA_INT, 0, 1);
            for (int i = 0; i < 3; i++) {
                ImGui.newFrame(1.0f / 60.0f);
                if (ImGui.begin("MCRe ImGui SelfTest", 0)) {
                    ImGui.text("hello imgui (FFM)");
                    ImGui.separator();
                    ImGui.sliderFloat("value", value, 0.0f, 1.0f);
                    ImGui.checkbox("enable", flag);
                    if (ImGui.button("click")) {
                        ImGui.text("clicked");
                    }
                    ImGui.sameLine();
                    ImGui.text("same line");
                }
                ImGui.end();
                ImGui.render();
                System.out.println("frame=" + ImGui.frameCount() + " lists=" + ImGui.drawListCount()
                        + " vtx=" + ImGui.drawVertexCount() + " idx=" + ImGui.drawIndexCount());
            }
        }
        ImGui.destroy();
        System.out.println("destroyed created=" + ImGui.isCreated());
    }
}
