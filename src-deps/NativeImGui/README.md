# NativeImGui（MCRe 独立 src 根）

`src-deps/NativeImGui/main` 是 MCRe 的 native 引导 + FFM 绑定源根（已挂进 `build.gradle` 的 main sourceSet）。
`src-deps/NativeImGui/native` 是 C++ 侧：Dear ImGui（vendored）+ extern "C" 薄封装 + 多平台编译脚本。

## Java 包 `dev.Native`

| 类 | 职责 |
|---|---|
| `NativePlatform` | `os.name` / `os.arch`（+ `os.version` 含 android → Android）→ 平台键（`android-aarch64` / `android-arm` / `linux-aarch64` / `linux-x64` / `windows-x64`）+ 动态库文件名 |
| `NativeExtractor` | 把 Jar 内嵌的 native 从 `/mcre/natives/<平台键>/<库文件>` 解压到 `<gameDir>/natives/<平台键>/`（临时文件 + 原子移动；已存在且大小相同跳过） |
| `NativeFfm` | FFM 加载层：`SymbolLookup.libraryLookup(path, Arena)` 加载 .so/.dll/.dylib、`downcall(...)` 建方法句柄、`probe()` 用 libc strlen 做 FFM 自检 |
| `NativeBootstrap` | 启动引导（`Main.main` 解析 `--gameDir` 后调用）：解压内嵌 native + FFM 自检（失败只告警） |
| `ImGui` | Dear ImGui 的 FFM 绑定（create/destroy、newFrame/render、输入、begin/end/text/button/slider/checkbox、inputText/beginChild/collapsingHeader/buttonEx、draw data 统计、OpenGL3 后端） |
| `ImGuiGlProc` | FFM upcall stub：把 LWJGL 的 `GL.getFunctionProvider().getFunctionAddress` 暴露给 imgui 的 gl3w loader（`opengl3InitWithProc`） |
| `NativeSelfTest` / `ImGuiSelfTest` | 脱离游戏的 main 自检（ImGuiSelfTest 是 headless：不需要 GL 上下文） |

## C++ 侧 `native/`

- `imgui/`：Dear ImGui v1.93.1（MIT，ocornut/imgui）+ `backends/imgui_impl_opengl3.*` + `backends/imgui_impl_vulkan.*`
- `mcre_imgui.h` / `mcre_imgui.cpp`：extern "C" 薄封装（所有函数只用 int / float / const char* / 指针）
- `build_all.sh [输出目录]`：编译全部平台动态库（默认输出 `<repo>/build/native/<平台键>/<库>`）
  - `linux-x64` / `linux-aarch64`：g++（或 x86_64-linux-gnu-g++ / aarch64-linux-gnu-g++ 交叉）
  - `android-aarch64` / `android-arm`：NDK（`ANDROID_NDK_HOME`；x86_64 宿主用 NDK prebuilt clang，其他宿主用系统 clang + NDK sysroot）
    - 关键 flag：`--target=<triple> --sysroot=... --rtlib=compiler-rt -resource-dir=... -lunwind -lGLESv3`
    - Android 上 imgui_impl_opengl3 自动走 `IMGUI_IMPL_OPENGL_ES3`（GL 符号来自 NEEDED `libGLESv3.so`）
  - `windows-x64`：mingw-w64（`x86_64-w64-mingw32-g++ -shared -static-libgcc -static-libstdc++` → `mcre_imgui.dll`）
  - Vulkan 后端（imgui_impl_vulkan）：脚本做「编译+链接 -lvulkan 小测试」，通过才加 `-DMCRE_IMGUI_WITH_VULKAN=1` + imgui_impl_vulkan.cpp + `-lvulkan`（Android NDK sysroot 自带；Linux 需 libvulkan-dev）
  - 缺工具链 → 跳过该目标（打印 skipped）；`MCRE_NATIVE_REQUIRE_ALL=1` → 缺目标直接失败（CI 用）
  - macOS 需要 macOS SDK / osxcross，不在脚本范围

## 构建与打包

- Gradle 任务 `buildNatives`（Exec）调用 `build_all.sh` → 输出 `build/native/<平台键>/<库>`
- `jar` 任务依赖 `buildNatives`，把 `build/native/` 打进 jar 的 `mcre/natives/<平台键>/`
  - ⇒ **`src/resources/mcre` 不再放预编译库**（大佬已删）
  - Jar 内布局：`mcre/natives/android-aarch64/libmcre_imgui.so`、`mcre/natives/linux-x64/libmcre_imgui.so`、`mcre/natives/windows-x64/mcre_imgui.dll` …
- CI（`.github/workflows/build.yml` 的 build job）：apt 装 `g++-aarch64-linux-gnu` / `g++-mingw-w64-x86-64` / `clang` / `lld`，下载 NDK r27d，设 `ANDROID_NDK_HOME` + `MCRE_NATIVE_REQUIRE_ALL=1`

⚠️ glibc 的 linux-* 与 bionic 的 android-* **不能互换**（NEEDED 分别是 libc.so.6 / libc.so）。
Android 判定：`os.version` 含 `Android`（Zalith 启动器：os.name=Linux、os.version=Android-14）。

当前内嵌库基名列表：`NativeBootstrap.LIBRARIES = {"mcre_imgui"}`。
没有资源时 `NativeExtractor.extract` 返回 `null`（正常，游戏照常跑）。

## 运行时要求

- JVM 带 `--enable-native-access=ALL-UNNAMED`（`MainProjectCatalogue/MinecraftVersionJson/26.2*/26.2-Permanent*.json` 已带）
- 加载库的 Arena 必须是进程级的（`NativeFfm.LIBRARY_ARENA`，永不 close）
- ImGui 只能在渲染线程调用；OpenGL3 后端要求 GL 上下文当前
- Android 上 `ImGui.load(gameDir)` 若从 gameDir（/storage/emulated/0，FUSE 不可执行）加载失败会自动回退 `java.io.tmpdir`（应用 cache）
- headless（无渲染后端）时 `mcre_imgui_new_frame` 会自动构建字体图集（1.93 的 TexIsBuilt 断言）
- 游戏内接入见 `net.MinecraftTools.ui.MCReImGuiOverlay`（Main Window (MCRe) / Player Position / Teleport）：
  - 渲染钩子：`Minecraft.runTick` 的 `windowSurface.blitFromTexture` 之后（FBO 0，swapBuffers 前）
  - 输入钩子：`MouseHandler.onButton/onScroll` + `KeyboardHandler.keyPress/charTyped`（WantCapture 时吞掉）
  - GL 后端用 `ImGui.opengl3InitWithProc("#version 330", ImGuiGlProc.stub())`（Android 上 imgui_impl_opengl3.h 已打补丁不再自动走 ES3）
  - Vulkan 后端：`VulkanGpuSurface.blitFromTexture` 在 blit 之后调 `MCReImGuiOverlay.renderVulkan(cmd, image, imageView, w, h, imageCount, format)`（blit 后 image 处于 TRANSFER_DST，bridge 内做 →COLOR_ATTACHMENT→动态渲染→PRESENT_SRC）；swapchain image 的 VkImageView 由 VulkanGpuSurface 维护；GL 路径的 `render()` 在 Vulkan 后端直接 return

## 自检

```
java --enable-native-access=ALL-UNNAMED -cp "build/libs/modified.jar:<slf4j>" dev.Native.ImGuiSelfTest <gameDir>
```
（`modified.jar` 里带 `mcre/natives/<平台键>/`，NativeExtractor 直接从 classpath 解压）
