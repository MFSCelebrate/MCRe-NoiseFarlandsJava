package net.minecraft.client.renderer;

import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.Std140Builder;
import com.mojang.blaze3d.buffers.Std140SizeCalculator;
import com.mojang.blaze3d.systems.RenderSystem;
import java.nio.ByteBuffer;
import net.minecraft.client.DeltaTracker;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.lwjgl.system.MemoryStack;

@OnlyIn(Dist.CLIENT)
public class GlobalSettingsUniform implements AutoCloseable {
    public static final int UBO_SIZE = new Std140SizeCalculator().putIVec3().putVec3().putVec2().putFloat().putFloat().putInt().putInt().get();
    private final GpuBuffer buffer = RenderSystem.getDevice().createBuffer(() -> "Global Settings UBO", 136, UBO_SIZE);

    public void update(
        final int width,
        final int height,
        final double glintAlpha,
        final long gameTime,
        final DeltaTracker deltaTracker,
        final int menuBlurRadius,
        final Vec3 cameraPos,
        final boolean useRgss
    ) {
        this.update(
            width, height, glintAlpha, gameTime, deltaTracker, menuBlurRadius,
            Mth.lfloor(cameraPos.x), Mth.lfloor(cameraPos.y), Mth.lfloor(cameraPos.z),
            cameraPos.x - Mth.lfloor(cameraPos.x),
            cameraPos.y - Mth.lfloor(cameraPos.y),
            cameraPos.z - Mth.lfloor(cameraPos.z),
            useRgss
        );
    }

    // 🔧 MCRe 帧架构：帧版 update——GPU 相机基准从「投影相机」换成「帧相机」（锚点 long + 局部 double）。
    //    投影相机在 2^53 处被 ULP 量化成整数（CameraOffset 恒 0，相机小数进不了 GPU）→ 地形渲染位置阶梯跳变。
    //    帧锚点 long 精确 + 帧局部 double 精确小数 → 相机小数真正进 GPU。
    //    CameraBlockPos = 帧锚点的低 32 位（mod 2^32 int 语义，与 ChunkPosition 的绝对低 32 位同语义，
    //    GLSL int 减法 mod 2^32 天然自洽）；CameraOffset = −帧局部。
    //    shader 合成：pos = Position + (ChunkPosition − CameraBlockPos) + CameraOffset
    //               = Position + (区块 − 帧相机)——精确，无阶梯。
    public void update(
        final int width,
        final int height,
        final double glintAlpha,
        final long gameTime,
        final DeltaTracker deltaTracker,
        final int menuBlurRadius,
        final long frameAnchorX,
        final long frameAnchorY,
        final long frameAnchorZ,
        final double frameLocalX,
        final double frameLocalY,
        final double frameLocalZ,
        final boolean useRgss
    ) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // far lands：相机坐标可能越过 2^31，用 long 计算方块坐标（mod 2^32 的 int 表示）。
            // 🔧 MCRe 帧架构：CameraBlockPos = 锚点 + floor(局部)（真相机方块坐标，原版语义对齐——
            //    局部含眼高可 ≥1，Y 轴 floor ∈ {1,2}）；CameraOffset = −frac(局部) ∈ (−1, 0]（原版值域）。
            //    shader 重建相机 = CameraBlockPos − CameraOffset = 锚点 + 局部（精确）✓
            final double flX = Math.floor(frameLocalX);
            final double flY = Math.floor(frameLocalY);
            final double flZ = Math.floor(frameLocalZ);
            ByteBuffer data = Std140Builder.onStack(stack, UBO_SIZE)
                .putIVec3(
                    (int)(frameAnchorX + (long)flX),
                    (int)(frameAnchorY + (long)flY),
                    (int)(frameAnchorZ + (long)flZ)
                )
                .putVec3((float)(-(frameLocalX - flX)), (float)(-(frameLocalY - flY)), (float)(-(frameLocalZ - flZ)))
                .putVec2(width, height)
                .putFloat((float)glintAlpha)
                .putFloat(((float)(gameTime % 24000L) + deltaTracker.getGameTimeDeltaPartialTick(false)) / 24000.0F)
                .putInt(menuBlurRadius)
                .putInt(useRgss ? 1 : 0)
                .get();
            RenderSystem.getDevice().createCommandEncoder().writeToBuffer(this.buffer.slice(), data);
        }

        RenderSystem.setGlobalSettingsUniform(this.buffer);
    }

    @Override
    public void close() {
        this.buffer.close();
    }
}