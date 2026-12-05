package test;

import net.MinecraftTools.coordinates.Coordinate256Mode;
import org.junit.jupiter.api.Test;

/**
 * 🔧 MCRe「256bit 坐标」——实体精确位置的<b>分级判定</b>单元测试。
 *
 * <p>钉住：只有坐标超出 int 可表示范围（±2³¹ 格）的实体才需要精确位置
 * （因为 blockPosition()/chunkPosition() 是 int ⇒ 超出即截断成镜像位置）；
 * 近处实体零开销。
 */
public class Coordinate256ModeUnitTests {

    @Test
    public void insideIntRangeNeedsNoPrecisePosition() {
        if (Coordinate256Mode.needsPrecisePosition(0.0, 0.0)) {
            throw new AssertionError("原点不需要精确位置");
        }
        if (Coordinate256Mode.needsPrecisePosition(2147483647.0, -2147483647.0)) {
            throw new AssertionError("int 上界内不需要精确位置");
        }
        if (Coordinate256Mode.needsPrecisePosition(1.0E9, 1.0E9)) {
            throw new AssertionError("常规坐标不需要精确位置");
        }
    }

    @Test
    public void beyondIntRangeNeedsPrecisePosition() {
        if (!Coordinate256Mode.needsPrecisePosition(2147483648.0, 0.0)) {
            throw new AssertionError("超出 int 上界需要精确位置");
        }
        if (!Coordinate256Mode.needsPrecisePosition(0.0, -2147483648.0)) {
            throw new AssertionError("负方向超出 int 范围同样需要精确位置");
        }
        if (!Coordinate256Mode.needsPrecisePosition(1.0E15, 0.0)) {
            throw new AssertionError("极远坐标需要精确位置");
        }
    }

    @Test
    public void infiniteCoordinatesNeedPrecisePosition() {
        if (!Coordinate256Mode.needsPrecisePosition(Double.POSITIVE_INFINITY, 0.0)) {
            throw new AssertionError("Infinity 需要精确位置");
        }
        if (!Coordinate256Mode.needsPrecisePosition(0.0, Double.NEGATIVE_INFINITY)) {
            throw new AssertionError("-Infinity 需要精确位置");
        }
    }

    @Test
    public void nanIsTreatedConservatively() {
        // NaN 的比较恒 false ⇒ 判定为「不需要」⇒ 不让 NaN 把实体拖进 256bit 路径
        if (Coordinate256Mode.needsPrecisePosition(Double.NaN, Double.NaN)) {
            throw new AssertionError("NaN 应保守地判定为不需要精确位置");
        }
    }
}
