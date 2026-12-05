package net.minecraft.util;

import java.util.Locale;
import java.util.function.Consumer;
import net.minecraft.world.level.ChunkPos;

public class StaticCache2D<T> {
    private final int minX;
    private final int minZ;
    private final int sizeX;
    private final int sizeZ;
    private final Object[] cache;

    public static <T> StaticCache2D<T> create(final int centerX, final int centerZ, final int range, final StaticCache2D.Initializer<T> initializer) {
        int minX = centerX - range;
        int minZ = centerZ - range;
        int size = 2 * range + 1;
        return new StaticCache2D<>(minX, minZ, size, size, initializer);
    }

    private StaticCache2D(final int minX, final int minZ, final int sizeX, final int sizeZ, final StaticCache2D.Initializer<T> initializer) {
        this.minX = minX;
        this.minZ = minZ;
        this.sizeX = sizeX;
        this.sizeZ = sizeZ;
        this.cache = new Object[this.sizeX * this.sizeZ];

        for (int x = minX; x < minX + sizeX; x++) {
            for (int z = minZ; z < minZ + sizeZ; z++) {
                this.cache[this.getIndex(x, z)] = initializer.get(x, z);
            }
        }
    }

    public void forEach(final Consumer<T> consumer) {
        for (Object o : this.cache) {
            consumer.accept((T)o);
        }
    }

    /**
     * 🔧 256bit 坐标链：按区块坐标取缓存（超 int 范围直接判越界）。
     *
     * <p>缓存本身以 int 范围为中心构建，故宽坐标必然越界 ⇒ 抛
     * {@link IllegalArgumentException}（与 int 版语义一致）。
     */
    public T get(final ChunkPos pos) {
        if (!pos.fitsInInt()) {
            throw new IllegalArgumentException("Requested out of range value " + pos + " from " + this);
        }

        return this.get((int)pos.x(), (int)pos.z());
    }

    public T get(final int x, final int z) {
        if (!this.contains(x, z)) {
            throw new IllegalArgumentException("Requested out of range value (" + x + "," + z + ") from " + this);
        } else {
            return (T)this.cache[this.getIndex(x, z)];
        }
    }

    public boolean contains(final int x, final int z) {
        int deltaX = x - this.minX;
        int deltaZ = z - this.minZ;
        return deltaX >= 0 && deltaX < this.sizeX && deltaZ >= 0 && deltaZ < this.sizeZ;
    }

    @Override
    public String toString() {
        return String.format(Locale.ROOT, "StaticCache2D[%d, %d, %d, %d]", this.minX, this.minZ, this.minX + this.sizeX, this.minZ + this.sizeZ);
    }

    private int getIndex(final int x, final int z) {
        int deltaX = x - this.minX;
        int deltaZ = z - this.minZ;
        return deltaX * this.sizeZ + deltaZ;
    }

    @FunctionalInterface
    public interface Initializer<T> {
        T get(int x, int z);
    }
}