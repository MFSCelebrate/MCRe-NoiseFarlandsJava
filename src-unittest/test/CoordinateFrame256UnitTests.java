package test;

import net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256;
import net.MinecraftTools.coordinates.CoordinateFrame;
import net.MinecraftTools.coordinates.IntChunkPos;
import org.junit.jupiter.api.Test;

/**
 * 🔧 MCRe「256bit 坐标」——坐标窗口（{@link CoordinateFrame}）单元测试（纯数学，不依赖 Minecraft 运行时）。
 *
 * <p>钉住窗口机制的核心不变量：
 * <ol>
 *   <li>局部坐标恒为 int（热路径零退化）；</li>
 *   <li>绝对坐标 256 位精确（锚点再远也不掉精度）；</li>
 *   <li>局部↔绝对往返无损；</li>
 *   <li>越界必须<b>抛异常</b>而不是静默截断；</li>
 *   <li>溢出语义：定长 256 位<b>回绕</b>（与 BigInteger 任意精度不同 → 刻意选择，需显式记录）。</li>
 * </ol>
 */
public class CoordinateFrame256UnitTests {

    @Test
    public void identityFrameRoundTrip() {
        final CoordinateFrame frame = CoordinateFrame.IDENTITY;
        for (final int local : new int[] {0, 1, -1, 1000, -1000, 1 << 20, -(1 << 20)}) {
            final IntChunkPos absolute = frame.toAbsoluteChunk(local, -local);
            if (frame.toLocalChunkX(absolute) != local) {
                throw new AssertionError("恒等窗口 X 往返失败 @ " + local);
            }
            if (frame.toLocalChunkZ(absolute) != -local) {
                throw new AssertionError("恒等窗口 Z 往返失败 @ " + local);
            }
        }
    }

    @Test
    public void nonIdentityFrameKeepsAbsolutePrecision() {
        // 锚点放在 2^100 区块（远超 long 范围）→ 局部仍须精确
        final IntChunkPos origin = new IntChunkPos(IntRefactor256.of(1).shiftLeft(100), IntRefactor256.of(1).shiftLeft(100));
        final CoordinateFrame frame = new CoordinateFrame(origin);
        final IntChunkPos absolute = frame.toAbsoluteChunk(5, -7);
        if (frame.toLocalChunkX(absolute) != 5 || frame.toLocalChunkZ(absolute) != -7) {
            throw new AssertionError("非恒等窗口往返失败");
        }
        // 绝对坐标确实远超 long
        if (absolute.x().bitLength() <= 63) {
            throw new AssertionError("锚点应超出 long 范围，实际位长 " + absolute.x().bitLength());
        }
    }

    @Test
    public void localOverflowIsRejectedNotTruncated() {
        final CoordinateFrame frame = CoordinateFrame.IDENTITY;
        // 2^31 区块超出 int 范围 → 必须抛异常
        final IntChunkPos tooFar = new IntChunkPos(IntRefactor256.of(1).shiftLeft(31), IntRefactor256.ZERO);
        boolean thrown = false;
        try {
            frame.toLocalChunkX(tooFar);
        } catch (CoordinateFrame.LocalOverflowException expected) {
            thrown = true;
        }
        if (!thrown) {
            throw new AssertionError("局部坐标越界必须抛 LocalOverflowException（不能静默截断）");
        }
    }

    @Test
    public void intRangeBoundariesAreExact() {
        // int 范围：[-2^31, 2^31-1]
        if (!CoordinateFrame.fitsInInt(IntRefactor256.of(Integer.MIN_VALUE))) {
            throw new AssertionError("-2^31 应能放进 int");
        }
        if (!CoordinateFrame.fitsInInt(IntRefactor256.of(Integer.MAX_VALUE))) {
            throw new AssertionError("2^31-1 应能放进 int");
        }
        if (CoordinateFrame.fitsInInt(IntRefactor256.of(1).shiftLeft(31))) {
            throw new AssertionError("2^31 不应能放进 int");
        }
        if (CoordinateFrame.fitsInInt(IntRefactor256.of(1).shiftLeft(31).negate().subtract(IntRefactor256.ONE))) {
            throw new AssertionError("-2^31-1 不应能放进 int");
        }
    }

    @Test
    public void negativeChunkCoordinatesAreExact() {
        final CoordinateFrame frame = CoordinateFrame.IDENTITY;
        final IntChunkPos absolute = frame.toAbsoluteChunk(-3, -9);
        // 最小方块坐标 = 区块坐标 << 4（负数也精确：补码左移是算术左移）
        if (absolute.minBlockX().toLong() != -48L || absolute.minBlockZ().toLong() != -144L) {
            throw new AssertionError("负区块坐标的 minBlock 不精确：" + absolute.minBlockX() + " / " + absolute.minBlockZ());
        }
        if (frame.toLocalChunkX(absolute) != -3 || frame.toLocalChunkZ(absolute) != -9) {
            throw new AssertionError("负坐标往返失败");
        }
    }

    @Test
    public void chunkKeyRoundTrip() {
        final CoordinateFrame frame = CoordinateFrame.IDENTITY;
        final IntChunkPos absolute = frame.toAbsoluteChunk(12345, -6789);
        final long key = frame.toLocalChunkKey(absolute);
        final int[] local = CoordinateFrame.fromLocalChunkKey(key);
        if (local[0] != 12345 || local[1] != -6789) {
            throw new AssertionError("区块键往返失败：" + local[0] + " / " + local[1]);
        }
    }

    @Test
    public void overflowWrapsLikeFixedWidthInt256() {
        // ★ 刻意语义：定长 256 位溢出【回绕】而非抛异常（与 java.math.BigInteger 的任意精度不同）
        final IntRefactor256 max = IntRefactor256.MAX_VALUE;
        final IntRefactor256 wrapped = max.add(IntRefactor256.ONE);
        if (!wrapped.isNegative()) {
            throw new AssertionError("256 位溢出应回绕为负值，实际 " + wrapped);
        }
        if (wrapped.compareTo(IntRefactor256.MIN_VALUE) != 0) {
            throw new AssertionError("MAX_VALUE + 1 应回绕到 MIN_VALUE，实际 " + wrapped);
        }
    }

    @Test
    public void minBlockShiftIsExact() {
        final IntChunkPos pos = IntChunkPos.of(123456789L, -987654321L);
        if (pos.minBlockX().toLong() != 123456789L * 16L || pos.minBlockZ().toLong() != -987654321L * 16L) {
            throw new AssertionError("minBlock 左移 4 位不精确");
        }
    }
}
