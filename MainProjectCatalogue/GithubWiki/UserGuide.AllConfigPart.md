# MCRe NoiseFarlands 现有功能总览（ImGui 覆盖层 + WorldMainSettingScreen）

> 基于 2027-01-02 源码整理：`src/common/net/minecraft/client/gui/screens/worldselection/WorldMainSettingScreen.java`
> （1250 行）+ `src/common/net/MinecraftTools/ui/MCReImGuiOverlay.java`（724 行）+ `dev.Native.ImGui`
> 绑定 + `FarLandsConfigStorage`（farlands_config.json）。

---

## 一、WorldMainSettingScreen（世界创建时的「世界自定义设置」界面）

入口：世界创建流程里的「全局配置 / 世界自定义设置」按钮，Screen 标题 `世界自定义设置`，副标题
`§7进行对世界生成器的自定义`。底部有「<=」「=>」翻页、「完成」「取消」按钮 + 页码「第 N / 4 页」+
动态总结栏（`当前配置: 边境之地样式 … | 边境之地位置 …`）。

- 共 **4 页**（PAGE_COUNT = 4），翻页会重建当前页控件（`buildCurrentPageContent`）。
- 配置统一存在 `FarLandsConfigData`，**「完成」写入 `farlands_config.json`**（Gson 整类序列化，
  路径 = 游戏主目录，与 options.txt 同目录；文件不存在时自动写一份默认配置）；启动时
  `Minecraft` 读取并 `WorldReposition.refresh(...)` 生效。
- 所有开关都是 SwitchGrid 行（名称 + 悬停 `withInfo` 介绍）；CycleButton 是「名字: 值」样式。

### 第 1 页（buildPage1Content，默认页）

| 分组 | 控件 | config 字段 / 默认 | 说明 |
|---|---|---|---|
| 噪声插值设置 | 开关「限制返回值」 | `limitReturnValue = false` | 噪声插值把输入坐标量级限制到等级对应的对数范围 |
| | 输入框「限制返回值」 | `limitReturnValueValue = 9.0` | 支持任意实数（含小数，如 -10、9、1145）；开关关闭时隐藏 |
| 边境之地设置 | 开关「启用天空网格」 | `enableSkyGrid = true` | 使边缘之地生成天空网格而不是天空之桥 |
| | 开关「强制生成天空网格」 | `forceSkyGrid = false` | 即使插值前的密度值被限制，也强制生成天空网格 |
| | 开关「渐进式边境之地」 | `progressiveFarlands = false` | 强制让自实现的 lerp 返回 start，不再进行原计算 |
| | 开关「1.18.1 样条外推（不走 CubicSpline.linearExtend）」 | `disableCubicSplineLinearExtend = false` | 改用 1.18.1 的外推公式（端点值 + 斜率×(输入−端点)）；平坦端点遇 ±Inf 得 0×Inf=NaN，复现 1.18.1 渐消之地崩坏链 |
| | 开关「使用 BigDecimal / BigInteger 重写地形」 | `exactTerrainRewrite = false` | 坐标大到 double 失真（约 4 亿格以上）自动切精确运算：消拉伸 + 保留 int 溢出（平面边境之地） |
| 修复类设置 | 开关「修复 在 Float ULP 过大时导致的 生物群系气候通道 精度丢失」 | `fixClimateFloatPrecision = false` | 6 个气候通道 double→float 强转导致远处群系异常；开启后全 double 量化（TargetPoint 仍存 long） |
| | 开关「修复在 33552992 生成区块时的非法状态异常 和 表面噪声与规则崩溃问题」 | `fixChunkOutOfBounds = true` | 解除 1.21.2 起的 `Trying to create chunk out of reasonable bounds` 限制；2026-10-03 起还控制偏移缩放表面噪声/规则的 Bit Length 大缩放溢出修复 |
| | 开关「修复 MineshaftPieces 取平均值导致的 int 溢出崩溃」 | `fixAverageFunctionOverFlow = true` | 取平均值超过 1073741824 时的 int 溢出崩溃 |
| | 开关「修复 末地环」 | `fixEndRings = false` | 修复密度函数 getHeightValue 算距离时的 NaN（关闭保留原版溢出→NaN→末地环） |
| | 开关「§c[无效开关] 修复 在Float精度丢失过大时生成除玩家外实体导致的崩溃」 | `fixFloatOverFlowCrash = true` | 已标注无效开关（原版行为已变） |
| 边境之地位置与样式 | CycleButton「边境之地位置」 | `precisionMode = "32bit"` | 5 选项：Beta（±12550821）/ Vanilla（2^88/171.103）/ Release（2^63/171.103）/ 1.18 Experimental Snapshot 4（1606505088）/ 1.18 Experimental Snapshot 4 (64bit Ver) |
| | CycleButton「边境之地样式」 | `farlandsStyle = "Java-1.18.2+"` | 选项动态来自 `TerrainPipelineRegistry.registered()`（保序）；内置：Java Edition 1.18.2~26.2（vanilla）/ Java Edition 1.18.1 / Java Edition 26.3+ / Java Edition 20w14infinite / Bedrock Edition 0.6.1 / Bedrock Edition 1.17.20+（Bedrock-Edition）；选中 Bedrock-Edition 时禁用「边境之地位置」按钮 |
| （Bedrock-Edition 专属块） | 开关「恢复 基岩版边境之地」 | `restoreMCBEFarlands = false` | 基岩 ImprovedNoise 的 `x − floorf(x)` 不溢出余数 → 开启换成 int 饱和 floor 余数，还原边境之地 |
| | CycleButton「模拟架构」 | `useDArchitectureMathCalculate = "ARMv8 (Java)"` | 4 配置：ARMv8 (Java) / ARMv7 / X86 / X86_64；切换 MCBedrockGenPipeline 噪声计算的模拟架构（BedrockNoiseMath.architectureMode） |
| 扩展设置 | 开关「扩展数据包密度函数字面量限制」 | `expandDatapackValueRange = true` | 把 NOISE_VALUE_CODEC 从 ±1000000 扩展到 ±无限（加载 1.18.1 边境之地数据包等） |
| | 开关「扩展部分噪声取值限制」 | `expandNoiseValueRetrievalLimit = true` | 解除原版部分噪声的取值限制 |
| | 开关「允许玩家坐标为非法值」 | `allowIllegalValuePlayerPosition = true` | 解除玩家坐标非法值检测崩溃 |
| | 开关「模拟饱和溢出」 | `simulatedWraparoundOverflow = false` | 世界生成器部分方法用饱和溢出（向 Integer.MAX_VALUE 钳制），警告不保证不损坏 |
| 控制世界配置 | 开关「不生成结构」 | `disabledStructureSpawn = false` | 无论规则/生成器如何定义总是不生成结构 |
| | 开关「不生成除玩家外任何实体」 | `disabledEntitySpawn = false` | 一律不生成除玩家外实体 |

### 第 2 页（buildPage2Content，标题「地形偏移与缩放」）

| 分组 | 控件 | config 字段 / 默认 | 说明 |
|---|---|---|---|
| 地形生成器偏移缩放 | 开关「启用 世界生成器地形缩放」 | `enabledTerrainScaler = false` | 按 X/Y/Z 缩放因子缩放坐标（推远/拉近边境之地），警告影响所有方块/结构/实体位置 |
| | 输入框 X / Y / Z 轴缩放 | `xWorldScaler / yWorldScaler / zWorldScaler = "1"` | BigDecimal 输入框，支持科学记数法（如 1e50），开关关闭时隐藏 |
| | 开关「启用 世界生成器地形偏移」 | `enabledTerrainOffsets = false` | 按 X/Y/Z 平移坐标（让玩家从远离原点开始） |
| | 输入框 X / Y / Z 轴偏移 | `xWorldOffset / yWorldOffset / zWorldOffset = "0"` | 同上，BigDecimal 输入框 |
| | 开关「允许 地形偏移缩放影响表面噪声与规则」 | `surfaceNoiseOffset = true` | SurfaceSystem/SurfaceRules 是否也应用偏移缩放（关 = UltimateScaler 行为） |
| | 开关「启用 Y 轴扩展偏移」 | `enabledYClampedGradientOffset = false` | YClampedGradient 走偏移；警告开启后 Y 轴不会出现边境之地 |
| | 开关「禁用 Offset 噪声」 | `disableOffsetNoise = false` | 禁用 ShiftedNoise 的 shift_x/y/z（NoOffset 数据包移植），解决渐消之地地形消失 |
| 含水层与岩浆层 | 开关「替换默认流体（海平面以下）」 | `replaceDefaultFluid = false` | 海平面以下默认流体（水）替换为指定方块 |
| | 输入框「默认流体方块 ID（namespace:path）」 | `replaceDefaultFluidBlock = "minecraft:air"` | 字符串输入框（不限长），非法 ID 回退默认 |
| | 开关「替换地底熔岩（Y=-54）」 | `replaceUndergroundLava = false` | 地底熔岩层替换为指定方块 |
| | 输入框「地底熔岩方块 ID（namespace:path）」 | `replaceUndergroundLavaBlock = "minecraft:air"` | 同上 |

### 第 3 页（buildPage3Content，标题「服务端与客户端渲染」）

| 分组 | 控件 | config 字段 / 默认 | 说明 |
|---|---|---|---|
| 区块生成 | 开关「阻止 游戏在区块生成失败时崩溃」 | `preventGenerationFails = false` | 生成出错时右上角弹窗继续运行而不是崩溃 |
| 客户端渲染 / 客户端距离现象 | 开关「基岩版 条纹之地与切片之地」 | `enabledBedrockStripeLands = false` | 按 PE 0.6.1 TileRenderer 算法把绝对方块坐标塞 float32 顶点 → 纯客户端条纹/切片之地 |
| | 开关「修复 2^57 处的区块条纹之地」 | `fixChunkStripeLands = true` | 修复区块渲染在 2^57 精度丢失超过 32 导致的条纹（剔除链相机相对域） |

### 第 4 页（buildPage4Content，标题「调试」）

| 分组 | 控件 | config 字段 / 默认 | 说明 |
|---|---|---|---|
| 多线程 | 开关「断言调试」 | `debugAssertionsMultiThread = false` | 断言当前线程是不是数据 owner，不是就崩溃并输出日志 |
| JDK Unsafe API | 开关「允许 在日志中显示出向量和标量的计算速度」 | `allowVectorAndScalarLog = false` | 日志显示 256bitV 与 256bit 计算速度（启动时跑自测/基准） |

### 页面其它行为

- 每页有标题/副标题（第 1 页默认用屏幕标题「世界自定义设置」+「进行对世界生成器的自定义」；
  currentPage 1 →「地形偏移与缩放」；currentPage 2 →「服务端与客户端渲染」；currentPage 3 →「调试」）；
  换页刷新页码与上下页按钮 active 状态。
- 底部动态总结栏实时显示 farlandsStyle + precisionMode。
- 页面 0 末尾调用 `updateBedrockStyleDependent()`（Bedrock-Edition 时禁用 precisionModeButton）；
  farlandsStyle 在 Bedrock / 非 Bedrock 间切换时重建当前页（显隐 Bedrock 专属块）。
- `onDone()` 把 configData 写入 activeConfig + `FarLandsConfigStorage.save`。

---

## 二、ImGui 覆盖层（MCReImGuiOverlay + dev.Native.ImGui）

### 1. 显示与输入条件

- **显示条件** `isActive(mc)`：已进入世界（`mc.level != null && mc.player != null`）**且打开了 Screen**
  （暂停页 / 聊天框 / 背包等；HUD 阶段 screen==null 不显示；主界面 TitleScreen 有 screen 但
  level==null 也不显示）。未激活时不初始化 ImGui、不喂输入、不吞游戏输入。
- **交互条件**：鼠标未被游戏抓取（有 Screen 打开 / 光标自由）；被抓住时鼠标位置设 -FLT_MAX，
  避免屏幕中心误 hover / 误点。
- **渲染钩子**：
  - OpenGL 路径：`Minecraft.runTick` 中 `windowSurface.blitFromTexture(...)` 之后、
    `swapBuffers` 之前调用 `MCReImGuiOverlay.render(deltaTracker)`（画到窗口后备缓冲 FBO 0）。
  - Vulkan 路径：`VulkanGpuSurface.blitFromTexture` 里 blit 之后、PRESENT_SRC 转换之前调用
    `renderVulkan(cmd, image, imageView, w, h, imageCount, colorFormat)`（首次用 swapchain
    信息做 `ImGui.vulkanInit(...)`，动态渲染 + vkCmdPipelineBarrier）。
- **输入钩子**（返回 true = ImGui 捕获，吞掉游戏输入）：
  - `MouseHandler.onButton` → `onMouseButton`；`MouseHandler.onScroll` → `onScroll`
  - `KeyboardHandler.keyPress` → `onKey`（GLFW 键码映射到 ImGuiKey）；`KeyboardHandler.charTyped` → `onChar`

### 2. 窗口一：`MCRe Quick Config`

- 默认尺寸对齐基岩版开发者窗口：宽 = 13.5% 屏宽、高 = 73.5% 屏高，位置 = (3.7% 屏宽, 8.5% 屏高)，
  `ImGuiCond_Once`；**可自由 resize**（无 NoResize），可折叠、无关闭按钮。
- 顶部：`InputText "Search"`（宽 62% 内容区，实时过滤下面的条目）。
- 滚动区域（BeginChild `##scroll`）：
  - **CollapsingHeader「Player」**（默认收起；搜索框为空或含 "player" 时显示）：
    - 复选框「Teleport Window (快捷传送)」→ 控制 Player Position 子窗口显隐
    - 滑块「Player Speed (玩家速度)」：0.0 ~ 0.25，默认 0.05，满宽；绑定 `abilities.flyingSpeed`：
      客户端 `setFlyingSpeed`（移动预测）+ 单人服务端 `ServerPlayer.setFlyingSpeed` +
      `onUpdateAbilities()` 发包同步；外部改 abilities 时自动回读滑块
    - 复选框「Remove Fog (移除雾效)」（默认关）：`FogRenderer.setFogEnabled(!removeFog)` →
      全 pass 无雾（fogColor.a=0 / start-end MAX_VALUE）

### 3. 窗口二：`Player Position`（勾选 Teleport Window 后显示）

- 默认横向大小 **×7**（等 ImGui AutoFit 完成后第 3 帧取默认宽 × 7，只做一次；之后可自由 resize）。
- 三个输入框：`X` / `Y` / `Z`（单轴 256bit 高精度浮点坐标字符串，支持十进制与科学记数法，
  长度 256）。
- 满宽按钮「Teleport」：
  - 解析：`BigDecimal` → `stripTrailingZeros` → 整数走 `FloatRefactor256.of(BigInteger)` 精确路径，
    小数走 `FloatRefactor256.of(BigDecimal)`（237 位尾数 GRS 最近偶数，不经 double）
  - 传送后三个输入框还原成 `0`
  - 服务端线程：`ServerPlayer.teleportToExact(level, fx, fy, fz, Set.of(), yRot, xRot, true)`
    （帧架构精确位置，不走 double 量化）
  - 解析失败不清空、不传送

### 4. 字体（MC 原版默认字体）

- `setupMcFont(mc)`：读 `textures/font/ascii.png` 位图 alpha 通道 + `mc.font.width` 的 advance 表 →
  `ImGui.setMcFontBitmap(...)` → `ImGui.useMcFont()`；失败保持 ImGui 默认字体。
- 中文/扩展字形：扫 `font/*.json` 的 `unihex`（`hex_file`，zip 或裸 hex，32/64/96/128 位 →
  8/16/24/32 列 × 16 行）+ `textures/font/unicode_page_XX.png`（16×16 格）→
  `ImGui.addMcUnicodeGlyph(...)`；资源缺失静默跳过。
- 字号：MC 位图基准 8px → `cfg.SizePixels = 8 * 1.5f = 12`；每帧 `setFontScale(max(1, fbH/720))`
  （1080p → 1.5x）。
- 显示尺寸：物理像素坐标（DisplaySize = window.getWidth()/getHeight()，framebufferScale = 1）；
  鼠标坐标从 guiScaled 域换算到物理像素。

### 5. 底层 native / 构建

- `dev.Native.ImGui`：FFM（`java.lang.foreign`）downcall 绑定 `libmcre_imgui`（`mcre_imgui.h/.cpp`
  extern "C" 薄封装 + Dear ImGui v1.93.1 + imgui_impl_opengl3 + imgui_impl_vulkan）。
- 加载：`ImGui.load(gameDir)`（NativeExtractor 从 jar 内 `/mcre/natives/<平台键>/` 解压 →
  NativeFfm.loadLibrary 缓存 lookup；失败回退 java.io.tmpdir）。
- 平台键：linux-aarch64 / linux-x64 / android-aarch64 / android-arm / windows-x64 / macos-*；
  CMake 驱动构建（`src-deps/NativeImGui/native/CMakeLists.txt` + `build_all.sh`）。
- GL 后端：`opengl3InitWithProc("#version 330", ImGuiGlProc.stub())`（LWJGL FunctionProvider 解析
  GL 函数地址，Android/MobileGL 必需），失败退回 `opengl3Init`。
- Vulkan 后端：`vulkanInit(instance, physicalDevice, device, queueFamily, queue, imageCount,
  colorFormat, VK_API_VERSION_1_3)`；`vkCmdBeginRenderingKHR` 等用 vkGetDeviceProcAddr 解析（KHR 名优先）。

---

## 三、两套 UI 的关系

- **WorldMainSettingScreen**：世界创建阶段的「世界生成器全局配置」——所有持久化开关都在这里，
  保存到 `farlands_config.json`，影响世界生成 / 渲染 / 服务端行为。
- **ImGui 覆盖层（MCRe Quick Config）**：游戏内（世界内打开任意 Screen 时）的快捷操作层——
  快捷传送（256bit 精确坐标）、玩家飞行速度、移除雾效；不持久化（每次会话内）。
- 二者共用同一套 256bit 数值体系（`FloatRefactor256`）与 `dev.Native` FFM 基建。
