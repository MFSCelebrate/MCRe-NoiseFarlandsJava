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
        this.update(width, height, glintAlpha, gameTime, deltaTracker, menuBlurRadius,
            Mth.lfloor(cameraPos.x), Mth.lfloor(cameraPos.y), Mth.lfloor(cameraPos.z),
            cameraPos.x - Mth.lfloor(cameraPos.x), cameraPos.y - Mth.lfloor(cameraPos.y), cameraPos.z - Mth.lfloor(cameraPos.z),
            useRgss);
    }

    /**
     * 🔧 MCRe 帧架构：帧版相机注入（区块条纹之地 / 渲染 double 残留修复）。
     *
     * <p>原路径把量化投影传进来：2^53 处投影被量化成整数 → CameraOffset 恒 0（相机小数丢失）
     * → 地形渲染位置带量化误差且随投影阶梯跳变。帧版把相机拆成锚点（long）+ 局部（double [0,1)）：
     * CameraBlockPos = (int)锚点（mod 2^32 与 ChunkPosition 自洽），CameraOffset = -局部（小量级 float 精确）。
     * shader 合成：ChunkPosition - CameraBlockPos + CameraOffset = 区块 - 帧相机（精确）。
     */
    public void update(
        final int width,
        final int height,
        final double glintAlpha,
        final long gameTime,
        final DeltaTracker deltaTracker,
        final int menuBlurRadius,
        final long cameraAnchorX,
        final long cameraAnchorY,
        final long cameraAnchorZ,
        final double cameraLocalX,
        final double cameraLocalY,
        final double cameraLocalZ,
        final boolean useRgss
    ) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // far lands：相机坐标可能越过 2^31，用 long 计算方块坐标（mod 2^32 的 int 表示），
            // 保证 CameraBlockPos 与 ChunkPosition 的 int 差值在 shader 中自洽。
            // 🔧 MCRe 帧架构：锚点 + 局部直接入参——CameraBlockPos = (int)锚点（mod 2^32 自洽），
            // CameraOffset = -局部（帧局部精确，替代量化投影派生的恒 0——相机小数不再丢失）。
            final long cameraX = cameraAnchorX;
            final long cameraY = cameraAnchorY;
            final long cameraZ = cameraAnchorZ;
            ByteBuffer data = Std140Builder.onStack(stack, UBO_SIZE)
                .putIVec3((int)cameraX, (int)cameraY, (int)cameraZ)
                .putVec3((float)(cameraX - (cameraX + cameraLocalX)), (float)(cameraY - (cameraY + cameraLocalY)), (float)(cameraZ - (cameraZ + cameraLocalZ)))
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