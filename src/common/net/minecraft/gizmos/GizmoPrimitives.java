package net.minecraft.gizmos;

import net.minecraft.world.phys.Vec3;

public interface GizmoPrimitives {
    void addPoint(Vec3 pos, int color, float size);

    /** 🔧 MCRe 帧架构：点坐标已是相机相对值（小量级精确）——渲染层不再减 cam。 */
    void addPointRelative(Vec3 pos, int color, float size);

    void addLine(Vec3 start, Vec3 end, int color, float width);

    /** 🔧 MCRe 帧架构：线段坐标已是相机相对值（小量级精确）——渲染层不再减 cam。 */
    void addLineRelative(Vec3 start, Vec3 end, int color, float width);

    void addTriangleFan(Vec3[] points, int color);

    void addQuad(Vec3 a, Vec3 b, Vec3 c, Vec3 d, int color);

    /** 🔧 MCRe 帧架构：同 addLineRelative。 */
    void addQuadRelative(Vec3 a, Vec3 b, Vec3 c, Vec3 d, int color);

    void addText(Vec3 pos, String text, TextGizmo.Style style);
}