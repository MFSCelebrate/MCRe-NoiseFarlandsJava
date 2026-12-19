package net.minecraft.gizmos;

import net.minecraft.util.ARGB;
import net.minecraft.world.phys.Vec3;

public record LineGizmo(Vec3 start, Vec3 end, int color, float width, boolean cameraRelative) implements Gizmo {
    public static final float DEFAULT_WIDTH = 3.0F;

    public LineGizmo(final Vec3 start, final Vec3 end, final int color, final float width) {
        this(start, end, color, width, false);
    }

    @Override
    public void emit(final GizmoPrimitives primitives, final float alphaMultiplier) {
        if (this.cameraRelative) {
            // 🔧 MCRe 帧架构：线段坐标已是相机相对值（小量级精确）——渲染层不再减 cam
            primitives.addLineRelative(this.start, this.end, ARGB.multiplyAlpha(this.color, alphaMultiplier), this.width);
        } else {
            primitives.addLine(this.start, this.end, ARGB.multiplyAlpha(this.color, alphaMultiplier), this.width);
        }
    }
}