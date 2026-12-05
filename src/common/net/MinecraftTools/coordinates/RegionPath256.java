package net.MinecraftTools.coordinates;

import java.nio.file.Path;
import net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256;
import org.jspecify.annotations.Nullable;

/**
 * 🔧 MCRe「256bit 坐标」——<b>存档区域文件的 256bit 路径编码</b>
 * （对应 1.18.1 BigInteger 版的 {@code RegionFileStorage.resolveCoordinate(Path, BigInteger)}）。
 *
 * <p><b>为什么需要</b>：原版区域文件名是 {@code r.<regionX>.<regionZ>.mca}，其中 regionX/Z 是
 * <b>int</b>（区块坐标 ÷ 32）⇒ 区块坐标超过 2²⁷ 时区域索引溢出 int ⇒ <b>不同区域撞同一个文件名</b>
 * ⇒ 存档互相覆盖。256bit 化必须让路径能表达任意远的区域坐标。
 *
 * <p><b>做法</b>（照 1.18.1 BigInteger 版）：把坐标的<b>十进制数字</b>每 {@value #DIGITS_PER_LEVEL} 位切成一段，
 * 每段做一层目录 ⇒
 * <ul>
 *   <li>不受文件名长度限制（每层 ≤ 120 字符，目录名可以很长）；</li>
 *   <li>天然支持负坐标（十进制串自带 {@code '-'}）；</li>
 *   <li>路径分段唯一 ⇒ 不会撞名。</li>
 * </ul>
 *
 * <p>示例（区域坐标 X = −12345678901234567890）：
 * <pre>{@code
 * <存档根>/r./-12345678901234567890./0./region.mca
 * }</pre>
 *
 * @author MCRe NoiseFarlandsJava
 * @since 2026-11-28
 */
public final class RegionPath256 {

    /** 每层目录承载的十进制位数（照 1.18.1 BigInteger 版的 120） */
    public static final int DIGITS_PER_LEVEL = 120;

    private RegionPath256() {
    }

    /**
     * 把一个 256bit 坐标编码成分层目录（每段 {@value #DIGITS_PER_LEVEL} 位十进制数字）。
     *
     * @param directory  起始目录
     * @param coordinate 坐标（可为负）
     * @return 分层目录
     */
    public static Path resolve(final Path directory, final IntRefactor256 coordinate) {
        final String digits = coordinate.toString();
        Path result = directory;

        for (int start = 0; start < digits.length(); start += DIGITS_PER_LEVEL) {
            final int end = Math.min(start + DIGITS_PER_LEVEL, digits.length());
            result = result.resolve(digits.substring(start, end));
        }

        return result.resolve("_");
    }

    /**
     * ⭐ <b>反向解析</b>：从分层目录还原<b>绝对区域坐标</b>（搬家时需要：按绝对坐标配对，而不是按文件名）。
     *
     * <p>路径结构（由 {@link #resolveRegion} 生成）：
     * <pre>{@code
     * <root>/r./<X 段…>/_/<Z 段…>/region.mca
     * }</pre>
     * ⇒ X 段在「_」之前、Z 段在之后 ⇒ 各自把十进制段<b>直接拼接</b>即得原坐标（含负号）。
     *
     * @param root   存档根目录
     * @param file   区域文件路径
     * @param xAxis  true = 解析 X 坐标，false = 解析 Z 坐标
     * @return 绝对区域坐标；结构不匹配时返回 null
     */
    public static @Nullable IntRefactor256 parseRegionCoordinate(final Path root, final Path file, final boolean xAxis) {
        final Path relative;

        try {
            relative = root.relativize(file);
        } catch (final IllegalArgumentException e) {
            return null;
        }

        final StringBuilder digits = new StringBuilder();
        boolean afterSeparator = false;

        for (final Path part : relative) {
            final String name = part.toString();

            if (name.equals("_")) {
                afterSeparator = true;
                continue;
            }

            if (name.equals("region.mca") || name.equals("r.")) {
                continue;
            }

            // X 段在 "_" 之前、Z 段在之后 ⇒ 取「与目标轴相符」的那一侧
            if (afterSeparator != xAxis) {
                digits.append(name);
            }
        }

        if (digits.length() == 0) {
            return null;
        }

        try {
            return IntRefactor256.parseInt(digits.toString());
        } catch (final NumberFormatException e) {
            return null;
        }
    }

    /**
     * 组合 256bit 区域文件路径。
     *
     * @param directory 存档根目录
     * @param regionX   区域 X（256 位）
     * @param regionZ   区域 Z（256 位）
     * @return 区域文件路径
     */
    public static Path resolveRegion(final Path directory, final IntRefactor256 regionX, final IntRefactor256 regionZ) {
        return resolve(resolve(directory.resolve("r."), regionX), regionZ).resolve("region.mca");
    }
}
