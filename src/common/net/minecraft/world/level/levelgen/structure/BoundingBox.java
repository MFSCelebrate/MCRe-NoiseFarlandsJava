package net.minecraft.world.level.levelgen.structure;

import com.google.common.base.MoreObjects;
import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import io.netty.buffer.ByteBuf;
import java.util.Iterator;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Vec3i;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;
import org.slf4j.Logger;

public class BoundingBox {
    private static final Logger LOGGER = LogUtils.getLogger();
    public static final Codec<BoundingBox> CODEC = Codec.INT_STREAM
        .<BoundingBox>comapFlatMap(
            input -> Util.fixedSize(input, 6).map(ints -> new BoundingBox(ints[0], ints[1], ints[2], ints[3], ints[4], ints[5])),
            bb -> IntStream.of((int)bb.minX, (int)bb.minY, (int)bb.minZ, (int)bb.maxX, (int)bb.maxY, (int)bb.maxZ)
        )
        .stable();
    public static final StreamCodec<ByteBuf, BoundingBox> STREAM_CODEC = StreamCodec.composite(
        BlockPos.STREAM_CODEC,
        box -> BlockPos.of(box.minX, (int)box.minY, box.minZ),
        BlockPos.STREAM_CODEC,
        box -> BlockPos.of(box.maxX, (int)box.maxY, box.maxZ),
        (min, max) -> new BoundingBox(min.getX(), min.getY(), min.getZ(), max.getX(), max.getY(), max.getZ())
    );

    // 添加常量：最大允许块坐标（接近 Integer.MAX_VALUE）
    private static final int MAX_BLOCK = 2_147_483_632; // 134_217_727 * 16

    // 🔧 2^35 突破：坐标字段 long 化（原 int 在 2^31 区块外溢出 ⇒ 结构 piece 定位/移动/相交判定错）
    private long minX;
    private long minY;
    private long minZ;
    private long maxX;
    private long maxY;
    private long maxZ;

    public BoundingBox(final BlockPos content) {
        this(content.getX(), content.getY(), content.getZ(), content.getX(), content.getY(), content.getZ());
    }

    public BoundingBox(final int minX, final int minY, final int minZ, final int maxX, final int maxY, final int maxZ) {
        this((long)minX, (long)minY, (long)minZ, (long)maxX, (long)maxY, (long)maxZ);
    }

    /** 🔧 2^35 突破：long 坐标主构造。 */
    public BoundingBox(final long minX, final long minY, final long minZ, final long maxX, final long maxY, final long maxZ) {
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        if (maxX < minX || maxY < minY || maxZ < minZ) {
            Util.logAndPauseIfInIde("Invalid bounding box data, inverted bounds for: " + this);
            this.minX = Math.min(minX, maxX);
            this.minY = Math.min(minY, maxY);
            this.minZ = Math.min(minZ, maxZ);
            this.maxX = Math.max(minX, maxX);
            this.maxY = Math.max(minY, maxY);
            this.maxZ = Math.max(minZ, maxZ);
        }
    }

    public static BoundingBox fromCorners(final Vec3i pos0, final Vec3i pos1) {
        return new BoundingBox(
            Math.min(pos0.getX(), pos1.getX()),
            Math.min(pos0.getY(), pos1.getY()),
            Math.min(pos0.getZ(), pos1.getZ()),
            Math.max(pos0.getX(), pos1.getX()),
            Math.max(pos0.getY(), pos1.getY()),
            Math.max(pos0.getZ(), pos1.getZ())
        );
    }

    public static BoundingBox infinite() {
        return new BoundingBox(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
    }

    public static BoundingBox orientBox(
        final int footX,
        final int footY,
        final int footZ,
        final int offX,
        final int offY,
        final int offZ,
        final int width,
        final int height,
        final int depth,
        final Direction direction
    ) {
        switch (direction) {
            case SOUTH:
            default:
                return new BoundingBox(footX + offX, footY + offY, footZ + offZ, footX + width - 1 + offX, footY + height - 1 + offY, footZ + depth - 1 + offZ);
            case NORTH:
                return new BoundingBox(footX + offX, footY + offY, footZ - depth + 1 + offZ, footX + width - 1 + offX, footY + height - 1 + offY, footZ + offZ);
            case WEST:
                return new BoundingBox(footX - depth + 1 + offZ, footY + offY, footZ + offX, footX + offZ, footY + height - 1 + offY, footZ + width - 1 + offX);
            case EAST:
                return new BoundingBox(footX + offZ, footY + offY, footZ + offX, footX + depth - 1 + offZ, footY + height - 1 + offY, footZ + width - 1 + offX);
        }
    }

    public Stream<ChunkPos> intersectingChunks() {
        long minChunkX = SectionPos.blockToSectionCoord(this.minX());
        long minChunkZ = SectionPos.blockToSectionCoord(this.minZ());
        long maxChunkX = SectionPos.blockToSectionCoord(this.maxX());
        long maxChunkZ = SectionPos.blockToSectionCoord(this.maxZ());
        return ChunkPos.rangeClosed(new ChunkPos(minChunkX, minChunkZ), new ChunkPos(maxChunkX, maxChunkZ));
    }

    public boolean intersects(final BoundingBox other) {
        return this.maxX >= other.minX
            && this.minX <= other.maxX
            && this.maxZ >= other.minZ
            && this.minZ <= other.maxZ
            && this.maxY >= other.minY
            && this.minY <= other.maxY;
    }

    public boolean intersects(final int minX, final int minZ, final int maxX, final int maxZ) {
        return this.maxX >= minX && this.minX <= maxX && this.maxZ >= minZ && this.minZ <= maxZ;
    }

    /**
     * 🔧 256bit 坐标链：long 版相交判定（结构引用路径的绝对坐标可能超 int 范围）。
     */
    public boolean intersects(final long minX, final long minZ, final long maxX, final long maxZ) {
        return this.maxX >= minX && this.minX <= maxX && this.maxZ >= minZ && this.minZ <= maxZ;
    }

    public static Optional<BoundingBox> encapsulatingPositions(final Iterable<BlockPos> iterable) {
        Iterator<BlockPos> iterator = iterable.iterator();
        if (!iterator.hasNext()) {
            return Optional.empty();
        }

        BoundingBox result = new BoundingBox(iterator.next());
        iterator.forEachRemaining(result::encapsulate);
        return Optional.of(result);
    }

    public static Optional<BoundingBox> encapsulatingBoxes(final Iterable<BoundingBox> iterable) {
        Iterator<BoundingBox> iterator = iterable.iterator();
        if (!iterator.hasNext()) {
            return Optional.empty();
        }

        BoundingBox first = iterator.next();
        BoundingBox result = new BoundingBox(first.minX, first.minY, first.minZ, first.maxX, first.maxY, first.maxZ);
        iterator.forEachRemaining(result::encapsulate);
        return Optional.of(result);
    }

    @Deprecated
    public BoundingBox encapsulate(final BoundingBox other) {
        this.minX = Math.min(this.minX, other.minX);
        this.minY = Math.min(this.minY, other.minY);
        this.minZ = Math.min(this.minZ, other.minZ);
        this.maxX = Math.max(this.maxX, other.maxX);
        this.maxY = Math.max(this.maxY, other.maxY);
        this.maxZ = Math.max(this.maxZ, other.maxZ);
        return this;
    }

    public static BoundingBox encapsulating(final BoundingBox a, final BoundingBox b) {
        return new BoundingBox(
            Math.min(a.minX, b.minX),
            Math.min(a.minY, b.minY),
            Math.min(a.minZ, b.minZ),
            Math.max(a.maxX, b.maxX),
            Math.max(a.maxY, b.maxY),
            Math.max(a.maxZ, b.maxZ)
        );
    }

    @Deprecated
    public BoundingBox encapsulate(final BlockPos pos) {
        this.minX = Math.min(this.minX, pos.getX());
        this.minY = Math.min(this.minY, pos.getY());
        this.minZ = Math.min(this.minZ, pos.getZ());
        this.maxX = Math.max(this.maxX, pos.getX());
        this.maxY = Math.max(this.maxY, pos.getY());
        this.maxZ = Math.max(this.maxZ, pos.getZ());
        return this;
    }

    @Deprecated
    public BoundingBox move(final int dx, final int dy, final int dz) {
        return this.move((long)dx, (long)dy, (long)dz);
    }

    /** 🔧 2^35 突破：long 偏移版（字段 long 化后原地移动不再溢出）。 */
    public BoundingBox move(final long dx, final long dy, final long dz) {
        this.minX += dx;
        this.minY += dy;
        this.minZ += dz;
        this.maxX += dx;
        this.maxY += dy;
        this.maxZ += dz;
        return this;
    }

    @Deprecated
    public BoundingBox move(final Vec3i amount) {
        return this.move(amount.getX(), amount.getY(), amount.getZ());
    }

    // 🔧 2^35 突破：字段 long 化后 moved 不再需要 MAX_BLOCK 溢出保护（原保护在 2^31 边界
    //    阻止结构 piece 移动 = 结构生成停在边界）。保留反转检查。
    public BoundingBox moved(final long dx, final long dy, final long dz) {
        long newMinX = this.minX + dx;
        long newMaxX = this.maxX + dx;
        long newMinZ = this.minZ + dz;
        long newMaxZ = this.maxZ + dz;
        if (newMinX > newMaxX || newMinZ > newMaxZ) {
            return this; // 反转，不移动
        }

        return new BoundingBox(
            this.minX + dx,
            this.minY + dy,
            this.minZ + dz,
            this.maxX + dx,
            this.maxY + dy,
            this.maxZ + dz
        );
    }

    public BoundingBox inflatedBy(final int amountToAddAllDirections) {
        return this.inflatedBy(amountToAddAllDirections, amountToAddAllDirections, amountToAddAllDirections);
    }

    public BoundingBox inflatedBy(final int inflateX, final int inflateY, final int inflateZ) {
        return new BoundingBox(
            this.minX() - inflateX, this.minY() - inflateY, this.minZ() - inflateZ, this.maxX() + inflateX, this.maxY() + inflateY, this.maxZ() + inflateZ
        );
    }

    public boolean isInside(final Vec3i pos) {
        return this.isInside(pos.getX(), pos.getY(), pos.getZ());
    }

    public boolean isInside(final int x, final int y, final int z) {
        return x >= this.minX && x <= this.maxX && z >= this.minZ && z <= this.maxZ && y >= this.minY && y <= this.maxY;
    }

    /** 🔧 256bit 坐标链：long 坐标的包含判定（远坐标 pos 与 int 域 box 直接 long 比较——
     *  box 在 int 域内、pos 超域时恒 false，避免饱和值与镜像 box 碰巧匹配）。 */
    public boolean isInside(final long x, final long y, final long z) {
        return x >= this.minX && x <= this.maxX && y >= this.minY && y <= this.maxY && z >= this.minZ && z <= this.maxZ;
    }

    public Vec3i getLength() {
        return new Vec3i((int)(this.maxX - this.minX), (int)(this.maxY - this.minY), (int)(this.maxZ - this.minZ));
    }

    public int getXSpan() {
        return (int)(this.maxX - this.minX + 1);
    }

    public int getYSpan() {
        return (int)(this.maxY - this.minY + 1);
    }

    public int getZSpan() {
        return (int)(this.maxZ - this.minZ + 1);
    }

    public BlockPos getCenter() {
        // 🔧 2^35 突破：BlockPos.of(long, int, long)（宽 x/z + int y）
        return BlockPos.of(
            this.minX + (this.maxX - this.minX + 1) / 2, (int)(this.minY + (this.maxY - this.minY + 1) / 2), this.minZ + (this.maxZ - this.minZ + 1) / 2
        );
    }

    public void forAllCorners(final Consumer<BlockPos> consumer) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        consumer.accept(pos.set(this.maxX, this.maxY, this.maxZ));
        consumer.accept(pos.set(this.minX, this.maxY, this.maxZ));
        consumer.accept(pos.set(this.maxX, this.minY, this.maxZ));
        consumer.accept(pos.set(this.minX, this.minY, this.maxZ));
        consumer.accept(pos.set(this.maxX, this.maxY, this.minZ));
        consumer.accept(pos.set(this.minX, this.maxY, this.minZ));
        consumer.accept(pos.set(this.maxX, this.minY, this.minZ));
        consumer.accept(pos.set(this.minX, this.minY, this.minZ));
    }

    @Override
    public String toString() {
        return MoreObjects.toStringHelper(this)
            .add("minX", this.minX)
            .add("minY", this.minY)
            .add("minZ", this.minZ)
            .add("maxX", this.maxX)
            .add("maxY", this.maxY)
            .add("maxZ", this.maxZ)
            .toString();
    }

    @Override
    public boolean equals(final Object o) {
        if (this == o) {
            return true;
        } else {
            return !(o instanceof BoundingBox that)
                ? false
                : this.minX == that.minX
                    && this.minY == that.minY
                    && this.minZ == that.minZ
                    && this.maxX == that.maxX
                    && this.maxY == that.maxY
                    && this.maxZ == that.maxZ;
        }
    }

    @Override
    public int hashCode() {
        return Objects.hash(this.minX, this.minY, this.minZ, this.maxX, this.maxY, this.maxZ);
    }

    public long minX() {
        return this.minX;
    }

    public long minY() {
        return this.minY;
    }

    public long minZ() {
        return this.minZ;
    }

    public long maxX() {
        return this.maxX;
    }

    public long maxY() {
        return this.maxY;
    }

    public long maxZ() {
        return this.maxZ;
    }
}