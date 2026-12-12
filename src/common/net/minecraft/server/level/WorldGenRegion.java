package net.minecraft.server.level;

import com.mojang.logging.LogUtils;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.ProblemReporter;
import net.minecraft.util.RandomSource;
import net.minecraft.util.StaticCache2D;
import net.minecraft.util.Util;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.attribute.EnvironmentAttributeReader;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.ChunkStep;
import net.minecraft.world.level.chunk.status.ChunkType;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.PositionalRandomFactory;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.ticks.LevelTickAccess;
import net.minecraft.world.ticks.WorldGenTickAccess;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

public class WorldGenRegion implements WorldGenLevel {
   private static final Logger LOGGER = LogUtils.getLogger();
   private final StaticCache2D<GenerationChunkHolder> cache;
   private final ChunkAccess center;
   private final boolean legacyCenter;
   private final ServerLevel level;
   private final long seed;
   private final LevelData levelData;
   private final RandomSource random;
   private final DimensionType dimensionType;
   private final WorldGenTickAccess<Block> blockTicks = new WorldGenTickAccess<>(pos -> this.getChunk(pos).getBlockTicks());
   private final WorldGenTickAccess<Fluid> fluidTicks = new WorldGenTickAccess<>(pos -> this.getChunk(pos).getFluidTicks());
   private final BiomeManager biomeManager;
   private final ChunkStep generatingStep;
   private @Nullable Supplier<String> currentlyGenerating;
   private final AtomicLong subTickCount = new AtomicLong();
   private static final Identifier WORLDGEN_REGION_RANDOM = Identifier.withDefaultNamespace("worldgen_region_random");
   private final int writeRadius;
   private static final long UNSAFE_READ_WARN_INTERVAL_NANOS = 5000000000L;
   private static final AtomicLong LAST_UNSAFE_READ_WARN_NANOS = new AtomicLong();
   private static final AtomicInteger UNSAFE_READ_WARN_SUPPRESSED = new AtomicInteger();

   public WorldGenRegion(final ServerLevel level, final StaticCache2D<GenerationChunkHolder> cache, final ChunkStep generatingStep, final ChunkAccess center) {
      this.generatingStep = generatingStep;
      this.cache = cache;
      this.center = center;
      this.level = level;
      this.seed = level.getSeed();
      this.levelData = level.getLevelData();
      ChunkPos centerPos = center.getPos();
      this.legacyCenter = isInsideLegacyBlockRange(centerPos);
      PositionalRandomFactory randomFactory = level.getChunkSource().randomState().getOrCreateRandomFactory(WORLDGEN_REGION_RANDOM);
      this.random = this.legacyCenter ? randomFactory.at(centerPos.getWorldPosition()) : randomFactory.fromHashOf(centerPos.toString());
      this.dimensionType = level.dimensionType();
      this.biomeManager = new BiomeManager(this, BiomeManager.obfuscateSeed(this.seed));
      this.writeRadius = generatingStep.blockStateWriteRadius();
   }

   public boolean isOldChunkAround(final ChunkPos pos, final int range) {
      return this.level.getChunkSource().chunkMap.isOldChunkAround(pos, range);
   }

   public ChunkPos getCenter() {
      return this.center.getPos();
   }

   @Override
   public void setCurrentlyGenerating(final @Nullable Supplier<String> currentlyGenerating) {
      this.currentlyGenerating = currentlyGenerating;
   }

   @Override
   public ChunkAccess getChunk(final int chunkX, final int chunkZ) {
      ChunkPos pos = new ChunkPos(chunkX, chunkZ);
      ChunkAccess chunk = this.getChunkOrLegacyCenter(pos, ChunkStatus.EMPTY);
      if (chunk == null) {
         throw new IllegalArgumentException("No generation chunk at " + pos);
      } else {
         return chunk;
      }
   }

   /**
    * 🔧 256bit 坐标链：long 版区块获取（缓存键是 ChunkPos ⇒ 天然支持 long 区块坐标）。
    *
    * <p>结构引用路径必须走这里：int 版会把超界坐标截断成镜像值 ⇒ 找不到区块 ⇒ 生成失败。
    */
   @Override
   public ChunkAccess getChunk(final long chunkX, final long chunkZ) {
      ChunkPos pos = new ChunkPos(chunkX, chunkZ);
      ChunkAccess chunk = this.getChunkOrLegacyCenter(pos, ChunkStatus.EMPTY);
      if (chunk == null) {
         throw new IllegalArgumentException("No generation chunk at " + pos);
      } else {
         return chunk;
      }
   }

   @Override
   public ChunkAccess getChunk(final BlockPos pos) {
      ChunkAccess chunk = this.getChunkForBlock(pos);
      if (chunk == null) {
         throw new IllegalArgumentException("No generation chunk for block " + pos);
      } else {
         return chunk;
      }
   }

   @Override
   public @Nullable ChunkAccess getChunk(final int chunkX, final int chunkZ, final ChunkStatus targetStatus, final boolean loadOrGenerate) {
      return this.getChunkOrLegacyCenter(new ChunkPos(chunkX, chunkZ), targetStatus);
   }

   /** 🔧 256bit 坐标链（宽化生成）：宽区块坐标的四参查询（ChunkPos(long,long) 天然宽域）。 */
   @Override
   public ChunkAccess getChunk(final long chunkX, final long chunkZ, final ChunkStatus targetStatus, final boolean loadOrGenerate) {
      return this.getChunkOrLegacyCenter(new ChunkPos(chunkX, chunkZ), targetStatus);
   }

   private @Nullable ChunkAccess getChunkOrLegacyCenter(final ChunkPos pos, final ChunkStatus targetStatus) {
      ChunkAccess chunk = this.getAvailableChunk(pos, targetStatus);
      return chunk == null && this.legacyCenter && isInsideLegacyBlockRange(pos) ? this.center : chunk;
   }

   private @Nullable ChunkAccess getChunkForBlock(final BlockPos pos) {
      return this.getChunkOrLegacyCenter(ChunkPos.containing(pos), ChunkStatus.EMPTY);
   }

   private static boolean isInsideLegacyBlockRange(final ChunkPos pos) {
      int minSection = SectionPos.blockToSectionCoord(Integer.MIN_VALUE);
      int maxSection = SectionPos.blockToSectionCoord(Integer.MAX_VALUE);
      return pos.fitsInInt() && pos.x() >= minSection && pos.x() <= maxSection && pos.z() >= minSection && pos.z() <= maxSection;
   }

   private @Nullable ChunkAccess getAvailableChunk(final ChunkPos pos, final ChunkStatus targetStatus) {
      long distance = this.center.getPos().getChessboardDistance(pos);
      ChunkStatus maxAllowedStatus = distance >= this.generatingStep.directDependencies().size()
         ? null
         : this.generatingStep.directDependencies().get((int)distance);
      if (maxAllowedStatus == null) {
         return null;
      }

      GenerationChunkHolder holder = this.cache.get(pos);
      if (holder != null && targetStatus.isOrBefore(maxAllowedStatus)) {
         ChunkAccess chunk = holder.getChunkIfPresentUnchecked(maxAllowedStatus);
         if (chunk != null) {
            return chunk;
         }
      }

      return null;
   }

   @Override
   public boolean hasChunk(final int chunkX, final int chunkZ) {
      long distance = this.center.getPos().getChessboardDistance(chunkX, chunkZ);
      return distance < this.generatingStep.directDependencies().size();
   }

   @Override
   public BlockState getBlockState(final BlockPos pos) {
      ChunkAccess chunk = this.getChunkForBlock(pos);
      return chunk == null ? Blocks.VOID_AIR.defaultBlockState() : chunk.getBlockState(pos);
   }

   @Override
   public FluidState getFluidState(final BlockPos pos) {
      ChunkAccess chunk = this.getChunkForBlock(pos);
      return chunk == null ? Fluids.EMPTY.defaultFluidState() : chunk.getFluidState(pos);
   }

   @Override
   public @Nullable Player getNearestPlayer(final double x, final double y, final double z, final double maxDist, final @Nullable Predicate<Entity> predicate) {
      return null;
   }

   @Override
   public int getSkyDarken() {
      return 0;
   }

   @Override
   public BiomeManager getBiomeManager() {
      return this.biomeManager;
   }

   @Override
   public Holder<Biome> getUncachedNoiseBiome(final long quartX, final long quartY, final long quartZ) {
      return this.level.getUncachedNoiseBiome(quartX, quartY, quartZ);
   }

   @Override
   public LevelLightEngine getLightEngine() {
      return this.level.getLightEngine();
   }

   @Override
   public boolean destroyBlock(final BlockPos pos, final boolean dropResources, final @Nullable Entity breaker, final int updateLimit) {
      BlockState blockState = this.getBlockState(pos);
      return blockState.isAir() ? false : this.setBlock(pos, Blocks.AIR.defaultBlockState(), 3, updateLimit);
   }

   @Override
   public @Nullable BlockEntity getBlockEntity(final BlockPos pos) {
      ChunkAccess chunk = this.getChunkForBlock(pos);
      if (chunk == null) {
         return null;
      }

      BlockEntity blockEntity = chunk.getBlockEntity(pos);
      if (blockEntity != null) {
         return blockEntity;
      }

      CompoundTag tag = chunk.getBlockEntityNbt(pos);
      BlockState state = chunk.getBlockState(pos);
      if (tag != null) {
         if ("DUMMY".equals(tag.getStringOr("id", ""))) {
            if (!state.hasBlockEntity()) {
               return null;
            }

            blockEntity = ((EntityBlock)state.getBlock()).newBlockEntity(pos, state);
         } else {
            blockEntity = BlockEntity.loadStatic(pos, state, tag, this.level.registryAccess());
         }

         if (blockEntity != null) {
            chunk.setBlockEntity(blockEntity);
            return blockEntity;
         }
      }

      if (state.hasBlockEntity()) {
         LOGGER.warn("Tried to access a block entity before it was created. {}", pos);
      }

      return null;
   }

   private void warnIfReadOutsideWriteZone(final int chunkX, final int chunkZ) {
      long readDistance = this.center.getPos().getChessboardDistance(chunkX, chunkZ);
      if (readDistance != 0L && readDistance > this.writeRadius) {
         String warning = "Detected unsafe terrain read during worldgen: reading from chunk ["
            + chunkX
            + ", "
            + chunkZ
            + "] while generating chunk "
            + this.center.getPos()
            + " (distance: "
            + readDistance
            + ", write radius: "
            + this.writeRadius
            + "), step: "
            + this.generatingStep.targetStatus().getName()
            + (this.currentlyGenerating == null ? "" : ", currently generating: " + this.currentlyGenerating.get());
         long now = System.nanoTime();
         long last = LAST_UNSAFE_READ_WARN_NANOS.get();
         int suppressed = UNSAFE_READ_WARN_SUPPRESSED.getAndSet(0);
         if (now - last < 5000000000L) {
            UNSAFE_READ_WARN_SUPPRESSED.incrementAndGet();
            return;
         }

         LAST_UNSAFE_READ_WARN_NANOS.set(now);
         if (suppressed > 0) {
            warning = warning + " (suppressed " + suppressed + " similar warnings within 5s)";
         }

         Util.logAndPauseIfInIde(warning);
      }
   }

   public boolean isWithinWriteZone(final BlockPos pos) {
      return this.center.getPos().getChessboardDistance(ChunkPos.containing(pos)) <= this.writeRadius;
   }

   @Override
   public boolean ensureCanWrite(final BlockPos pos) {
      if (!this.isWithinWriteZone(pos)) {
         Util.logAndPauseIfInIde(
            "Detected setBlock in a far chunk "
               + ChunkPos.containing(pos)
               + ", pos: "
               + pos
               + ", status: "
               + this.generatingStep.targetStatus()
               + (this.currentlyGenerating == null ? "" : ", currently generating: " + this.currentlyGenerating.get())
         );
         return false;
      } else if (this.center.isUpgrading()) {
         LevelHeightAccessor levelHeightAccessor = this.center.getHeightAccessorForGeneration();
         return !levelHeightAccessor.isOutsideBuildHeight(pos.getY());
      } else {
         return true;
      }
   }

   @Override
   public boolean setBlock(final BlockPos pos, final BlockState blockState, final @Block.UpdateFlags int updateFlags, final int updateLimit) {
      if (!this.ensureCanWrite(pos)) {
         return false;
      }

      ChunkAccess chunk = this.getChunkForBlock(pos);
      if (chunk == null) {
         return false;
      }

      BlockState oldState = chunk.setBlockState(pos, blockState, updateFlags);
      if (oldState != null) {
         this.level.updatePOIOnBlockStateChange(pos, oldState, blockState);
      }

      if (blockState.hasBlockEntity()) {
         if (chunk.getPersistedStatus().getChunkType() == ChunkType.LEVELCHUNK) {
            BlockEntity blockEntity = ((EntityBlock)blockState.getBlock()).newBlockEntity(pos, blockState);
            if (blockEntity != null) {
               chunk.setBlockEntity(blockEntity);
            } else {
               chunk.removeBlockEntity(pos);
            }
         } else {
            TagValueOutput output = TagValueOutput.createWithoutContext(ProblemReporter.DISCARDING);
            BlockEntity.writePosition(output, pos);
            output.putString("id", "DUMMY");
            chunk.setBlockEntityNbt(output.buildResult());
         }
      } else if (oldState != null && oldState.hasBlockEntity()) {
         chunk.removeBlockEntity(pos);
      }

      if ((updateFlags & 16) == 0) {
         BlockPos postProcessPos = blockState.getPostProcessPos(this, pos);
         if (postProcessPos != null) {
            this.markPosForPostProcessing(postProcessPos);
         }
      }

      return true;
   }

   private void markPosForPostProcessing(final BlockPos blockPos) {
      ChunkAccess chunk = this.getChunkForBlock(blockPos);
      if (chunk != null) {
         chunk.markPosForPostProcessing(blockPos);
      }
   }

   @Override
   public boolean addFreshEntity(final Entity entity) {
      ChunkAccess chunk = this.getChunkOrLegacyCenter(entity.chunkPosition(), ChunkStatus.EMPTY);
      if (chunk == null) {
         return false;
      }

      chunk.addEntity(entity);
      return true;
   }

   @Override
   public boolean removeBlock(final BlockPos pos, final boolean movedByPiston) {
      return this.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
   }

   @Override
   public WorldBorder getWorldBorder() {
      return this.level.getWorldBorder();
   }

   @Override
   public boolean isClientSide() {
      return false;
   }

   @Deprecated
   @Override
   public ServerLevel getLevel() {
      return this.level;
   }

   @Override
   public RegistryAccess registryAccess() {
      return this.level.registryAccess();
   }

   @Override
   public FeatureFlagSet enabledFeatures() {
      return this.level.enabledFeatures();
   }

   @Override
   public LevelData getLevelData() {
      return this.levelData;
   }

   @Override
   public DifficultyInstance getCurrentDifficultyAt(final BlockPos pos) {
      return new DifficultyInstance(this.level.getDifficulty(), this.level.getOverworldClockTime(), 0L, 0.0F);
   }

   @Override
   public @Nullable MinecraftServer getServer() {
      return this.level.getServer();
   }

   @Override
   public ChunkSource getChunkSource() {
      return this.level.getChunkSource();
   }

   @Override
   public long getSeed() {
      return this.seed;
   }

   @Override
   public LevelTickAccess<Block> getBlockTicks() {
      return this.blockTicks;
   }

   @Override
   public LevelTickAccess<Fluid> getFluidTicks() {
      return this.fluidTicks;
   }

   @Override
   public int getSeaLevel() {
      return this.level.getSeaLevel();
   }

   @Override
   public RandomSource getRandom() {
      return this.random;
   }

   @Override
   public int getHeight(final Heightmap.Types type, final int x, final int z) {
      return this.getHeight(type, new BlockPos(x, 0, z));
   }

   /** 🔧 256bit 坐标链（宽化生成）：宽 XZ 的高度图查询——getChunkForBlock 做生成范围检查
    *  （范围外返回最小 Y，与 getBlockState 的 VOID_AIR 兜底同语义），范围内按 long 差值取局部坐标。 */
   @Override
   public int getHeight(final Heightmap.Types type, final long x, final long z) {
      ChunkAccess chunk = this.getChunkForBlock(BlockPos.of(x, 0, z));
      if (chunk == null) {
         return this.getMinY();
      }
      long localX = x - chunk.getPos().getMinBlockX();
      long localZ = z - chunk.getPos().getMinBlockZ();
      return chunk.getHeight(type, (int) localX, (int) localZ) + 1;
   }

   @Override
   public int getHeight(final Heightmap.Types type, final BlockPos pos) {
      ChunkAccess chunk = this.getChunkForBlock(pos);
      if (chunk == null) {
         return this.getMinY();
      }

      short local = SectionPos.sectionRelativePos(pos);
      return chunk.getHeight(type, SectionPos.sectionRelativeX(local), SectionPos.sectionRelativeZ(local)) + 1;
   }

   @Override
   public void playSound(
      final @Nullable Entity except, final BlockPos pos, final SoundEvent sound, final SoundSource source, final float volume, final float pitch
   ) {
   }

   @Override
   public void addParticle(final ParticleOptions particle, final double x, final double y, final double z, final double xd, final double yd, final double zd) {
   }

   @Override
   public void levelEvent(final @Nullable Entity source, final int type, final BlockPos pos, final int data) {
   }

   @Override
   public void gameEvent(final Holder<GameEvent> gameEvent, final Vec3 position, final GameEvent.Context context) {
   }

   @Override
   public DimensionType dimensionType() {
      return this.dimensionType;
   }

   @Override
   public boolean isStateAtPosition(final BlockPos pos, final Predicate<BlockState> predicate) {
      return predicate.test(this.getBlockState(pos));
   }

   @Override
   public boolean isFluidAtPosition(final BlockPos pos, final Predicate<FluidState> predicate) {
      return predicate.test(this.getFluidState(pos));
   }

   @Override
   public <T extends Entity> List<T> getEntities(final EntityTypeTest<Entity, T> type, final AABB bb, final Predicate<? super T> selector) {
      return Collections.emptyList();
   }

   @Override
   public List<Entity> getEntities(final @Nullable Entity except, final AABB bb, final @Nullable Predicate<? super Entity> selector) {
      return Collections.emptyList();
   }

   @Override
   public List<Player> players() {
      return Collections.emptyList();
   }

   @Override
   public int getMinY() {
      return this.level.getMinY();
   }

   @Override
   public int getHeight() {
      return this.level.getHeight();
   }

   @Override
   public long nextSubTickCount() {
      return this.subTickCount.getAndIncrement();
   }

   @Override
   public EnvironmentAttributeReader environmentAttributes() {
      return EnvironmentAttributeReader.EMPTY;
   }
}
