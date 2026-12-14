package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.VertexSorting;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.Map;
import net.minecraft.SharedConstants;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.renderer.SectionBufferBuilderPack;
import net.minecraft.client.renderer.block.BlockAndTintGetter;
import net.minecraft.client.renderer.block.BlockModelLighter;
import net.minecraft.client.renderer.block.BlockStateModelSet;
import net.minecraft.client.renderer.block.FluidStateModelSet;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.SectionCopy;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.client.resources.model.sprite.Material;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LightChunk;
import net.minecraft.world.level.chunk.LightChunkGetter;
import net.minecraft.world.level.lighting.LevelLightEngine;
import org.joml.Vector3f;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SectionRenderLightingTests {
    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @ParameterizedTest
    @CsvSource({
        "0, 0, WEST",
        "134217728, 0, WEST",
        "-134217729, 0, EAST",
        "0, 134217728, NORTH",
        "0, -134217729, SOUTH",
        "134217727, 0, EAST",
        "0, -134217728, NORTH"
    })
    void compiledFaceUsesTheLightInTheActualNeighbor(final long chunkX, final long chunkZ, final Direction face) {
        SectionPos section = SectionPos.of(new ChunkPos(chunkX, chunkZ), 4);
        BlockPos block = section.origin().offsetExact(localCoordinate(face.getStepX()), 8, localCoordinate(face.getStepZ()));
        SectionPos neighbor = SectionPos.of(block.relative(face));
        LevelLightEngine light = new LevelLightEngine(new LightChunkGetter() {
            @Override
            public LightChunk getChunkForLighting(final int x, final int z) {
                return null;
            }

            @Override
            public BlockGetter getLevel() {
                return EmptyBlockGetter.INSTANCE;
            }
        }, true, true);
        light.updateSectionStatus(neighbor, false);
        light.queueSectionData(LightLayer.SKY, neighbor, new DataLayer(0));
        light.queueSectionData(LightLayer.BLOCK, neighbor, new DataLayer(7));
        light.runLightUpdates();

        RenderSectionRegion region = new RenderSectionRegion(
            BlockAndTintGetter.EMPTY, section.offset(-1, -1, -1), new SectionCopy[27]
        ) {
            @Override
            public BlockState getBlockState(final BlockPos pos) {
                // 模拟按局部坐标读取地形，使回归测试能单独检查网格写入的光照。
                return SectionPos.sectionRelativePos(pos) == SectionPos.sectionRelativePos(block)
                    ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState();
            }

            @Override
            public LevelLightEngine getLightEngine() {
                return light;
            }
        };
        SectionCompiler compiler = new SectionCompiler(
            false, true, new BlockStateModelSet(Map.of(), new TestFace(face)), new FluidStateModelSet(Map.of(), null), new BlockColors()
        );
        try (SectionBufferBuilderPack buffers = new SectionBufferBuilderPack()) {
            SectionCompiler.Results result = compiler.compile(section, region, VertexSorting.DISTANCE_TO_ORIGIN, buffers);
            try {
                MeshData mesh = result.renderedLayers.get(ChunkSectionLayer.SOLID);
                assertNotNull(mesh);
                assertEquals(4, mesh.drawState().vertexCount());
                var format = ChunkSectionLayer.SOLID.vertexFormat();
                int lightOffset = format.getElement(DefaultVertexFormat.UV2_SEMANTIC_NAME).offset();
                ByteBuffer vertices = mesh.vertexBuffer().order(ByteOrder.nativeOrder());
                for (int i = 0; i < 4; i++) {
                    int offset = i * format.getVertexSize() + lightOffset;
                    int packedLight = Short.toUnsignedInt(vertices.getShort(offset)) | vertices.getShort(offset + 2) << 16;
                    assertEquals(0, LightCoordsUtil.sky(packedLight), "sky light");
                    assertEquals(7, LightCoordsUtil.block(packedLight), "block light");
                }
            } finally {
                result.release();
            }
        }
    }

    @Test
    void movingTheNeighborCursorDoesNotInvalidateCachedSamples() {
        BlockPos west = BlockPos.of(Integer.MAX_VALUE, 72, 8);
        BlockPos east = west.east();
        var region = new RenderSectionRegion(BlockAndTintGetter.EMPTY, SectionPos.of(west), new SectionCopy[0]) {
            int skyReads;

            @Override
            public int getBrightness(final LightLayer layer, final BlockPos pos) {
                if (layer == LightLayer.SKY) {
                    this.skyReads++;
                    return pos.equals(east) ? 3 : 5;
                }
                return 0;
            }
        };
        BlockModelLighter.Cache cache = new BlockModelLighter.Cache();
        cache.enable();
        BlockPos.MutableBlockPos cursor = west.mutable();
        BlockState stone = Blocks.STONE.defaultBlockState();
        assertEquals(5, LightCoordsUtil.sky(cache.getLightCoords(stone, region, cursor)));
        assertEquals(3, LightCoordsUtil.sky(cache.getLightCoords(stone, region, cursor.set(east))));
        assertEquals(5, LightCoordsUtil.sky(cache.getLightCoords(stone, region, west)));
        assertEquals(3, LightCoordsUtil.sky(cache.getLightCoords(stone, region, cursor)));
        assertEquals(2, region.skyReads);
    }

    private static int localCoordinate(final int step) {
        return step < 0 ? 0 : step > 0 ? 15 : 8;
    }

    private record TestFace(Direction face, BakedQuad quad) implements BlockStateModel, BlockStateModelPart {
        private TestFace(final Direction face) {
            this(face, new BakedQuad(
                new Vector3f(), new Vector3f(1, 0, 0), new Vector3f(1, 1, 0), new Vector3f(0, 1, 0),
                0, 0, 0, 0, face, new BakedQuad.MaterialInfo(null, ChunkSectionLayer.SOLID, null, -1, false, 0)
            ));
        }

        @Override
        public void collectParts(final RandomSource random, final List<BlockStateModelPart> output) {
            output.add(this);
        }

        @Override
        public List<BakedQuad> getQuads(final Direction direction) {
            return direction == this.face ? List.of(this.quad) : List.of();
        }

        @Override
        public boolean useAmbientOcclusion() {
            return false;
        }

        @Override
        public Material.Baked particleMaterial() {
            throw new UnsupportedOperationException();
        }

        @Override
        public int materialFlags() {
            return 0;
        }
    }
}
