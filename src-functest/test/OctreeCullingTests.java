package net.minecraft.client.renderer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.AABB;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.junit.jupiter.api.Test;

class OctreeCullingTests {
    @Test
    void visibleCameraSectionSurvivesParentFrustumCulling() {
        float radians = (float)(Math.PI / 180.0);
        Matrix4f view = new Matrix4f().rotation(new Quaternionf().rotationYXZ((float)Math.PI + 63.75F * radians, -59.10F * radians, 0.0F).conjugate());
        for (long offset : new long[]{0, 1L << 31, -(1L << 31)}) {
            double x = offset - 35.96;
            int sectionX = SectionPos.posToSectionCoord(x);
            Octree tree = new Octree(SectionPos.of(sectionX, 15, -48), 16, 65, -17);
            TestLeaf target = leafAt(sectionX, 15, -48);
            tree.addLeaf(target);
            Frustum frustum = new Frustum(view, new Matrix4f().perspective(70.0F * radians, 16.0F / 9.0F, 0.05F, 1024.0F));
            frustum.prepare(x, 254.62, -756.08);
            frustum.offsetToFullyIncludeCameraCube(8);

            assertTrue(frustum.isVisible(target.getAABB()));
            Set<TestLeaf> visited = new HashSet<>();
            tree.visitNodes((node, fullyVisible, depth, isClose) -> {
                if (node instanceof TestLeaf leaf) {
                    visited.add(leaf);
                } else {
                    assertContains(node.getAABB(), target.getAABB());
                }
            }, frustum, 32);
            assertEquals(Set.of(target), visited, "camera X = " + x);
        }
    }

    @Test
    void coversEntireVerticalWindowWithoutReplacingDistinctSections() {
        int sectionX = (1 << 27) - 3;
        Octree tree = new Octree(SectionPos.of(sectionX, 15, -48), 16, 65, -17);
        TestLeaf bottom = leafAt(sectionX - 16, -17, -64);
        TestLeaf next = leafAt(sectionX - 16, -16, -64);
        TestLeaf top = leafAt(sectionX + 16, 47, -32);
        assertTrue(tree.addLeaf(bottom));
        assertTrue(tree.addLeaf(next));
        assertTrue(tree.addLeaf(top));
        assertFalse(tree.addLeaf(bottom));

        Frustum frustum = new Frustum(new Matrix4f(), new Matrix4f().ortho(-2048, 2048, -2048, 2048, -2048, 2048));
        frustum.prepare(SectionPos.sectionToBlockCoordLong(sectionX), 240, -768);
        Set<TestLeaf> visited = new HashSet<>();
        tree.visitNodes((node, fullyVisible, depth, isClose) -> {
            if (node instanceof TestLeaf leaf) {
                visited.add(leaf);
            } else if (depth == 0) {
                assertContains(node.getAABB(), bottom.getAABB());
                assertContains(node.getAABB(), top.getAABB());
            }
        }, frustum, 32);
        assertEquals(Set.of(bottom, next, top), visited);
    }

    private static void assertContains(final AABB outer, final AABB inner) {
        assertTrue(outer.minX <= inner.minX && outer.minY <= inner.minY && outer.minZ <= inner.minZ
            && outer.maxX >= inner.maxX && outer.maxY >= inner.maxY && outer.maxZ >= inner.maxZ, () -> outer + " does not contain " + inner);
    }

    private static TestLeaf leafAt(final int x, final int y, final int z) {
        long blockX = SectionPos.sectionToBlockCoordLong(x);
        long blockY = SectionPos.sectionToBlockCoordLong(y);
        long blockZ = SectionPos.sectionToBlockCoordLong(z);
        int size = SectionPos.SECTION_SIZE;
        return new TestLeaf(new AABB(blockX, blockY, blockZ, blockX + size, blockY + size, blockZ + size));
    }

    private record TestLeaf(AABB bounds) implements Octree.Node {
        @Override
        public void visitNodes(
            final Octree.OctreeVisitor visitor, final boolean fullyVisible, final Frustum frustum, final int depth, final int closeDistance, final boolean isClose
        ) {
            if (fullyVisible || frustum.isVisible(this.bounds)) {
                visitor.visit(this, fullyVisible, depth, isClose);
            }
        }

        @Override
        public SectionRenderDispatcher.RenderSection getSection() {
            return null;
        }

        @Override
        public AABB getAABB() {
            return this.bounds;
        }
    }
}
