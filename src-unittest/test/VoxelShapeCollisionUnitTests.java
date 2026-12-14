package test;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.core.Direction.Axis;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VoxelShapeCollisionUnitTests {
    @ParameterizedTest
    @ValueSource(doubles = {0.0, 0x1p31, -0x1p31})
    void touchingWallBlocksMovementIntoIt(double offset) {
        VoxelShape block = Shapes.block().move(offset, 0.0, offset);

        assertAll(
            () -> assertCollision(0.0, block, Axis.X, new AABB(-0.75, 0.125, 0.125, 0.0, 0.875, 0.875), offset, 0.25),
            () -> assertCollision(0.0, block, Axis.X, new AABB(1.0, 0.125, 0.125, 1.75, 0.875, 0.875), offset, -0.25),
            () -> assertCollision(0.0, block, Axis.Z, new AABB(0.125, 0.125, -0.75, 0.875, 0.875, 0.0), offset, 0.25),
            () -> assertCollision(0.0, block, Axis.Z, new AABB(0.125, 0.125, 1.0, 0.875, 0.875, 1.75), offset, -0.25)
        );
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.0, 0x1p31, -0x1p31})
    void touchingPerpendicularFaceDoesNotBlockMovement(double offset) {
        VoxelShape block = Shapes.block().move(offset, 0.0, offset);

        assertAll(
            () -> assertCollision(0.25, block, Axis.X, new AABB(-0.875, 0.125, -0.75, -0.125, 0.875, 0.0), offset, 0.25),
            () -> assertCollision(0.25, block, Axis.Z, new AABB(-0.75, 0.125, -0.875, 0.0, 0.875, -0.125), offset, 0.25),
            () -> assertCollision(0.25, block, Axis.Y, new AABB(-0.75, -0.875, 0.125, 0.0, -0.125, 0.875), offset, 0.25),
            () -> assertCollision(0.125, block, Axis.Y, new AABB(-0.75, -0.875, 0.125, 0.125, -0.125, 0.875), offset, 0.25)
        );
    }

    @ParameterizedTest
    @ValueSource(doubles = {0.0, 0x1p31, -0x1p31})
    void partialShapesKeepTheirCollisionBoundaries(double offset) {
        VoxelShape slab = Shapes.box(0.0, 0.0, 0.0, 1.0, 0.5, 1.0).move(offset, 0.0, offset);
        // 0x1p31 到下一个可表示的 double 的距离。再缩小宽度，平移后的体素面可能重合。
        double thinWidth = 0x1p-21;
        VoxelShape thin = Shapes.box(0.0, 0.0, 0.0, thinWidth, 1.0, 1.0).move(offset, 0.0, offset);

        assertAll(
            () -> assertCollision(-0.125, slab, Axis.Y, new AABB(0.125, 0.625, 0.125, 0.875, 1.375, 0.875), offset, -0.25),
            () -> assertCollision(0.25, slab, Axis.X, new AABB(-0.875, 0.5, 0.125, -0.125, 1.25, 0.875), offset, 0.25),
            () -> assertCollision(0.125, thin, Axis.Y, new AABB(0.0, -0.875, 0.125, thinWidth, -0.125, 0.875), offset, 0.25)
        );
    }

    private static void assertCollision(double expected, VoxelShape shape, Axis axis, AABB moving, double offset, double distance) {
        assertEquals(expected, shape.collide(axis, moving.move(offset, 0.0, offset), distance), () -> axis + ": " + moving);
    }
}
