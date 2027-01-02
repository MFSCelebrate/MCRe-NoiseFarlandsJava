package net.minecraft.client.gui.screens.worldselection;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import dev.JDKsArbitraryPrecision.BigDecimal;
import net.MinecraftTools.terrain.pipeline.TerrainPipeline;
import net.MinecraftTools.terrain.pipeline.TerrainPipelineRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.CycleButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineTextWidget;
import net.minecraft.client.gui.components.ScrollableLayout;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.layouts.HeaderAndFooterLayout;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.levelgen.WorldReposition;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jspecify.annotations.Nullable;

/**
 * 🔥 MCRe NoiseFarlands —— 世界主要设置界面
 *
 * <p>将 FarLandsTraveler 模组的所有配置项移植到世界创建流程中， 允许玩家在创建世界时直接配置边境之地相关参数。
 *
 * @author MCRe NoiseFarlandsJava
 * @since 2026-08-04
 */
@OnlyIn(Dist.CLIENT)
public class WorldMainSettingScreen extends Screen {

    // ==================== 界面布局常量 ====================
    private static final int CONTENT_WIDTH = 320;
    private static final int SCROLL_AREA_MIN_HEIGHT = 130;

    private final Screen parent;
    private final WorldCreationContext settings;

    // ==================== 配置数据 ====================
    private final FarLandsConfigData configData;

    /** 进入界面时「基岩版 条纹之地与切片之地」的值（用于判断是否需要强制重编译区块网格） */
    private final boolean initialEnabledBedrockStripeLands;
    /** 🔧 MCRe：进入界面时「修复 2^57 处的区块条纹之地」的值（切换需重建渲染窗口/遮挡图 storage） */
    private final boolean initialFixChunkStripeLands;

    // ==================== 布局组件 ====================
    private final LinearLayout scrollContent = LinearLayout.vertical().spacing(6);
    private final HeaderAndFooterLayout layout = new HeaderAndFooterLayout(this);
    private @Nullable ScrollableLayout scrollArea;

    /** "限制返回值"启用时显示的整数输入框（null 表示尚未在 init() 中创建） */
    private @Nullable EditBox limitValueInput;

    // 🔧 MCRe：第二页「地形偏移与缩放」输入框引用——开关启用时显示，关闭时收起
    private @Nullable EditBox xWorldScalerInput;
    private @Nullable EditBox yWorldScalerInput;
    private @Nullable EditBox zWorldScalerInput;
    private @Nullable EditBox xWorldOffsetInput;
    private @Nullable EditBox yWorldOffsetInput;
    private @Nullable EditBox zWorldOffsetInput;

    // 🔧 MCRe：第二页「流体替换」方块 ID 输入框引用——开关启用时显示，关闭时收起
    private @Nullable EditBox replaceDefaultFluidBlockInput;
    private @Nullable EditBox replaceUndergroundLavaBlockInput;

    // 🔧 MCRe 地形管线系统（MinecraftChunkPyramid）：管线选择按钮 + 联动禁用的边境之地两按钮
    private CycleButton<String> precisionModeButton;
    private CycleButton<String> farlandsStyleButton;
    // 🔧 MCRe「模拟架构」按钮（Bedrock-Edition 专属块，边境之地样式同款 CycleButton）
    private CycleButton<String> architectureButton;

    // ==================== 分页状态 ====================
    /** 当前页码（0 起），进入界面默认为第一页 */
    private int currentPage = 0;

    /** 总页数（1=世界自定义、2=地形偏移与缩放、3=服务端、4=调试） */
    private static final int PAGE_COUNT = 4;

    private @Nullable Button prevPageButton;
    private @Nullable Button nextPageButton;
    private @Nullable StringWidget titleWidget;
    private @Nullable StringWidget subtitleWidget;
    private @Nullable StringWidget pageNumberWidget;

    // ==================== 构造函数 ====================
    public WorldMainSettingScreen(final Screen parent, final @Nullable WorldCreationContext settings) {
        super(Component.literal("世界自定义设置"));
        this.parent = parent;
        this.settings = settings;
        // 🔧 MCRe：从 options.txt 同目录的 farlands_config.json 加载上次保存的全局配置
        this.configData = FarLandsConfigStorage.load(Minecraft.getInstance().gameDirectory);
        this.initialEnabledBedrockStripeLands = this.configData.enabledBedrockStripeLands;
        this.initialFixChunkStripeLands = this.configData.fixChunkStripeLands;
    }

    /** 便捷构造函数：用于主菜单直接打开，无需 WorldCreationContext */
    public WorldMainSettingScreen(final Screen parent) {
        this(parent, null);
    }

    // ==================== 初始化 ====================
    @Override
    protected void init() {
        // 标题放在 header（存为字段以便换页时更新文案）
        LinearLayout header = LinearLayout.vertical().spacing(4);
        header.defaultCellSetting().alignHorizontallyCenter();
        this.titleWidget = new StringWidget(this.title.copy().withStyle(ChatFormatting.BOLD), this.font);
        header.addChild(this.titleWidget);
        this.subtitleWidget = new StringWidget(
        Component.literal("§7进行对世界生成器的自定义"),
        this.font
        );
        header.addChild(this.subtitleWidget);
        this.pageNumberWidget = new StringWidget(Component.literal(""), this.font);
        header.addChild(this.pageNumberWidget);
        this.layout.addToHeader(header);

        // 主体内容：滚动面板
        this.buildCurrentPageContent();
        this.scrollArea = new ScrollableLayout(this.minecraft, this.scrollContent, SCROLL_AREA_MIN_HEIGHT);
        this.scrollArea.setMinWidth(CONTENT_WIDTH);
        this.layout.addToContents(this.scrollArea);

        // 底部按钮：上一页 + 完成 + 取消 + 下一页
        LinearLayout footer = this.layout.addToFooter(LinearLayout.horizontal().spacing(8));
        this.prevPageButton = footer.addChild(Button.builder(
                Component.literal("<="),
                button -> this.switchPage(-1)
        ).size(75, 20).build());
        footer.addChild(Button.builder(
                Component.literal("完成"),
                button -> this.onDone()
        ).build());
        footer.addChild(Button.builder(
                Component.literal("取消"),
                button -> this.onClose()
        ).build());
        this.nextPageButton = footer.addChild(Button.builder(
                Component.literal("=>"),
                button -> this.switchPage(1)
        ).size(75, 20).build());

        // 统一注册所有组件
        this.layout.visitWidgets(x$0 -> this.addRenderableWidget(x$0));
        this.updatePageState();
        this.repositionElements();
    }

    // ==================== 构建滚动内容（按页分发） ====================

    private void buildCurrentPageContent() {
        this.scrollContent.removeChildren();
        this.scrollContent.defaultCellSetting().alignHorizontallyCenter();
        switch (this.currentPage) {
            case 0 -> this.buildPage1Content();
            case 1 -> this.buildPage2Content();
            case 2 -> this.buildPage3Content();
            case 3 -> this.buildPage4Content();
            default -> {}
        }
    }

    // 第 1 页：世界自定义设置（原内容）
    private void buildPage1Content() {
        this.scrollContent.defaultCellSetting().alignHorizontallyCenter();

        // ========== 第一组：噪声插值设置 ==========
        this.scrollContent.addChild(this.createSectionHeader(
                Component.literal("§u§l噪声插值设置")
        ));

        // 1. 限制返回值（开关）——绑定 configData.limitReturnValue，切换时联动下方输入框显隐
        SwitchGrid.Builder limitReturnBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20)
                .withRowSpacing(4);
        limitReturnBuilder.addSwitch(
                Component.literal("限制返回值"),
                () -> this.configData.limitReturnValue,
                val -> {
                    this.configData.limitReturnValue = val;
                    if (this.limitValueInput != null) {
                        // 联动：开启时显示输入框，关闭时隐藏（并把高度置 0 让布局收回占位）
                        this.limitValueInput.setVisible(val);
                        this.limitValueInput.setHeight(val ? 20 : 0);
                        this.repositionElements();
                    }
                }
        ).withInfo(Component.literal("启用后，噪声插值将把输入坐标量级限制到等级对应的对数范围，等级支持任意数值（含小数，例如 -10、9、1145）"));
        this.scrollContent.addChild(limitReturnBuilder.build().layout(), s -> s.paddingHorizontal(10));

        // 2. 限制返回值的输入框（仅在开关启用时显示，宽度 = 滚动面板宽 - 7px，居中顶住面板）
        this.limitValueInput = new NumberOnlyEditBox(
        this.font, 0, 0, CONTENT_WIDTH - 7, 20, Component.literal("限制返回值")
        );
        this.limitValueInput.setValue(WorldMainSettingScreen.formatLimitValue(this.configData.limitReturnValueValue));
        this.limitValueInput.setResponder(val -> {
            if (val.trim().isEmpty()) {
                return; // 空输入不写入配置
            }
            try {
                this.configData.limitReturnValueValue = Double.parseDouble(val.trim());
            } catch (NumberFormatException ignored) {
            }
        });
        this.limitValueInput.setVisible(this.configData.limitReturnValue);
        this.limitValueInput.setHeight(this.configData.limitReturnValue ? 20 : 0);
        this.scrollContent.addChild(this.limitValueInput);

        this.scrollContent.addChild(this.createSectionHeader(
                Component.literal("§d§l边境之地设置")
        ));

        // 3. 启用天空网格（开关）
        SwitchGrid.Builder skyGridBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20)
                .withRowSpacing(4)
                .withInfoUnderneathUnlimited(false);
        skyGridBuilder.addSwitch(
                Component.literal("启用天空网格"),
                () -> this.configData.enableSkyGrid,
                val -> this.configData.enableSkyGrid = val
        ).withInfo(Component.literal("使边缘之地生成天空网格而不是天空之桥"));
        skyGridBuilder.addSwitch(
                Component.literal("强制生成天空网格"),
                () -> this.configData.forceSkyGrid,
                val -> this.configData.forceSkyGrid = val
        ).withInfo(Component.literal("即使插值前的密度值被限制，也强制生成天空网格"));
        skyGridBuilder.addSwitch(
                Component.literal("渐进式边境之地"),
                () -> this.configData.progressiveFarlands,
                val -> this.configData.progressiveFarlands = val
        ).withInfo(Component.literal("强制让自实现的 lerp 方法返回 start，不再进行原计算"));
        skyGridBuilder.addSwitch(
                Component.literal("1.18.1 样条外推（不走 CubicSpline.linearExtend）"),
                () -> this.configData.disableCubicSplineLinearExtend,
                val -> this.configData.disableCubicSplineLinearExtend = val
        ).withInfo(Component.literal(
                "§e让整个世界生成器链不使用 CubicSpline.linearExtend 的「端点斜率为零时\n"
                        + "§e直接返回端点值」捷径，改用 1.18.1 的外推公式：\n"
                        + "§f  端点值 + 端点斜率 × (输入 − 端点位置)\n"
                        + "§b气候噪声输出为 ±Infinity 时，平坦端点会得到 0 × Infinity = NaN，\n"
                        + "§bNaN 沿最终密度与网格插值传播 —— 这正是 1.18.1 在 32 位坐标极限附近\n"
                        + "§c「渐消之地只有几百格」的成因链末环（1.19.2 起才有 linearExtend 保护，\n"
                        + "§7实测能把渐消距离从 504 格拉到 607908 格）。\n"
                        + "§7默认关闭（= 26.2 原版行为，零变化）。"
        ));
        skyGridBuilder.addSwitch(
                Component.literal("使用 BigDecimal / BigInteger 重写地形"),
                () -> this.configData.exactTerrainRewrite,
                val -> this.configData.exactTerrainRewrite = val
        ).withInfo(Component.literal(
                "§e用精确运算消除地形拉伸（「每 2ⁿ 变化一次」的台阶）\n"
                        + "§f原理：原版噪声用 double（53 位尾数），坐标一大就会出现\n"
                        + "§71) ULP 量化——相邻方块落到同一个浮点值；\n"
                        + "§72) wrap 折叠的灾难性抵消——大数相减把低位全吃掉。\n"
                        + "§f结果就是插值权重只剩几个离散值 → 地形被拉成台阶。\n"
                        + "§b开启后整条噪声链（坐标缩放 → 折叠 → 晶格定位）改用精确运算，\n"
                        + "§b彻底消除拉伸；§c噪声的 int 溢出（平面边境之地）会被完整保留§b。\n"
                        + "§7性能：仅在坐标大到 double 失真（约 4 亿格以上）时自动切换，近处零开销；\n"
                        + "§7大坐标区域区块生成会明显变慢。"
        ));
        this.scrollContent.addChild(skyGridBuilder.build().layout(), s -> s.paddingHorizontal(10));

        // ========== 第二组：修复类设置 ==========
        this.scrollContent.addChild(this.createSectionHeader(
                Component.literal("§6§l修复类设置")
        ));

        SwitchGrid.Builder borderBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20).withRowSpacing(4);
        // 🔧 MCRe（大佬 10-07 派活）：修复 6 个气候通道的 Float 精度丢失（Climate.java 的 (float) 强转 + float 量化）
        borderBuilder.addSwitch(
                Component.literal("修复 在 Float ULP 过大时导致的 生物群系气候通道 精度丢失"),
                () -> this.configData.fixClimateFloatPrecision,
                val -> this.configData.fixClimateFloatPrecision = val
        ).withInfo(Component.literal("原版生物群系的 6 个气候通道会以double计算后强转float，导致在极远处时生物群系异常，开启这个设置将解决这个问题。"));
        borderBuilder.addSwitch(
                Component.literal("修复在 33552992 生成区块时的非法状态异常 和 表面噪声与规则崩溃问题"),
                () -> this.configData.fixChunkOutOfBounds,
                val -> this.configData.fixChunkOutOfBounds = val
        ).withInfo(Component.literal("从 1.21.2 开始，在 X/Z 超过 ±33552992 的位置生成区块时，会导致游戏崩溃。\n抛出的异常为：IllegalStateException(\"Trying to create chunk out of reasonable bounds: \" + pos)\n这很明显是人为限制。\n\n2026-10-03 Update: 此设置现在可以控制在偏移缩放表面噪声与规则时是否需要修复 Bit Length 大缩放溢出崩溃问题"));
        borderBuilder.addSwitch(
                Component.literal("修复 MineshaftPieces 取平均值导致的 int 溢出崩溃"),
                () -> this.configData.fixAverageFunctionOverFlow,
                val -> this.configData.fixAverageFunctionOverFlow = val
        ).withInfo(Component.literal("当原版的取平均值方法在尝试取 1073741824 以上的平均值时会崩溃\n开启这个设置会解决这个问题"));
        borderBuilder.addSwitch(
                Component.literal("修复 末地环"),
                () -> this.configData.fixEndRings,
                val -> this.configData.fixEndRings = val
        ).withInfo(Component.literal("修复在密度函数 getHeightValue 计算距离时导致的 NaN 非法值"));
        borderBuilder.addSwitch(
                Component.literal("§c[无效开关] §f修复 在Float精度丢失过大时生成除玩家外实体导致的崩溃"),
                () -> this.configData.fixFloatOverFlowCrash,
                val -> this.configData.fixFloatOverFlowCrash = val
        ).withInfo(Component.literal("从某个版本开始，游戏生成的实体必定会强加载一次区块，由于 Float 精度丢失，导致强加载区块必定会崩溃，此设置会修复这个问题。"));
        this.scrollContent.addChild(borderBuilder.build().layout(), s -> s.paddingHorizontal(10));

        // ========== 第三组：精度系统 ==========
        this.scrollContent.addChild(this.createSectionHeader(
                Component.literal("§b§l边境之地位置与样式")
        ));

        this.precisionModeButton = CycleButton.builder(
                mode -> switch (mode) {
                    case "32bit" -> Component.literal("Beta");
                    case "64bit" -> Component.literal("Vanilla");
                    case "Release" -> Component.literal("Release");
                    case "1.18-exp-32bit" -> Component.literal("1.18 Experimental Snapshot 4");
                    case "1.18-exp-64bit" ->
                            Component.literal("1.18 Experimental Snapshot 4 (64bit Ver)");
                    default -> Component.literal(mode);
                },
                this.configData.precisionMode
        )
                .withInfo(Component.literal("§e控制边境之地的位置\n§fBeta: ±12550821\nVanilla: 2^88/171.103\nRelease: 2^63/171.103\n1.18 Experimental Snapshot 4: 1606505088\n\n§eBeta 属于 infdev 20100327~beta 1.7.3之间的边境之地距离配置\n§eVanilla 属于1.18.2+后边境之地后的距离配置\n§eRelease 属于beta 1.8.1~1.13.2 的边境之地距离配置\n§e1.18 Experimental Snapshot 4: 包含64bit Ver版本，都是只在实验性快照出现的边境之地距离配置"))
                .withValues("32bit", "64bit", "Release", "1.18-exp-32bit", "1.18-exp-64bit")
                .create(0, 0, CONTENT_WIDTH - 20, 20,
                        Component.literal("边境之地位置"),
                        (button, val) -> this.configData.precisionMode = val
                );
        // 添加这一行：将 precisionModeButton 添加到滚动内容中
        this.scrollContent.addChild(this.precisionModeButton, s -> s.paddingHorizontal(2));

        // 🔧 选项动态生成（vanilla + 注册表保序）——加新管线只改 TerrainPipelineRegistry 一处，UI 零维护
        final List<String> farlandsStyleValues = new ArrayList<>();
        farlandsStyleValues.add(TerrainPipelineRegistry.VANILLA_ID);
        for (final TerrainPipeline pipeline : TerrainPipelineRegistry.registered()) {
            farlandsStyleValues.add(pipeline.id());
        }
        this.farlandsStyleButton = CycleButton.builder(
                mode -> switch (mode) {
                    case "Java-1.18.2+" -> Component.literal("Java Edition 1.18.2~26.2");
                    case "Java-1.18.1" -> Component.literal("Java Edition 1.18.1");
                    case "Java-26.3+" -> Component.literal("Java Edition 26.3+");
                    case "Java-20w14inf" -> Component.literal("Java Edition 20w14infinite");
                    case "Bedrock-0.6.1" -> Component.literal("Bedrock Edition 0.6.1");
                    case "Bedrock-Edition" -> Component.literal("Bedrock Edition 1.17.20+");
                    // 🔧 新注册管线：自动显示 displayName()（注册表查不到再显示原文）
                    default -> {
                        final String name = TerrainPipelineRegistry.displayNameOf(mode);
                        yield Component.literal(name != null ? name : mode);
                    }
                },
                this.configData.farlandsStyle
        )
                .withInfo(Component.literal("§e控制边境之地的样式\n§fJava 1.18.1: 通过修改密度函数范围，模拟1.18.1的穿孔式边境之地\nJava 1.18.2~26.2: 类似高原地形，从溢出开始形成巨大高墙\nJava 26.3+: 从X/Z ±2812332开始，地形逐渐过渡为虚无\nBedrock 0.6.1: 逐位一致地还原 PE 0.6.1 生成器，基于泄露的携带版源码\nBedrock Edition: 模拟基岩版1.17.20之后的边境之地\nJava 20w14infinite: 生成愚人节版本的 2147483644 个维度，包含特殊的彩蛋维度，地形按世界种子生成"))
                .withValues(farlandsStyleValues)
                .create(0, 0, CONTENT_WIDTH - 20, 20,
                        Component.literal("边境之地样式"),
                        (button, val) -> {
                            final boolean wasBedrock = "Bedrock-Edition".equals(this.configData.farlandsStyle);
                            this.configData.farlandsStyle = val;
                            final boolean nowBedrock = "Bedrock-Edition".equals(val);
                            if (wasBedrock != nowBedrock) {
                                // 🔧 Bedrock 专属开关块显隐变化 → 重建当前页（buildPage1Content 按样式条件构建）
                                this.buildCurrentPageContent();
                                if (this.scrollArea != null) {
                                    this.scrollArea.arrangeElements();
                                }
                                this.updatePageState();
                                this.repositionElements();
                            } else {
                                this.updateBedrockStyleDependent();
                            }
                        }
                );
        this.scrollContent.addChild(this.farlandsStyleButton, s -> s.paddingHorizontal(10));

        // 🔧 MCRe：Bedrock-Edition 专属块（仅当边境之地样式 = Bedrock-Edition 时加入本页）
        //   1. 恢复 基岩版边境之地（开关）   2. 模拟架构（边境之地样式同款 CycleButton：ARMv8 (Java) / ARMv7 / X86 / X86_64）
        if ("Bedrock-Edition".equals(this.configData.farlandsStyle)) {
            SwitchGrid.Builder bedrockStyleBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20)
                    .withRowSpacing(4)
                    .withInfoUnderneathUnlimited(false);
            bedrockStyleBuilder.addSwitch(
                    Component.literal("恢复 基岩版边境之地"),
                    () -> this.configData.restoreMCBEFarlands,
                    val -> this.configData.restoreMCBEFarlands = val
            ).withInfo(Component.literal("在基岩版中，游戏在 ImprovedNoise 运算中使用了 x − floorf(x) 不溢出运算，导致边境之地永远不会生成，开启这个按钮将会替换成可溢出运算，还原边境之地"));
            this.scrollContent.addChild(bedrockStyleBuilder.build().layout(), s -> s.paddingHorizontal(10));

            // 🔧 模拟架构：CycleButton（与边境之地样式同款），四配置循环
            this.architectureButton = CycleButton.builder(
                            mode -> switch (mode) {
                                case "ARMv8 (Java)" -> Component.literal("ARMv8 (Java)");
                                case "ARMv7" -> Component.literal("ARMv7");
                                case "X86" -> Component.literal("X86");
                                case "X86_64" -> Component.literal("X86_64");
                                default -> Component.literal(mode);
                            },
                            this.configData.useDArchitectureMathCalculate
                    )
                    .withInfo(Component.literal("切换 MCBedrockGenPipeline 噪声计算时是否使用其他架构计算地形噪声等"))
                    .withValues("ARMv8 (Java)", "ARMv7", "X86", "X86_64")
                    .create(0, 0, CONTENT_WIDTH - 20, 20,
                            Component.literal("模拟架构"),
                            (button, val) -> this.configData.useDArchitectureMathCalculate = val
                    );
            this.scrollContent.addChild(this.architectureButton, s -> s.paddingHorizontal(10));
        }
        this.scrollContent.addChild(new StringWidget(
        Component.literal("§7用于控制边境之地位置和样式"),
        this.font
        ).setMaxWidth(CONTENT_WIDTH - 40), s -> s.paddingHorizontal(20).paddingBottom(4));

        // ========== 第四组：假区块设置 ==========
        this.scrollContent.addChild(this.createSectionHeader(
                Component.literal("§d§l扩展设置")
        ));

        SwitchGrid.Builder fcBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20)
                .withRowSpacing(3)
                .withInfoUnderneathUnlimited(false);
        fcBuilder.addSwitch(
                Component.literal("扩展数据包密度函数字面量限制"),
                () -> this.configData.expandDatapackValueRange,
                val -> this.configData.expandDatapackValueRange = val
        ).withInfo(Component.literal("由于原版的密度函数插值限制在 [-1000000 ~ 1000000] 之间，这意味着不能加载超过这个限制的数据包\n(例如 1.18.1 边境之地数据包)\n开启这个设置将把 NOISE_VALUE_CODEC 扩展到正负无限之间来解决这个问题"));
        fcBuilder.addSwitch(
                Component.literal("扩展部分噪声取值限制"),
                () -> this.configData.expandNoiseValueRetrievalLimit,
                val -> this.configData.expandNoiseValueRetrievalLimit = val
        ).withInfo(Component.literal("原版的部分噪声具有取值限制，这些限制将噪声取值到了一个极小的范围内\n开启这个设置将解除这个限制"));
        fcBuilder.addSwitch(
                Component.literal("允许玩家坐标为非法值"),
                () -> this.configData.allowIllegalValuePlayerPosition,
                val -> this.configData.allowIllegalValuePlayerPosition = val
        ).withInfo(Component.literal("在原版中，游戏检测到玩家坐标是非法值，会判定非法发包导致崩溃\n打开此设置将会解决这个问题"));
        fcBuilder.addSwitch(
                Component.literal("模拟饱和溢出"),
                () -> this.configData.simulatedWraparoundOverflow,
                val -> this.configData.simulatedWraparoundOverflow = val
        ).withInfo(Component.literal("允许改版在运行部分世界生成器方法时使用饱和溢出（向 Integer.MAX_VALUE 钳制）\n§e原版为饱和溢出，开启后大数直接钳到 Integer.MAX_VALUE\n§c[警告] 不保证世界生成器不会损坏"));
        this.scrollContent.addChild(fcBuilder.build().layout(), s -> s.paddingHorizontal(10));

        // ========== 第五组：结构生成 ==========
        this.scrollContent.addChild(this.createSectionHeader(
                Component.literal("§a§l控制世界配置")
        ));

        SwitchGrid.Builder structBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20).withRowSpacing(4);
        structBuilder.addSwitch(
                Component.literal("不生成结构"),
                () -> this.configData.disabledStructureSpawn,
                val -> this.configData.disabledStructureSpawn = val
        ).withInfo(Component.literal("无论游戏规则 / 世界生成器怎么定义某个结构，也总是不生成结构"));
        structBuilder.addSwitch(
                Component.literal("不生成除玩家外任何实体"),
                () -> this.configData.disabledEntitySpawn,
                val -> this.configData.disabledEntitySpawn = val
        ).withInfo(Component.literal("无论游戏规则 / 世界生成器是否需要生成除玩家外实体，也总是一律不生成"));
        this.scrollContent.addChild(structBuilder.build().layout(), s -> s.paddingHorizontal(10));

        // 🔧 MCRe：本页控件构建完毕后按当前配置初始化联动状态（此前误放在 buildPage2Content 末尾 → 进入界面时从未执行）
        this.updateBedrockStyleDependent();
    }

    // 第 2 页：地形偏移与缩放
    private void buildPage2Content() {
        this.scrollContent.defaultCellSetting().alignHorizontallyCenter();

        // ========== 第一节：地形生成器缩放 ==========
        this.scrollContent.addChild(this.createSectionHeader(
                Component.literal("§b§l地形生成器偏移缩放")
        ));

        // 1. 启用地形缩放（开关）—— 切换时联动下方三个 X/Y/Z 输入框显隐
        SwitchGrid.Builder scalerBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20)
                .withRowSpacing(4);
        scalerBuilder.addSwitch(
                Component.literal("启用 世界生成器地形缩放"),
                () -> this.configData.enabledTerrainScaler,
                val -> {
                    this.configData.enabledTerrainScaler = val;
                    this.setScalerInputsVisible(val);
                }
        ).withInfo(Component.literal(
                "启用后，世界生成器输出将按 X/Y/Z 三个轴的缩放因子对坐标进行缩放。\n"
                        + "§e典型用途：§r把边境之地推得更远（缩放 > 1）或拉近（缩放 < 1）\n"
                        + "§c[警告] §r会影响所有方块坐标/结构生成/实体位置，超大缩放可能产生意外行为"
        ));
        this.scrollContent.addChild(scalerBuilder.build().layout(), s -> s.paddingHorizontal(10));

        // 2. 三个缩放输入框（顺序：x 在上、y 中、z 下），高度 20、宽度 = CONTENT_WIDTH 占满滚动面板
        this.xWorldScalerInput = this.createBigDecimalInput(
                Component.literal("X 轴缩放"),
                this.configData.xWorldScaler,
                val -> this.configData.xWorldScaler = val
        );
        this.yWorldScalerInput = this.createBigDecimalInput(
                Component.literal("Y 轴缩放"),
                this.configData.yWorldScaler,
                val -> this.configData.yWorldScaler = val
        );
        this.zWorldScalerInput = this.createBigDecimalInput(
                Component.literal("Z 轴缩放"),
                this.configData.zWorldScaler,
                val -> this.configData.zWorldScaler = val
        );
        this.scrollContent.addChild(this.xWorldScalerInput);
        this.scrollContent.addChild(this.yWorldScalerInput);
        this.scrollContent.addChild(this.zWorldScalerInput);

        // ========== 第二节：地形生成器偏移 ==========
        SwitchGrid.Builder offsetBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20)
                .withRowSpacing(4);
        offsetBuilder.addSwitch(
                Component.literal("启用 世界生成器地形偏移"),
                () -> this.configData.enabledTerrainOffsets,
                val -> {
                    this.configData.enabledTerrainOffsets = val;
                    this.setOffsetInputsVisible(val);
                }
        ).withInfo(Component.literal(
                "启用后，世界生成器输出将按 X/Y/Z 三个轴的偏移量对坐标进行平移。\n"
                        + "§e典型用途：§r让玩家从远离原点的位置开始探索，绕过 32 位整数限制\n"
                        + "§c[警告] §r偏移会改变区块坐标基准，玩家出生点/结构位置都会偏移"
        ));
        this.scrollContent.addChild(offsetBuilder.build().layout(), s -> s.paddingHorizontal(10));

        // 3. 三个偏移输入框（顺序：x 在上、y 中、z 下）
        this.xWorldOffsetInput = this.createBigDecimalInput(
                Component.literal("X 轴偏移"),
                this.configData.xWorldOffset,
                val -> this.configData.xWorldOffset = val
        );
        this.yWorldOffsetInput = this.createBigDecimalInput(
                Component.literal("Y 轴偏移"),
                this.configData.yWorldOffset,
                val -> this.configData.yWorldOffset = val
        );
        this.zWorldOffsetInput = this.createBigDecimalInput(
                Component.literal("Z 轴偏移"),
                this.configData.zWorldOffset,
                val -> this.configData.zWorldOffset = val
        );
        this.scrollContent.addChild(this.xWorldOffsetInput);
        this.scrollContent.addChild(this.yWorldOffsetInput);
        this.scrollContent.addChild(this.zWorldOffsetInput);

        // ========== 第二节追加：表面噪声与规则偏移开关 ==========
        // 🔧 MCRe：控制 SurfaceSystem/SurfaceRules 是否也应用偏移缩放（默认开启）
        SwitchGrid.Builder surfaceNoiseBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20)
                .withRowSpacing(4);
        surfaceNoiseBuilder.addSwitch(
                Component.literal("允许 地形偏移缩放影响表面噪声与规则"),
                () -> this.configData.surfaceNoiseOffset,
                val -> this.configData.surfaceNoiseOffset = val
        ).withInfo(Component.literal(
                "控制表面噪声与规则（SurfaceSystem/SurfaceRules）是否也应用偏移缩放。\n"
                        + "§e启用后：§r表面材质（草/石/沙/黏土/恶地/冰山）与地形形状保持一致的偏移缩放，\n"
                        + "        极远坐标下材质不会因精度丢失而错乱\n"
                        + "§7关闭后：§r表面材质按原始坐标采样（等同 UltimateScaler 行为），\n"
                        + "        地形形状仍受偏移缩放影响"
        ));
        this.scrollContent.addChild(surfaceNoiseBuilder.build().layout(), s -> s.paddingHorizontal(10));

        // ========== 第三节：YClampedGradient 扩展（独立开关） ==========
        // 🔧 MCRe：YClampedGradient 控制 Y 轴 base stone 海拔梯度——
        // 偏移后 Y 轴将不会出现任何边境之地，所以单独做开关供玩家权衡。
        SwitchGrid.Builder yGradientBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20)
                .withRowSpacing(4);
        yGradientBuilder.addSwitch(
                Component.literal("启用 Y 轴扩展偏移"),
                () -> this.configData.enabledYClampedGradientOffset,
                val -> this.configData.enabledYClampedGradientOffset = val
        ).withInfo(Component.literal(
                "YClampedGradient 控制 Y 轴 base stone 海拔梯度。\n"
                        + "§e启用后：§r可以将 Y 轴探索范围大幅扩展（配合 yWorldOffset/yWorldScaler 使用）\n"
                        + "§c[警告] §r启用后 Y 轴将不会出现任何边境之地，海拔梯度（基岩/海平面过渡）会失效\n"
                        + "§7建议：§r除非你想专门探索超高 Y 区域，否则保持关闭"
        ));
        this.scrollContent.addChild(yGradientBuilder.build().layout(), s -> s.paddingHorizontal(10));

        // ========== 第三节追加：禁用 Offset 噪声（NoOffset 数据包移植）==========
        // 🔧 MCRe：禁用 ShiftedNoise 的 shift_x/y/z 偏移——解决渐消之地地形消失
        SwitchGrid.Builder disableOffsetBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20)
                .withRowSpacing(4);
        disableOffsetBuilder.addSwitch(
                Component.literal("禁用 Offset 噪声"),
                () -> this.configData.disableOffsetNoise,
                val -> this.configData.disableOffsetNoise = val
        ).withInfo(Component.literal(
                "此开关用于禁用噪声 Offset，可以用来解决渐消之地导致的地形消失，\n"
                        + "展现渐消之后更多的边境层"
        ));
        this.scrollContent.addChild(disableOffsetBuilder.build().layout(), s -> s.paddingHorizontal(10));

        // ========== 第四节：流体替换 ==========
        // 🔧 MCRe：UltimateScaler FluidReplace 移植——玩家可自定义海平面流体 + 地底熔岩
        // 每个开关单独一行 + 下方紧跟对应输入框（开关关闭时输入框隐藏）
        this.scrollContent.addChild(this.createSectionHeader(
                Component.literal("§a§l含水层与岩浆层")
        ));

        // 开关 1：替换默认流体 + 下方输入框
        SwitchGrid.Builder fluidReplaceBuilder1 = SwitchGrid.builder(CONTENT_WIDTH - 20)
                .withRowSpacing(4);
        fluidReplaceBuilder1.addSwitch(
                Component.literal("替换默认流体（海平面以下）"),
                () -> this.configData.replaceDefaultFluid,
                val -> {
                    this.configData.replaceDefaultFluid = val;
                    this.setFluidReplaceInputsVisible();
                }
        ).withInfo(Component.literal(
                "启用后，原版海平面以下的默认流体（水）将被替换为指定的方块。\n"
                        + "§e典型用途：§r把海变成空气（minecraft:air）或自定义流体\n"
                        + "§c[警告] §r方块 ID 必须合法（namespace:path 格式），否则回退到默认流体"
        ));
        this.scrollContent.addChild(fluidReplaceBuilder1.build().layout(), s -> s.paddingHorizontal(10));

        this.replaceDefaultFluidBlockInput = this.createStringInput(
                Component.literal("默认流体方块 ID（namespace:path）"),
                this.configData.replaceDefaultFluidBlock,
                val -> this.configData.replaceDefaultFluidBlock = val
        );
        this.scrollContent.addChild(this.replaceDefaultFluidBlockInput, s -> s.paddingHorizontal(10));

        // 开关 2：替换地底熔岩 + 下方输入框
        SwitchGrid.Builder fluidReplaceBuilder2 = SwitchGrid.builder(CONTENT_WIDTH - 20)
                .withRowSpacing(4);
        fluidReplaceBuilder2.addSwitch(
                Component.literal("替换地底熔岩（Y=-54）"),
                () -> this.configData.replaceUndergroundLava,
                val -> {
                    this.configData.replaceUndergroundLava = val;
                    this.setFluidReplaceInputsVisible();
                }
        ).withInfo(Component.literal(
                "启用后，原版地底熔岩层（Y=-54）的熔岩将被替换为指定的方块。\n"
                        + "§e典型用途：§r把地下熔岩变成空气（避免误伤）或自定义方块\n"
                        + "§c[警告] §r方块 ID 必须合法（namespace:path 格式），否则回退到熔岩"
        ));
        this.scrollContent.addChild(fluidReplaceBuilder2.build().layout(), s -> s.paddingHorizontal(10));

        this.replaceUndergroundLavaBlockInput = this.createStringInput(
                Component.literal("地底熔岩方块 ID（namespace:path）"),
                this.configData.replaceUndergroundLavaBlock,
                val -> this.configData.replaceUndergroundLavaBlock = val
        );
        this.scrollContent.addChild(this.replaceUndergroundLavaBlockInput, s -> s.paddingHorizontal(10));

        // 根据开关状态初始化输入框显隐（页面切换后重新构建时生效）
        this.setScalerInputsVisible(this.configData.enabledTerrainScaler);
        this.setOffsetInputsVisible(this.configData.enabledTerrainOffsets);
        this.setFluidReplaceInputsVisible();
    }

    /** 🔧 MCRe：边境之地样式联动——选 Bedrock-Edition 时禁用「边境之地位置」按钮（Bedrock 专属开关块由 buildPage1Content 按样式条件构建）。 */
    private void updateBedrockStyleDependent() {
        final boolean isBedrock = "Bedrock-Edition".equals(this.configData.farlandsStyle);
        if (this.precisionModeButton != null) {
            this.precisionModeButton.active = !isBedrock;
        }
        this.repositionElements();
    }

    private void setScalerInputsVisible(final boolean visible) {
        final int h = visible ? 20 : 0;
        if (this.xWorldScalerInput != null) {
            this.xWorldScalerInput.setVisible(visible);
            this.xWorldScalerInput.setHeight(h);
        }
        if (this.yWorldScalerInput != null) {
            this.yWorldScalerInput.setVisible(visible);
            this.yWorldScalerInput.setHeight(h);
        }
        if (this.zWorldScalerInput != null) {
            this.zWorldScalerInput.setVisible(visible);
            this.zWorldScalerInput.setHeight(h);
        }
        this.repositionElements();
    }

    /** 🔧 MCRe：偏移开关 → 三个 X/Y/Z 输入框同步显隐 */
    private void setOffsetInputsVisible(final boolean visible) {
        final int h = visible ? 20 : 0;
        if (this.xWorldOffsetInput != null) {
            this.xWorldOffsetInput.setVisible(visible);
            this.xWorldOffsetInput.setHeight(h);
        }
        if (this.yWorldOffsetInput != null) {
            this.yWorldOffsetInput.setVisible(visible);
            this.yWorldOffsetInput.setHeight(h);
        }
        if (this.zWorldOffsetInput != null) {
            this.zWorldOffsetInput.setVisible(visible);
            this.zWorldOffsetInput.setHeight(h);
        }
        this.repositionElements();
    }

    /**
     * 🔧 MCRe：创建 BigDecimal 输入框——高度 20、宽度 = CONTENT_WIDTH 占满滚动面板， 支持科学记数法 e/E（自研 BigDecimal
     * 构造器原生支持）。 responder 自动用 BigDecimal 构造器校验格式，非法输入静默丢弃（保留旧值）。
     */
    private BigDecimalEditBox createBigDecimalInput(
            final Component narration, final String initialValue, final Consumer<
                    String> onValidValue) {
        final BigDecimalEditBox box = new BigDecimalEditBox(
        this.font, 0, 0, CONTENT_WIDTH, 20, narration
        );
        box.setValue(initialValue);
        box.setResponder(val -> {
            final String trimmed = val.trim();
            if (trimmed.isEmpty()) {
                return; // 空输入不写入
            }
            try {
                // 校验格式合法性——自研 BigDecimal 构造器原生支持 e/E、负号、小数
                new BigDecimal(trimmed);
                onValidValue.accept(trimmed);
            } catch (NumberFormatException ignored) {
                // 格式非法（如 "1e"、"1e10.5"）——保留旧值，不写入 configData
            }
        });
        return box;
    }

    /**
     * 🔧 MCRe：通用字符串输入框——不限字符集（用于方块 ID "namespace:path" 等）， 移除 EditBox 默认 maxLength=32
     * 限制，setResponder 直接写原值到 configData。 运行时解析失败由调用方处理（如 {@code
     * BuiltInRegistries.BLOCK.getOptional} 返回空时回退）。
     */
    private EditBox createStringInput(final Component narration, final String initialValue, final Consumer<
                    String> onValueChange) {
        final EditBox box = new EditBox(this.font, 0, 0, CONTENT_WIDTH, 20, narration);
        box.setMaxLength(Integer.MAX_VALUE);
        box.setValue(initialValue);
        box.setResponder(onValueChange::accept);
        return box;
    }

    /** 🔧 MCRe：流体替换开关 → 两个方块 ID 输入框同步显隐（仿 setOffsetInputsVisible 模式） */
    private void setFluidReplaceInputsVisible() {
        final boolean fluidVisible = this.configData.replaceDefaultFluid;
        final boolean lavaVisible = this.configData.replaceUndergroundLava;
        if (this.replaceDefaultFluidBlockInput != null) {
            this.replaceDefaultFluidBlockInput.setVisible(fluidVisible);
            this.replaceDefaultFluidBlockInput.setHeight(fluidVisible ? 20 : 0);
        }
        if (this.replaceUndergroundLavaBlockInput != null) {
            this.replaceUndergroundLavaBlockInput.setVisible(lavaVisible);
            this.replaceUndergroundLavaBlockInput.setHeight(lavaVisible ? 20 : 0);
        }
        this.repositionElements();
    }

    // ==================== 分页逻辑 ====================

    // 第 3 页：服务端设置
    private void buildPage3Content() {
        this.scrollContent.defaultCellSetting().alignHorizontallyCenter();

        // ========== 第一组：区块生成 ==========
        this.scrollContent.addChild(this.createSectionHeader(
                Component.literal("§6§l区块生成")
        ));

        SwitchGrid.Builder serverBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20)
                .withRowSpacing(4)
                .withInfoUnderneathUnlimited(false);
        serverBuilder.addSwitch(
                Component.literal("阻止 游戏在区块生成失败时崩溃"),
                () -> this.configData.preventGenerationFails,
                val -> this.configData.preventGenerationFails = val
        ).withInfo(Component.literal("开启后，如果在生成区块时出现错误，游戏会像区块读取失败那样在右上角显示弹窗并继续运行，而不是直接崩溃"));
        this.scrollContent.addChild(serverBuilder.build().layout(), s -> s.paddingHorizontal(10));

        // ========== 第二组：客户端渲染 / 客户端距离现象 ==========
        this.scrollContent.addChild(this.createSectionHeader(
                Component.literal("§b§l客户端渲染 / 客户端距离现象")
        ));

        SwitchGrid.Builder clientRenderBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20)
                .withRowSpacing(4)
                .withInfoUnderneathUnlimited(false);
        clientRenderBuilder.addSwitch(
                Component.literal("基岩版 条纹之地与切片之地"),
                () -> this.configData.enabledBedrockStripeLands,
                val -> this.configData.enabledBedrockStripeLands = val
        ).withInfo(Component.literal("根据携带版 0.6.1 的 TileRenderer 方块表面贴图渲染，逐位一致地还原由 Float 精度丢失带来的纯客户端条纹之地与切片之地"));
        // 🔧 MCRe「修复 2^57 处的区块条纹之地」：剔除链相机相对域（默认开启——纯修复不改变正常坐标行为）
        clientRenderBuilder.addSwitch(
                Component.literal("修复 2^57 处的区块条纹之地"),
                () -> this.configData.fixChunkStripeLands,
                val -> this.configData.fixChunkStripeLands = val
        ).withInfo(Component.literal("这种条纹之地类似基岩版的变体，它是区块渲染在2^57精度丢失超过32导致的条纹，开启这个按钮后将会修复这种渲染错误"));
        this.scrollContent.addChild(clientRenderBuilder.build().layout(), s -> s.paddingHorizontal(10));
    }

    /**
     * 第 4 页：调试（仅开发调试使用的特殊功能）。
     * <p>本页的开关只服务于「把潜在问题当场炸出来」的诊断类工具，默认全部关闭，
     * 开启后请自行承担崩溃风险。
     */
    private void buildPage4Content() {
        this.scrollContent.defaultCellSetting().alignHorizontallyCenter();

        this.scrollContent.addChild(this.createSectionHeader(
                Component.literal("§6§l多线程")
        ));

        SwitchGrid.Builder debugBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20)
                .withRowSpacing(4)
                .withInfoUnderneathUnlimited(false);
        debugBuilder.addSwitch(
                Component.literal("断言调试"),
                () -> this.configData.debugAssertionsMultiThread,
                val -> this.configData.debugAssertionsMultiThread = val
        ).withInfo(Component.literal("用于检查每个线程的归属者，断言'当前线程是不是这块数据的 owner'，如果不是，就引发一次崩溃并将信息输出到日志"));
        this.scrollContent.addChild(debugBuilder.build().layout(), s -> s.paddingHorizontal(10));

        // ═══════════ JDK Unsafe API（Vector API 向量化 + 256bit 计算速度日志）══════════
        this.scrollContent.addChild(this.createSectionHeader(
                Component.literal("§a§lJDK Unsafe API")
        ));

        SwitchGrid.Builder vectorBuilder = SwitchGrid.builder(CONTENT_WIDTH - 20)
                .withRowSpacing(4)
                .withInfoUnderneathUnlimited(false);
        vectorBuilder.addSwitch(
                Component.literal("允许 在日志中显示出向量和标量的计算速度"),
                () -> this.configData.allowVectorAndScalarLog,
                val -> this.configData.allowVectorAndScalarLog = val
        ).withInfo(Component.literal("控制是否在日志内显示256bitV与256bit的计算速度等"));
        this.scrollContent.addChild(vectorBuilder.build().layout(), s -> s.paddingHorizontal(10));
    }

    private void switchPage(final int delta) {
        int newPage = this.currentPage + delta;
        if (newPage < 0 || newPage >= PAGE_COUNT) {
            return;
        }
        this.currentPage = newPage;
        this.buildCurrentPageContent();
        // 换页后刷新滚动面板，收集新页控件
        if (this.scrollArea != null) {
            this.scrollArea.arrangeElements();
        }
        this.updatePageState();
        this.repositionElements();
    }

    /** 刷新页码显示、上一页/下一页按钮可用状态、标题/副标题文案 */
    private void updatePageState() {
        if (this.pageNumberWidget != null) {
            this.pageNumberWidget.setMessage(Component.literal("§7第 " + (this.currentPage + 1) + " / " + PAGE_COUNT + " 页"));
        }
        if (this.prevPageButton != null) {
            this.prevPageButton.active = this.currentPage > 0;
        }
        if (this.nextPageButton != null) {
            this.nextPageButton.active = this.currentPage < PAGE_COUNT - 1;
        }
        if (this.titleWidget != null && this.subtitleWidget != null) {
            if (this.currentPage == 1) {
                this.titleWidget.setMessage(Component.literal("地形偏移与缩放").withStyle(ChatFormatting.BOLD));
                this.subtitleWidget.setMessage(Component.literal("§7用于在 32 位整数限制下探索更远的地形"));
            } else if (this.currentPage == 2) {
                this.titleWidget.setMessage(Component.literal("服务端与客户端渲染").withStyle(ChatFormatting.BOLD));
                this.subtitleWidget.setMessage(Component.literal("§7控制 Minecraft 服务端线程和纯客户端的渲染层，得到想要的效果"));
            } else if (this.currentPage == 3) {
                this.titleWidget.setMessage(Component.literal("调试").withStyle(ChatFormatting.BOLD));
                this.subtitleWidget.setMessage(Component.literal("§7仅开发调试使用的特殊功能"));
            } else {
                this.titleWidget.setMessage(this.title.copy().withStyle(ChatFormatting.BOLD));
                this.subtitleWidget.setMessage(Component.literal("§7进行对世界生成器的自定义"));
            }
        }
    }

    // ==================== 布局调整 ====================

    @Override
    protected void repositionElements() {
        if (this.scrollArea != null) {
            this.scrollArea.setMaxHeight(SCROLL_AREA_MIN_HEIGHT);
            this.layout.arrangeElements();
            int availableExtraHeight = this.height - this.layout.getFooterHeight() - this.scrollArea.getRectangle().bottom();
            this.scrollArea.setMaxHeight(this.scrollArea.getHeight() + availableExtraHeight);
        }
    }

    // ==================== 渲染 ====================

    @Override
    public void extractRenderState(final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY, final float a) {
        // 黑色背景
        graphics.fill(0, 0, this.width, this.height, 0xFF000000);

        // 渲染所有已注册的 renderable
        super.extractRenderState(graphics, mouseX, mouseY, a);

        // ===== 动态总结栏（每次渲染都读取最新值） =====
        Component summary = Component.literal(
                "§7当前配置: 边境之地样式 §e" + this.configData.farlandsStyle
                        + " §r§7| 边境之地位置 §b" + this.configData.precisionMode
        );
        int summaryWidth = this.font.width(summary);
        int summaryY = (this.scrollArea != null ? this.scrollArea.getRectangle().bottom() : this.height / 2) + 5;
        graphics.text(this.font, summary.getVisualOrderText(),
                (this.width - summaryWidth) / 2, summaryY, -6250336);

        // 顶部分割线
        if (this.scrollArea != null) {
            int separatorY = this.layout.getHeaderHeight();
            graphics.blit(
                    RenderPipelines.GUI_TEXTURED,
                    Screen.HEADER_SEPARATOR,
                    0,
                    separatorY,
                    0.0F,
                    0.0F,
                    this.width,
                    2,
                    32,
                    2
            );

            // 底部分割线
            int footerTop = this.height - this.layout.getFooterHeight();
            graphics.blit(
                    RenderPipelines.GUI_TEXTURED,
                    Screen.FOOTER_SEPARATOR,
                    0,
                    footerTop - 2,
                    0.0F,
                    0.0F,
                    this.width,
                    2,
                    32,
                    2
            );
        }
    }

    // ==================== 辅助方法 ====================

    private MultiLineTextWidget createSectionHeader(final Component text) {
        MultiLineTextWidget widget = new MultiLineTextWidget(text, this.font);
        widget.setMaxWidth(CONTENT_WIDTH - 20);
        widget.setCentered(true);
        return widget;
    }

    private void onDone() {
        FarLandsConfigData cfg = this.configData;
        FarLandsConfigData.activeConfig = cfg;
        // 🔧 MCRe「基岩版 条纹之地与切片之地」：该开关会改变【方块表面网格的生成方式】（顶点量化算法不同）
        // → 已经编译好的区块网格不会自动变，必须强制全部重编译才看得到效果。
        if (cfg.enabledBedrockStripeLands != this.initialEnabledBedrockStripeLands) {
            Minecraft.getInstance().levelExtractor.allChanged();
        }
        // 🔧 MCRe「修复 2^57 处的区块条纹之地」：剔除模式在遮挡图 storage 构造时固化——
        //     切换后强制重建渲染窗口（allChanged → waitAndReset → 新 GraphStorage 读新开关值）
        if (cfg.fixChunkStripeLands != this.initialFixChunkStripeLands) {
            Minecraft.getInstance().levelExtractor.allChanged();
        }
        // 一次性解析为 BigDecimal（自研 DynamicAccuracy 库，无大小限制），避免运行期反复 parse 字符串
        WorldReposition.refresh(new WorldReposition.RepositionConfig(
        cfg.enabledTerrainScaler ? WorldReposition.parseOrFallback(cfg.xWorldScaler, BigDecimal.ONE) : BigDecimal.ONE,
        cfg.enabledTerrainScaler ? WorldReposition.parseOrFallback(cfg.yWorldScaler, BigDecimal.ONE) : BigDecimal.ONE,
        cfg.enabledTerrainScaler ? WorldReposition.parseOrFallback(cfg.zWorldScaler, BigDecimal.ONE) : BigDecimal.ONE,
        cfg.enabledTerrainOffsets ? WorldReposition.parseOrFallback(cfg.xWorldOffset, BigDecimal.ZERO) : BigDecimal.ZERO,
        cfg.enabledTerrainOffsets ? WorldReposition.parseOrFallback(cfg.yWorldOffset, BigDecimal.ZERO) : BigDecimal.ZERO,
        cfg.enabledTerrainOffsets ? WorldReposition.parseOrFallback(cfg.zWorldOffset, BigDecimal.ZERO) : BigDecimal.ZERO,
        cfg.enabledYClampedGradientOffset,
        cfg.surfaceNoiseOffset
        ));
        FarLandsConfigStorage.save(Minecraft.getInstance().gameDirectory, cfg);
        Minecraft.getInstance().gui.setScreen(this.parent);
    }

    @Override
    public void onClose() {
        Minecraft.getInstance().gui.setScreen(this.parent);
    }

    @Override
    public void extractBackground(final GuiGraphicsExtractor graphics, final int mouseX, final int mouseY, final float a) {
        // 空实现
    }

    // ==================== 配置数据类 ====================

    /** 🔧 MCRe：限制值的显示格式化——整数不带 ".0"，小数保留原样 */
    private static String formatLimitValue(final double value) {
        if (value == Math.floor(value) && !Double.isInfinite(value) && Math.abs(value) < 1e15) {
            return String.valueOf((long) value);
        }
        return String.valueOf(value);
    }

    public static class FarLandsConfigData {
        /** "限制返回值"开关 */
        public boolean limitReturnValue = false;

        /** "限制返回值"输入框的数值（支持任意实数，含小数） */
        public double limitReturnValueValue = 9.0;

        public boolean enableSkyGrid = true;
        public boolean forceSkyGrid = false;
        public boolean progressiveFarlands = false;
        /**
         * 🔧 MCRe「使用 BigDecimal / BigInteger 重写地形」（2026-09-25）。
         * <p>开启后，噪声链（BlendedNoise / DensityFunctions.Noise → PerlinNoise → ImprovedNoise）
         * 在坐标大到 double 会失真时自动切换到精确运算：
         * <ul>
         *   <li>消除地形拉伸（「每 2ⁿ 变化一次」的台阶）——成因是 double 的 ULP 量化 +
         *       {@code wrap} 折叠的灾难性抵消（实测 pos=1e15 时 double 的插值权重只剩 3 个离散值）；</li>
         *   <li>保留噪声 int 溢出（{@code (int)Math.floor} 饱和）——那是「平面边境之地」的成因。</li>
         * </ul>
         * <p>性能：只在 |坐标 × 171.103| &gt; 2^36（约 4 亿格）时才走精确路径，近处零开销；
         * 大坐标区域区块生成会明显变慢（每样本几十次 BigDecimal 运算）。
         */
        public boolean exactTerrainRewrite = false;
        public boolean fixChunkOutOfBounds = true;
        public boolean fixAverageFunctionOverFlow = true;
        // 🔧 MCRe（大佬 10-07 派活）：修复 6 个气候通道的 Float 精度丢失——Climate.Sampler.sample 的 (float) 强转
        // + quantizeCoord 的 float 乘法 → 开关开启时全走 double 量化（TargetPoint 仍存 long，整数比较架构不变）
        public boolean fixClimateFloatPrecision = false;

        /**
         * 🔧 MCRe「断言调试」（大佬 2026-11-16 派活，移植自 MCPE 1.0.0 的 {@code DEBUG_ASSERT_OWNER_THREAD}）。
         * <p>开启后：断言「当前线程是不是这块数据的 owner」，不是就直接崩溃并把信息输出到日志。
         * <p>默认关闭（诊断工具，误判会直接崩游戏）。
         */
        public boolean debugAssertionsMultiThread = false;
        // 🔧 MCRe（大佬 2026-12-25 派活）：控制是否在日志内显示 256bitV 与 256bit 的计算速度等
        // 开启后游戏启动时运行 VectorizationSelfTest + Vector256Benchmark 并输出到日志
        public boolean allowVectorAndScalarLog = false;

        public String precisionMode = "32bit";
        public String farlandsStyle = "Java-1.18.2+";
        // 🔧 MCRe「恢复 基岩版边境之地」：基岩噪声核余数从 float floor 换成 int 饱和 floor（cave_floor 等价）
        public boolean restoreMCBEFarlands = false;
        // 🔧 MCRe「模拟架构」：MCBedrockGenPipeline 噪声计算的模拟架构（ARMv8 (Java) / ARMv7 / X86 / X86_64）
        public String useDArchitectureMathCalculate = "ARMv8 (Java)";

        public boolean fixEndRings = false;
        public boolean fixFloatOverFlowCrash = true;
        public boolean expandDatapackValueRange = true;
        public boolean expandNoiseValueRetrievalLimit = true;
        public boolean allowIllegalValuePlayerPosition = true;
        public boolean simulatedWraparoundOverflow = false;

        // 🔧 MCRe：流体替换（UltimateScaler FluidReplace 移植）——玩家可自定义海平面流体 + 地底熔岩
        public boolean replaceDefaultFluid = false;
        public String replaceDefaultFluidBlock = "minecraft:air";
        public boolean replaceUndergroundLava = false;
        public String replaceUndergroundLavaBlock = "minecraft:air";

        public boolean disabledStructureSpawn = false;
        public boolean disabledEntitySpawn = false;

        // 🔧 MCRe（大佬 10-16 派活）：阻止游戏在区块生成失败时崩溃
        public boolean preventGenerationFails = false;

        /**
         * 🔧 MCRe「基岩版 条纹之地与切片之地」（大佬 2026-11-28 派活）。
         * <p>开启后，方块表面贴图渲染改用携带版 0.6.1 {@code TileRenderer} 的算法：
         * 把<b>绝对方块坐标</b>直接塞进 float32 顶点（{@code (float)x + 角点}），
         * float32 的 ULP 在 2^24 = 16777216 处变成 2 → 「+1 格」的偏移被 round-half-to-even 吃掉
         * → 周期 3 的<b>条纹之地</b>；2^25 起 ULP = 4/8/16 → <b>切片之地</b>。
         * <p>纯客户端现象：地形本身不变，只是方块表面网格被 float32 精度切碎。
         * <p>默认关闭（正常世界完全无影响）。
         */
        public boolean enabledBedrockStripeLands = false;
        /** 🔧 MCRe「修复 2^57 处的区块条纹之地」：剔除链相机相对域（默认开启——纯修复，正常坐标行为不变） */
        public boolean fixChunkStripeLands = true;

        /**
         * 🔧 MCRe「1.18.1 样条外推」（大佬 2026-11-28 派活）。
         * <p>开启后，整个世界生成器链不使用 {@code CubicSpline.linearExtend} 的
         * 「端点斜率为零 → 直接返回端点值」捷径，改用 1.18.1 的外推公式
         * 「端点值 + 端点斜率 × (输入 − 端点位置)」。
         * <p>后果（1.18.1 原版行为）：气候噪声输出为 ±Infinity 时，平坦端点得到
         * {@code 0 × Infinity = NaN} → NaN 沿密度树传播 → 32 位坐标极限附近「渐消之地」迅速崩坏。
         * <p>默认关闭（= 26.2 原版行为，零变化）。
         */
        public boolean disableCubicSplineLinearExtend = false;

        // 🔧 MCRe：第二页「地形偏移与缩放」——
        // scaler 默认 1（无缩放），offset 默认 0（无偏移）。用 String 存 BigDecimal.toString()，
        // Gson 自动序列化，无需写 TypeAdapter；UI 层用 BigDecimal.parse(...) → WorldReposition 刷新缓存。
        public boolean enabledTerrainScaler = false;
        public String xWorldScaler = "1";
        public String yWorldScaler = "1";
        public String zWorldScaler = "1";

        public boolean enabledTerrainOffsets = false;
        public String xWorldOffset = "0";
        public String yWorldOffset = "0";
        public String zWorldOffset = "0";

        // 🔧 MCRe：YClampedGradient 偏移独立开关——默认关闭。
        // 原因：YClampedGradient 控制 Y 轴 base stone 海拔梯度，偏移后 Y 轴边境之地特征会消失。
        public boolean enabledYClampedGradientOffset = false;

        // 🔧 MCRe：禁用 Offset 噪声（NoOffset 数据包移植）——禁用 ShiftedNoise 的 shift_x/y/z 偏移
        // 用于解决渐消之地地形消失，展现渐消之后更多的边境层
        public boolean disableOffsetNoise = false;

        // 🔧 MCRe：允许地形偏移缩放影响表面噪声与规则（SurfaceSystem/SurfaceRules）——默认 true
        // 关闭时表面材质（草/石/沙/黏土/恶地/冰山）按原始坐标采样，等同 UltimateScaler 行为
        public boolean surfaceNoiseOffset = true;

        /** 当前活动的 FarLands 配置，由 WorldMainSettingScreen.onDone() 写入 */
        public static FarLandsConfigData activeConfig = new FarLandsConfigData();
    }

    /** 🔧 MCRe：数字专用输入框 —— 只允许输入数字（含一位可选负号 -、小数点 .）， 支持整数与小数（如 -10、1145、-3.14）。粘贴时也会过滤非法字符。 */
    private static class NumberOnlyEditBox extends EditBox {
        private NumberOnlyEditBox(final Font font, final int x, final int y, final int width, final int height, final Component narration) {
            super(font, x, y, width, height, narration);
            // 🔧 MCRe：移除 EditBox 默认 maxLength=32 限制——科学记数法长串不受 32 字符截断
            this.setMaxLength(Integer.MAX_VALUE);
        }

        @Override
        public boolean charTyped(final CharacterEvent event) {
            int codepoint = event.codepoint();
            // 数字直接放行
            if (codepoint >= '0' && codepoint <= '9') {
                return super.charTyped(event);
            }
            // 负号仅允许出现在首位且只出现一次
            if (codepoint == '-' && this.getCursorPosition() == 0 && !this.getValue().contains("-")) {
                return super.charTyped(event);
            }
            // 小数点仅允许出现一次（不支持科学计数法的 'e'，保持简单）
            if (codepoint == '.' && !this.getValue().contains(".")) {
                return super.charTyped(event);
            }
            return false;
        }

        @Override
        public void insertText(final String input) {
            // 过滤粘贴内容：只保留数字、小数点、负号（负号仅首位一次、小数点仅一次）
            StringBuilder filtered = new StringBuilder();
            boolean canMinus = !this.getValue().contains("-") && this.getCursorPosition() == 0;
            // 🔧 修复：canDot 只看当前值是否已有点，不再判断 input 本身——
            // 否则键盘敲单个 '.' 时 input="." 会让 canDot=false，小数点被自己吞掉。
            boolean canDot = !this.getValue().contains(".");
            for (int i = 0; i < input.length(); i++) {
                char c = input.charAt(i);
                if (c >= '0' && c <= '9') {
                    filtered.append(c);
                } else if (c == '-' && canMinus && filtered.length() == 0) {
                    filtered.append(c);
                    canMinus = false;
                } else if (c == '.' && canDot) {
                    filtered.append(c);
                    canDot = false;
                }
            }
            super.insertText(filtered.toString());
        }
    }

    /**
     * 🔧 MCRe：BigDecimal 专用输入框——支持科学记数法 e/E。 解析路径：String → BigDecimal（自研 DynamicAccuracy 库构造器原生支持
     * e/E）→ WorldReposition.parseOrFallback。 非法输入（如 "1e"、"1e10.5"、".e5"）在 responder 端用 BigDecimal
     * 构造器校验后静默丢弃，保留旧值。
     */
    private static class BigDecimalEditBox extends EditBox {
        private BigDecimalEditBox(final Font font, final int x, final int y, final int width, final int height, final Component narration) {
            super(font, x, y, width, height, narration);
            this.setMaxLength(Integer.MAX_VALUE);
        }

        /** 校验 candidate 是否为合法 BigDecimal（含科学记数法）的合法前缀——输入过程的中间态（如 "1e"、"1."、"1e-"）也放行 */
        private boolean isValidPrefix(final String candidate) {
            if (candidate.isEmpty()) {
                return true;
            }

            boolean hasDigit = false;
            boolean hasDot = false;
            boolean hasE = false;
            for (int i = 0; i < candidate.length(); i++) {
                char ch = candidate.charAt(i);
                if (ch >= '0' && ch <= '9') {
                    hasDigit = true;
                } else if (ch == '.') {
                    // 小数点只能出现一次，且不能出现在指数部分（e/E 之后）
                    if (hasDot || hasE) return false;
                    hasDot = true;
                } else if (ch == 'e' || ch == 'E') {
                    // e 只能出现一次，且前面必须有数字（"1e" 是 "1e12" 的前缀 ✓ 放行）
                    if (hasE || !hasDigit) return false;
                    hasE = true;
                } else if (ch == '-' || ch == '+') {
                    // 符号只能出现在开头或 e/E 之后（"-1"、"1e-5" 的前缀 ✓ 放行）
                    if (i != 0 && candidate.charAt(i - 1) != 'e' && candidate.charAt(i - 1) != 'E') return false;
                } else {
                    return false;
                }
            }

            return true;
        }

        private boolean canInsertAtCursor(final char c) {
            StringBuilder sb = new StringBuilder(this.getValue());
            sb.insert(this.getCursorPosition(), c);
            return isValidPrefix(sb.toString());
        }

        @Override
        public boolean charTyped(final CharacterEvent event) {
            int codepoint = event.codepoint();
            char c = (char) codepoint;
            // 只允许 ASCII 可打印字符
            if (codepoint > 127) return false;
            return canInsertAtCursor(c) && super.charTyped(event);
        }

        @Override
        public void insertText(final String input) {
            // 🔧 修复：逐字符累积校验（前序字符计入 candidate）——粘贴 "1e12"/"1.5" 整串时
            // 每个字符都能看到前文（否则 "12e5" 粘贴时 'e' 前无数字被误拒）
            StringBuilder candidate = new StringBuilder(this.getValue());
            int cursor = this.getCursorPosition();
            StringBuilder accepted = new StringBuilder();
            for (int i = 0; i < input.length(); i++) {
                char c = input.charAt(i);
                candidate.insert(cursor + accepted.length(), c);
                if (isValidPrefix(candidate.toString())) {
                    accepted.append(c);
                } else {
                    candidate.deleteCharAt(cursor + accepted.length());
                }
            }

            super.insertText(accepted.toString());
        }
    }
}