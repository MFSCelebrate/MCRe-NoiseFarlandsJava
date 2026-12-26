package net.minecraft.client.renderer;

import com.google.common.annotations.VisibleForTesting;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.jspecify.annotations.Nullable;

@OnlyIn(Dist.CLIENT)
public class Octree {
    private final Octree.Branch root;
    private final long cameraCenterX;
    private final long cameraCenterY;
    private final long cameraCenterZ;
    // 🔧 MCRe「修复 2^57 处的区块条纹之地」：剔除树坐标系原点（相机方块坐标，long 精确）——
    //    非零时整棵树的 AABB 全部是「世界 − 原点」的相机相对坐标（小量级，double 精确）。
    //    2^57 处原版世界域 AABB 的 minX 与 minX+16 折叠成同一 double（ULP=32 > 16 格区块宽）
    //    → 零宽度盒 → 视锥体边界判定随机 → 不规则区块条纹。相对域根治。
    private final long originX;
    private final long originY;
    private final long originZ;

    public Octree(final SectionPos cameraSection, final int renderDistance, final int sectionCountY, final int minSectionY) {
        this(cameraSection, renderDistance, sectionCountY, minSectionY, 0L, 0L, 0L);
    }

    public Octree(
        final SectionPos cameraSection,
        final int renderDistance,
        final int sectionCountY,
        final int minSectionY,
        final long originX,
        final long originY,
        final long originZ
    ) {
        this.originX = originX;
        this.originY = originY;
        this.originZ = originZ;
        this.cameraCenterX = cameraSection.centerXLong() - originX;
        this.cameraCenterY = cameraSection.centerYLong() - originY;
        this.cameraCenterZ = cameraSection.centerZLong() - originZ;
        int horizontalSectionCount = renderDistance * 2 + 1;
        int rootSectionCount = Mth.smallestEncompassingPowerOfTwo(Math.max(2, Math.max(horizontalSectionCount, sectionCountY)));
        long sizeInBlocks = (long)rootSectionCount * SectionPos.SECTION_SIZE;
        long horizontalRadiusInBlocks = (long)renderDistance * SectionPos.SECTION_SIZE;
        // 以 section 原点而非中心对齐分割面，保证每个父节点的 AABB 都包住整块子 section。
        long minX = cameraSection.minBlockXLong() - originX - horizontalRadiusInBlocks;
        long minY = SectionPos.sectionToBlockCoordLong(minSectionY) - originY;
        long minZ = cameraSection.minBlockZLong() - originZ - horizontalRadiusInBlocks;
        this.root = new Octree.Branch(new AABB(minX, minY, minZ, minX + sizeInBlocks, minY + sizeInBlocks, minZ + sizeInBlocks));
    }

    /** 🔧 MCRe：区块的相机相对 AABB（renderOrigin long 精确差 → 小量级，+16 不折叠）。origin=0 时与原版 getBoundingBox 同值。 */
    private AABB framedBox(final SectionRenderDispatcher.RenderSection section) {
        final long[] o = section.renderOriginLong();
        final double relX = o[0] - this.originX;
        final double relY = o[1] - this.originY;
        final double relZ = o[2] - this.originZ;
        return new AABB(relX, relY, relZ, relX + 16.0, relY + 16.0, relZ + 16.0);
    }

    public boolean add(final SectionRenderDispatcher.RenderSection section) {
        return this.addLeaf(new Octree.Leaf(section));
    }

    @VisibleForTesting
    boolean addLeaf(final Octree.Node leaf) {
        return this.root.add(leaf, leaf.getAABB());
    }

    public void visitNodes(final Octree.OctreeVisitor visitor, final Frustum frustum, final int closeDistance) {
        this.root.visitNodes(visitor, false, frustum, 0, closeDistance, true);
    }

    private boolean isClose(
        final double minX, final double minY, final double minZ, final double maxX, final double maxY, final double maxZ, final int closeDistance
    ) {
        return this.cameraCenterX > minX - closeDistance
            && this.cameraCenterX < maxX + closeDistance
            && this.cameraCenterY > minY - closeDistance
            && this.cameraCenterY < maxY + closeDistance
            && this.cameraCenterZ > minZ - closeDistance
            && this.cameraCenterZ < maxZ + closeDistance;
    }

    @OnlyIn(Dist.CLIENT)
    private enum AxisSorting {
        XYZ(4, 2, 1),
        XZY(4, 1, 2),
        YXZ(2, 4, 1),
        YZX(1, 4, 2),
        ZXY(2, 1, 4),
        ZYX(1, 2, 4);

        private final int xShift;
        private final int yShift;
        private final int zShift;

        AxisSorting(final int xShift, final int yShift, final int zShift) {
            this.xShift = xShift;
            this.yShift = yShift;
            this.zShift = zShift;
        }

        public static Octree.AxisSorting getAxisSorting(final long absXDiff, final long absYDiff, final long absZDiff) {
            if (absXDiff > absYDiff && absXDiff > absZDiff) {
                return absYDiff > absZDiff ? XYZ : XZY;
            } else if (absYDiff > absXDiff && absYDiff > absZDiff) {
                return absXDiff > absZDiff ? YXZ : YZX;
            } else {
                return absXDiff > absYDiff ? ZXY : ZYX;
            }
        }
    }

    @OnlyIn(Dist.CLIENT)
    private class Branch implements Octree.Node {
        private final Octree.@Nullable Node[] nodes = new Octree.Node[8];
        private final AABB boundingBox;
        private final long bbCenterX;
        private final long bbCenterY;
        private final long bbCenterZ;
        private final Octree.AxisSorting sorting;
        private final boolean cameraXDiffNegative;
        private final boolean cameraYDiffNegative;
        private final boolean cameraZDiffNegative;

        public Branch(final AABB boundingBox) {
            this.boundingBox = boundingBox;
            this.bbCenterX = (long)(boundingBox.minX + boundingBox.getXsize() / 2.0);
            this.bbCenterY = (long)(boundingBox.minY + boundingBox.getYsize() / 2.0);
            this.bbCenterZ = (long)(boundingBox.minZ + boundingBox.getZsize() / 2.0);
            long cameraXDiff = Octree.this.cameraCenterX - this.bbCenterX;
            long cameraYDiff = Octree.this.cameraCenterY - this.bbCenterY;
            long cameraZDiff = Octree.this.cameraCenterZ - this.bbCenterZ;
            this.sorting = Octree.AxisSorting.getAxisSorting(Math.abs(cameraXDiff), Math.abs(cameraYDiff), Math.abs(cameraZDiff));
            this.cameraXDiffNegative = cameraXDiff < 0;
            this.cameraYDiffNegative = cameraYDiff < 0;
            this.cameraZDiffNegative = cameraZDiff < 0;
        }

        public boolean add(final Octree.Node leaf, final AABB leafBounds) {
            boolean sectionXDiffNegative = leafBounds.minX < this.bbCenterX;
            boolean sectionYDiffNegative = leafBounds.minY < this.bbCenterY;
            boolean sectionZDiffNegative = leafBounds.minZ < this.bbCenterZ;
            boolean xDiffsOppositeSides = sectionXDiffNegative != this.cameraXDiffNegative;
            boolean yDiffsOppositeSides = sectionYDiffNegative != this.cameraYDiffNegative;
            boolean zDiffsOppositeSides = sectionZDiffNegative != this.cameraZDiffNegative;
            int nodeIndex = getNodeIndex(this.sorting, xDiffsOppositeSides, yDiffsOppositeSides, zDiffsOppositeSides);
            if (this.areChildrenLeaves()) {
                boolean alreadyExisted = this.nodes[nodeIndex] != null;
                this.nodes[nodeIndex] = leaf;
                return !alreadyExisted;
            } else if (this.nodes[nodeIndex] != null) {
                Octree.Branch branch = (Octree.Branch)this.nodes[nodeIndex];
                return branch.add(leaf, leafBounds);
            } else {
                AABB childBoundingBox = this.createChildBoundingBox(sectionXDiffNegative, sectionYDiffNegative, sectionZDiffNegative);
                Octree.Branch branch = Octree.this.new Branch(childBoundingBox);
                this.nodes[nodeIndex] = branch;
                return branch.add(leaf, leafBounds);
            }
        }

        private static int getNodeIndex(
            final Octree.AxisSorting sorting, final boolean xDiffsOppositeSides, final boolean yDiffsOppositeSides, final boolean zDiffsOppositeSides
        ) {
            int index = 0;
            if (xDiffsOppositeSides) {
                index += sorting.xShift;
            }

            if (yDiffsOppositeSides) {
                index += sorting.yShift;
            }

            if (zDiffsOppositeSides) {
                index += sorting.zShift;
            }

            return index;
        }

        private boolean areChildrenLeaves() {
            return this.boundingBox.getXsize() == 2 * SectionPos.SECTION_SIZE;
        }

        private AABB createChildBoundingBox(final boolean sectionXDiffNegative, final boolean sectionYDiffNegative, final boolean sectionZDiffNegative) {
            double minX;
            double maxX;
            if (sectionXDiffNegative) {
                minX = this.boundingBox.minX;
                maxX = this.bbCenterX;
            } else {
                minX = this.bbCenterX;
                maxX = this.boundingBox.maxX;
            }

            double minY;
            double maxY;
            if (sectionYDiffNegative) {
                minY = this.boundingBox.minY;
                maxY = this.bbCenterY;
            } else {
                minY = this.bbCenterY;
                maxY = this.boundingBox.maxY;
            }

            double minZ;
            double maxZ;
            if (sectionZDiffNegative) {
                minZ = this.boundingBox.minZ;
                maxZ = this.bbCenterZ;
            } else {
                minZ = this.bbCenterZ;
                maxZ = this.boundingBox.maxZ;
            }

            return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
        }

        @Override
        public void visitNodes(
            final Octree.OctreeVisitor visitor, boolean skipFrustumCheck, final Frustum frustum, final int depth, final int closeDistance, boolean isClose
        ) {
            boolean isVisible = skipFrustumCheck;
            if (!skipFrustumCheck) {
                int checkResult = frustum.cubeInFrustum(this.boundingBox);
                skipFrustumCheck = checkResult == -2;
                isVisible = checkResult == -2 || checkResult == -1;
            }

            if (isVisible) {
                isClose = isClose
                    && Octree.this.isClose(
                        this.boundingBox.minX,
                        this.boundingBox.minY,
                        this.boundingBox.minZ,
                        this.boundingBox.maxX,
                        this.boundingBox.maxY,
                        this.boundingBox.maxZ,
                        closeDistance
                    );
                visitor.visit(this, skipFrustumCheck, depth, isClose);

                for (Octree.Node node : this.nodes) {
                    if (node != null) {
                        node.visitNodes(visitor, skipFrustumCheck, frustum, depth + 1, closeDistance, isClose);
                    }
                }
            }
        }

        @Override
        public SectionRenderDispatcher.@Nullable RenderSection getSection() {
            return null;
        }

        @Override
        public AABB getAABB() {
            return this.boundingBox;
        }
    }

    @OnlyIn(Dist.CLIENT)
    private final class Leaf implements Octree.Node {
        private final SectionRenderDispatcher.RenderSection section;

        private Leaf(final SectionRenderDispatcher.RenderSection section) {
            this.section = section;
        }

        @Override
        public void visitNodes(
            final Octree.OctreeVisitor visitor,
            final boolean skipFrustumCheck,
            final Frustum frustum,
            final int depth,
            final int closeDistance,
            boolean isClose
        ) {
            // 🔧 MCRe：framedBox = 相机相对 AABB（origin=0 时与原版 getBoundingBox 逐位同值）
            AABB boundingBox = Octree.this.framedBox(this.section);
            if (skipFrustumCheck || frustum.isVisible(boundingBox)) {
                isClose = isClose
                    && Octree.this.isClose(
                        boundingBox.minX, boundingBox.minY, boundingBox.minZ, boundingBox.maxX, boundingBox.maxY, boundingBox.maxZ, closeDistance
                    );
                visitor.visit(this, skipFrustumCheck, depth, isClose);
            }
        }

        @Override
        public SectionRenderDispatcher.@Nullable RenderSection getSection() {
            return this.section;
        }

        @Override
        public AABB getAABB() {
            return Octree.this.framedBox(this.section);
        }
    }

    @OnlyIn(Dist.CLIENT)
    public interface Node {
        void visitNodes(Octree.OctreeVisitor visitor, boolean skipFrustumCheck, Frustum frustum, int depth, final int closeDistance, boolean isClose);

        SectionRenderDispatcher.@Nullable RenderSection getSection();

        AABB getAABB();
    }

    @FunctionalInterface
    @OnlyIn(Dist.CLIENT)
    public interface OctreeVisitor {
        void visit(final Octree.Node node, final boolean fullyVisible, int depth, boolean isClose);
    }
}
