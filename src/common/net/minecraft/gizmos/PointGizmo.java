package net.minecraft.gizmos;

import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;

public record PointGizmo(Vec3 pos, int color, float size, boolean cameraRelative) implements Gizmo {
    public PointGizmo(final Vec3 pos, final int color, final float size) {
        this(pos, color, size, false);
    }

    @Override
    public void emit(final GizmoPrimitives primitives, final float alphaMultiplier) {
        if (this.cameraRelative) {
            // 🔧 MCRe 帧架构：同 LineGizmo
            primitives.addPointRelative(this.pos, ARGB.multiplyAlpha(this.color, alphaMultiplier), this.size);
        } else {
            primitives.addPoint(this.pos, ARGB.multiplyAlpha(this.color, alphaMultiplier), this.size);
        }
    }
}