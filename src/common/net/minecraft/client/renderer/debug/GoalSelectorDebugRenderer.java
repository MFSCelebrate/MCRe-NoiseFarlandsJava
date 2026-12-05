package net.minecraft.client.renderer.debug;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.util.debug.DebugGoalInfo;
import net.minecraft.util.debug.DebugSubscriptions;
import net.minecraft.util.debug.DebugValueAccess;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

@OnlyIn(Dist.CLIENT)
public class GoalSelectorDebugRenderer implements DebugRenderer.SimpleDebugRenderer {
    private static final int MAX_RENDER_DIST = 160;
    private final Minecraft minecraft;

    public GoalSelectorDebugRenderer(final Minecraft minecraft) {
        this.minecraft = minecraft;
    }

    @Override
    public void emitGizmos(
        final double camX, final double camY, final double camZ, final DebugValueAccess debugValues, final Frustum frustum, final float partialTicks
    ) {
        Camera camera = this.minecraft.gameRenderer.mainCamera();
        // 🔧 MCRe「256bit 坐标」：距离过滤改用【double】距离 —— BlockPos.containing 在远坐标下截断成镜像位置 ⇒ 过滤错
        final double cameraX = camera.position().x;
        final double cameraZ = camera.position().z;
        debugValues.forEachEntity(DebugSubscriptions.GOAL_SELECTORS, (entity, goalInfo) -> {
            final double dx = entity.getX() - cameraX;
            final double dz = entity.getZ() - cameraZ;
            if (Math.sqrt(dx * dx + dz * dz) <= 160.0) {
                for (int i = 0; i < goalInfo.goals().size(); i++) {
                    DebugGoalInfo.DebugGoal goal = goalInfo.goals().get(i);
                    double x = entity.getBlockX() + 0.5;
                    double y = entity.getY() + 2.0 + i * 0.25;
                    double z = entity.getBlockZ() + 0.5;
                    int color = goal.isRunning() ? -16711936 : -3355444;
                    Gizmos.billboardText(goal.name(), new Vec3(x, y, z), TextGizmo.Style.forColorAndCentered(color));
                }
            }
        });
    }
}