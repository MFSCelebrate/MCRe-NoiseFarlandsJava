package net.MinecraftTools.terrain.pipeline.bedrockgen.structure;

/**
 * 🔧 Perlite 逐位转译：world/level/structure/Blueprint.hpp 的 Box（包围盒，闭区间）。
 *
 * <p>宽化：x/z 用 long（世界坐标 2^31 域），y 保持 int（高度域）。
 */
public final class StructureBox {
    public long x0;
    public int y0;
    public long z0;
    public long x1;
    public int y1;
    public long z1;

    public StructureBox(final long x0, final int y0, final long z0, final long x1, final int y1, final long z1) {
        this.x0 = x0;
        this.y0 = y0;
        this.z0 = z0;
        this.x1 = x1;
        this.y1 = y1;
        this.z1 = z1;
    }

    public boolean intersects(final StructureBox o) {
        return this.x0 <= o.x1 && this.x1 >= o.x0 && this.y0 <= o.y1 && this.y1 >= o.y0
                && this.z0 <= o.z1 && this.z1 >= o.z0;
    }

    public void encapsulate(final StructureBox o) {
        this.x0 = Math.min(this.x0, o.x0);
        this.y0 = Math.min(this.y0, o.y0);
        this.z0 = Math.min(this.z0, o.z0);
        this.x1 = Math.max(this.x1, o.x1);
        this.y1 = Math.max(this.y1, o.y1);
        this.z1 = Math.max(this.z1, o.z1);
    }

    public StructureBox copy() {
        return new StructureBox(this.x0, this.y0, this.z0, this.x1, this.y1, this.z1);
    }
}
