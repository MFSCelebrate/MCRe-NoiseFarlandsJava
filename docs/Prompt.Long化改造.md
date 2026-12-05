# 提示词：MCRe NoiseFarlandsJava —— 真正 Long 化 / 突破 32 位坐标极限（委托开发用）

> 用法：把下面 `====` 之间的全文原样发给开发者代理。**第一轮只让它出计划，不让它碰代码。**

====

这是一份我的世界改版 **MCRe NoiseFarlandsJava**（Minecraft Java **26.2** 的整包源码替换改版），我需要你把它**真正 Long 化**：让世界坐标突破 32 位整数限制（并为突破 64 位整数限制留出通路），同时**不破坏任何现有玩法**、玩家能正常玩、世界稳定，并且**顺手把改动的性能开销优化掉**。

---

## 0. 交付方式（硬性要求，请严格遵守）

- **本轮只做「调研 + 计划」，不要修改任何文件**：不写代码、不改配置、不跑构建、不新增测试。
- 计划必须包含：
  1. **现状测绘**（带 `文件:行号` 与**数量**，不要只写描述）；
  2. **分阶段迁移顺序**（每阶段一个可独立验证、可独立提交的切片，说明为什么是这个顺序）；
  3. **每阶段的验收标准 + 测试方案**（用本项目自带的单元测试 / 功能性测试体系）；
  4. **风险清单 + 回滚策略**（无 git 的环境下如何自建备份）；
  5. **性能影响评估**：哪些热路径会退化（分配、equals/hashCode、序列化、噪声采样）、**怎么量化**、**怎么优化**；
  6. **"哪些地方必须保留 int 语义"的分类表**（局部坐标、数组下标、cell 内偏移、16/32 对齐的分区键、NBT 的 int 字段……）。
- 计划写完**停下来等我的确认**，我放行后再进入第 1 阶段。
- 如果你读到的代码现状与我的描述冲突：**以你读到的代码为准**，并在计划里明确指出冲突点，不要迎合我的描述。
- 不确定的地方不要猜，写进计划的"待澄清问题"清单。

---

## 1. 项目是什么（你需要知道的背景）

- **Minecraft Java 26.2 的整包改版**，不是 mod：**没有 Mixin 基建**，所有改动都是直接改源码。
- Java **25**、Gradle + Fabric Loom；分支 `26.2-Permanent`。
- **多根源码布局**（根 ↔ 包名必须镜像）：

  | 源根 | 内容 |
  |---|---|
  | `src/common` | `net.minecraft.*`（主游戏源码）、`com.mojang.*`、`net.MinecraftTools.*`（改版自有库） |
  | `src-deps/Core` | `com.mojang.*` 的第三方依赖副本（brigadier/authlib/datafixerupper 等） |
  | `src-testinfrastructure/common` | `test.DebugAssertions.*`（线程归属断言等测试基建） |
  | `src-unittest/test` | **单元测试**（纯逻辑，不依赖 MC 运行时） |
  | `src-functest/test` | **功能性测试**（依赖 MC 运行时，需要 `Bootstrap.bootStrap()`） |

  两个测试源集各带一份 `resources/assets/minecraft/lang/en_us.json`（**缺了会在 `CreativeModeTabs.validate` 处 NPE，报错完全不指向根因**）。

- **改版的自有数学库**（做坐标/精度改造时优先复用，不要另造轮子）：
  - `src/common/net/MinecraftTools/Math/_256bit_Refactoring/` —— `IntRefactor256`（256 位整数）、`FloatRefactor256`（**237 位尾数的二进制浮点**，SoftFloat 风格固定 320 位工作区）、`DynamicNumber`、`MathHelperRefactor`；
  - `src/common/net/MinecraftTools/Math/DynamicAccuracy/` —— 自研 `BigInteger` / `BigDecimal`（**零 `java.math` 依赖**；算法阶梯齐全：Karatsuba / Toom-Cook / Knuth D / Burnikel-Ziegler / Montgomery / Schönhage）。
  - ⚠ **自研大数库优先于 `java.math`**（红线）。
- **已有的一小块"高精度坐标"成果（不要重复造）**：
  - `src/common/net/MinecraftTools/precision/PrecisePosition.java` —— 玩家/摄像机的精确位置：`FloatRefactor256` 精确值 + `double` 投影缓存 + **帧架构**（锚点 `IntRefactor256` + 局部 `double ∈ [0,1)`），提供 `anchor / local / oldAnchor / oldLocal / frameDelta / lerpLocal / cellCoord`；
  - `Entity` 侧：`precisePosition` 字段 + `usesPrecisePosition()` 钩子（默认 false，`Player` 覆写 true）+ `getPrecisePosition()` + `teleportToExact(...)`；`getX/getY/getZ` 返回**投影**，`move()` 的写回走「精确累加 → `setPos(投影)`」；
  - `Camera` 的插值起点读精确旧位置；调试屏 XYZ / XYZ(Camera) 已显示精确坐标；`/tp` 已支持高精度输入（`PreciseCoordinates` / `PreciseVec3Argument`，`location` 参数是 `StringArgumentType.greedyString()`）。
  - **帧架构的语义**：精度活在"精确值"里，`double` 只是投影；**所有差值 / 插值 / 碰撞都必须在帧内做**（两个世界量级 `double` 相减会被 ulp 吞掉）。

---

## 2. 目标（按优先级）

1. **突破 32 位整数坐标限制**：世界坐标（方块 / section / 区块）不再受 `int` 的 ±2^31 格限制；
2. **为突破 64 位整数限制留出通路**（架构上不要把"long 就是终点"写死；坐标密集计算处要能换到 `IntRefactor256` / `DynamicAccuracy.BigInteger`）；
3. **玩法与稳定性零回归**：世界可正常生成、玩家可正常移动/战斗/建造、结构与生物群系正常、存档可读可写、联机同步正常；
4. **性能不退化**（并在可接受范围内**优化**）：坐标对象化带来的分配、哈希、序列化开销要逐项量化并处理；
5. **不破坏改版已有的扩展功能**（偏移缩放、窗口化分层生成、多线程 worldgen、地形管线、调试屏、命令系统等）。

---

## 3. 现状测绘（我已知的，请核实并补全）

### 3.1 已经完成的部分

| 对象 | 现状 |
|---|---|
| `net.minecraft.world.level.ChunkPos` | **已是 `record(long x, long z)`**（改版对象化版：移除了原版 `pack()` 的 32+32 打包，`equals/hashCode` 按坐标相等） |
| `net.minecraft.core.SectionPos` | 继承 `Vec3i`（主字段仍是 `int`），但**已有 long 访问器**：`minBlockXLong/minBlockYLong/minBlockZLong`、`centerXLong/centerYLong/centerZLong` |
| `LevelChunk` / `ChunkAccess` 的方块访问 | ⚠ **仍是 int**：`getBlockState(BlockPos)`（BlockPos 内部 int）、`getFluidState(int x, int y, int z)` —— 区块访问层**没有任何 long 坐标 API** |
| 渲染层 | `SectionRenderDispatcher.RenderSection.renderOrigin` 用 `long[3]`；绘制时按 `(int)(renderOffset − camFloor)` 做**相机相对**（避免大坐标下的 float 精度问题） |
| 玩家 / 摄像机坐标 | 256bit + 帧架构（见 §1） |
| 密度函数精确坐标通道 | `DensityFunction.FunctionContext` 已有**默认方法** `blockXExact / blockYExact / blockZExact`（返回自研 `BigDecimal`，默认回落 int → 零侵入）；`NoiseChunk` 覆写为「精确区块原点（十进制串）+ 区块内偏移」 |
| 窗口化分层生成 | `WINDOW_SECTIONS=34`、`allSections` / `windowSections` / `moveWindowTo`；服务端由玩家 tick 驱动；**渲染层绝不接窗口移动**（这是已定的红线） |

### 3.2 还没做的部分（重点）

| 对象 | 现状 |
|---|---|
| `net.minecraft.core.Vec3i` | `private int x, y, z` —— **所有坐标类的根** |
| `net.minecraft.core.BlockPos` | 继承 `Vec3i` → 仍是 `int` |
| `net.minecraft.core.SectionPos` | 继承 `Vec3i` → 主字段仍是 `int`（只有附加的 long 访问器） |
| 密度函数上下文 | `FunctionContext.blockX()/blockY()/blockZ()` 仍返回 `int` → **采样坐标天花板 ±2^31 格**（这是"平面边境之地"的直接成因） |
| 区块访问层 | `LevelChunk.getBlockState(BlockPos)` / `getFluidState(int x, int y, int z)` → **全 int**；`ChunkAccess` 没有 long 坐标 API |
| `NoiseChunk` 内部 | `cellStartBlockX` 等仍 `int`；另有 `exactChunkMinBlockX`（十进制串） |
| 网络协议 | 至少 **13 处包**仍用 `writeInt/readInt` 存区块坐标（如 `ClientboundLevelChunkWithLightPacket`） |
| 存档分区 | `RegionFileStorage.getRegionFile` 用 `ChunkPos.getRegionX/getRegionZ`（`>> 5`）→ 区域文件名仍是 int 分区 |
| 下游调用点 | 大量 `(int)` 强转 / `& 15` / `>> 4` 之类的位运算假设（`grep -rnE "\(int\)[^;]*\.(getX|getY|getZ|x|y|z)\(\)"` 目前约 **25 处显式强转**，但**隐式依赖 int 语义的地方远不止这些**——那才是你要测绘的重点） |

### 3.3 你必须回答的问题（写进计划）

1. **爆炸半径**：`Vec3i` 的 `int → long` 改起来，到底会牵动多少个签名 / 调用点 / codec / stream codec？请给**分层的数量统计**（`net.minecraft.core` / `net.minecraft.world.level` / `net.minecraft.network` / `net.minecraft.server.level` / `net.minecraft.client` …）。
2. **语义分类表**：把"坐标相关的 int"分成三类并给出判据：
   - **必须保持 int**：数组下标、cell/section 内局部偏移（`& 15`）、16/32 对齐的分区键、NBT 的 `int` 字段、渲染顶点局部坐标、协议里的 `VarInt` 相对量……
   - **应当变 long**：绝对方块坐标、section 坐标、区块坐标、区块存储键、光照层键、结构包围盒、寻路节点坐标……
   - **需要更大整数**：密度函数采样坐标（`int` → ?）、世界原点/缩放后的坐标、玩家精确坐标（已是 256bit）。
3. **协议层怎么扩**：`int` 坐标的包怎么办？直接换 `VarLong`（会破坏与原版客户端的兼容）还是自定义 payload？给出取舍与影响面。
4. **存档分区怎么扩**：区域文件名（`r.X.Z.mca`）在区块坐标超过 2^27 之后怎么排布？旧存档怎么兼容？
5. **密度函数上下文的 int 天花板怎么拆**：现有的 `blockXExact()`（BigDecimal 通道）是**扩展**还是**替换**？两种方案的性能与复杂度差异？
6. **坐标对象化的开销**：`BlockPos` / `Vec3i` 是可变对象（`Vec3i` 的字段是 `private int x,y,z`），改 long 之后**每次坐标运算的分配成本**、**哈希/等值**、**序列化**分别怎么变？怎么量化（给出基准测试方案）？
7. **与已有的 256bit 玩家坐标 / 帧架构如何统一**：不要出现"两套坐标体系"（一套 long、一套 256bit 帧）互相转换的混乱。
8. **哪些地方"看起来是 int 但其实语义是 32 位就够"**：例如光照层的 section 索引、噪声 cell 的局部索引、结构占位符……给出保留清单。

---

## 4. 测试体系（做每个功能时都要配套测试，这会帮助你实测）

- **单元测试**：`src-unittest/test/*UnitTests.java`（纯逻辑，不依赖 MC 运行时）；**功能性测试**：`src-functest/test/*Tests.java`（依赖 MC 运行时）。
- **详细创建方法见 `MainProjectCatalogue/GithubWiki/Project.FuncAndUnitTest.md`**（这是 GitHub Wiki 的一部分，务必先读）。
- 约定：
  - 同包 `test`，靠类名后缀不撞类（`XxxUnitTests` / `XxxTests`）；
  - 单元测试源集**不进 jar**；`test` 进 build（硬门禁），`functest` 是独立 task（只编译不运行）；
  - MC 系测试必须在 classpath 根有 `/assets/minecraft/lang/en_us.json`（两个源集各已有一份）；
  - 桩 API 必须补齐真 JUnit 的重载（例如 `assertEquals(double,double,String)`），否则编译报 "no suitable method"；
  - 行为测试成本太高时，可以做**源码级约定断言**（例如断言某个方法必须用 `setPos` 而不是 `setPosRaw`）——本项目已有这种先例（`EntityPositionWritebackTests`）。
- **CI 三步**：`Tests` 组（残留 Patch Diff 检查，覆盖 5 个源根）→ `gradlew build` → `gradlew functest`。

---

## 5. 环境与命令

```bash
cd /workspace
export JAVA_HOME=/usr/lib/jvm/java-25-openjdk-arm64        # 本地 JDK 25.0.3；CI 用 25.0.5 Temurin
CP="$(find /root/.gradle/caches/modules-2/files-2.1 -name '*.jar' ! -name '*sources*' ! -name '*javadoc*' | tr '\n' ':')"
# 多根定向编译（**优先用它**，沙盒里 gradle 要 19~25 分钟）
javac -encoding UTF-8 -nowarn -d /tmp/out -cp "$CP" \
  -sourcepath "src/common:src-deps/Core:src-testinfrastructure/common:src-unittest:src-functest" <文件...>
```

坑（务必记住）：
- **`/tmp` 会被清** → JUnit API 桩 + 反射 runner 已挪到 **`/workspace/tmp/junit-stub`**（编译产物 `tmp/junit-stub-out`，入口 `MiniRunner`）；
- **`/workspace` 不是 git 仓库（无 `.git`）** → 不能 `git diff` / 回滚 → **批量改动前必须自建备份**；
- 沙盒 DNS 时断时续 → Maven 拉包失败时改用已缓存的 jar；
- 编译验证要看 `BUILD SUCCESSFUL/FAILED` 字样，**不要只 grep "error"**（曾因此漏报过一次失败）。

---

## 6. 红线与纪律（违反即返工）

1. **偏移缩放必须走 `WorldReposition` 重定向体系**（不要引入别的缩放语义）。
2. **渲染层绝不接窗口移动**（窗口体系由服务端玩家 tick 驱动）。
3. **诊断类开关默认关**。
4. **自研大数库优先于 `java.math`**。
5. **最小改动量、单 commit 干一件事**；改 vanilla 可见性（`private → public`）比新开 getter 改动更小，但要写清原用途。
6. **批量正则替换前必须 dry-run + 对照原件**（历史上被贪婪正则坑过两次：`putInt` 白名单替换、`grep` 批量改坏）。
7. `common` 类读 client 配置（`WorldMainSettingScreen.FarLandsConfigData.activeConfig`）是本改版**既有模式**（见 `ChunkMap` / `TeleportCommand`）。
8. `@Nullable` 在本项目要写成 `private @Nullable X x;`（位置不同会报 "type annotation not expected here"）。
9. `BigInteger.and()` 不接 `long`（要用 BigInteger 掩码）。

**已知历史事故（别重蹈）**：
- 贪婪正则把 `putInt("x", pos.getX())` 改成三参（`ValueOutput.putInt` 只有两参）；
- 帧的 floor 语义写反（截断向零对正数已是 floor）→ 锚点大 1 → 位移差整整 1.0；
- `AABB` 只在 `setPos` 重建（`setPosRaw` 不重建）→ 碰撞箱停在旧位置；
- `PalettedContainer.write` 内部会 acquire/release → **序列化路径也是写操作**，必须纳入写入仲裁（发包时与分带 fill 相撞会崩）；
- `Entity.move()` 的精确写回必须用 `setPos`（不能 `setPosRaw`），否则 AABB 不更新。

---

## 7. 怎么拿到代码

- 改版代理下载直链（zip）：
  `https://v6.gh-proxy.org/https://github.com/MFSCelebrate/MCRe-NoiseFarlandsJava/archive/refs/tags/nightly.zip`
- git clone：
  `git clone https://v6.gh-proxy.org/https://github.com/MFSCelebrate/MCRe-NoiseFarlandsJava.git`
- 主分支：`26.2-Permanent`；测试体系与 Wiki 指南在仓库内（`src-unittest/`、`src-functest/`、`MainProjectCatalogue/GithubWiki/Project.FuncAndUnitTest.md`）。

---

## 8. 你的第一个交付物

一份**不改代码**的《真正 Long 化改造计划》，包含：
①现状测绘表（带文件:行号 + 数量）；②语义分类表（必须保留 int / 应变 long / 需要更大整数）；③分阶段迁移顺序（每阶段：改动面 / 验收标准 / 测试 / 性能影响 / 回滚方式）；④风险清单；⑤待澄清问题；⑥性能优化方案（哪些热路径、怎么量化、怎么优化）。

写完停下，等我确认。

====
