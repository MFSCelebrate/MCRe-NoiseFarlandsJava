package net.MinecraftTools.commands;

import net.MinecraftTools.Math._256bit_Refactoring.FloatRefactor256;
import net.MinecraftTools.coordinates.ExactCoordinate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.world.entity.Entity;

/**
 * 🔧 MCRe「高精度坐标」：{@code /tp} 等命令的高精度坐标参数（<b>256bit 原生</b>）。
 *
 * <p>为什么不用 vanilla 的 {@link net.minecraft.commands.arguments.coordinates.Vec3Argument}：
 * 它内部按 <b>double</b> 解析 → 坐标一旦超过 2^53 就被 ulp 量化
 * （实测：传送 1e35 → 落点变成 999999999999999996863366107917975729，差 3.1e18）。
 *
 * <p><b>为什么不用 BigDecimal</b>：本改版的红线是「自研大数优先」，而坐标链上根本不需要任意精度 ——
 * {@link ExactCoordinate} 用 {@code IntRefactor256} 存块坐标（定长 256 位、回绕）、
 * {@code FloatRefactor256} 存小数（237 位尾数），解析走<b>十进制字符串直解</b>，
 * <b>不经过 double、也不经过 BigDecimal</b>。
 *
 * <p>相对坐标（{@code ~} / {@code ~offset}）的基准：执行者若是启用高精度位置的玩家，
 * 则用其<b>精确位置</b>；其它实体用 double。
 */
public record PreciseCoordinates(
        ExactCoordinate x,
        ExactCoordinate y,
        ExactCoordinate z,
        boolean xRelative,
        boolean yRelative,
        boolean zRelative
) {

    /** X 轴是否相对。 */
    public boolean isXRelative() {
        return this.xRelative;
    }

    /** Y 轴是否相对。 */
    public boolean isYRelative() {
        return this.yRelative;
    }

    /** Z 轴是否相对。 */
    public boolean isZRelative() {
        return this.zRelative;
    }

    /**
     * 解析三个坐标 token（支持绝对十进制、科学记数法、{@code ~} 与 {@code ~offset}）。
     *
     * @param source 执行者（相对坐标的基准）
     * @param tokens 三个坐标 token
     * @return 解析结果
     * @throws com.mojang.brigadier.exceptions.CommandSyntaxException token 非法时抛出
     */
    public static PreciseCoordinates parse(final CommandSourceStack source, final String[] tokens)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        if (tokens.length != 3) {
            throw new com.mojang.brigadier.exceptions.SimpleCommandExceptionType(
                    net.minecraft.network.chat.Component.literal("坐标需要三个值（x y z）")).create();
        }

        final boolean[] relative = new boolean[3];
        final ExactCoordinate[] values = new ExactCoordinate[3];
        final Entity executor = source.getEntity();

        for (int axis = 0; axis < 3; axis++) {
            final String token = tokens[axis].trim();
            final int tilde = token.indexOf('~');

            if (tilde < 0) {
                values[axis] = parseCoordinate(token, axis);
                relative[axis] = false;
                continue;
            }

            relative[axis] = true;
            final ExactCoordinate offset = token.substring(tilde + 1).isEmpty()
                    ? ExactCoordinate.of(0L)
                    : parseCoordinate(token.substring(tilde + 1), axis);

            // 基准：执行者的精确位置（玩家）或 double；偏移在 256bit 浮点域相加后再拆块/小数
            final FloatRefactor256 base = executorBase(executor, axis);
            final FloatRefactor256 sum = base
                    .add(FloatRefactor256.of(offset.block()))
                    .add(offset.fraction());
            values[axis] = ExactCoordinate.fromFloat(sum);
        }

        return new PreciseCoordinates(values[0], values[1], values[2], relative[0], relative[1], relative[2]);
    }

    /** 解析单个十进制 token（允许科学记数法）。 */
    private static ExactCoordinate parseCoordinate(final String token, final int axis)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        try {
            return ExactCoordinate.parse(token);
        } catch (final NumberFormatException e) {
            throw new com.mojang.brigadier.exceptions.SimpleCommandExceptionType(
                    net.minecraft.network.chat.Component.literal("坐标无法解析: " + token)).create();
        }
    }

    /** 执行者在该轴上的基准坐标（玩家用精确位置，其它用 double）。 */
    private static FloatRefactor256 executorBase(final Entity executor, final int axis) {
        if (executor == null) {
            return FloatRefactor256.ZERO;
        }

        final net.MinecraftTools.precision.PrecisePosition precise = executor.getPrecisePosition();

        if (precise != null) {
            return switch (axis) {
                case 0 -> precise.exactX();
                case 1 -> precise.exactY();
                default -> precise.exactZ();
            };
        }

        final double value = switch (axis) {
            case 0 -> executor.getX();
            case 1 -> executor.getY();
            default -> executor.getZ();
        };
        return FloatRefactor256.of(value);
    }
}
