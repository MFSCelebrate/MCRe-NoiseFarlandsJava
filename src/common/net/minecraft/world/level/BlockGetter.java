package net.minecraft.world.level;



import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Vec3i;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;

public interface BlockGetter extends LevelHeightAccessor {
    @Nullable BlockEntity getBlockEntity(BlockPos pos);

    default <T extends BlockEntity> Optional<T> getBlockEntity(final BlockPos pos, final BlockEntityType<T> type) {
        BlockEntity blockEntity = this.getBlockEntity(pos);
        return blockEntity != null && blockEntity.getType() == type ? Optional.of((T)blockEntity) : Optional.empty();
    }

    BlockState getBlockState(final BlockPos pos);

    FluidState getFluidState(BlockPos pos);

    default int getLightEmission(final BlockPos pos) {
        return this.getBlockState(pos).getLightEmission();
    }

    default Stream<BlockState> getBlockStates(final AABB box) {
        return BlockPos.betweenClosedStream(box).map(this::getBlockState);
    }

    default BlockHitResult isBlockInLine(final ClipBlockStateContext c) {
        return traverseBlocks(
            c.getFrom(),
            c.getTo(),
            c,
            (context, pos) -> {
                BlockState blockState = this.getBlockState(pos);
                Vec3 delta = context.getFrom().subtract(context.getTo());
                return context.isTargetBlock().test(blockState)
                    ? new BlockHitResult(
                        context.getTo(), Direction.getApproximateNearest(delta.x, delta.y, delta.z), BlockPos.containing(context.getTo()), false
                    )
                    : null;
            },
            context -> {
                Vec3 delta = context.getFrom().subtract(context.getTo());
                return BlockHitResult.miss(context.getTo(), Direction.getApproximateNearest(delta.x, delta.y, delta.z), BlockPos.containing(context.getTo()));
            }
        );
    }

    /**
     * 🔧 MCRe 帧架构：帧局部域 clip——from/to 是「以 (anchorX, anchorY, anchorZ) 为原点的帧相对坐标」（小量级精确）。
     * <p>射线步进在帧局部域进行（数学与原版 traverseBlocks 逐位同构——平移不变性），遍历的方块坐标
     * = 帧局部整数 + 锚点（long 精确）回世界域查询方块；命中点换算回帧相对返回。
     * <p>2^53 处原 clip 的 from/to 是世界量级投影（5 格射线 dx 量化成 4 格、frac 恒 0）→ 准星镜像步进；
     * 本方法消除该量化。
     */
    default BlockHitResult clipFramed(final ClipContext c, final long anchorX, final long anchorY, final long anchorZ) {
        final Vec3 from = c.getFrom();
        final Vec3 to = c.getTo();
        // 🔧 MCRe 帧架构：遍历域 = 格相对域——射线 from/to 平移到「以当前遍历格世界原点为 0」的坐标系。
        //    from/to 是帧局部（小量级）；当前格的世界原点 = (bx, by, bz)（锚点+步进，long 精确）；
        //    格相对射线 = from − (bx−anchorX) 等——小量级 − 小量级精确，与 shape（格相对 [0,16)）同域求交。
        //    命中点回世界域 = hitLocal + (bx, by, bz)。
        final BiFunction<ClipContext, BlockPos, @Nullable BlockHitResult> hitCheck = (context, pos) -> {
            final long bx = pos.getXAsLong();
            final int by = pos.getY();
            final long bz = pos.getZAsLong();
            // 射线平移到格相对域（from/to 帧局部 → 格相对：减去格原点相对锚点的偏移）
            final Vec3 cellFrom = new Vec3(from.x - (bx - anchorX), from.y - (by - anchorY), from.z - (bz - anchorZ));
            final Vec3 cellTo = new Vec3(to.x - (bx - anchorX), to.y - (by - anchorY), to.z - (bz - anchorZ));
            BlockState blockState = this.getBlockState(pos);
            FluidState fluidState = this.getFluidState(pos);
            VoxelShape blockShape = context.getBlockShape(blockState, this, pos);
            // 🔧 格相对域求交（2027-01-01 交互失效修复）：VoxelShape.clip / AABB.clip 是**世界域**语义
            //    （内部减 pos.getXAsLong() / aabb.move(pos)）——传格相对 cellFrom/cellTo 会被再减一次世界坐标
            //    ⇒ 永不相交全 MISS ⇒ hitResult=MISS ⇒ 客户端不发 useItemOn（服务端日志空白）。改走 clipRelative。
            BlockHitResult blockResult = blockShape.clipRelative(cellFrom, cellTo, pos);
            if (blockResult != null) {
                BlockHitResult hitOverride = blockState.getInteractionShape(this, pos).clipRelative(cellFrom, cellTo, pos);
                if (hitOverride != null && hitOverride.getLocation().subtract(cellFrom).lengthSqr() < blockResult.getLocation().subtract(cellFrom).lengthSqr()) {
                    blockResult = blockResult.withDirection(hitOverride.getDirection());
                }
            }
            VoxelShape fluidShape = context.getFluidShape(fluidState, this, pos);
            BlockHitResult liquidResult = fluidShape.clipRelative(cellFrom, cellTo, pos);
            // 距离比较用格相对域（同一格内两个 hit 的距离可比性保持）
            double blockDistanceSquared = blockResult == null ? Double.MAX_VALUE : cellFrom.distanceToSqr(blockResult.getLocation());
            double liquidDistanceSquared = liquidResult == null ? Double.MAX_VALUE : cellFrom.distanceToSqr(liquidResult.getLocation());
            BlockHitResult best = blockDistanceSquared <= liquidDistanceSquared ? blockResult : liquidResult;
            if (best == null) {
                return null;
            }
            // 命中点回世界域（格相对 + 格原点）——世界域命中点供消费方（选框/交互）使用
            Vec3 hitWorld = new Vec3(best.getLocation().x + bx, best.getLocation().y + by, best.getLocation().z + bz);
            return new BlockHitResult(hitWorld, best.getDirection(), pos, best.isInside());
        };
        final Function<ClipContext, BlockHitResult> missFactory = context -> {
            Vec3 delta = context.getFrom().subtract(context.getTo());
            // miss 点回世界域（帧局部 + 锚点）——location 也必须是世界域（消费方 LocalPlayer.pick 用世界投影
            // 的 eye position 与它算 distanceToSqr / closerThan；帧局部小量级会被当世界坐标算 → 距离巨大）
            Vec3 missLocal = context.getTo();
            Vec3 missWorld = new Vec3(missLocal.x + anchorX, missLocal.y + anchorY, missLocal.z + anchorZ);
            return BlockHitResult.miss(missWorld, Direction.getApproximateNearest(delta.x, delta.y, delta.z), BlockPos.containing(missWorld));
        };

        if (from.equals(to)) {
            return missFactory.apply(c);
        }

        double toX = Mth.lerp(-1.0E-7, to.x, from.x);
        double toY = Mth.lerp(-1.0E-7, to.y, from.y);
        double toZ = Mth.lerp(-1.0E-7, to.z, from.z);
        double fromX = Mth.lerp(-1.0E-7, from.x, to.x);
        double fromY = Mth.lerp(-1.0E-7, from.y, to.y);
        double fromZ = Mth.lerp(-1.0E-7, from.z, to.z);
        // 帧局部域步进：遍历格 = 锚点 + 局部 floor（long 精确）；局部小量级 → floor/frac 精确
        long currentBlockX = anchorX + Mth.lfloor(fromX);
        int currentBlockY = anchorY > Integer.MAX_VALUE || anchorY < Integer.MIN_VALUE
            ? Integer.MAX_VALUE : (int)(anchorY + Mth.floor(fromY)); // Y 高度域 int（与原版一致）
        long currentBlockZ = anchorZ + Mth.lfloor(fromZ);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        pos.set(currentBlockX, currentBlockY, currentBlockZ);
        BlockHitResult first = hitCheck.apply(c, pos);
        if (first != null) {
            return first;
        }

        double dx = toX - fromX;
        double dy = toY - fromY;
        double dz = toZ - fromZ;
        int signX = Mth.sign(dx);
        int signY = Mth.sign(dy);
        int signZ = Mth.sign(dz);
        double tDeltaX = signX == 0 ? Double.MAX_VALUE : signX / dx;
        double tDeltaY = signY == 0 ? Double.MAX_VALUE : signY / dy;
        double tDeltaZ = signZ == 0 ? Double.MAX_VALUE : signZ / dz;
        double tX = tDeltaX * (signX > 0 ? 1.0 - Mth.frac(fromX) : Mth.frac(fromX));
        double tY = tDeltaY * (signY > 0 ? 1.0 - Mth.frac(fromY) : Mth.frac(fromY));
        double tZ = tDeltaZ * (signZ > 0 ? 1.0 - Mth.frac(fromZ) : Mth.frac(fromZ));

        while (tX <= 1.0 || tY <= 1.0 || tZ <= 1.0) {
            if (tX < tY) {
                if (tX < tZ) {
                    currentBlockX += signX;
                    tX += tDeltaX;
                } else {
                    currentBlockZ += signZ;
                    tZ += tDeltaZ;
                }
            } else if (tY < tZ) {
                currentBlockY += signY;
                tY += tDeltaY;
            } else {
                currentBlockZ += signZ;
                tZ += tDeltaZ;
            }

            BlockHitResult result = hitCheck.apply(c, pos.set(currentBlockX, currentBlockY, currentBlockZ));
            if (result != null) {
                return result;
            }
        }

        return missFactory.apply(c);
    }

    default BlockHitResult clip(final ClipContext c) {
        return traverseBlocks(c.getFrom(), c.getTo(), c, (context, pos) -> {
            BlockState blockState = this.getBlockState(pos);
            FluidState fluidState = this.getFluidState(pos);
            Vec3 from = context.getFrom();
            Vec3 to = context.getTo();
            VoxelShape blockShape = context.getBlockShape(blockState, this, pos);
            BlockHitResult blockResult = this.clipWithInteractionOverride(from, to, pos, blockShape, blockState);
            VoxelShape fluidShape = context.getFluidShape(fluidState, this, pos);
            BlockHitResult liquidResult = fluidShape.clip(from, to, pos);
            double blockDistanceSquared = blockResult == null ? Double.MAX_VALUE : context.getFrom().distanceToSqr(blockResult.getLocation());
            double liquidDistanceSquared = liquidResult == null ? Double.MAX_VALUE : context.getFrom().distanceToSqr(liquidResult.getLocation());
            return blockDistanceSquared <= liquidDistanceSquared ? blockResult : liquidResult;
        }, context -> {
            Vec3 delta = context.getFrom().subtract(context.getTo());
            return BlockHitResult.miss(context.getTo(), Direction.getApproximateNearest(delta.x, delta.y, delta.z), BlockPos.containing(context.getTo()));
        });
    }

    default @Nullable BlockHitResult clipWithInteractionOverride(
        final Vec3 from, final Vec3 to, final BlockPos pos, final VoxelShape blockShape, final BlockState blockState
    ) {
        BlockHitResult result = blockShape.clip(from, to, pos);
        if (result != null) {
            BlockHitResult hitOverride = blockState.getInteractionShape(this, pos).clip(from, to, pos);
            if (hitOverride != null && hitOverride.getLocation().subtract(from).lengthSqr() < result.getLocation().subtract(from).lengthSqr()) {
                return result.withDirection(hitOverride.getDirection());
            }
        }

        return result;
    }

    default double getBlockFloorHeight(final VoxelShape blockShape, final Supplier<VoxelShape> belowBlockShape) {
        if (!blockShape.isEmpty()) {
            return blockShape.max(Direction.Axis.Y);
        }

        double belowFloor = belowBlockShape.get().max(Direction.Axis.Y);
        return belowFloor >= 1.0 ? belowFloor - 1.0 : Double.NEGATIVE_INFINITY;
    }

    default double getBlockFloorHeight(final BlockPos pos) {
        return this.getBlockFloorHeight(this.getBlockState(pos).getCollisionShape(this, pos), () -> {
            BlockPos below = pos.below();
            return this.getBlockState(below).getCollisionShape(this, below);
        });
    }

    static <T, C> T traverseBlocks(
        final Vec3 from, final Vec3 to, final C context, final BiFunction<C, BlockPos, @Nullable T> consumer, final Function<C, T> missFactory
    ) {
        if (from.equals(to)) {
            return missFactory.apply(context);
        }

        double toX = Mth.lerp(-1.0E-7, to.x, from.x);
        double toY = Mth.lerp(-1.0E-7, to.y, from.y);
        double toZ = Mth.lerp(-1.0E-7, to.z, from.z);
        double fromX = Mth.lerp(-1.0E-7, from.x, to.x);
        double fromY = Mth.lerp(-1.0E-7, from.y, to.y);
        double fromZ = Mth.lerp(-1.0E-7, from.z, to.z);
        // 🔧 网格世界修复：射线步进坐标 long 化（原 Mth.floor 在 2^31 格外饱和 ⇒ 射线在镜像空间步进 ⇒ 交互失效）
        long currentBlockX = Mth.lfloor(fromX);
        int currentBlockY = Mth.floor(fromY);
        long currentBlockZ = Mth.lfloor(fromZ);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        pos.set(currentBlockX, currentBlockY, currentBlockZ);
        T first = consumer.apply(context, pos);
        if (first != null) {
            return first;
        }

        double dx = toX - fromX;
        double dy = toY - fromY;
        double dz = toZ - fromZ;
        int signX = Mth.sign(dx);
        int signY = Mth.sign(dy);
        int signZ = Mth.sign(dz);
        double tDeltaX = signX == 0 ? Double.MAX_VALUE : signX / dx;
        double tDeltaY = signY == 0 ? Double.MAX_VALUE : signY / dy;
        double tDeltaZ = signZ == 0 ? Double.MAX_VALUE : signZ / dz;
        double tX = tDeltaX * (signX > 0 ? 1.0 - Mth.frac(fromX) : Mth.frac(fromX));
        double tY = tDeltaY * (signY > 0 ? 1.0 - Mth.frac(fromY) : Mth.frac(fromY));
        double tZ = tDeltaZ * (signZ > 0 ? 1.0 - Mth.frac(fromZ) : Mth.frac(fromZ));

        while (tX <= 1.0 || tY <= 1.0 || tZ <= 1.0) {
            if (tX < tY) {
                if (tX < tZ) {
                    currentBlockX += signX;
                    tX += tDeltaX;
                } else {
                    currentBlockZ += signZ;
                    tZ += tDeltaZ;
                }
            } else if (tY < tZ) {
                currentBlockY += signY;
                tY += tDeltaY;
            } else {
                currentBlockZ += signZ;
                tZ += tDeltaZ;
            }

            T result = consumer.apply(context, pos.set(currentBlockX, currentBlockY, currentBlockZ));
            if (result != null) {
                return result;
            }
        }

        return missFactory.apply(context);
    }

    static boolean forEachBlockIntersectedBetween(final Vec3 from, final Vec3 to, final AABB aabbAtTarget, final BlockGetter.BlockStepVisitor visitor) {
        Vec3 travel = to.subtract(from);
        if (travel.lengthSqr() < Mth.square(1.0E-5F)) {
            for (BlockPos blockPos : BlockPos.betweenClosed(aabbAtTarget)) {
                if (!visitor.visit(blockPos, 0)) {
                    return false;
                }
            }

            return true;
        } else {
            Set<BlockPos> visitedBlocks = new HashSet<>();

            for (BlockPos blockPos : BlockPos.betweenCornersInDirection(aabbAtTarget.move(travel.scale(-1.0)), travel)) {
                if (!visitor.visit(blockPos, 0)) {
                    return false;
                }

                visitedBlocks.add(blockPos);
            }

            int iterations = addCollisionsAlongTravel(visitedBlocks, travel, aabbAtTarget, visitor);
            if (iterations < 0) {
                return false;
            }

            for (BlockPos blockPos : BlockPos.betweenCornersInDirection(aabbAtTarget, travel)) {
                if (visitedBlocks.add(blockPos) && !visitor.visit(blockPos, iterations + 1)) {
                    return false;
                }
            }

            return true;
        }
    }

    private static int addCollisionsAlongTravel(
        final Set<BlockPos> visitedBlocks, final Vec3 deltaMove, final AABB aabbAtTarget, final BlockGetter.BlockStepVisitor visitor
    ) {
        double boxSizeX = aabbAtTarget.getXsize();
        double boxSizeY = aabbAtTarget.getYsize();
        double boxSizeZ = aabbAtTarget.getZsize();
        Vec3i cornerDir = getFurthestCorner(deltaMove);
        Vec3 toCenter = aabbAtTarget.getCenter();
        Vec3 toCorner = new Vec3(
            toCenter.x() + boxSizeX * 0.5 * cornerDir.getX(),
            toCenter.y() + boxSizeY * 0.5 * cornerDir.getY(),
            toCenter.z() + boxSizeZ * 0.5 * cornerDir.getZ()
        );
        Vec3 fromCorner = toCorner.subtract(deltaMove);
        int cornerVisitedBlockX = Mth.floor(fromCorner.x);
        int cornerVisitedBlockY = Mth.floor(fromCorner.y);
        int cornerVisitedBlockZ = Mth.floor(fromCorner.z);
        int signX = Mth.sign(deltaMove.x);
        int signY = Mth.sign(deltaMove.y);
        int signZ = Mth.sign(deltaMove.z);
        double tDeltaX = signX == 0 ? Double.MAX_VALUE : signX / deltaMove.x;
        double tDeltaY = signY == 0 ? Double.MAX_VALUE : signY / deltaMove.y;
        double tDeltaZ = signZ == 0 ? Double.MAX_VALUE : signZ / deltaMove.z;
        double tX = tDeltaX * (signX > 0 ? 1.0 - Mth.frac(fromCorner.x) : Mth.frac(fromCorner.x));
        double tY = tDeltaY * (signY > 0 ? 1.0 - Mth.frac(fromCorner.y) : Mth.frac(fromCorner.y));
        double tZ = tDeltaZ * (signZ > 0 ? 1.0 - Mth.frac(fromCorner.z) : Mth.frac(fromCorner.z));
        int iterations = 0;

        while (tX <= 1.0 || tY <= 1.0 || tZ <= 1.0) {
            if (tX < tY) {
                if (tX < tZ) {
                    cornerVisitedBlockX += signX;
                    tX += tDeltaX;
                } else {
                    cornerVisitedBlockZ += signZ;
                    tZ += tDeltaZ;
                }
            } else if (tY < tZ) {
                cornerVisitedBlockY += signY;
                tY += tDeltaY;
            } else {
                cornerVisitedBlockZ += signZ;
                tZ += tDeltaZ;
            }

            Optional<Vec3> hitPointOpt = AABB.clip(
                cornerVisitedBlockX,
                cornerVisitedBlockY,
                cornerVisitedBlockZ,
                cornerVisitedBlockX + 1,
                cornerVisitedBlockY + 1,
                cornerVisitedBlockZ + 1,
                fromCorner,
                toCorner
            );
            if (!hitPointOpt.isEmpty()) {
                iterations++;
                Vec3 hitPoint = hitPointOpt.get();
                double cornerHitX = Mth.clamp(hitPoint.x, cornerVisitedBlockX + 1.0E-5F, cornerVisitedBlockX + 1.0 - 1.0E-5F);
                double cornerHitY = Mth.clamp(hitPoint.y, cornerVisitedBlockY + 1.0E-5F, cornerVisitedBlockY + 1.0 - 1.0E-5F);
                double cornerHitZ = Mth.clamp(hitPoint.z, cornerVisitedBlockZ + 1.0E-5F, cornerVisitedBlockZ + 1.0 - 1.0E-5F);
                int oppositeCornerX = Mth.floor(cornerHitX - boxSizeX * cornerDir.getX());
                int oppositeCornerY = Mth.floor(cornerHitY - boxSizeY * cornerDir.getY());
                int oppositeCornerZ = Mth.floor(cornerHitZ - boxSizeZ * cornerDir.getZ());
                int currentIteration = iterations;

                for (BlockPos pos : BlockPos.betweenCornersInDirection(
                    cornerVisitedBlockX, cornerVisitedBlockY, cornerVisitedBlockZ, oppositeCornerX, oppositeCornerY, oppositeCornerZ, deltaMove
                )) {
                    if (visitedBlocks.add(pos) && !visitor.visit(pos, currentIteration)) {
                        return -1;
                    }
                }
            }
        }

        return iterations;
    }

    private static Vec3i getFurthestCorner(final Vec3 direction) {
        double xDot = Math.abs(Vec3.X_AXIS.dot(direction));
        double yDot = Math.abs(Vec3.Y_AXIS.dot(direction));
        double zDot = Math.abs(Vec3.Z_AXIS.dot(direction));
        int xSign = direction.x >= 0.0 ? 1 : -1;
        int ySign = direction.y >= 0.0 ? 1 : -1;
        int zSign = direction.z >= 0.0 ? 1 : -1;
        if (xDot <= yDot && xDot <= zDot) {
            return new Vec3i(-xSign, -zSign, ySign);
        } else {
            return yDot <= zDot ? new Vec3i(zSign, -ySign, -xSign) : new Vec3i(-ySign, xSign, -zSign);
        }
    }

    @FunctionalInterface
    interface BlockStepVisitor {
        boolean visit(BlockPos pos, int iteration);
    }
}