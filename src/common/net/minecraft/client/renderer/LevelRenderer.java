package net.minecraft.client.renderer;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.IndexType;
import com.mojang.blaze3d.buffers.GpuBuffer;
import com.mojang.blaze3d.buffers.GpuBufferSlice;
import com.mojang.blaze3d.framegraph.FrameGraphBuilder;
import com.mojang.blaze3d.framegraph.FramePass;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.resource.GraphicsResourceAllocator;
import com.mojang.blaze3d.resource.RenderTargetDescriptor;
import com.mojang.blaze3d.resource.ResourceHandle;
import com.mojang.blaze3d.systems.RenderPass;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.AddressMode;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuSampler;
import com.mojang.blaze3d.textures.GpuTextureView;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexFormat;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongCollection;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import it.unimi.dsi.fastutil.objects.ObjectListIterator;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import net.minecraft.SharedConstants;
import net.minecraft.client.Camera;
import net.minecraft.client.CloudStatus;
import net.minecraft.client.gui.screens.worldselection.WorldMainSettingScreen;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Options;
import net.minecraft.client.PrioritizeChunkUpdates;
import net.minecraft.client.TextureFilteringMethod;
import net.minecraft.client.color.block.BlockColors;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModel;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderDispatcher;
import net.minecraft.client.renderer.blockentity.state.BlockEntityRenderState;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.ChunkSectionLayerGroup;
import net.minecraft.client.renderer.chunk.ChunkSectionsToRender;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionCompiler;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.client.renderer.chunk.TranslucencyPointOfView;
import net.minecraft.client.renderer.entity.EntityRenderDispatcher;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.gizmos.DrawableGizmoPrimitives;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.state.OptionsRenderState;
import net.minecraft.client.renderer.state.level.BlockBreakingRenderState;
import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.client.renderer.state.level.LevelRenderState;
import net.minecraft.client.renderer.state.level.SectionUpdateRenderState;
import net.minecraft.client.renderer.state.level.SkyRenderState;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.sprite.AtlasManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.SimpleGizmoCollector;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.util.Util;
import net.minecraft.util.profiling.Profiler;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.material.FogType;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;
import org.joml.Matrix4f;
import org.joml.Matrix4fStack;
import org.joml.Matrix4fc;
import org.joml.Vector4f;
import org.joml.Vector4fc;
import org.jspecify.annotations.Nullable;

@OnlyIn(Dist.CLIENT)
public class LevelRenderer implements AutoCloseable {
    private static final Identifier TRANSPARENCY_POST_CHAIN_ID = Identifier.withDefaultNamespace("transparency");
    private static final Identifier ENTITY_OUTLINE_POST_CHAIN_ID = Identifier.withDefaultNamespace("entity_outline");
    private static final int MINIMUM_TRANSPARENT_SORT_COUNT = 15;
    /**
     * 🔧 MCRe 渲染窗口竖直半高（section）下限。
     * <p>原版 ViewArea 的 Y 范围 = **整个世界高度**（短世界才做得到）；超高世界只能取窗口。
     * 固定 34 段（±272 格）会导致「离相机 272 格以上的方块不渲染」——所以下限取 32 段（±512 格），
     * 并与水平渲染距离取大者（渲染距离 32 时 → ±32 段，竖直可视范围与水平对齐）。
     */
    public static final int VIEW_WINDOW_MIN_HALF = 32;

    /**
     * 🔧 MCRe：渲染窗口竖直半高（单位：section）。
     * <p>{@code ViewArea} 与 {@code SectionUpdateTracker} **必须**用同一个值——
     * 否则脏标记表覆盖不到渲染窗口内的 section，那些 section 永不编译 = 不渲染 ✗（Y=480 方块消失的根因）。
     */
    public static int viewWindowHalfY(final int renderDistance) {
        return Math.max(VIEW_WINDOW_MIN_HALF, renderDistance);
    }
    private static final float CHUNK_VISIBILITY_THRESHOLD = 0.3F;
    private static final Vector4fc SCREEN_SIZE_TARGET_CLEAR_COLOR = new Vector4f(0.0F);
    private static final Vector4fc ENTITY_OUTLINE_CLEAR_COLOR = new Vector4f(0.0F);
    private final GameRenderer gameRenderer;
    private final EntityRenderDispatcher entityRenderDispatcher;
    private final BlockEntityRenderDispatcher blockEntityRenderDispatcher;
    private final RenderBuffers renderBuffers;
    private final FeatureRenderDispatcher featureRenderDispatcher;
    private final SubmitNodeStorage submitNodeStorage = new SubmitNodeStorage();
    private final ModelManager modelManager;
    private final TextureManager textureManager;
    private final AtlasManager atlasManager;
    private final ShaderManager shaderManager;
    private final LevelRenderState levelRenderState;
    private final OptionsRenderState optionsRenderState;
    private @Nullable SkyRenderer skyRenderer;
    private final CloudRenderer cloudRenderer = new CloudRenderer();
    private final WorldBorderRenderer worldBorderRenderer = new WorldBorderRenderer();
    private final WeatherEffectRenderer weatherEffectRenderer = new WeatherEffectRenderer();
    private final SectionOcclusionGraph sectionOcclusionGraph = new SectionOcclusionGraph();
    private final ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleSections = new ObjectArrayList<>(10000);
    private final ObjectArrayList<SectionRenderDispatcher.RenderSection> nearbyVisibleSections = new ObjectArrayList<>(50);
    // MCRe：遮挡剔除——实体/方块实体可见性 O(1) 查询集合（与 visibleSections 同步）
    private final java.util.Set<SectionRenderDispatcher.RenderSection> visibleSectionSet = new java.util.HashSet<>();
    private @Nullable ViewArea viewArea;
    private final RenderTarget entityOutlineTarget;
    private final LevelTargetBundle targets = new LevelTargetBundle();
    private @Nullable SectionRenderDispatcher sectionRenderDispatcher;
    private @Nullable BlockPos lastTranslucentSortBlockPos;
    private int translucencyResortIterationIndex;
    private @Nullable GpuSampler chunkLayerSampler;
    private final SimpleGizmoCollector renderThreadGizmos = new SimpleGizmoCollector();
    private LevelRenderer.FinalizedGizmos finalizedGizmos = new LevelRenderer.FinalizedGizmos(new DrawableGizmoPrimitives(), new DrawableGizmoPrimitives());

    public LevelRenderer(
        final EntityRenderDispatcher entityRenderDispatcher,
        final BlockEntityRenderDispatcher blockEntityRenderDispatcher,
        final ModelManager modelManager,
        final TextureManager textureManager,
        final AtlasManager atlasManager,
        final ShaderManager shaderManager,
        final GameRenderer gameRenderer,
        final int width,
        final int height
    ) {
        this.gameRenderer = gameRenderer;
        this.entityRenderDispatcher = entityRenderDispatcher;
        this.blockEntityRenderDispatcher = blockEntityRenderDispatcher;
        this.renderBuffers = gameRenderer.renderBuffers();
        this.featureRenderDispatcher = gameRenderer.featureRenderDispatcher();
        this.modelManager = modelManager;
        this.textureManager = textureManager;
        this.atlasManager = atlasManager;
        this.shaderManager = shaderManager;
        this.levelRenderState = gameRenderer.gameRenderState().levelRenderState;
        this.optionsRenderState = gameRenderer.gameRenderState().optionsRenderState;
        this.entityOutlineTarget = new TextureTarget("Entity Outline", width, height, true, GpuFormat.RGBA8_UNORM);
    }

    public void render(
        final GraphicsResourceAllocator resourceAllocator,
        final DeltaTracker deltaTracker,
        final boolean renderOutline,
        final CameraRenderState cameraState,
        final Matrix4fc modelViewMatrix,
        final GpuBufferSlice terrainFog,
        final Vector4f fogColor,
        final boolean shouldRenderSky
    ) {
        float deltaPartialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
        final ProfilerFiller profiler = Profiler.get();
        profiler.push("repositionCamera");
        this.repositionCamera(cameraState);
        Matrix4fStack modelViewStack = RenderSystem.getModelViewStack();
        modelViewStack.pushMatrix();
        modelViewStack.mul(modelViewMatrix);
        profiler.popPush("submitFeatures");
        this.submitFeatures(this.levelRenderState, this.submitNodeStorage, renderOutline);
        profiler.popPush("prepareFeatures");
        FeatureRenderDispatcher.PreparedFrame featureFrame = this.featureRenderDispatcher.prepareFrame(this.submitNodeStorage);
        profiler.popPush("setupFrameGraph");
        FrameGraphBuilder frame = new FrameGraphBuilder();
        this.targets.main = frame.importExternal("main", this.gameRenderer.mainRenderTarget());
        int screenWidth = this.gameRenderer.mainRenderTarget().width;
        int screenHeight = this.gameRenderer.mainRenderTarget().height;
        RenderTargetDescriptor screenSizeTargetDescriptor = new RenderTargetDescriptor(
            screenWidth, screenHeight, true, SCREEN_SIZE_TARGET_CLEAR_COLOR, GpuFormat.RGBA8_UNORM
        );
        PostChain transparencyChain = this.getTransparencyChain();
        if (transparencyChain != null) {
            this.targets.translucent = frame.createInternal("translucent", screenSizeTargetDescriptor);
            this.targets.itemEntity = frame.createInternal("item_entity", screenSizeTargetDescriptor);
            this.targets.particles = frame.createInternal("particles", screenSizeTargetDescriptor);
            this.targets.weather = frame.createInternal("weather", screenSizeTargetDescriptor);
            this.targets.clouds = frame.createInternal("clouds", screenSizeTargetDescriptor);
        }

        this.targets.entityOutline = frame.importExternal("entity_outline", this.entityOutlineTarget);
        FramePass clearPass = frame.addPass("clear");
        this.targets.main = clearPass.readsAndWrites(this.targets.main);
        clearPass.executes(
            () -> {
                RenderTarget mainRenderTarget = this.gameRenderer.mainRenderTarget();
                RenderSystem.getDevice()
                    .createCommandEncoder()
                    .clearColorAndDepthTextures(
                        mainRenderTarget.getColorTexture(), new Vector4f(fogColor.x, fogColor.y, fogColor.z, 0.0F), mainRenderTarget.getDepthTexture(), 0.0
                    );
            }
        );
        if (shouldRenderSky) {
            this.addSkyPass(frame, cameraState, terrainFog);
        }

        ChunkSectionsToRender chunkSectionsToRender = this.isChunkRenderingUsesMultiDraw
            ? this.prepareChunkRendersIndirect(this.levelRenderState.cameraRenderState.viewRotationMatrix)
            : this.prepareChunkRenders(this.levelRenderState.cameraRenderState.viewRotationMatrix);
        this.addMainPass(frame, featureFrame, terrainFog, this.levelRenderState, profiler, chunkSectionsToRender);
        PostChain entityOutlineChain = this.shaderManager.getPostChain(ENTITY_OUTLINE_POST_CHAIN_ID, LevelTargetBundle.OUTLINE_TARGETS);
        if (featureFrame.hasAnyOutline() && entityOutlineChain != null) {
            entityOutlineChain.addToFrame(frame, screenWidth, screenHeight, this.targets);
        }

        CloudStatus cloudStatus = this.optionsRenderState.cloudStatus;
        if (cloudStatus != CloudStatus.OFF && ARGB.alpha(this.levelRenderState.cloudColor) > 0) {
            this.addCloudsPass(
                frame,
                cloudStatus,
                this.levelRenderState.cameraRenderState.pos,
                this.levelRenderState.gameTime,
                deltaPartialTick,
                this.levelRenderState.cloudColor,
                this.levelRenderState.cloudHeight,
                this.optionsRenderState.cloudRange
            );
        }

        this.addWeatherPass(frame, terrainFog);
        if (transparencyChain != null) {
            transparencyChain.addToFrame(frame, screenWidth, screenHeight, this.targets);
        }

        this.addAlwaysOnTopPass(frame, featureFrame, terrainFog);
        profiler.popPush("executeFrameGraph");
        frame.execute(resourceAllocator, new FrameGraphBuilder.Inspector() {
            @Override
            public void beforeExecutePass(final String name) {
                profiler.push(name);
            }

            @Override
            public void afterExecutePass(final String name) {
                profiler.pop();
            }
        });
        profiler.pop();
        this.targets.clear();
        modelViewStack.popMatrix();
        featureFrame.close();
        profiler.push("compileSections");
        this.compileSections(cameraState);
        profiler.pop();
        if (this.sectionRenderDispatcher != null) {
            this.sectionRenderDispatcher.lock();
            profiler.push("uploadTerrainBuffers");

            try {
                this.sectionRenderDispatcher.uploadTerrainBuffersToGpu();
            } finally {
                this.sectionRenderDispatcher.unlock();
            }

            profiler.pop();
        }

        profiler.push("updateSectionOcclusion");
        this.sectionOcclusionGraph.update(cameraState, this.optionsRenderState.fov, this.levelRenderState.chunkLoadingRenderState);
        profiler.pop();
        Runnable playerCompiledSectionCallback = this.levelRenderState.playerCompiledSectionCallback;
        if (playerCompiledSectionCallback != null && this.isSectionCompiledAndVisible(this.levelRenderState.cameraRenderState.blockPos)) {
            playerCompiledSectionCallback.run();
        }
    }

    private void submitFeatures(final LevelRenderState levelRenderState, final SubmitNodeCollector submitNodeCollector, final boolean renderOutline) {
        PoseStack poseStack = new PoseStack();
        this.submitEntities(poseStack, levelRenderState, submitNodeCollector);
        levelRenderState.entityRenderStates.clear();
        this.submitBlockEntities(poseStack, levelRenderState, submitNodeCollector);
        levelRenderState.blockEntityRenderStates.clear();
        this.submitBlockDestroyAnimation(poseStack, submitNodeCollector, levelRenderState);
        levelRenderState.blockBreakingRenderStates.clear();
        levelRenderState.particlesRenderState.submit(submitNodeCollector, levelRenderState.cameraRenderState);
        if (renderOutline) {
            this.submitBlockOutline(poseStack, this.submitNodeStorage, levelRenderState);
        }

        this.finalizeGizmoCollection();
        this.finalizedGizmos.standardPrimitives().submit(submitNodeCollector, levelRenderState.cameraRenderState, false);
        this.finalizedGizmos.alwaysOnTopPrimitives().submit(submitNodeCollector, levelRenderState.cameraRenderState, true);
        if (!levelRenderState.shouldShowEntityOutlines) {
            for (SubmitNodeCollection collection : this.submitNodeStorage.getSubmitsPerOrder().values()) {
                collection.outline.clear();
            }
        }

        this.checkPoseStack(poseStack);
    }

    private void repositionCamera(final CameraRenderState camera) {
        Vec3 cameraPos = camera.pos;
        SectionPos cameraSectionPos = SectionPos.of(cameraPos);
        if (this.viewArea.repositionCamera(cameraSectionPos)) {
            this.worldBorderRenderer.invalidate();
        }

        this.sectionRenderDispatcher.setCameraPosition(cameraPos);
    }

    private void addSkyPass(final FrameGraphBuilder frame, final CameraRenderState cameraState, final GpuBufferSlice skyFog) {
        FogType fogType = cameraState.fogType;
        if (fogType != FogType.POWDER_SNOW && fogType != FogType.LAVA && !cameraState.entityRenderState.doesMobEffectBlockSky) {
            if (this.levelRenderState.shouldResetSkyRenderer || this.skyRenderer == null) {
                if (this.skyRenderer != null) {
                    this.skyRenderer.close();
                }

                this.skyRenderer = new SkyRenderer(this.textureManager, this.atlasManager, this.gameRenderer.mainRenderTarget());
            }

            SkyRenderState state = this.levelRenderState.skyRenderState;
            if (state.skybox != DimensionType.Skybox.NONE) {
                FramePass pass = frame.addPass("sky");
                this.targets.main = pass.readsAndWrites(this.targets.main);
                pass.executes(
                    () -> {
                        RenderSystem.setShaderFog(skyFog);
                        if (state.skybox == DimensionType.Skybox.END) {
                            this.skyRenderer.renderEndSky();
                            if (state.endFlashIntensity > 1.0E-5F) {
                                PoseStack poseStack = new PoseStack();
                                this.skyRenderer.renderEndFlash(poseStack, state.endFlashIntensity, state.endFlashXAngle, state.endFlashYAngle);
                            }
                        } else {
                            PoseStack poseStack = new PoseStack();
                            this.skyRenderer.renderSkyDisc(state.skyColor);
                            this.skyRenderer.renderSunriseAndSunset(poseStack, state.sunAngle, state.sunriseAndSunsetColor);
                            this.skyRenderer
                                .renderSunMoonAndStars(
                                    poseStack, state.sunAngle, state.moonAngle, state.starAngle, state.moonPhase, state.rainBrightness, state.starBrightness
                                );
                            if (state.shouldRenderDarkDisc) {
                                this.skyRenderer.renderDarkDisc();
                            }
                        }
                    }
                );
            }
        }
    }

    private void addMainPass(
        final FrameGraphBuilder frame,
        final FeatureRenderDispatcher.PreparedFrame featureFrame,
        final GpuBufferSlice terrainFog,
        final LevelRenderState levelRenderState,
        final ProfilerFiller profiler,
        final ChunkSectionsToRender chunkSectionsToRender
    ) {
        FramePass pass = frame.addPass("main");
        this.targets.main = pass.readsAndWrites(this.targets.main);
        if (this.targets.translucent != null) {
            this.targets.translucent = pass.readsAndWrites(this.targets.translucent);
        }

        if (this.targets.itemEntity != null) {
            this.targets.itemEntity = pass.readsAndWrites(this.targets.itemEntity);
        }

        if (this.targets.weather != null) {
            this.targets.weather = pass.readsAndWrites(this.targets.weather);
        }

        if (this.targets.particles != null) {
            this.targets.particles = pass.readsAndWrites(this.targets.particles);
        }

        if (featureFrame.hasAnyOutline() && this.targets.entityOutline != null) {
            this.targets.entityOutline = pass.readsAndWrites(this.targets.entityOutline);
        }

        ResourceHandle<RenderTarget> mainTarget = this.targets.main;
        ResourceHandle<RenderTarget> translucentTarget = this.targets.translucent;
        ResourceHandle<RenderTarget> itemEntityTarget = this.targets.itemEntity;
        ResourceHandle<RenderTarget> entityOutlineTarget = this.targets.entityOutline;
        ResourceHandle<RenderTarget> particleTarget = this.targets.particles;
        pass.executes(
            () -> {
                RenderSystem.setShaderFog(terrainFog);
                if (levelRenderState.shouldResetChunkLayerSampler || this.chunkLayerSampler == null) {
                    if (this.chunkLayerSampler != null) {
                        this.chunkLayerSampler.close();
                    }

                    int maxAnisotropy = this.optionsRenderState.textureFiltering == TextureFilteringMethod.ANISOTROPIC
                        ? this.optionsRenderState.maxAnisotropyValue
                        : 1;
                    this.chunkLayerSampler = RenderSystem.getDevice()
                        .createSampler(
                            AddressMode.CLAMP_TO_EDGE, AddressMode.CLAMP_TO_EDGE, FilterMode.LINEAR, FilterMode.LINEAR, maxAnisotropy, OptionalDouble.empty()
                        );
                }

                profiler.push("solidTerrain");
                chunkSectionsToRender.renderGroup(ChunkSectionLayerGroup.OPAQUE, this.chunkLayerSampler);
                this.gameRenderer.lighting().setupFor(Lighting.Entry.LEVEL);
                if (levelRenderState.shouldShowEntityOutlines && entityOutlineTarget != null) {
                    RenderTarget outlineTarget = entityOutlineTarget.get();
                    RenderSystem.getDevice()
                        .createCommandEncoder()
                        .clearColorAndDepthTextures(outlineTarget.getColorTexture(), ENTITY_OUTLINE_CLEAR_COLOR, outlineTarget.getDepthTexture(), 0.0);
                }

                profiler.popPush("renderSolidFeatures");
                featureFrame.executeSolid();
                profiler.pop();
                if (translucentTarget != null) {
                    translucentTarget.get().copyDepthFrom(mainTarget.get());
                }

                if (itemEntityTarget != null) {
                    itemEntityTarget.get().copyDepthFrom(mainTarget.get());
                }

                if (particleTarget != null) {
                    particleTarget.get().copyDepthFrom(mainTarget.get());
                }

                profiler.push("renderTranslucentFeatures");
                featureFrame.executeTranslucent();
                profiler.pop();
                featureFrame.executeOutline();
                profiler.push("translucentTerrain");
                chunkSectionsToRender.renderGroup(ChunkSectionLayerGroup.TRANSLUCENT, this.chunkLayerSampler);
                profiler.pop();
                featureFrame.executeTranslucentAfterTerrain();
            }
        );
    }

    private void addCloudsPass(
        final FrameGraphBuilder frame,
        final CloudStatus cloudStatus,
        final Vec3 cameraPosition,
        final long gameTime,
        final float partialTicks,
        final int cloudColor,
        final float cloudHeight,
        final int cloudRange
    ) {
        FramePass pass = frame.addPass("clouds");
        if (this.targets.clouds != null) {
            this.targets.clouds = pass.readsAndWrites(this.targets.clouds);
        } else {
            this.targets.main = pass.readsAndWrites(this.targets.main);
        }

        pass.executes(() -> this.cloudRenderer.render(cloudColor, cloudStatus, cloudHeight, cloudRange, cameraPosition, gameTime, partialTicks));
    }

    private void addWeatherPass(final FrameGraphBuilder frame, final GpuBufferSlice fog) {
        int renderDistance = this.optionsRenderState.renderDistance * 16;
        FramePass pass = frame.addPass("weather");
        if (this.targets.weather != null) {
            this.targets.weather = pass.readsAndWrites(this.targets.weather);
        } else {
            this.targets.main = pass.readsAndWrites(this.targets.main);
        }

        pass.executes(
            () -> {
                RenderSystem.setShaderFog(fog);
                CameraRenderState cameraState = this.levelRenderState.cameraRenderState;
                this.weatherEffectRenderer.render(cameraState.pos, this.levelRenderState.weatherRenderState);
                this.worldBorderRenderer
                    .render(this.levelRenderState.worldBorderRenderState, cameraState.pos, renderDistance, this.levelRenderState.cameraRenderState.depthFar);
            }
        );
    }

    private void addAlwaysOnTopPass(final FrameGraphBuilder frame, final FeatureRenderDispatcher.PreparedFrame featureFrame, final GpuBufferSlice fog) {
        if (featureFrame.hasAnyAlwaysOnTop()) {
            FramePass pass = frame.addPass("always_on_top");
            this.targets.main = pass.readsAndWrites(this.targets.main);
            if (this.targets.itemEntity != null) {
                this.targets.itemEntity = pass.readsAndWrites(this.targets.itemEntity);
            }

            ResourceHandle<RenderTarget> mainTarget = this.targets.main;
            pass.executes(() -> {
                RenderSystem.setShaderFog(fog);
                PoseStack poseStack = new PoseStack();
                RenderTarget mainRenderTarget = mainTarget.get();
                RenderSystem.outputColorTextureOverride = mainRenderTarget.getColorTextureView();
                RenderSystem.outputDepthTextureOverride = mainRenderTarget.getDepthTextureView();
                RenderSystem.getDevice().createCommandEncoder().clearDepthTexture(mainRenderTarget.getDepthTexture(), 0.0);
                featureFrame.executeAlwaysOnTop();
                RenderSystem.outputColorTextureOverride = null;
                RenderSystem.outputDepthTextureOverride = null;
                this.checkPoseStack(poseStack);
            });
        }
    }

    // MCRe：26.3 MultiDrawIndirect 移植——MultiDraw 可用性（Vulkan 支持 drawIndexedIndirect + nonZeroFirstInstance）
    private boolean isChunkRenderingUsesMultiDraw;

    // 🔧 MCRe 2b'（GPU 面板实测：回头看时 CPU Extract/Render 段 3~35ms，主因 = extractSectionDrawGroups 每帧全量重组+海量分配+锁拉锯）：
    // 快照列表（锁内最小收集）+ 对象池（IndexedDraw/ChunkSectionInfo 每帧几千个实例 → 零分配复用）+ drawGroupCache 复用
    private final List<SectionRenderDispatcher.RenderSection> snapSections = new ArrayList<>();
    private final List<SectionRenderDispatcher.RenderSectionBufferSlice> snapSlices = new ArrayList<>();
    private final List<ChunkSectionLayer> snapLayers = new ArrayList<>();
    private final List<SectionMesh.SectionDraw> snapDraws = new ArrayList<>();
    private final Int2ObjectOpenHashMap<LevelRenderer.ChunkDrawGroup> drawGroupCache = new Int2ObjectOpenHashMap<>();
    private final ArrayList<DynamicUniforms.IndexedDraw> indexedDrawPool = new ArrayList<>();
    private int indexedDrawPoolCursor;
    private final ArrayList<DynamicUniforms.ChunkSectionInfo> sectionInfoPool = new ArrayList<>();
    private int sectionInfoPoolCursor;

    /** 🔧 MCRe：MultiDrawIndirect 是否启用（26.4 调试面板 Performance Impactors 用） */
    public boolean multiDrawIndirectEnabled() {
        return this.isChunkRenderingUsesMultiDraw;
    }

    /** MCRe：26.3 MultiDrawIndirect 移植——按 vertex/index buffer 分组构建 ChunkDrawGroup */
    private int extractSectionDrawGroups(
        final List<DynamicUniforms.ChunkSectionInfo> sectionInfos,
        final EnumMap<ChunkSectionLayer, List<LevelRenderer.ChunkDrawGroup>> drawGroups
    ) {
        int largestIndexCount = 0;
        // 🔧 MCRe 2b'：每帧入口重置池游标 + 组缓存（prepareChunkRenders/Indirect 两路互斥，此处为唯一收口）
        this.drawGroupCache.clear();
        this.indexedDrawPoolCursor = 0;
        this.sectionInfoPoolCursor = 0;
        if (this.sectionRenderDispatcher != null) {
            // 🔧 MCRe 2b'：锁内只做 O(1) 快照读取（mesh/slice/draw 引用），分组与对象构建全部挪锁外——
            // 回头看时 mesh 编译线程密集持锁，渲染线程长持锁会形成锁拉锯（实测卡顿主因之一）。
            // slice 的释放走 stagedAllocations 延迟机制，本帧快照安全。
            this.snapSections.clear();
            this.snapSlices.clear();
            this.snapLayers.clear();
            this.snapDraws.clear();
            this.sectionRenderDispatcher.lock();
            try {
                for (SectionRenderDispatcher.RenderSection section : this.visibleSections) {
                    SectionMesh sectionMesh = section.getSectionMesh();
                    for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
                        SectionMesh.SectionDraw draw = sectionMesh.getSectionDraw(layer);
                        SectionRenderDispatcher.RenderSectionBufferSlice slice = this.sectionRenderDispatcher.getRenderSectionSlice(sectionMesh, layer);
                        if (slice != null && draw != null && (!draw.hasCustomIndexBuffer() || slice.indexBuffer() != null)) {
                            this.snapSections.add(section);
                            this.snapSlices.add(slice);
                            this.snapLayers.add(layer);
                            this.snapDraws.add(draw);
                        }
                    }
                }
            } finally {
                this.sectionRenderDispatcher.unlock();
            }

            // 锁外：分组 + 池化对象构建（零 new，除组级对象）
            long now = Util.getMillis();
            // 🔧 MCRe 帧架构：camFloor 用帧锚点（long 精确）——投影相机的 lfloor 在 2^53+ 处随量化阶梯跳变
            //（条纹修复的 long 差与 CameraBlockPos 同源帧锚点 → mod 2^32 自洽 + 无阶梯）
            long camFloorX = this.levelRenderState.cameraRenderState.frameAnchorX;
            long camFloorY = this.levelRenderState.cameraRenderState.frameAnchorY;
            long camFloorZ = this.levelRenderState.cameraRenderState.frameAnchorZ;
            SectionRenderDispatcher.RenderSection prevSection = null;
            int sectionInfoDataIndex = -1;

            for (int i = 0; i < this.snapSections.size(); i++) {
                SectionRenderDispatcher.RenderSection section = this.snapSections.get(i);
                if (section != prevSection) {
                    prevSection = section;
                    // 🔧 MCRe：区块条纹之地修复开关——2^57 处 getRenderOrigin() 的 long→double 转换
                    // ULP=32 > 16 格 → 相邻区块渲染位置折叠（隔一个渲染一个 = 条纹）
                    // → 开关开启时走 long 精确差（long − long 精确 → int 渲染距离内安全，不折叠）
                    if (fixChunkStripeLands()) {
                        sectionInfoDataIndex = sectionInfos.size();
                        sectionInfos.add(
                            this.nextSectionInfo().set(
                                (int)(section.renderOriginXLong() - camFloorX),
                                (int)(section.renderOriginYLong() - camFloorY),
                                (int)(section.renderOriginZLong() - camFloorZ),
                                section.getVisibility(now)
                            )
                        );
                    } else {
                        Vec3 renderOffset = section.getRenderOrigin();
                        sectionInfoDataIndex = sectionInfos.size();
                        sectionInfos.add(
                            this.nextSectionInfo().set(
                                (int)(renderOffset.x - camFloorX),
                                (int)(renderOffset.y - camFloorY),
                                (int)(renderOffset.z - camFloorZ),
                                section.getVisibility(now)
                            )
                        );
                    }
                }

                SectionMesh.SectionDraw draw = this.snapDraws.get(i);
                SectionRenderDispatcher.RenderSectionBufferSlice slice = this.snapSlices.get(i);
                ChunkSectionLayer layer = this.snapLayers.get(i);

                int combinedHash = 173;
                VertexFormat vertexFormat = layer.pipeline().getVertexFormatBinding(0);
                GpuBuffer vertexBuffer = slice.vertexBuffer();
                combinedHash = 31 * combinedHash + vertexBuffer.hashCode();
                int firstIndex = 0;
                GpuBuffer indexBuffer;
                IndexType indexType;
                if (!draw.hasCustomIndexBuffer()) {
                    if (draw.indexCount() > largestIndexCount) {
                        largestIndexCount = draw.indexCount();
                    }

                    indexBuffer = null;
                    indexType = null;
                } else {
                    indexBuffer = slice.indexBuffer();
                    indexType = draw.indexType();
                    combinedHash = 31 * combinedHash + indexBuffer.hashCode();
                    combinedHash = 31 * combinedHash + indexType.hashCode();
                    firstIndex = (int)(slice.indexBufferOffset() / indexType.bytes);
                }

                int baseVertex = (int)(slice.vertexBufferOffset() / vertexFormat.getVertexSize());
                LevelRenderer.ChunkDrawGroup drawGroup = this.drawGroupCache.get(combinedHash);
                if (drawGroup == null) {
                    drawGroup = new LevelRenderer.ChunkDrawGroup(
                        vertexBuffer.slice(), indexBuffer != null ? indexBuffer.slice() : null, indexType, new ArrayList<>()
                    );
                    this.drawGroupCache.put(combinedHash, drawGroup);
                    drawGroups.get(layer).add(drawGroup);
                }

                drawGroup.draws().add(
                    this.nextIndexedDraw().set(draw.indexCount(), 1, firstIndex, baseVertex, sectionInfoDataIndex)
                );
            }
        }

        return largestIndexCount;
    }

    /** 🔧 MCRe 2b'：IndexedDraw 对象池（每帧游标复用，跨帧保留容量） */
    private DynamicUniforms.IndexedDraw nextIndexedDraw() {
        if (this.indexedDrawPoolCursor < this.indexedDrawPool.size()) {
            return this.indexedDrawPool.get(this.indexedDrawPoolCursor++);
        }

        DynamicUniforms.IndexedDraw draw = new DynamicUniforms.IndexedDraw();
        this.indexedDrawPool.add(draw);
        this.indexedDrawPoolCursor++;
        return draw;
    }

    // 🔧 MCRe：区块条纹之地修复开关判定（照 Climate.fixClimateFloatPrecision 风格）
    private static boolean fixChunkStripeLands() {
        WorldMainSettingScreen.FarLandsConfigData config = WorldMainSettingScreen.FarLandsConfigData.activeConfig;
        return config != null && config.fixChunkStripeLands;
    }

    /** 🔧 MCRe 2b'：ChunkSectionInfo 对象池（同上） */
    private DynamicUniforms.ChunkSectionInfo nextSectionInfo() {
        if (this.sectionInfoPoolCursor < this.sectionInfoPool.size()) {
            return this.sectionInfoPool.get(this.sectionInfoPoolCursor++);
        }

        DynamicUniforms.ChunkSectionInfo info = new DynamicUniforms.ChunkSectionInfo();
        this.sectionInfoPool.add(info);
        this.sectionInfoPoolCursor++;
        return info;
    }

    public ChunkSectionsToRender prepareChunkRenders(final Matrix4fc modelViewMatrix) {
        EnumMap<ChunkSectionLayer, List<LevelRenderer.ChunkDrawGroup>> drawGroups = new EnumMap<>(ChunkSectionLayer.class);

        for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
            drawGroups.put(layer, new ArrayList<>());
        }

        List<DynamicUniforms.ChunkSectionInfo> sectionInfos = new ArrayList<>();
        GpuTextureView blockAtlas = this.textureManager.getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
        int textureAtlasWidth = blockAtlas.getWidth(0);
        int textureAtlasHeight = blockAtlas.getHeight(0);
        int largestIndexCount = this.extractSectionDrawGroups(sectionInfos, drawGroups);
        Map<ChunkSectionLayer, List<RenderPass.Draw<GpuBufferSlice[]>>> flattenDraws = Util.makeEnumMap(
            ChunkSectionLayer.class, layer -> new ArrayList<>()
        );

        for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
            for (LevelRenderer.ChunkDrawGroup drawGroup : drawGroups.get(layer)) {
                List<RenderPass.Draw<GpuBufferSlice[]>> dest = flattenDraws.get(layer);

                for (DynamicUniforms.IndexedDraw draw : drawGroup.draws()) {
                    int sectionInfoDataIndex = draw.baseInstance();
                    dest.add(
                        new RenderPass.Draw<>(
                            0,
                            drawGroup.vertexBuffer().buffer(),
                            drawGroup.indexBuffer() == null ? null : drawGroup.indexBuffer().buffer(),
                            drawGroup.indexType(),
                            draw.firstIndex(),
                            draw.indexCount(),
                            draw.baseVertex(),
                            (sectionUbos, uploader) -> uploader.upload("ChunkSection", sectionUbos[sectionInfoDataIndex])
                        )
                    );
                }
            }
        }

        GpuBufferSlice terrainTransformUBO = RenderSystem.getDynamicUniforms().writeTerrainTransform(modelViewMatrix, textureAtlasWidth, textureAtlasHeight);
        GpuBufferSlice[] chunkSectionInfos = RenderSystem.getDynamicUniforms()
            .writeChunkSections(sectionInfos.toArray(new DynamicUniforms.ChunkSectionInfo[0]));
        return new ChunkSectionsToRender.DrawSeparate(blockAtlas, terrainTransformUBO, flattenDraws, largestIndexCount, chunkSectionInfos);
    }

    /** MCRe：26.3 MultiDrawIndirect——批量 indirect 命令构建（DrawIndirect 路径） */
    public ChunkSectionsToRender prepareChunkRendersIndirect(final Matrix4fc modelViewMatrix) {
        EnumMap<ChunkSectionLayer, List<LevelRenderer.ChunkDrawGroup>> drawGroups = new EnumMap<>(ChunkSectionLayer.class);

        for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
            drawGroups.put(layer, new ArrayList<>());
        }

        List<DynamicUniforms.ChunkSectionInfo> sectionInfos = new ArrayList<>();
        GpuTextureView blockAtlas = this.textureManager.getTexture(TextureAtlas.LOCATION_BLOCKS).getTextureView();
        int textureAtlasWidth = blockAtlas.getWidth(0);
        int textureAtlasHeight = blockAtlas.getHeight(0);
        int largestIndexCount = this.extractSectionDrawGroups(sectionInfos, drawGroups);
        EnumMap<ChunkSectionLayer, List<ChunkSectionsToRender.GpuMultiDrawIndexedIndirect>> indirectDraws = new EnumMap<>(ChunkSectionLayer.class);

        for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
            indirectDraws.put(layer, new ArrayList<>());
        }

        List<List<DynamicUniforms.IndexedDraw>> batchedDraws = new ArrayList<>();

        for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
            for (LevelRenderer.ChunkDrawGroup chunkDrawGroup : drawGroups.get(layer)) {
                List<DynamicUniforms.IndexedDraw> draws = chunkDrawGroup.draws();
                // MCRe 修复：透明层 from-far-to-near（原版 DrawSeparate 的 draws.reversed() 语义）
                if (layer == ChunkSectionLayer.TRANSLUCENT) {
                    draws = draws.reversed();
                }
                batchedDraws.add(draws);
            }
        }

        GpuBufferSlice[] indirectBufferSlices = RenderSystem.getDynamicUniforms().writeChunkSectionCommands(batchedDraws);
        int index = 0;

        for (ChunkSectionLayer layer : ChunkSectionLayer.values()) {
            for (LevelRenderer.ChunkDrawGroup chunkDrawGroup : drawGroups.get(layer)) {
                List<DynamicUniforms.IndexedDraw> draws = chunkDrawGroup.draws();
                GpuBufferSlice indirectBuffer = indirectBufferSlices[index++];
                indirectDraws.get(layer).add(
                    new ChunkSectionsToRender.GpuMultiDrawIndexedIndirect(
                        chunkDrawGroup.vertexBuffer(), chunkDrawGroup.indexBuffer(), chunkDrawGroup.indexType(), indirectBuffer, draws.size()
                    )
                );
            }
        }

        GpuBufferSlice terrainTransformUBO = RenderSystem.getDynamicUniforms().writeTerrainTransform(modelViewMatrix, textureAtlasWidth, textureAtlasHeight);
        GpuBufferSlice chunkSectionInfos = RenderSystem.getDynamicUniforms().writeChunkSectionsInstanced(sectionInfos);
        return new ChunkSectionsToRender.DrawIndirect(blockAtlas, terrainTransformUBO, indirectDraws, largestIndexCount, chunkSectionInfos);
    }

    /** MCRe：MultiDraw 路径记录（按 vertex/index buffer 分组） */
    private record ChunkDrawGroup(
        GpuBufferSlice vertexBuffer,
        @Nullable GpuBufferSlice indexBuffer,
        @Nullable IndexType indexType,
        List<DynamicUniforms.IndexedDraw> draws
    ) {
    }

    private void compileSections(final CameraRenderState camera) {
        ProfilerFiller profiler = Profiler.get();
        profiler.push("populateSectionsToCompile");
        Vec3 cameraPosition = camera.pos;
        long fadeDuration = Mth.floor(this.optionsRenderState.chunkSectionFadeInTime * 1000.0);

        for (SectionUpdateRenderState state : this.levelRenderState.sectionUpdateRenderStates) {
            // far lands：节中心用 long 距离（section << 4 溢出防御）
            double dx = state.sectionNode().centerXLong() - cameraPosition.x;
            double dy = state.sectionNode().centerYLong() - cameraPosition.y;
            double dz = state.sectionNode().centerZLong() - cameraPosition.z;
            double distSqr = dx * dx + dy * dy + dz * dz;
            boolean isNearby = distSqr < 768.0;
            boolean rebuildSync = false;
            if (this.optionsRenderState.prioritizeChunkUpdates == PrioritizeChunkUpdates.NEARBY) {
                rebuildSync = isNearby || state.playerChanged();
            } else if (this.optionsRenderState.prioritizeChunkUpdates == PrioritizeChunkUpdates.PLAYER_AFFECTED) {
                rebuildSync = state.playerChanged();
            }

            SectionRenderDispatcher.RenderSection section = this.viewArea.getRenderSection(state.sectionNode());
            if (!isNearby && !section.wasPreviouslyEmpty()) {
                section.setFadeDuration(fadeDuration);
            } else {
                section.setFadeDuration(0L);
            }

            section.setWasPreviouslyEmpty(false);
            if (rebuildSync) {
                profiler.push("compileSectionSynchronously");
                section.compileSync(state.region());
                profiler.pop();
            } else {
                section.compileAsync(state.region());
            }
        }

        profiler.popPush("scheduleTranslucentResort");
        this.scheduleTranslucentSectionResort(camera.pos);
        profiler.pop();
    }

    private void checkPoseStack(final PoseStack poseStack) {
        if (!poseStack.isEmpty()) {
            throw new IllegalStateException("Pose stack not empty");
        }
    }

    private void submitEntities(final PoseStack poseStack, final LevelRenderState levelRenderState, final SubmitNodeCollector output) {
        CameraRenderState camera = levelRenderState.cameraRenderState;
        double camAnchorX = camera.frameAnchorX;
        double camAnchorY = camera.frameAnchorY;
        double camAnchorZ = camera.frameAnchorZ;
        double camLocalX = camera.frameLocalX;
        double camLocalY = camera.frameLocalY;
        double camLocalZ = camera.frameLocalZ;

        for (EntityRenderState state : levelRenderState.entityRenderStates) {
            // 🔧 MCRe 帧架构：帧相对 = 锚点差（精确整数）+ 局部差（小数域）→ 小量级精确。
            //    原 state.x - camX 是两个世界量级 double 相减，2^53 处被 ULP 吞 → 模型抖动。
            double relX = (state.frameAnchorX - camAnchorX) + (state.frameLocalX - camLocalX);
            double relY = (state.frameAnchorY - camAnchorY) + (state.frameLocalY - camLocalY);
            double relZ = (state.frameAnchorZ - camAnchorZ) + (state.frameLocalZ - camLocalZ);
            this.entityRenderDispatcher.submit(state, levelRenderState.cameraRenderState, relX, relY, relZ, poseStack, output);
        }
    }

    private void submitBlockEntities(final PoseStack poseStack, final LevelRenderState levelRenderState, final SubmitNodeCollector submitNodeCollector) {
        // 🔧 MCRe 帧架构：相机基准统一到帧（锚点 long 精确）——原投影 camX 在 2^53 处量化阶梯
        // → 方块实体渲染偏移（blockPos - camX 大数相减）随阶梯跳变
        final long camAnchorX = levelRenderState.cameraRenderState.frameAnchorX;
        final long camAnchorY = levelRenderState.cameraRenderState.frameAnchorY;
        final long camAnchorZ = levelRenderState.cameraRenderState.frameAnchorZ;
        final double camLocalX = levelRenderState.cameraRenderState.frameLocalX;
        final double camLocalY = levelRenderState.cameraRenderState.frameLocalY;
        final double camLocalZ = levelRenderState.cameraRenderState.frameLocalZ;

        for (BlockEntityRenderState renderState : levelRenderState.blockEntityRenderStates) {
            BlockPos blockPos = renderState.blockPos;
            poseStack.pushPose();
            // 🔧 MCRe 帧架构：long 精确差 - 帧局部（精确相对，替代大数相减的量化阶梯）
            poseStack.translate(
                (blockPos.getXAsLong() - camAnchorX) - camLocalX,
                (blockPos.getY() - camAnchorY) - camLocalY,
                (blockPos.getZAsLong() - camAnchorZ) - camLocalZ
            );
            this.blockEntityRenderDispatcher.submit(renderState, poseStack, submitNodeCollector, levelRenderState.cameraRenderState);
            poseStack.popPose();
        }
    }

    private void submitBlockDestroyAnimation(final PoseStack poseStack, final SubmitNodeCollector submitNodeCollector, final LevelRenderState levelRenderState) {
        if (!levelRenderState.blockBreakingRenderStates.isEmpty()) {
            Vec3 cameraPos = levelRenderState.cameraRenderState.pos;
            double camX = cameraPos.x();
            double camY = cameraPos.y();
            double camZ = cameraPos.z();
            List<BlockStateModelPart> parts = new ArrayList<>();
            RandomSource random = RandomSource.createThreadLocalInstance();

            for (BlockBreakingRenderState state : levelRenderState.blockBreakingRenderStates) {
                if (state.blockState().getRenderShape() == RenderShape.MODEL) {
                    BlockPos pos = state.blockPos();
                    poseStack.pushPose();
                    poseStack.translate(pos.getX() - camX, pos.getY() - camY, pos.getZ() - camZ);
                    poseStack.translate(state.blockState().getOffset(pos));
                    BlockStateModel model = this.modelManager.getBlockStateModelSet().get(state.blockState());
                    random.setSeed(state.blockState().getSeed(pos));
                    model.collectParts(random, parts);
                    submitNodeCollector.submitBreakingBlockModel(poseStack, List.copyOf(parts), state.progress());
                    parts.clear();
                    poseStack.popPose();
                }
            }
        }
    }

    private void submitBlockOutline(final PoseStack poseStack, final SubmitNodeCollector submitNodeCollector, final LevelRenderState levelRenderState) {
        BlockOutlineRenderState state = levelRenderState.blockOutlineRenderState;
        if (state != null) {
            Vec3 cameraPos = levelRenderState.cameraRenderState.pos;
            BlockPos pos = state.pos();
            poseStack.pushPose();
            // getX() 和 getZ() 会把越界坐标钳到 int 边界，选框平移必须先用完整坐标减去相机坐标。
            poseStack.translate(pos.getXAsDouble() - cameraPos.x, pos.getY() - cameraPos.y, pos.getZAsDouble() - cameraPos.z);
            if (state.highContrast()) {
                this.submitHitOutline(poseStack, submitNodeCollector, RenderTypes.secondaryBlockOutline(), state, -16777216, 7.0F, state.isTranslucent());
            }

            int outlineColor = state.highContrast() ? -11010079 : ARGB.black(102);
            this.submitHitOutline(
                poseStack,
                submitNodeCollector,
                RenderTypes.lines(),
                state,
                outlineColor,
                this.gameRenderer.gameRenderState().windowRenderState.appropriateLineWidth,
                state.isTranslucent()
            );
            poseStack.popPose();
        }
    }

    private void submitHitOutline(
        final PoseStack poseStack,
        final SubmitNodeCollector submitNodeCollector,
        final RenderType renderType,
        final BlockOutlineRenderState state,
        final int color,
        final float width,
        final boolean afterTerrain
    ) {
        if (SharedConstants.DEBUG_SHAPES) {
            submitNodeCollector.submitShapeOutline(poseStack, state.shape(), renderType, -1, width, afterTerrain);
            if (state.collisionShape() != null) {
                submitNodeCollector.submitShapeOutline(
                    poseStack, state.collisionShape(), renderType, ARGB.colorFromFloat(0.4F, 0.0F, 0.0F, 0.0F), width, afterTerrain
                );
            }

            if (state.occlusionShape() != null) {
                submitNodeCollector.submitShapeOutline(
                    poseStack, state.occlusionShape(), renderType, ARGB.colorFromFloat(0.4F, 0.0F, 1.0F, 0.0F), width, afterTerrain
                );
            }

            if (state.interactionShape() != null) {
                submitNodeCollector.submitShapeOutline(
                    poseStack, state.interactionShape(), renderType, ARGB.colorFromFloat(0.4F, 0.0F, 0.0F, 1.0F), width, afterTerrain
                );
            }
        } else {
            submitNodeCollector.submitShapeOutline(poseStack, state.shape(), renderType, color, width, afterTerrain);
        }
    }

    public void resize(final int width, final int height) {
        this.sectionOcclusionGraph.invalidate();
        this.entityOutlineTarget.resize(width, height);
    }

    public void endFrame() {
        this.cloudRenderer.endFrame();
    }

    @Override
    public void close() {
        this.resetLevelRenderData();
        this.entityOutlineTarget.destroyBuffers();
        if (this.skyRenderer != null) {
            this.skyRenderer.close();
        }

        if (this.chunkLayerSampler != null) {
            this.chunkLayerSampler.close();
        }

        this.worldBorderRenderer.close();
        this.cloudRenderer.close();
        this.weatherEffectRenderer.close();
    }

    public void doEntityOutline() {
        if (this.levelRenderState.shouldShowEntityOutlines) {
            this.entityOutlineTarget
                .blitAndBlendToTexture(this.gameRenderer.mainRenderTarget().getColorTextureView(), this.gameRenderer.mainRenderTarget().getDepthTextureView());
        }
    }

    public void invalidateCompiledGeometry(final ClientLevel level, final Options options, final Camera camera, final BlockColors blockColors) {
        SectionCompiler sectionCompiler = new SectionCompiler(
            options.ambientOcclusion().get(),
            options.cutoutLeaves().get(),
            this.modelManager.getBlockStateModelSet(),
            this.modelManager.getFluidStateModelSet(),
            blockColors
        );
        if (this.sectionRenderDispatcher == null) {
            this.sectionRenderDispatcher = new SectionRenderDispatcher(
                Util.backgroundExecutor(), this.renderBuffers, sectionCompiler, this.sectionOcclusionGraph::schedulePropagationFrom
            );
        } else {
            this.sectionRenderDispatcher.setCompiler(sectionCompiler);
        }

        // MCRe：26.3 MultiDrawIndirect——设备支持 drawIndexedIndirect + nonZeroFirstInstance 时启用
        com.mojang.blaze3d.systems.DeviceFeatures deviceFeatures = RenderSystem.getDevice().getDeviceInfo().features();
        this.isChunkRenderingUsesMultiDraw = deviceFeatures.multiDrawIndirect() && deviceFeatures.nonZeroFirstInstance();

        this.cloudRenderer().markForRebuild();
        LeavesBlock.setCutoutLeaves(options.cutoutLeaves().get());
        if (this.viewArea != null) {
            this.viewArea.releaseAllBuffers();
        }

        this.sectionRenderDispatcher.clearCompileQueue();
        // 🔧 MCRe 分带生成（阶段 5b）+ 渲染窗口高度：渲染窗口 Y 范围以**相机所在带**为中心，
        // 半高 = max(VIEW_WINDOW_MIN_HALF, 渲染距离)——把竖直可视范围与水平渲染距离对齐
        // （原版 Y 范围 = 整个世界高度，超高世界做不到；固定 34 段会导致「离相机 272 格以上的方块不渲染」）。
        // 相机离开该范围时由 LevelExtractor 触发**重建**（跨带才发生，不是 P5 的每帧滑动）。
        SectionPos cameraSectionPos = SectionPos.of(camera.position());
        final int halfY = viewWindowHalfY(options.getEffectiveRenderDistance());
        final int viewMinSectionY = cameraSectionPos.y() - halfY;
        final int viewMaxSectionY = cameraSectionPos.y() + halfY;
        this.viewArea = new ViewArea(
            this.sectionRenderDispatcher,
            viewMinSectionY * 16,
            viewMaxSectionY * 16 + 15,
            viewMinSectionY,
            viewMaxSectionY,
            options.getEffectiveRenderDistance(),
            this.sectionOcclusionGraph
        );
        this.sectionOcclusionGraph().waitAndReset(this.viewArea);
        this.clearVisibleSections();
        this.viewArea.repositionCamera(cameraSectionPos);
    }

    private @Nullable PostChain getTransparencyChain() {
        return !this.gameRenderer.gameRenderState().useShaderTransparency()
            ? null
            : this.shaderManager.getPostChain(TRANSPARENCY_POST_CHAIN_ID, LevelTargetBundle.SORTING_TARGETS);
    }

    private void scheduleTranslucentSectionResort(final Vec3 cameraPos) {
        if (!this.visibleSections.isEmpty()) {
            BlockPos cameraBlockPos = BlockPos.containing(cameraPos);
            boolean blockPosChanged = !cameraBlockPos.equals(this.lastTranslucentSortBlockPos);
            TranslucencyPointOfView pointOfView = new TranslucencyPointOfView();

            for (SectionRenderDispatcher.RenderSection section : this.nearbyVisibleSections) {
                this.scheduleResort(section, pointOfView, cameraPos, blockPosChanged, true);
            }

            this.translucencyResortIterationIndex = this.translucencyResortIterationIndex % this.visibleSections.size();
            int resortsLeft = Math.max(this.visibleSections.size() / 8, 15);

            while (resortsLeft-- > 0) {
                int index = this.translucencyResortIterationIndex++ % this.visibleSections.size();
                this.scheduleResort(this.visibleSections.get(index), pointOfView, cameraPos, blockPosChanged, false);
            }

            this.lastTranslucentSortBlockPos = cameraBlockPos;
        }
    }

    private void scheduleResort(
        final SectionRenderDispatcher.RenderSection section,
        final TranslucencyPointOfView pointOfView,
        final Vec3 cameraPos,
        final boolean blockPosChanged,
        final boolean isNearby
    ) {
        pointOfView.set(cameraPos, section.getSectionNode());
        boolean pointOfViewChanged = section.getSectionMesh().isDifferentPointOfView(pointOfView);
        boolean resortBecauseBlockPosChanged = blockPosChanged && (pointOfView.isAxisAligned() || isNearby);
        if ((resortBecauseBlockPosChanged || pointOfViewChanged) && !section.transparencyResortingScheduled() && section.hasTranslucentGeometry()) {
            section.resortTransparency();
        }
    }

    public void clearVisibleSections() {
        this.visibleSections.clear();
        this.nearbyVisibleSections.clear();
        this.visibleSectionSet.clear();
    }

    /** MCRe：visibleSections → HashSet（实体遮挡剔除 O(1) 查询），applyFrustum 填充后调用 */
    public void fillVisibleSectionSet() {
        this.visibleSectionSet.clear();
        this.visibleSectionSet.addAll(this.visibleSections);
    }

    public void resetLevelRenderData() {
        if (this.viewArea != null) {
            this.viewArea.releaseAllBuffers();
            this.viewArea = null;
        }

        if (this.sectionRenderDispatcher != null) {
            this.sectionRenderDispatcher.dispose();
        }

        this.sectionRenderDispatcher = null;
        this.sectionOcclusionGraph.waitAndReset(null);
        this.clearVisibleSections();
    }

    public boolean hasRenderedAllSections() {
        return this.sectionRenderDispatcher == null || this.sectionRenderDispatcher.isQueueEmpty();
    }

    public boolean isSectionCompiledAndVisible(final BlockPos blockPos) {
        if (this.viewArea == null) {
            return false;
        }

        SectionRenderDispatcher.RenderSection renderSection = this.viewArea.getRenderSectionAt(blockPos);
        if (renderSection == null) {
            return false;
        }

        // 🔧 MCRe：空区块（EMPTY mesh）放行——遮挡图有意排除空区块（不收集进 sectionTree → 不在 visibleSectionSet），
        // 但空区块里可能有实体（玩家飞在空中）——若走下面的遮挡剔除会被误杀（实体在空区块内不渲染）
        if (renderSection.sectionMesh.get() == CompiledSectionMesh.EMPTY) {
            return true;
        }

        // MCRe：遮挡剔除——实心区块必须处于当前可见集合（被遮挡区块内的实体不渲染计算）
        return renderSection.sectionMesh.get() != CompiledSectionMesh.UNCOMPILED
            && this.visibleSectionSet.contains(renderSection)
            ? renderSection.getVisibility(Util.getMillis()) >= 0.3F
            : false;
    }

    public @Nullable SectionRenderDispatcher sectionRenderDispatcher() {
        return this.sectionRenderDispatcher;
    }

    public EntityRenderDispatcher entityRenderDispatcher() {
        return this.entityRenderDispatcher;
    }

    public BlockEntityRenderDispatcher blockEntityRenderDispatcher() {
        return this.blockEntityRenderDispatcher;
    }

    public @Nullable RenderTarget entityOutlineTarget() {
        return this.targets.entityOutline != null ? this.targets.entityOutline.get() : null;
    }

    public @Nullable RenderTarget translucentTarget() {
        return this.targets.translucent != null ? this.targets.translucent.get() : null;
    }

    public @Nullable RenderTarget itemEntityTarget() {
        return this.targets.itemEntity != null ? this.targets.itemEntity.get() : null;
    }

    public @Nullable RenderTarget particlesTarget() {
        return this.targets.particles != null ? this.targets.particles.get() : null;
    }

    public @Nullable RenderTarget weatherTarget() {
        return this.targets.weather != null ? this.targets.weather.get() : null;
    }

    public @Nullable RenderTarget cloudsTarget() {
        return this.targets.clouds != null ? this.targets.clouds.get() : null;
    }

    public CloudRenderer cloudRenderer() {
        return this.cloudRenderer;
    }

    public @Nullable SkyRenderer skyRenderer() {
        return this.skyRenderer;
    }

    public WeatherEffectRenderer weatherEffectRenderer() {
        return this.weatherEffectRenderer;
    }

    public WorldBorderRenderer worldBorderRenderer() {
        return this.worldBorderRenderer;
    }

    public @Nullable ViewArea viewArea() {
        return this.viewArea;
    }

    public ObjectArrayList<SectionRenderDispatcher.RenderSection> visibleSections() {
        return this.visibleSections;
    }

    public ObjectArrayList<SectionRenderDispatcher.RenderSection> nearbyVisibleSections() {
        return this.nearbyVisibleSections;
    }

    public java.util.Collection<ChunkPos> expectedChunks() {
        return this.sectionOcclusionGraph.expectedChunks();
    }

    public SectionOcclusionGraph sectionOcclusionGraph() {
        return this.sectionOcclusionGraph;
    }

    public Gizmos.TemporaryCollection collectPerFrameRenderThreadGizmos() {
        return Gizmos.withCollector(this.renderThreadGizmos);
    }

    private void finalizeGizmoCollection() {
        DrawableGizmoPrimitives standardPrimitives = new DrawableGizmoPrimitives();
        DrawableGizmoPrimitives alwaysOnTopPrimitives = new DrawableGizmoPrimitives();
        long currentMillis = Util.getMillis();

        for (SimpleGizmoCollector.GizmoInstance instance : this.renderThreadGizmos.drainGizmos()) {
            instance.gizmo().emit(instance.isAlwaysOnTop() ? alwaysOnTopPrimitives : standardPrimitives, instance.getAlphaMultiplier(currentMillis));
        }

        this.finalizedGizmos = new LevelRenderer.FinalizedGizmos(standardPrimitives, alwaysOnTopPrimitives);
    }

    public void addMainThreadGizmos(final List<SimpleGizmoCollector.GizmoInstance> mainThreadGizmos) {
        this.renderThreadGizmos.addTemporaryGizmos(mainThreadGizmos);
    }

    @OnlyIn(Dist.CLIENT)
    private record FinalizedGizmos(DrawableGizmoPrimitives standardPrimitives, DrawableGizmoPrimitives alwaysOnTopPrimitives) {
    }
}
