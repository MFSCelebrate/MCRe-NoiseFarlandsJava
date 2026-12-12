package net.minecraft.world.level.levelgen.synth;

import com.google.common.annotations.VisibleForTesting;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.Locale;
import java.util.stream.IntStream;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.MinecraftTools.Math.DynamicAccuracy.BigDecimal;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldReposition;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.client.gui.screens.worldselection.WorldMainSettingScreen;
import com.mojang.datafixers.util.Pair;
import it.unimi.dsi.fastutil.doubles.DoubleArrayList;
import net.minecraft.core.Direction;

public class BlendedNoise implements DensityFunction.SimpleFunction {
    private static final Codec<
            Double> SCALE_RANGE = Codec.doubleRange(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);
    private static final MapCodec<BlendedNoise> DATA_CODEC = RecordCodecBuilder.mapCodec(
            i -> i.group(
                    SCALE_RANGE.fieldOf("xz_scale").forGetter(n -> n.xzScale),
                    SCALE_RANGE.fieldOf("y_scale").forGetter(n -> n.yScale),
                    SCALE_RANGE.fieldOf("xz_factor").forGetter(n -> n.xzFactor),
                    SCALE_RANGE.fieldOf("y_factor").forGetter(n -> n.yFactor),
                    Codec.doubleRange(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY).fieldOf("smear_scale_multiplier").forGetter(n -> n.smearScaleMultiplier)
            )
                    .apply(i, BlendedNoise::createUnseeded)
    );
    public static final KeyDispatchDataCodec<
            BlendedNoise> CODEC = KeyDispatchDataCodec.of(DATA_CODEC);
    // 🔧 MCRe 地形管线：字段去 final + protected 空构造——mcbedrockgen 副本 extends 本类（类型兼容进 JSON 树）
    protected PerlinNoise minLimitNoise;
    protected PerlinNoise maxLimitNoise;
    protected PerlinNoise mainNoise;
    protected double xzMultiplier;
    protected double yMultiplier;
    protected double xzFactor;
    protected double yFactor;
    protected double smearScaleMultiplier;
    protected double maxValue;
    /** 🔧 256bit 坐标链（平滑偏移，Frost_Nova 方案）：低频偏移噪声（种子派生自主噪声 origin）——
     *  采样坐标 + 偏移打破 Perlin 晶格周期性（int 域外生效，0 附近逐位不变）。 */
    protected ImprovedNoise offsetNoiseX;
    protected ImprovedNoise offsetNoiseZ;
    protected double xzScale;
    protected double yScale;

    // ──────── 🔧 MCRe「使用 BigDecimal / BigInteger 重写地形」：精确常量缓存 ────────
    // 在构造器里一次性初始化（区块生成是多线程的，惰性初始化有可见性风险）。
    protected BigDecimal xzMultiplierExact;
    protected BigDecimal yMultiplierExact;
    protected BigDecimal xzFactorExact;
    protected BigDecimal yFactorExact;
    protected BigDecimal smearScaleMultiplierExact;
    private static final BigDecimal HALF_BD = BigDecimal.valueOf(0.5);

    private static boolean is1_18Exp4Mode() {
        WorldMainSettingScreen.FarLandsConfigData config = WorldMainSettingScreen.FarLandsConfigData.activeConfig;
        return config != null && ("1.18-exp-32bit".equals(config.precisionMode) || "1.18-exp-64bit".equals(config.precisionMode));
    }

    private static PerlinNoise createLimitNoiseExp4(RandomSource random) {
        DoubleArrayList amplitudes = new DoubleArrayList(new double[16]);
        for (int i = 0; i < 7; i++) amplitudes.set(i, 1.0);
        for (int i = 7; i < 16; i++) amplitudes.set(i, 0.0);
        return new PerlinNoise(random, Pair.of(-15, amplitudes), true);
    }

    /** 🔧 MCRe 地形管线：副本子类用（字段由子类遮蔽初始化） */
    protected BlendedNoise() {
    }

    public static BlendedNoise createUnseeded(
            final double xzScale, final double yScale, final double xzFactor, final double yFactor, final double smearScaleMultiplier) {
        return new BlendedNoise(new XoroshiroRandomSource(0L), xzScale, yScale, xzFactor, yFactor, smearScaleMultiplier);
    }

    /** 🔧 256bit 坐标链（平滑偏移，Frost_Nova 方案）：辅助噪声的采样坐标叠加「由世界种子派生的
     *  低频偏移噪声」——底层 Perlin wrap 折回相同位置时，真实坐标不同 ⇒ 偏移不同 ⇒ 周期性打破。
     *  仅在 int 域外（|blockX/Z| > 2^31-1）生效——0 附近地形逐位不变。系统属性 -Dmcre.noiseSmoothOffset=false 可关闭。 */
    private static final boolean SMOOTH_OFFSET_ENABLED =
        !"false".equalsIgnoreCase(System.getProperty("mcre.noiseSmoothOffset", "true"));
    /** 🔧 偏移噪声的输入降频因子：2^20 格的输入尺度——保证 2^35 格处的偏移噪声输入
     *  （≈2.76e6）落在 int 域内（否则 ImprovedNoise 的 floorToIntWithWrap 饱和 ⇒ 偏移失效）。 */
    private static final double OFFSET_NOISE_SCALE = 1048576.0;
    private static final double OFFSET_AMPLITUDE = 1024.0;

    private static long deriveOffsetSeed(final PerlinNoise noise) {
        for (int i = 0; i < 16; i++) {
            ImprovedNoise octave = noise.getOctaveNoise(i);
            if (octave != null) {
                return Double.doubleToRawLongBits(octave.xo) ^ Double.doubleToRawLongBits(octave.zo);
            }
        }
        return 0x5EED0000L;
    }

    private static boolean smoothOffsetActive(final DensityFunction.FunctionContext context) {
        if (!SMOOTH_OFFSET_ENABLED) {
            return false;
        }
        final long bx = context.blockX();
        final long bz = context.blockZ();
        return bx > 2147483647L || bx < -2147483648L || bz > 2147483647L || bz < -2147483648L;
    }

    private BlendedNoise(
            final PerlinNoise minLimitNoise,
            final PerlinNoise maxLimitNoise,
            final PerlinNoise mainNoise,
            final double xzScale,
            final double yScale,
            final double xzFactor,
            final double yFactor,
            final double smearScaleMultiplier) {
        this.minLimitNoise = minLimitNoise;
        this.maxLimitNoise = maxLimitNoise;
        this.mainNoise = mainNoise;
        this.xzScale = xzScale;
        this.yScale = yScale;
        this.xzFactor = xzFactor;
        this.yFactor = yFactor;
        this.smearScaleMultiplier = smearScaleMultiplier;



        // 修改：在 Bedrock 模式下对乘数因子进行 float 截断
        double rawXzMultiplier = 684.412 * this.xzScale;
        double rawYMultiplier = 684.412 * this.yScale;

        this.xzMultiplier = rawXzMultiplier;
        this.yMultiplier = rawYMultiplier;

        // maxValue 通过 minLimitNoise.maxBrokenValue 计算，该方法内部已根据 isBedrockMode() 切换精度
        // 若当前为 Bedrock 模式，maxBrokenValue 会返回截断后的值
        this.maxValue = minLimitNoise.maxBrokenValue(this.yMultiplier);

        // 🔧 平滑偏移噪声：种子派生自主噪声的 origin 位模式（世界种子间接派生——不同世界不同偏移）
        final long offsetSeed = deriveOffsetSeed(minLimitNoise);
        this.offsetNoiseX = new ImprovedNoise(new LegacyRandomSource(offsetSeed));
        this.offsetNoiseZ = new ImprovedNoise(new LegacyRandomSource(offsetSeed ^ 0x9E3779B97F4A7C15L));

        // 🔧 MCRe 精确路径常量：把上面那些 double 系数解释为它们的精确 IEEE 754 值
        // （构造期初始化 → 多线程区块生成时无可见性风险）
        this.xzMultiplierExact = new BigDecimal(this.xzMultiplier);
        this.yMultiplierExact = new BigDecimal(this.yMultiplier);
        this.xzFactorExact = new BigDecimal(this.xzFactor);
        this.yFactorExact = new BigDecimal(this.yFactor);
        this.smearScaleMultiplierExact = new BigDecimal(this.smearScaleMultiplier);
    }

    @VisibleForTesting
    public BlendedNoise(
            final RandomSource random, final double xzScale, final double yScale, final double xzFactor, final double yFactor, final double smearScaleMultiplier) {
        boolean exp4 = is1_18Exp4Mode();
        double actualXzScale = exp4 ? 1.0 : xzScale;

        this(
        exp4 ? createLimitNoiseExp4(random) : PerlinNoise.createLegacyForBlendedNoise(random, IntStream.rangeClosed(-15, 0)),
        exp4 ? createLimitNoiseExp4(random) : PerlinNoise.createLegacyForBlendedNoise(random, IntStream.rangeClosed(-15, 0)),
        exp4 ? PerlinNoise.createLegacyForBlendedNoise(random, IntStream.rangeClosed(-7, 0))
                : PerlinNoise.createLegacyForBlendedNoise(random, IntStream.rangeClosed(-7, 0)),
        actualXzScale, yScale, xzFactor, yFactor, smearScaleMultiplier
        );
    }

    public BlendedNoise withNewRandom(final RandomSource terrainRandom) {
        return new BlendedNoise(terrainRandom, this.xzScale, this.yScale, this.xzFactor, this.yFactor, this.smearScaleMultiplier);
    }

    @Override
    public double compute(final DensityFunction.FunctionContext context) {

        // === 🔧 MCRe「使用 BigDecimal / BigInteger 重写地形」精确分支 ===
        // 只有坐标大到 double 会失真（绝对误差 > 0.5 格）时才切换，近处保持原快路径（零开销）。
        // Bedrock 模式（float 语义）不参与——那是有意为之的精度模拟。
        if (ExactNoiseMath.enabled()) {
            final double roughX = WorldReposition.reposition(context.blockX(), Direction.Axis.X);
            final double roughY = WorldReposition.reposition(context.blockY(), Direction.Axis.Y);
            final double roughZ = WorldReposition.reposition(context.blockZ(), Direction.Axis.Z);
            if (ExactNoiseMath.needsExact(roughX, roughY, roughZ, this.xzMultiplier, this.yMultiplier)) {
                return this.computeExact(context);
            }
        }

        // === 原 double 实现 ===
        // 🔧 MCRe：先施加 WorldReposition 偏移（newPos = pos * scale + shift），再乘 xzMultiplier/yMultiplier
        double limitX = WorldReposition.reposition(context.blockX(), Direction.Axis.X);
        double limitY = WorldReposition.reposition(context.blockY(), Direction.Axis.Y);
        double limitZ = WorldReposition.reposition(context.blockZ(), Direction.Axis.Z);
        // 🔧 256bit 坐标链（整数晶格除法，Frost_Nova 方案）：block → cell（cellWidth=4）**先除后采**——
        //    原「先乘后采」（block × 171 = 2.9e12）会让 ImprovedNoise 内部的 Mth.floor (int) 截断
        //    在 2^32 倍数处折叠到 0 ⇒ 网格世界复制。先除 cellWidth 后，输入降到 int 域内不截断。
        //    数学等价：(block/4) × 171 ≡ block × 171 / 4（乘除交换），但采样输入域缩小 4 倍。
        //    ⚠ 天花板：cell 域 × multiplier 超 int 仍会截断（≈2^38 格），渐进长尾。
        limitX /= 4;
        limitZ /= 4;
        // 🔧 256bit 坐标链（平滑偏移，Frost_Nova 方案）：int 域外叠加低频偏移——底层 Perlin wrap
        //    折回相同位置时真实坐标不同 ⇒ 偏移不同 ⇒ Perlin 晶格周期性打破（网格世界消除）。
        //    偏移噪声输入 = 真实坐标 / 2^20（低频平滑）；幅度 1024 格。
        if (smoothOffsetActive(context)) {
            final double offsetInputX = limitX / OFFSET_NOISE_SCALE;
            final double offsetInputZ = limitZ / OFFSET_NOISE_SCALE;
            limitX += this.offsetNoiseX.noise(offsetInputX, 0.0, offsetInputZ) * OFFSET_AMPLITUDE;
            limitZ += this.offsetNoiseZ.noise(offsetInputX, 0.0, offsetInputZ) * OFFSET_AMPLITUDE;
        }
        limitX = limitX * this.xzMultiplier;
        limitY = limitY * this.yMultiplier;
        limitZ = limitZ * this.xzMultiplier;
        double mainX = limitX / this.xzFactor;
        double mainY = limitY / this.yFactor;
        double mainZ = limitZ / this.xzFactor;
        double limitSmear = this.yMultiplier * this.smearScaleMultiplier;
        double mainSmear = limitSmear / this.yFactor;
        double blendMin = 0.0;
        double blendMax = 0.0;
        double mainNoiseValue = 0.0;
        boolean optimizeLoop = true;
        double pow = 1.0;

        for (int i = 0; i < 8; i++) {
            ImprovedNoise noise = this.mainNoise.getOctaveNoise(i);
            if (noise != null) {
                mainNoiseValue +=
                        noise.noise(
                                        PerlinNoise.wrap(mainX * pow), PerlinNoise.wrap(mainY * pow), PerlinNoise.wrap(mainZ * pow), mainSmear * pow, mainY * pow
                                ) / pow;
            }
            pow /= 2.0;
        }

        double factor = (mainNoiseValue / 10.0 + 1.0) / 2.0;
        boolean isMax = factor >= 1.0;
        boolean isMin = factor <= 0.0;
        pow = 1.0;

        for (int i = 0; i < 16; i++) {
            double wx = PerlinNoise.wrap(limitX * pow);
            double wy = PerlinNoise.wrap(limitY * pow);
            double wz = PerlinNoise.wrap(limitZ * pow);
            double yScalePow = limitSmear * pow;
            double limitYPow = limitY * pow;

            if (!isMax) {
                ImprovedNoise minNoise = this.minLimitNoise.getOctaveNoise(i);
                if (minNoise != null) {
                    blendMin += minNoise.noise(wx, wy, wz, limitSmear * pow, limitY * pow) / pow;
                }
            }

            if (!isMin) {
                ImprovedNoise maxNoise = this.maxLimitNoise.getOctaveNoise(i);
                if (maxNoise != null) {
                    blendMax += maxNoise.noise(wx, wy, wz, limitSmear * pow, limitY * pow) / pow;
                }
            }

            pow /= 2.0;
        }

        double result = Mth.clampedLerp(factor, blendMin / 512.0, blendMax / 512.0) / 128.0;
        return result;
    }

    /**
     * 🔧 MCRe「使用 BigDecimal / BigInteger 重写地形」——精确版 {@link #compute}。
     *
     * <p>与原版 double 分支**逐句对应**，只把坐标链换成精确运算：
     *
     * <pre>
     *   整数方块坐标 → WorldReposition（BigDecimal ×scale+shift）→ × xzMultiplier → ÷ xzFactor
     *   → × 2^k（每 octave）→ wrapExact（精确取模折叠）→ ImprovedNoise.noiseExact（精确 floor + 小数）
     * </pre>
     *
     * <b>刻意保留的语义</b>：{@code (int)Math.floor} 的饱和（平面边境之地）、int 晶格索引、hash 溢出、 噪声输出的 double
     * 加权求和（输出值域小，精度足够）。
     *
     * <p>性能：每样本约 20~40 次 BigDecimal 运算（微秒级），只在大坐标区域启用（见 {@link ExactNoiseMath#needsExact}）。
     */
    private double computeExact(final DensityFunction.FunctionContext context) {
        // ⚠️ 从**整数**方块坐标开始精确化——绝不经过 double（double 在 2^53 以上已无法区分相邻方块）
        BigDecimal posX = WorldReposition.reposition(context.blockXExact(), Direction.Axis.X);
        BigDecimal posY = WorldReposition.reposition(context.blockYExact(), Direction.Axis.Y);
        BigDecimal posZ = WorldReposition.reposition(context.blockZExact(), Direction.Axis.Z);

        final BigDecimal limitX = posX.multiply(this.xzMultiplierExact);
        final BigDecimal limitY = posY.multiply(this.yMultiplierExact);
        final BigDecimal limitZ = posZ.multiply(this.xzMultiplierExact);
        final BigDecimal mainX = limitX.divide(this.xzFactorExact, ExactNoiseMath.DIVISION);
        final BigDecimal mainY = limitY.divide(this.yFactorExact, ExactNoiseMath.DIVISION);
        final BigDecimal mainZ = limitZ.divide(this.xzFactorExact, ExactNoiseMath.DIVISION);
        final BigDecimal limitSmear = this.yMultiplierExact.multiply(this.smearScaleMultiplierExact);
        final BigDecimal mainSmear = limitSmear.divide(this.yFactorExact, ExactNoiseMath.DIVISION);

        // ── 主噪声（8 个 octave）──
        double mainNoiseValue = 0.0;
        BigDecimal pow = BigDecimal.ONE;

        for (int i = 0; i < 8; i++) {
            final ImprovedNoise noise = this.mainNoise.getOctaveNoise(i);
            if (noise != null) {
                final double noiseVal = noise.noiseExact(
                        PerlinNoise.wrapExact(mainX.multiply(pow)),
                        PerlinNoise.wrapExact(mainY.multiply(pow)),
                        PerlinNoise.wrapExact(mainZ.multiply(pow)),
                        mainSmear.multiply(pow),
                        mainY.multiply(pow));
                mainNoiseValue += noiseVal / pow.doubleValue();
            }
            pow = pow.multiply(HALF_BD);
        }

        final double factor = (mainNoiseValue / 10.0 + 1.0) / 2.0;
        final boolean isMax = factor >= 1.0;
        final boolean isMin = factor <= 0.0;

        // ── 极限噪声（16 个 octave，min/max 双路混合）──
        double blendMin = 0.0;
        double blendMax = 0.0;
        pow = BigDecimal.ONE;

        for (int i = 0; i < 16; i++) {
            final BigDecimal wx = PerlinNoise.wrapExact(limitX.multiply(pow));
            final BigDecimal wy = PerlinNoise.wrapExact(limitY.multiply(pow));
            final BigDecimal wz = PerlinNoise.wrapExact(limitZ.multiply(pow));
            final BigDecimal smearPow = limitSmear.multiply(pow);
            final BigDecimal limitYPow = limitY.multiply(pow);

            if (!isMax) {
                final ImprovedNoise minNoise = this.minLimitNoise.getOctaveNoise(i);
                if (minNoise != null) {
                    blendMin +=
                            minNoise.noiseExact(wx, wy, wz, smearPow, limitYPow) / pow.doubleValue();
                }
            }

            if (!isMin) {
                final ImprovedNoise maxNoise = this.maxLimitNoise.getOctaveNoise(i);
                if (maxNoise != null) {
                    blendMax +=
                            maxNoise.noiseExact(wx, wy, wz, smearPow, limitYPow) / pow.doubleValue();
                }
            }

            pow = pow.multiply(HALF_BD);
        }

        return Mth.clampedLerp(factor, blendMin / 512.0, blendMax / 512.0) / 128.0;
    }

    @Override
    public double minValue() {
        double result = -this.maxValue();

        return result;
    }

    @Override
    public double maxValue() {
        double result = this.maxValue;

        return result;
    }

    @VisibleForTesting
    public void parityConfigString(final StringBuilder sb) {
        sb.append("BlendedNoise{minLimitNoise=");
        this.minLimitNoise.parityConfigString(sb);
        sb.append(", maxLimitNoise=");
        this.maxLimitNoise.parityConfigString(sb);
        sb.append(", mainNoise=");
        this.mainNoise.parityConfigString(sb);
        sb.append(
                String.format(
                        Locale.ROOT,
                        ", xzScale=%.3f, yScale=%.3f, xzMainScale=%.3f, yMainScale=%.3f, cellWidth=4, cellHeight=8",
                        684.412,
                        684.412,
                        8.555150000000001,
                        4.277575000000001
                )
        )
                .append('}');
    }

    @Override
    public KeyDispatchDataCodec<? extends DensityFunction> codec() {
        return CODEC;
    }
}