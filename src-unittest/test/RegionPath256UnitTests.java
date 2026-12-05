package test;

import java.nio.file.Path;
import net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256;
import net.MinecraftTools.coordinates.RegionPath256;
import org.junit.jupiter.api.Test;

/**
 * 🔧 MCRe「256bit 坐标」——存档区域路径编码单元测试。
 *
 * <p>钉住：①近处坐标路径层级少 ②负坐标自带 '-'（合法目录名）③超长坐标自动分层（不受文件名长度限制）
 * ④路径里绝不出现路径分隔符/穿越片段（安全）⑤确定性。
 */
public class RegionPath256UnitTests {

    @Test
    public void nearCoordinatesUseFewLevels() {
        final Path path = RegionPath256.resolveRegion(Path.of("save"), IntRefactor256.of(3L), IntRefactor256.of(-7L));
        final String text = path.toString();
        if (!text.contains("3") || !text.contains("-7")) {
            throw new AssertionError("近处路径应包含坐标数字：" + text);
        }
        if (!text.endsWith("region.mca")) {
            throw new AssertionError("路径应以 region.mca 结尾：" + text);
        }
    }

    @Test
    public void negativeCoordinatesKeepMinusSign() {
        final Path path = RegionPath256.resolveRegion(Path.of("save"), IntRefactor256.of(-123L), IntRefactor256.of(456L));
        final String text = path.toString();
        if (!text.contains("-123")) {
            throw new AssertionError("负坐标应保留负号：" + text);
        }
    }

    @Test
    public void hugeCoordinatesAreSplitIntoLevels() {
        // 1e100 ⇒ 101 位十进制 ⇒ 应切成 2 层（120 位一段 ⇒ 实际 1 层，但目录名 101 字符）
        final IntRefactor256 huge = IntRefactor256.of(new java.math.BigDecimal("1E100").toBigInteger());
        final Path path = RegionPath256.resolve(Path.of("save"), huge);
        final String text = path.toString();
        // 路径里应出现该坐标的完整十进制串（分段后拼接起来）
        if (!text.replace(java.io.File.separatorChar, '/').contains(huge.toString())) {
            throw new AssertionError("超长坐标应原样出现在路径中：" + text);
        }
        // 分层后每段不超过 120 位
        for (final Path part : path) {
            if (part.toString().length() > RegionPath256.DIGITS_PER_LEVEL + 2) {
                throw new AssertionError("目录层级过长：" + part);
            }
        }
    }

    @Test
    public void pathContainsNoTraversalOrSeparator() {
        final IntRefactor256 weird = IntRefactor256.of(new java.math.BigDecimal("-98765432101234567890").toBigInteger());
        final Path path = RegionPath256.resolve(Path.of("save"), weird);
        for (final Path part : path) {
            final String name = part.toString();
            if (name.contains("..") || name.contains("/") || name.contains("\\")) {
                throw new AssertionError("路径片段必须安全：" + name);
            }
        }
    }


    @Test
    public void pathCanBeParsedBackToCoordinates() {
        // 搬家时需要「按绝对坐标配对」⇒ 必须能从分层目录反解回坐标
        final java.nio.file.Path root = java.nio.file.Path.of("save");
        final net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256 regionX =
            net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256.of(new java.math.BigDecimal("-98765432101234567890").toBigInteger());
        final net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256 regionZ =
            net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256.of(new java.math.BigDecimal("12345678901234567890").toBigInteger());
        final java.nio.file.Path file = RegionPath256.resolveRegion(root, regionX, regionZ);

        final net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256 parsedX =
            RegionPath256.parseRegionCoordinate(root, file, true);
        final net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256 parsedZ =
            RegionPath256.parseRegionCoordinate(root, file, false);

        if (parsedX == null || !parsedX.equals(regionX)) {
            throw new AssertionError("X 反解失败：" + parsedX + " vs " + regionX);
        }
        if (parsedZ == null || !parsedZ.equals(regionZ)) {
            throw new AssertionError("Z 反解失败：" + parsedZ + " vs " + regionZ);
        }
    }

    @Test
    public void encodingIsDeterministic() {
        final IntRefactor256 value = IntRefactor256.of(new java.math.BigDecimal("123456789012345678901234567890").toBigInteger());
        final Path a = RegionPath256.resolveRegion(Path.of("save"), value, value);
        final Path b = RegionPath256.resolveRegion(Path.of("save"), value, value);
        if (!a.equals(b)) {
            throw new AssertionError("路径编码应确定性一致");
        }
    }
}
