package net.minecraft.client.renderer.chunk;

import java.util.Objects;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

@OnlyIn(Dist.CLIENT)
public final class TranslucencyPointOfView {
    private int x;
    private int y;
    private int z;

    public static TranslucencyPointOfView of(final Vec3 cameraPos, final SectionPos sectionNode) {
        return new TranslucencyPointOfView().set(cameraPos, sectionNode);
    }

    public TranslucencyPointOfView set(final Vec3 cameraPos, final SectionPos sectionPos) {
        // 🔧 2^35 突破：wide section 的 x() 走 toIntExact 抛 ArithmeticException（integer overflow）——
        //    半透明排序视角在 2^31 区块外崩溃。改用 xExact().toLong()（宽域）
        this.x = getCoordinate(cameraPos.x(), sectionPos.xExact().toLong());
        this.y = getCoordinate(cameraPos.y(), sectionPos.y());
        this.z = getCoordinate(cameraPos.z(), sectionPos.zExact().toLong());
        return this;
    }

    private static int getCoordinate(final double cameraCoordinate, final long section) {
        // 🔧 2^35 突破：相机 section 与目标 section 均在 long 域计算（原 int 在 2^31 区块外溢出）
        long relativeSection = (Mth.lfloor(cameraCoordinate) >> 4) - section;
        return (int)Math.max(-1L, Math.min(1L, relativeSection));
    }

    public boolean isAxisAligned() {
        return this.x == 0 || this.y == 0 || this.z == 0;
    }

    @Override
    public boolean equals(final Object other) {
        if (other == this) {
            return true;
        } else {
            return !(other instanceof TranslucencyPointOfView otherPerspective)
                ? false
                : this.x == otherPerspective.x && this.y == otherPerspective.y && this.z == otherPerspective.z;
        }
    }

    @Override
    public int hashCode() {
        return Objects.hash(this.x, this.y, this.z);
    }
}