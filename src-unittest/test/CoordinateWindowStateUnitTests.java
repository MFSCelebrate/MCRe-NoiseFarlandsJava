package test;

import net.MinecraftTools.Math._256bit_Refactoring.IntRefactor256;
import net.MinecraftTools.coordinates.CoordinateFrame;
import net.MinecraftTools.coordinates.CoordinateWindowState;
import net.MinecraftTools.coordinates.IntChunkPos;
import org.junit.jupiter.api.Test;

/**
 * 🔧 MCRe「256bit 坐标」——坐标窗口状态单元测试。
 *
 * <p>钉住最核心的不变量：<b>搬家后绝对坐标不变</b>（只换记账基准）⇒ 地形/存档内容/区块键全部不受影响。
 */
public class CoordinateWindowStateUnitTests {

    @Test
    public void relocationKeepsAbsoluteCoordinates() {
        final CoordinateWindowState state = new CoordinateWindowState();
        final int localX = 12345;
        final int localZ = -6789;
        final IntRefactor256 beforeX = state.absoluteChunkX(localX);
        final IntRefactor256 beforeZ = state.absoluteChunkZ(localZ);

        state.relocate(localX, localZ);

        // 搬家后局部归零，但绝对坐标必须一模一样
        if (!state.absoluteChunkX(0).equals(beforeX) || !state.absoluteChunkZ(0).equals(beforeZ)) {
            throw new AssertionError("搬家必须保持绝对坐标不变");
        }
        if (state.localChunkX(beforeX) != 0 || state.localChunkZ(beforeZ) != 0) {
            throw new AssertionError("搬家后局部应归零");
        }
    }

    @Test
    public void relocationMovesAnchorSoLocalStaysSmall() {
        final CoordinateWindowState state = new CoordinateWindowState();
        final int localX = 1_000_000_000;
        state.relocate(localX, 0);
        if (state.frame().origin().x().bitLength() < 29) {
            throw new AssertionError("新锚点应吸收掉局部坐标的量级");
        }
        if (state.localChunkX(state.absoluteChunkX(0)) != 0) {
            throw new AssertionError("搬家后局部应归零");
        }
    }

    @Test
    public void relocationTriggerUsesThreshold() {
        final CoordinateWindowState state = new CoordinateWindowState();
        if (state.needsRelocation(1000, 1000)) {
            throw new AssertionError("近处不应触发搬家");
        }
        if (!state.needsRelocation(CoordinateWindowState.RELOCATION_THRESHOLD, 0)) {
            throw new AssertionError("接近 int 边界应触发搬家");
        }
        if (!state.needsRelocation(0, -CoordinateWindowState.RELOCATION_THRESHOLD)) {
            throw new AssertionError("负方向同样应触发搬家");
        }
    }

    @Test
    public void anchorSurvivesSaveLoadRoundTrip() {
        final CoordinateWindowState state = new CoordinateWindowState();
        state.relocate(987_654, -123_456);
        final net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
        state.save(tag);

        final CoordinateWindowState restored = new CoordinateWindowState();
        restored.load(tag);

        if (!restored.frame().origin().x().equals(state.frame().origin().x())
            || !restored.frame().origin().z().equals(state.frame().origin().z())) {
            throw new AssertionError("锚点存取往返失败");
        }
    }

    @Test
    public void missingAnchorMeansIdentityFrame() {
        final CoordinateWindowState state = new CoordinateWindowState();
        state.load(new net.minecraft.nbt.CompoundTag());
        if (!state.frame().isIdentity()) {
            throw new AssertionError("旧存档（无锚点）应回落到恒等窗口");
        }
    }

    @Test
    public void absoluteCoordinatesExceedLongRange() {
        // 锚点放到 2^100 区块 ⇒ 绝对坐标远超 long ⇒ 256bit 才是必需
        final CoordinateFrame frame = new CoordinateFrame(
            new IntChunkPos(IntRefactor256.of(1L).shiftLeft(100), IntRefactor256.of(1L).shiftLeft(100)));
        final CoordinateWindowState state = new CoordinateWindowState(frame);
        final IntRefactor256 absolute = state.absoluteChunkX(0);
        if (absolute.bitLength() <= 63) {
            throw new AssertionError("绝对坐标应超出 long 范围");
        }
    }
}
