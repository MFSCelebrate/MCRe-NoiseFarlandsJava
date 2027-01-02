package net.MinecraftTools.terrain.pipeline.bedrockgen.structure;

/**
 * 🔧 结构写入用的列接口（局部坐标 x/z 0..15，y 高度域）：由 NetherView.Column 实现。
 */
public interface StructureColumn {
    int get(int x, int y, int z);

    void set(int x, int y, int z, int block);
}
