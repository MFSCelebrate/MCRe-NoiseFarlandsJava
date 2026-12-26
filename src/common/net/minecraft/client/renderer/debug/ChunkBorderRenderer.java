package net.minecraft.client.renderer.debug;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.SectionPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.util.ARGB;
import net.minecraft.util.debug.DebugValueAccess;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

@OnlyIn(Dist.CLIENT)
public class ChunkBorderRenderer implements DebugRenderer.SimpleDebugRenderer {
    private static final float THICK_WIDTH = 4.0F;
    private static final float THIN_WIDTH = 1.0F;
    private final Minecraft minecraft;
    private static final int CELL_BORDER = ARGB.color(255, 0, 155, 155);
    private static final int YELLOW = ARGB.color(255, 255, 255, 0);
    private static final int MAJOR_LINES = ARGB.colorFromFloat(1.0F, 0.25F, 0.25F, 1.0F);

    public ChunkBorderRenderer(final Minecraft minecraft) {
        this.minecraft = minecraft;
    }

    @Override
    public void emitGizmos(
        final double camX, final double camY, final double camZ, final DebugValueAccess debugValues, final Frustum frustum, final float partialTicks
    ) {
        Entity cameraEntity = this.minecraft.getCameraEntity();
        float ymin = this.minecraft.level.getMinY();
        float ymax = this.minecraft.level.getMaxY() + 1;
        SectionPos cameraPos = SectionPos.of(cameraEntity.blockPosition());
        // 🔧 MCRe 帧架构：区块边框走相机相对（整数世界坐标 − 相机帧 = 精确小量级）——2^53 处不再量化抖动
        final Camera camera = this.minecraft.gameRenderer.mainCamera();
        double xstart = DebugRenderer.relativeX(camera, cameraPos.minBlockXLong());
        double zstart = DebugRenderer.relativeZ(camera, cameraPos.minBlockZLong());

        for (int x = -16; x <= 32; x += 16) {
            for (int z = -16; z <= 32; z += 16) {
                Gizmos.lineRelative(new Vec3(xstart + x, ymin, zstart + z), new Vec3(xstart + x, ymax, zstart + z), ARGB.colorFromFloat(0.5F, 1.0F, 0.0F, 0.0F), 4.0F);
            }
        }

        for (int x = 2; x < 16; x += 2) {
            int color = x % 4 == 0 ? CELL_BORDER : YELLOW;
            Gizmos.lineRelative(new Vec3(xstart + x, ymin, zstart), new Vec3(xstart + x, ymax, zstart), color, 1.0F);
            Gizmos.lineRelative(new Vec3(xstart + x, ymin, zstart + 16.0), new Vec3(xstart + x, ymax, zstart + 16.0), color, 1.0F);
        }

        for (int z = 2; z < 16; z += 2) {
            int color = z % 4 == 0 ? CELL_BORDER : YELLOW;
            Gizmos.lineRelative(new Vec3(xstart, ymin, zstart + z), new Vec3(xstart, ymax, zstart + z), color, 1.0F);
            Gizmos.lineRelative(new Vec3(xstart + 16.0, ymin, zstart + z), new Vec3(xstart + 16.0, ymax, zstart + z), color, 1.0F);
        }

        // 🔧 MCRe：钳制渲染范围（超高世界 minY..maxY 跨度 21 亿 → 原版会画 10 亿条线卡死）
        // 🔧 MCRe 帧架构：Y 线同样走相机相对（原实现 yline 用世界坐标 = 混合语义——2^53 处 X/Z 相对但 Y 绝对，
        //    渲染管线把 lineRelative 坐标全部当相机相对处理 → Y 线跟着玩家扫描窗口漂移）。
        final int borderMinY = (int)Math.max((long)this.minecraft.level.getMinY(), (long)this.minecraft.player.getBlockY() - net.minecraft.world.level.FarLandsYScan.MAX_BLOCK_SCAN);
        final int borderMaxY = (int)Math.min((long)this.minecraft.level.getMaxY() + 1, (long)this.minecraft.player.getBlockY() + net.minecraft.world.level.FarLandsYScan.MAX_BLOCK_SCAN);
        for (int y = borderMinY; y <= borderMaxY; y += 2) {
            float yline = (float)DebugRenderer.relativeY(camera, y);
            int color = y % 8 == 0 ? CELL_BORDER : YELLOW;
            Gizmos.lineRelative(new Vec3(xstart, yline, zstart), new Vec3(xstart, yline, zstart + 16.0), color, 1.0F);
            Gizmos.lineRelative(new Vec3(xstart, yline, zstart + 16.0), new Vec3(xstart + 16.0, yline, zstart + 16.0), color, 1.0F);
            Gizmos.lineRelative(new Vec3(xstart + 16.0, yline, zstart + 16.0), new Vec3(xstart + 16.0, yline, zstart), color, 1.0F);
            Gizmos.lineRelative(new Vec3(xstart + 16.0, yline, zstart), new Vec3(xstart, yline, zstart), color, 1.0F);
        }

        for (int x = 0; x <= 16; x += 16) {
            for (int z = 0; z <= 16; z += 16) {
                Gizmos.lineRelative(new Vec3(xstart + x, ymin, zstart + z), new Vec3(xstart + x, ymax, zstart + z), MAJOR_LINES, 4.0F);
            }
        }

        Gizmos.cuboidRelative(
                DebugRenderer.relativeBox(
                    camera,
                    cameraPos.minBlockXLong(),
                    cameraPos.minBlockYLong(),
                    cameraPos.minBlockZLong(),
                    cameraPos.minBlockXLong() + 16,
                    cameraPos.minBlockYLong() + 16,
                    cameraPos.minBlockZLong() + 16
                ),
                GizmoStyle.stroke(MAJOR_LINES, 1.0F)
            )
            .setAlwaysOnTop();

        for (int y = borderMinY; y <= borderMaxY; y += 16) {
            float ylineMajor = (float)DebugRenderer.relativeY(camera, y);
            Gizmos.lineRelative(new Vec3(xstart, ylineMajor, zstart), new Vec3(xstart, ylineMajor, zstart + 16.0), MAJOR_LINES, 4.0F);
            Gizmos.lineRelative(new Vec3(xstart, ylineMajor, zstart + 16.0), new Vec3(xstart + 16.0, ylineMajor, zstart + 16.0), MAJOR_LINES, 4.0F);
            Gizmos.lineRelative(new Vec3(xstart + 16.0, ylineMajor, zstart + 16.0), new Vec3(xstart + 16.0, ylineMajor, zstart), MAJOR_LINES, 4.0F);
            Gizmos.lineRelative(new Vec3(xstart + 16.0, ylineMajor, zstart), new Vec3(xstart, ylineMajor, zstart), MAJOR_LINES, 4.0F);
        }
    }
}