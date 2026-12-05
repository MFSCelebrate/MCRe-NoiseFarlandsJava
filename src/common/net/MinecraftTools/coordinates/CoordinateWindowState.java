package net.MinecraftTools.coordinates;

import net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;

/**
 * 🔧 MCRe「256bit 坐标」——<b>坐标窗口状态</b>：当前窗口锚点（256 位）+ 局部区块坐标（int）的换算与搬家。
 *
 * <p><b>核心语义（关键）</b>：窗口搬家 = <b>绝对坐标不动、只换记账基准</b>：
 * <pre>{@code
 *   搬家前：绝对 = 锚点A + 局部
 *   搬家后：绝对 = 锚点B + 局部'   其中 锚点B = 锚点A + 局部、局部' = 0
 * }</pre>
 * ⇒ <b>地形、存档内容、区块存储键全部不变</b>（区块键本来就是局部的）⇒ 搬家对玩家完全不可见，
 * 只是把「会溢出 int 的局部坐标」换成「永远在 int 范围内的局部坐标」。
 *
 * <p><b>与 {@code WorldReposition}（偏移缩放）正交 ✅</b>：偏移缩放改的是<b>地形生成器采样到的坐标</b>
 * （生成什么地形），窗口改的是<b>绝对坐标的记账基准</b>（坐标怎么表示）⇒ 两者可同时存在、互不干涉。
 *
 * <p>对应 1.18.1 BigInteger 版的 {@code WorldCoordinateFrame} + {@code CoordinateWindowSave}
 * （锚点落盘 ⇒ 换锚点后旧存档仍可读）。
 *
 * @author MCRe NoiseFarlandsJava
 * @since 2026-11-28
 */
public final class CoordinateWindowState {

    /** 存档里的锚点键（X，十进制字符串） */
    public static final String TAG_ANCHOR_X = "mcre_window_anchor_x";

    /** 存档里的锚点键（Z，十进制字符串） */
    public static final String TAG_ANCHOR_Z = "mcre_window_anchor_z";

    /**
     * 搬家阈值：局部区块坐标的绝对值超过 {@code 2^31 − 2^28} 时提前搬家
     * （留 2^28 区块 ≈ 16.7M 格的余量给区块加载半径 ⇒ 搬家时不会把已加载区块甩在窗口外）。
     */
    public static final int RELOCATION_THRESHOLD = (1 << 31) - (1 << 28);

    /** 当前窗口（锚点 + 局部语义） */
    private volatile CoordinateFrame frame;

    public CoordinateWindowState() {
        this(CoordinateFrame.IDENTITY);
    }

    public CoordinateWindowState(final CoordinateFrame frame) {
        this.frame = frame == null ? CoordinateFrame.IDENTITY : frame;
    }

    /** 当前窗口帧（锚点） */
    public CoordinateFrame frame() {
        return this.frame;
    }

    /**
     * 局部区块 X → 绝对区块 X（256 位）。
     *
     * @param localChunkX 局部区块 X
     * @return 绝对区块 X
     */
    public IntRefactor256 absoluteChunkX(final int localChunkX) {
        return this.frame.toAbsoluteChunk(localChunkX, 0).x();
    }

    /**
     * 局部区块 Z → 绝对区块 Z（256 位）。
     *
     * @param localChunkZ 局部区块 Z
     * @return 绝对区块 Z
     */
    public IntRefactor256 absoluteChunkZ(final int localChunkZ) {
        return this.frame.toAbsoluteChunk(0, localChunkZ).z();
    }

    /**
     * 绝对区块 X → 局部区块 X。
     *
     * @param absoluteChunkX 绝对区块 X
     * @return 局部区块 X
     * @throws CoordinateFrame.LocalOverflowException 超出本窗口的局部 int 范围
     */
    public int localChunkX(final IntRefactor256 absoluteChunkX) {
        return this.frame.toLocalChunkX(new IntChunkPos(absoluteChunkX, IntRefactor256.ZERO));
    }

    /**
     * 绝对区块 Z → 局部区块 Z。
     *
     * @param absoluteChunkZ 绝对区块 Z
     * @return 局部区块 Z
     * @throws CoordinateFrame.LocalOverflowException 超出本窗口的局部 int 范围
     */
    public int localChunkZ(final IntRefactor256 absoluteChunkZ) {
        return this.frame.toLocalChunkZ(new IntChunkPos(IntRefactor256.ZERO, absoluteChunkZ));
    }

    /**
     * 当前局部坐标是否已接近 int 边界（需要搬家）。
     *
     * @param localChunkX 局部区块 X
     * @param localChunkZ 局部区块 Z
     * @return true = 建议搬家
     */
    public boolean needsRelocation(final int localChunkX, final int localChunkZ) {
        return Math.abs((long) localChunkX) >= RELOCATION_THRESHOLD || Math.abs((long) localChunkZ) >= RELOCATION_THRESHOLD;
    }

    /**
     * 执行搬家：<b>绝对坐标不变</b>，把当前局部坐标折进新锚点，局部归零。
     *
     * @param localChunkX 当前局部区块 X
     * @param localChunkZ 当前局部区块 Z
     * @return 搬家后的窗口帧
     */
    public CoordinateFrame relocate(final int localChunkX, final int localChunkZ) {
        final IntChunkPos relocated = this.frame.toAbsoluteChunk(localChunkX, localChunkZ);
        this.frame = new CoordinateFrame(relocated);
        return this.frame;
    }

    /**
     * ⭐ <b>强制搬家</b>：把给定的<b>绝对</b>区块坐标折进新锚点，局部归零。
     *
     * <p>用于「局部坐标已经溢出 int 范围」的兜底：此时无法再算出局部坐标 ⇒ 直接以绝对坐标为新锚点。
     * 绝对坐标不变 ⇒ 存档路径与区块键都不受影响 ✓
     *
     * @param absoluteChunkX 绝对区块 X
     * @param absoluteChunkZ 绝对区块 Z
     * @return 搬家后的窗口帧
     */
    public CoordinateFrame relocateToAbsolute(final IntRefactor256 absoluteChunkX, final IntRefactor256 absoluteChunkZ) {
        this.frame = new CoordinateFrame(new IntChunkPos(absoluteChunkX, absoluteChunkZ));
        return this.frame;
    }

    /**
     * 写入存档（锚点）。
     *
     * @param tag 目标标签
     */
    public void save(final CompoundTag tag) {
        final IntChunkPos origin = this.frame.origin();
        // ★ 用十进制字符串（NBT 字符串 codec 最简、且 IntRefactor256 原生支持 parse/toString）
        tag.putString(TAG_ANCHOR_X, origin.x().toString());
        tag.putString(TAG_ANCHOR_Z, origin.z().toString());
    }

    /**
     * 直接以十进制字符串载入锚点（存档读路径用；任一为空/非法 ⇒ 恒等窗口）。
     *
     * @param x 锚点 X（十进制字符串，可为 null）
     * @param z 锚点 Z（十进制字符串，可为 null）
     */
    public void loadAnchor(final String x, final String z) {
        if (x == null || z == null || x.isEmpty() || z.isEmpty()) {
            this.frame = CoordinateFrame.IDENTITY;
            return;
        }

        try {
            this.frame = new CoordinateFrame(new IntChunkPos(IntRefactor256.parseInt(x), IntRefactor256.parseInt(z)));
        } catch (final NumberFormatException ignored) {
            this.frame = CoordinateFrame.IDENTITY;
        }
    }

    /**
     * 从存档读取锚点（缺字段 ⇒ 恒等窗口 ⇒ 与旧存档兼容）。
     *
     * @param tag 存档标签
     */
    public void load(final Tag tag) {
        if (tag instanceof CompoundTag compound) {
            final String x = compound.getString(TAG_ANCHOR_X).orElse(null);
            final String z = compound.getString(TAG_ANCHOR_Z).orElse(null);

            if (x != null && z != null && !x.isEmpty() && !z.isEmpty()) {
                try {
                    this.frame = new CoordinateFrame(new IntChunkPos(IntRefactor256.parseInt(x), IntRefactor256.parseInt(z)));
                    return;
                } catch (final NumberFormatException ignored) {
                    // 锚点损坏 ⇒ 回落恒等窗口（不崩存档）
                }
            }
        }

        this.frame = CoordinateFrame.IDENTITY;
    }
}
