package net.minecraft.core;

public class Cursor3D {
    public static final int TYPE_INSIDE = 0;
    public static final int TYPE_FACE = 1;
    public static final int TYPE_EDGE = 2;
    public static final int TYPE_CORNER = 3;
    // 🔧 网格世界修复：x/z 坐标 long 化（y 保持 int——高度域有限）。原 int 版在 2^31 格外
    //    Mth.floor 截断 ⇒ 碰撞/射线遍历范围镜像 ⇒ 实体穿墙 + 交互失效
    private final long originX;
    private final int originY;
    private final long originZ;
    private final long width;
    private final int height;
    private final long depth;
    private long end;
    private long index;
    private long x;
    private int y;
    private long z;

    public Cursor3D(final long minX, final int minY, final long minZ, final long maxX, final int maxY, final long maxZ) {
        this.originX = minX;
        this.originY = minY;
        this.originZ = minZ;
        this.width = maxX - minX + 1;
        this.height = maxY - minY + 1;
        this.depth = maxZ - minZ + 1;
        this.end = this.width * this.height * this.depth;
    }

    public boolean advance() {
        if (this.index == this.end) {
            return false;
        }

        this.x = this.index % this.width;
        long slice = this.index / this.width;
        this.y = (int)(slice % this.height);
        this.z = slice / this.height;
        this.index++;
        return true;
    }

    public long nextX() {
        return this.originX + this.x;
    }

    public int nextY() {
        return this.originY + this.y;
    }

    public long nextZ() {
        return this.originZ + this.z;
    }

    public int getNextType() {
        int type = 0;
        if (this.x == 0 || this.x == this.width - 1) {
            type++;
        }

        if (this.y == 0 || this.y == this.height - 1) {
            type++;
        }

        if (this.z == 0 || this.z == this.depth - 1) {
            type++;
        }

        return type;
    }
}