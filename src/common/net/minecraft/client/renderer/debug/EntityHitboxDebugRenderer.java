package net.minecraft.client.renderer.debug;

import net.MinecraftTools.precision.PrecisePosition;
import net.minecraft.SharedConstants;
import net.minecraft.client.Camera;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ARGB;
import net.minecraft.util.debug.DebugValueAccess;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jspecify.annotations.Nullable;

@OnlyIn(Dist.CLIENT)
public class EntityHitboxDebugRenderer implements DebugRenderer.SimpleDebugRenderer {
    private final Minecraft minecraft;

    public EntityHitboxDebugRenderer(final Minecraft minecraft) {
        this.minecraft = minecraft;
    }

    @Override
    public void emitGizmos(
        final double camX, final double camY, final double camZ, final DebugValueAccess debugValues, final Frustum frustum, final float partialTicks
    ) {
        if (this.minecraft.level != null) {
            for (Entity entity : this.minecraft.level.entitiesForRendering()) {
                if (!entity.isInvisible()
                    && frustum.isVisible(entity.getBoundingBox())
                    && this.minecraft.levelExtractor.isEntityVisible(entity, frustum, camX, camY, camZ)
                    && (entity != this.minecraft.getCameraEntity() || this.minecraft.options.getCameraType() != CameraType.FIRST_PERSON)) {
                    float entityPartialTicks = this.minecraft
                        .getDeltaTracker()
                        .getGameTimeDeltaPartialTick(!this.minecraft.level.tickRateManager().isEntityFrozen(entity));
                    this.showHitboxes(entity, entityPartialTicks, false);
                    if (SharedConstants.DEBUG_SHOW_LOCAL_SERVER_ENTITY_HIT_BOXES) {
                        Entity serverEntity = this.getServerEntity(entity);
                        if (serverEntity != null) {
                            this.showHitboxes(entity, entityPartialTicks, true);
                        } else {
                            Gizmos.billboardText(
                                "Missing Server Entity",
                                entity.getPosition(entityPartialTicks).add(0.0, entity.getBoundingBox().getYsize() + 1.5, 0.0),
                                TextGizmo.Style.forColorAndCentered(-65536)
                            );
                        }
                    }
                }
            }
        }
    }

    private @Nullable Entity getServerEntity(final Entity entity) {
        IntegratedServer server = this.minecraft.getSingleplayerServer();
        if (server != null) {
            ServerLevel level = server.getLevel(entity.level().dimension());
            if (level != null) {
                return level.getEntity(entity.getId());
            }
        }

        return null;
    }

    private void showHitboxes(final Entity entity, final float partialTicks, final boolean isServerEntity) {
        Vec3 latestPosition = entity.position();
        Vec3 currentPosition = entity.getPosition(partialTicks);
        Vec3 offset = currentPosition.subtract(latestPosition);
        int mainColor = isServerEntity ? -16711935 : -1;
        // 🔧 MCRe 帧架构：帧实体（Player）的框走相机相对构造（小量级精确，2^53 处不再与模型分离）。
        //    原路径 getBoundingBox().move(offset) 是两个世界量级 double 的量化相减，框和模型各跳各的。
        final PrecisePosition precise = !isServerEntity ? entity.getPrecisePosition() : null;
        final Camera camera = this.minecraft.gameRenderer.mainCamera();
        if (precise != null && camera != null) {
            final double halfWidth = entity.getBbWidth() / 2.0F;
            final double relMinX = this.frameRelative(precise, camera, partialTicks, 0) - halfWidth;
            final double relMinY = this.frameRelative(precise, camera, partialTicks, 1);
            final double relMinZ = this.frameRelative(precise, camera, partialTicks, 2) - halfWidth;
            Gizmos.cuboidRelative(
                new AABB(
                    relMinX, relMinY, relMinZ,
                    relMinX + entity.getBbWidth(), relMinY + entity.getBbHeight(), relMinZ + entity.getBbWidth()
                ),
                GizmoStyle.stroke(mainColor)
            );
        } else {
            Gizmos.cuboid(entity.getBoundingBox().move(offset), GizmoStyle.stroke(mainColor));
        }
        Gizmos.point(currentPosition, mainColor, 2.0F);
        Entity vehicle = entity.getVehicle();
        if (vehicle != null) {
            float width = Math.min(vehicle.getBbWidth(), entity.getBbWidth()) / 2.0F;
            float height = 0.0625F;
            Vec3 position = vehicle.getPassengerRidingPosition(entity).add(offset);
            Gizmos.cuboid(
                new AABB(position.x - width, position.y, position.z - width, position.x + width, position.y + 0.0625, position.z + width),
                GizmoStyle.stroke(-256)
            );
        }

        if (entity instanceof LivingEntity) {
            AABB bb = entity.getBoundingBox().move(offset);
            float padding = 0.01F;
            Gizmos.cuboid(
                new AABB(bb.minX, bb.minY + entity.getEyeHeight() - 0.01F, bb.minZ, bb.maxX, bb.minY + entity.getEyeHeight() + 0.01F, bb.maxZ),
                GizmoStyle.stroke(-65536)
            );
        }

        if (entity instanceof EnderDragon dragon) {
            for (EnderDragonPart subEntity : dragon.getSubEntities()) {
                Vec3 latestSubPosition = subEntity.position();
                Vec3 currentSubPosition = subEntity.getPosition(partialTicks);
                Vec3 subOffset = currentSubPosition.subtract(latestSubPosition);
                Gizmos.cuboid(subEntity.getBoundingBox().move(subOffset), GizmoStyle.stroke(ARGB.colorFromFloat(1.0F, 0.25F, 1.0F, 0.0F)));
            }
        }

        Vec3 eyePosition = currentPosition.add(0.0, entity.getEyeHeight(), 0.0);
        Vec3 viewVector = entity.getViewVector(partialTicks);
        Gizmos.arrow(eyePosition, eyePosition.add(viewVector.scale(2.0)), -16776961);
        if (isServerEntity) {
            Vec3 deltaMovement = entity.getDeltaMovement();
            Gizmos.arrow(currentPosition, currentPosition.add(deltaMovement), -256);
        }
    }

    /**
     * 🔧 MCRe 帧架构：帧插值 + 相机相对（单轴）。
     * 锚点差（每 tick 小整数）把新局部对齐到旧帧域 → 小数域插值精确；再相对摄像机帧（精确整数差 + 局部差）。
     */
    private double frameRelative(final PrecisePosition precise, final Camera camera, final float partialTicks, final int axis) {
        final long anchor = switch (axis) {
            case 0 -> precise.frameAnchorX();
            case 1 -> precise.frameAnchorY();
            default -> precise.frameAnchorZ();
        };
        final long oldAnchor = switch (axis) {
            case 0 -> precise.oldFrameAnchorX();
            case 1 -> precise.oldFrameAnchorY();
            default -> precise.oldFrameAnchorZ();
        };
        final double local = switch (axis) {
            case 0 -> precise.frameLocalX();
            case 1 -> precise.frameLocalY();
            default -> precise.frameLocalZ();
        };
        final double oldLocal = switch (axis) {
            case 0 -> precise.oldFrameLocalX();
            case 1 -> precise.oldFrameLocalY();
            default -> precise.oldFrameLocalZ();
        };
        final long camAnchor = switch (axis) {
            case 0 -> camera.frameAnchorX();
            case 1 -> camera.frameAnchorY();
            default -> camera.frameAnchorZ();
        };
        final double camLocal = switch (axis) {
            case 0 -> camera.frameLocalX();
            case 1 -> camera.frameLocalY();
            default -> camera.frameLocalZ();
        };
        final double lerpedLocal = oldLocal + (local + (anchor - oldAnchor) - oldLocal) * partialTicks;
        return (oldAnchor - camAnchor) + (lerpedLocal - camLocal);
    }
}