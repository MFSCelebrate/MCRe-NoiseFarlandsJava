package net.minecraft.client.renderer.debug;

import net.minecraft.client.Camera;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.util.ARGB;
import net.minecraft.util.debug.DebugStructureInfo;
import net.minecraft.util.debug.DebugSubscriptions;
import net.minecraft.util.debug.DebugValueAccess;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

@OnlyIn(Dist.CLIENT)
public class StructureRenderer implements DebugRenderer.SimpleDebugRenderer {
    @Override
    public void emitGizmos(
        final double camX, final double camY, final double camZ, final DebugValueAccess debugValues, final Frustum frustum, final float partialTicks
    ) {
        debugValues.forEachChunk(DebugSubscriptions.STRUCTURES, (chunkPos, structures) -> {
            // 🔧 MCRe 帧架构：结构框走相机相对（BoundingBox long 域精确差——2^31+ 区块的结构框不再量化抖动）
            final Camera camera = DebugRenderer.currentCamera();
            for (DebugStructureInfo structure : structures) {
                Gizmos.cuboidRelative(
                    DebugRenderer.relativeBox(camera, structure.boundingBox().minX(), structure.boundingBox().minY(), structure.boundingBox().minZ(), structure.boundingBox().maxX(), structure.boundingBox().maxY(), structure.boundingBox().maxZ()),
                    GizmoStyle.stroke(ARGB.colorFromFloat(1.0F, 1.0F, 1.0F, 1.0F))
                );

                for (DebugStructureInfo.Piece piece : structure.pieces()) {
                    if (piece.isStart()) {
                        Gizmos.cuboidRelative(
                            DebugRenderer.relativeBox(camera, piece.boundingBox().minX(), piece.boundingBox().minY(), piece.boundingBox().minZ(), piece.boundingBox().maxX(), piece.boundingBox().maxY(), piece.boundingBox().maxZ()),
                            GizmoStyle.stroke(ARGB.colorFromFloat(1.0F, 0.0F, 1.0F, 0.0F))
                        );
                    } else {
                        Gizmos.cuboidRelative(
                            DebugRenderer.relativeBox(camera, piece.boundingBox().minX(), piece.boundingBox().minY(), piece.boundingBox().minZ(), piece.boundingBox().maxX(), piece.boundingBox().maxY(), piece.boundingBox().maxZ()),
                            GizmoStyle.stroke(ARGB.colorFromFloat(1.0F, 0.0F, 0.0F, 1.0F))
                        );
                    }
                }
            }
        });
    }
}