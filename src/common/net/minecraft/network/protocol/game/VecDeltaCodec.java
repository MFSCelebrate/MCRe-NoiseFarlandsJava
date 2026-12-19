package net.minecraft.network.protocol.game;

import com.google.common.annotations.VisibleForTesting;
import net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256;
import net.minecraft.world.phys.Vec3;

public class VecDeltaCodec {
    private static final double TRUNCATION_STEPS = 4096.0;
    private Vec3 base = Vec3.ZERO;
    // 🔧 MCRe 帧架构：精确 base——2^53 处 double 量化会吞 delta；
    //    原 encode(pos.x) = Math.round(pos.x × 4096) 在 2^51 处就溢出 long（9e15×4096=3.7e19 > Long.MAX，饱和）
    //    → delta 恒 0 → 实体同步退化为每 60 tick 一次绝对 sync 包（3 秒一跳）。
    private FloatRefactor256 exactBaseX = FloatRefactor256.ZERO;
    private FloatRefactor256 exactBaseY = FloatRefactor256.ZERO;
    private FloatRefactor256 exactBaseZ = FloatRefactor256.ZERO;

    @VisibleForTesting
    static long encode(final double input) {
        return Math.round(input * 4096.0);
    }

    @VisibleForTesting
    static double decode(final long v) {
        return v / 4096.0;
    }

    public Vec3 decode(final long xa, final long ya, final long za) {
        if (xa == 0L && ya == 0L && za == 0L) {
            return this.base;
        }

        // 🔧 MCRe 帧架构：精确累加（delta/4096 是小量级精确 double → 237 位尾数累加不吞）
        if (xa != 0L) {
            this.exactBaseX = this.exactBaseX.add(FloatRefactor256.of(decode(xa)));
        }
        if (ya != 0L) {
            this.exactBaseY = this.exactBaseY.add(FloatRefactor256.of(decode(ya)));
        }
        if (za != 0L) {
            this.exactBaseZ = this.exactBaseZ.add(FloatRefactor256.of(decode(za)));
        }
        this.base = new Vec3(this.exactBaseX.toDouble(), this.exactBaseY.toDouble(), this.exactBaseZ.toDouble());
        return this.base;
    }

    public long encodeX(final Vec3 pos) {
        return encode(pos.x) - encode(this.base.x);
    }

    public long encodeY(final Vec3 pos) {
        return encode(pos.y) - encode(this.base.y);
    }

    public long encodeZ(final Vec3 pos) {
        return encode(pos.z) - encode(this.base.z);
    }

    /** 🔧 MCRe 帧架构：精确 delta 编码——currentExact − exactBase（256 位精确）→ ×4096 → round → long（delta ±8 格内 short 域）。 */
    public long encodeDeltaX(final FloatRefactor256 currentExact) {
        return Math.round(currentExact.subtract(this.exactBaseX).toDouble() * 4096.0);
    }

    public long encodeDeltaY(final FloatRefactor256 currentExact) {
        return Math.round(currentExact.subtract(this.exactBaseY).toDouble() * 4096.0);
    }

    public long encodeDeltaZ(final FloatRefactor256 currentExact) {
        return Math.round(currentExact.subtract(this.exactBaseZ).toDouble() * 4096.0);
    }

    public Vec3 delta(final Vec3 pos) {
        return pos.subtract(this.base);
    }

    public void setBase(final Vec3 base) {
        this.base = base;
        this.exactBaseX = FloatRefactor256.of(base.x);
        this.exactBaseY = FloatRefactor256.of(base.y);
        this.exactBaseZ = FloatRefactor256.of(base.z);
    }

    /** 🔧 MCRe 帧架构：精确 base 写入（实体有 precise 时——发送端/接收端用，投影同步刷新）。 */
    public void setBaseExact(final FloatRefactor256 x, final FloatRefactor256 y, final FloatRefactor256 z) {
        this.exactBaseX = x;
        this.exactBaseY = y;
        this.exactBaseZ = z;
        this.base = new Vec3(x.toDouble(), y.toDouble(), z.toDouble());
    }

    public FloatRefactor256 getExactBaseX() {
        return this.exactBaseX;
    }

    public FloatRefactor256 getExactBaseY() {
        return this.exactBaseY;
    }

    public FloatRefactor256 getExactBaseZ() {
        return this.exactBaseZ;
    }

    public Vec3 getBase() {
        return this.base;
    }
}