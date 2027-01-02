package net.minecraft.world.level.chunk;

import com.google.common.collect.Maps;
import com.google.common.collect.Sets;
import com.mojang.logging.LogUtils;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.shorts.ShortArrayList;
import it.unimi.dsi.fastutil.shorts.ShortList;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.CrashReport;
import net.minecraft.CrashReportCategory;
import net.minecraft.ReportedException;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.QuartPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.Mth;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeGenerationSettings;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.gameevent.GameEventListenerRegistry;
import net.minecraft.world.level.levelgen.BelowZeroRetrogen;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.blending.BlendingData;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.lighting.ChunkSkyLightSources;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.material.Fluid;
import net.minecraft.world.ticks.SavedTick;
import net.minecraft.world.ticks.TickContainerAccess;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import test.DebugAssertions.OwnerThreadAssertion;

public abstract class ChunkAccess implements LightChunk, StructureAccess, BiomeManager.NoiseBiomeSource, WindowedChunk {
   public static final int NO_FILLED_SECTION = -1;
   private static final Logger LOGGER = LogUtils.getLogger();
   private static final Set<ChunkPos> EMPTY_REFERENCE_SET = Collections.emptySet();
   protected final @Nullable ShortList[] postProcessing;
   private volatile boolean unsaved;
   private volatile boolean isLightCorrect;
   protected final ChunkPos chunkPos;
   private long inhabitedTime;
   @Deprecated
   private @Nullable BiomeGenerationSettings carverBiomeSettings;
   protected @Nullable NoiseChunk noiseChunk;
   protected final UpgradeData upgradeData;
   protected final @Nullable BlendingData blendingData;
   protected final Map<Heightmap.Types, Heightmap> heightmaps = Maps.newEnumMap(Heightmap.Types.class);
   protected ChunkSkyLightSources skyLightSources;
   private final Map<Structure, StructureStart> structureStarts = Maps.newHashMap();
   private final Map<Structure, Set<ChunkPos>> structuresRefences = Maps.newHashMap();
   protected final Map<BlockPos, CompoundTag> pendingBlockEntities = Maps.newHashMap();
   protected final Map<BlockPos, BlockEntity> blockEntities = new Object2ObjectOpenHashMap();
   protected final LevelHeightAccessor levelHeightAccessor;
   protected final LevelChunkSection[] sections;
   protected final ConcurrentHashMap<Integer, LevelChunkSection> allSections = new ConcurrentHashMap<>();
   private volatile LevelChunkSection[] windowSections = new LevelChunkSection[0];
   private int windowMinY;
   private volatile LevelHeightAccessor windowedHeightAccessor;
   private final PalettedContainerFactory containerFactory;
   private volatile int lastPacketMinY = Integer.MIN_VALUE;
   private volatile int lastPacketMaxY = Integer.MIN_VALUE;
   private volatile int generationBandMinY = Integer.MIN_VALUE;
   private volatile int generationBandMaxY = Integer.MIN_VALUE;
   private volatile LevelHeightAccessor bandHeightAccessor;
   private final Set<Integer> generatedSectionYs = ConcurrentHashMap.newKeySet();
   private volatile Thread generationWriteThread;
   private final AtomicInteger writeArbitration = new AtomicInteger();

   public PalettedContainerFactory getContainerFactory() {
      return this.containerFactory;
   }

   public ChunkAccess(
      final ChunkPos chunkPos,
      final UpgradeData upgradeData,
      final LevelHeightAccessor levelHeightAccessor,
      final PalettedContainerFactory containerFactory,
      final long inhabitedTime,
      final LevelChunkSection @Nullable [] sections,
      final @Nullable BlendingData blendingData
   ) {
      this.chunkPos = chunkPos;
      this.upgradeData = upgradeData;
      this.levelHeightAccessor = levelHeightAccessor;
      this.containerFactory = containerFactory;
      this.sections = new LevelChunkSection[levelHeightAccessor.getSectionsCount()];
      this.inhabitedTime = inhabitedTime;
      this.postProcessing = new ShortList[levelHeightAccessor.getSectionsCount()];
      this.blendingData = blendingData;
      this.skyLightSources = new ChunkSkyLightSources(levelHeightAccessor);
      if (sections != null) {
         if (this.sections.length == sections.length) {
            System.arraycopy(sections, 0, this.sections, 0, this.sections.length);
         } else {
            LOGGER.warn("Could not set level chunk sections, array length is {} instead of {}", sections.length, this.sections.length);
         }

         for (int i = 0; i < sections.length; i++) {
            if (sections[i] != null) {
               this.allSections.put(levelHeightAccessor.getSectionYFromSectionIndex(i), sections[i]);
            }
         }
      }

      replaceMissingSections(containerFactory, this.sections);
      this.buildDefaultWindow();
   }

   private static void replaceMissingSections(final PalettedContainerFactory containerFactory, final LevelChunkSection[] sections) {
      for (int i = 0; i < sections.length; i++) {
         if (sections[i] == null) {
            sections[i] = new LevelChunkSection(containerFactory);
         }
      }
   }

   public GameEventListenerRegistry getListenerRegistry(final int section) {
      return GameEventListenerRegistry.NOOP;
   }

   public @Nullable BlockState setBlockState(final BlockPos pos, final BlockState state) {
      return this.setBlockState(pos, state, 3);
   }

   public abstract @Nullable BlockState setBlockState(BlockPos pos, BlockState state, @Block.UpdateFlags int flags);

   public abstract void setBlockEntity(BlockEntity blockEntity);

   public abstract void addEntity(Entity entity);

   public int getHighestFilledSectionIndex() {
      LevelChunkSection[] sections = this.getSections();

      for (int sectionIndex = sections.length - 1; sectionIndex >= 0; sectionIndex--) {
         LevelChunkSection section = sections[sectionIndex];
         if (!section.hasOnlyAir()) {
            return sectionIndex;
         }
      }

      return -1;
   }

   @Deprecated(forRemoval = true)
   public int getHighestSectionPosition() {
      return this.getHighestFilledSectionBottomY();
   }

   /** 空区块返回世界的 {@link #getMinY()}，而不是当前 section 窗口的底部。 */
   public int getHighestFilledSectionBottomY() {
      int sectionIndex = this.getHighestFilledSectionIndex();
      return sectionIndex == -1 ? this.getMinY() : SectionPos.sectionToBlockCoord(this.getSectionYFromSectionIndex(sectionIndex));
   }

   public Set<BlockPos> getBlockEntitiesPos() {
      Set<BlockPos> result = Sets.newHashSet(this.pendingBlockEntities.keySet());
      result.addAll(this.blockEntities.keySet());
      return result;
   }

   public LevelChunkSection[] getSections() {
      return this.sections;
   }

   public LevelChunkSection getSection(final int sectionIndex) {
      LevelChunkSection[] arr = this.getSections();
      int sectionY = this.getSectionYFromSectionIndex(sectionIndex);
      LevelChunkSection s = this.allSections.get(sectionY);
      if (s == null) {
         s = new LevelChunkSection(this.containerFactory);
         this.allSections.put(sectionY, s);
         if (sectionIndex >= 0 && sectionIndex < arr.length) {
            arr[sectionIndex] = s;
         }
      }

      return s;
   }

   public void setSectionAt(final int sectionY, final LevelChunkSection section) {
      this.allSections.put(sectionY, section);
      int idx = this.getSectionIndexFromSectionY(sectionY);
      if (idx >= 0 && idx < this.sections.length) {
         this.sections[idx] = section;
      }
   }

   public @Nullable LevelChunkSection getSectionAt(final int sectionY) {
      return this.allSections.get(sectionY);
   }

   public int lastPacketMinY() {
      return this.lastPacketMinY;
   }

   public int lastPacketMaxY() {
      return this.lastPacketMaxY;
   }

   public void setLastPacketRange(final int minSectionY, final int maxSectionY) {
      if (minSectionY <= maxSectionY) {
         int oldMin = this.lastPacketMinY;
         int oldMax = this.lastPacketMaxY;
         int newMin = oldMin == Integer.MIN_VALUE ? minSectionY : Math.min(oldMin, minSectionY);
         int newMax = oldMax == Integer.MIN_VALUE ? maxSectionY : Math.max(oldMax, maxSectionY);
         this.lastPacketMinY = newMin;
         this.lastPacketMaxY = newMax;
      }
   }

   @Override
   public int getWindowMinY() {
      return this.windowMinY;
   }

   @Override
   public int getWindowMaxY() {
      return this.windowMinY + this.windowSections.length - 1;
   }

   @Override
   public int getSectionIndexFromSectionY(final int sectionY) {
      return sectionY - this.windowMinY;
   }

   @Override
   public int getSectionYFromSectionIndex(final int sectionIndex) {
      return this.windowMinY + sectionIndex;
   }

   @Override
   public int windowSectionYFromIndex(final int index) {
      return this.windowMinY + index;
   }

   @Override
   public int windowSectionIndexFromY(final int sectionY) {
      return sectionY - this.windowMinY;
   }

   @Override
   public Map<Integer, LevelChunkSection> windowedAllSections() {
      return this.allSections;
   }

   @Override
   public LevelHeightAccessor levelHeightAccessor() {
      return this.levelHeightAccessor;
   }

   @Override
   public void buildWindow(final int sectionYMin, final int sectionYMax) {
      if (sectionYMin <= sectionYMax) {
         int count = sectionYMax - sectionYMin + 1;
         this.windowMinY = sectionYMin;
         LevelChunkSection[] win = new LevelChunkSection[count];

         for (int sy = sectionYMin; sy <= sectionYMax; sy++) {
            int idx = sy - sectionYMin;
            win[idx] = this.allSections.computeIfAbsent(sy, k -> new LevelChunkSection(this.containerFactory));
         }

         if (this.sections.length >= count) {
            for (int i = 0; i < count; i++) {
               this.sections[i] = win[i];
            }
         }

         this.windowSections = win;
      }
   }

   @Override
   public void moveWindowTo(final int centerSectionY) {
      // 🔧 MCRe：世界本身装得进一个窗口（普通世界 384 高 = 24 段 ≤ 34）→ 窗口不滑：
      //   滑动会把窗口推出世界界外（sections 数组长度 24 < 34 时 buildWindow 不更新数组 → 对齐错乱）
      if (this.levelHeightAccessor.getHeight() >> 4 <= WINDOW_SECTIONS) {
         return;
      }
      int halfBelow = 17;
      int halfAbove = 16;
      if (this.windowSections.length > 0) {
         int offset = centerSectionY - this.windowMinY;
         if (offset >= halfBelow && offset <= halfBelow + halfAbove) {
            return;
         }
      }

      this.buildWindow(centerSectionY - halfBelow, centerSectionY + halfAbove);
      this.releaseSectionsOutsideWindow(4);
   }

   public void releaseSectionsOutsideWindow(final int margin) {
      if (this instanceof LevelChunk lc) {
         Level level = lc.getLevel();
         if (level != null && level.isClientSide()) {
            int min = this.getWindowMinY() - margin;
            int max = this.getWindowMaxY() + margin;
            List<Integer> stale = null;

            for (Integer sy : this.allSections.keySet()) {
               if (sy < min || sy > max) {
                  if (stale == null) {
                     stale = new ArrayList<>();
                  }

                  stale.add(sy);
               }
            }

            if (stale != null) {
               LevelLightEngine lightEngine = level.getLightEngine();

               for (int sy : stale) {
                  this.allSections.remove(sy);
                  if (lightEngine != null) {
                     lightEngine.clearSectionLightData(SectionPos.of(this.chunkPos, sy));
                  }
               }
            }
         }
      }
   }

   public void ensureWindowContains(final int sectionY) {
      if (sectionY < this.windowMinY || sectionY > this.getWindowMaxY()) {
         this.moveWindowTo(sectionY);
      }
   }

   private void buildDefaultWindow() {
      int minSectionY = this.levelHeightAccessor.getMinSectionY();
      int count = this.levelHeightAccessor.getSectionsCount();
      if (minSectionY >= -512 && minSectionY + count <= 32767) {
         this.buildWindow(minSectionY, minSectionY + count - 1);
      } else {
         int center = 0;
         this.buildWindow(center - 17, center + 16);
      }
   }

   public Collection<Entry<Heightmap.Types, Heightmap>> getHeightmaps() {
      return Collections.unmodifiableSet(this.heightmaps.entrySet());
   }

   public void setHeightmap(final Heightmap.Types key, final long[] data) {
      this.getOrCreateHeightmapUnprimed(key).setRawData(this, key, data);
   }

   /** 🔧 256bit 诊断：已告警过的「未初始化 heightmap」类型（避免刷屏）。 */
   private static final java.util.Set<Heightmap.Types> UNPRIMED_HEIGHTMAP_WARNED =
      java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());

   public Heightmap getOrCreateHeightmapUnprimed(final Heightmap.Types type) {
      return this.heightmaps.computeIfAbsent(type, k -> new Heightmap(this, k));
   }

   public boolean hasPrimedHeightmap(final Heightmap.Types type) {
      return this.heightmaps.get(type) != null;
   }

   public int getHeight(final Heightmap.Types type, final int x, final int z) {
      Heightmap heightmap = this.heightmaps.get(type);
      if (heightmap == null) {
         // 🔧 256bit 诊断：heightmap 未初始化时**只告警一次**（每 type），并**带上调用栈**
         //    ⇒ 直接定位「谁用饱和后的坐标查询」（饱和源头一锤定音）
         if (SharedConstants.IS_RUNNING_IN_IDE && this instanceof LevelChunk && UNPRIMED_HEIGHTMAP_WARNED.add(type)) {
            final StackTraceElement[] callerStack = Thread.currentThread().getStackTrace();
            final StringBuilder stackBuilder = new StringBuilder();
            for (int i = 1; i < Math.min(10, callerStack.length); i++) {
                stackBuilder.append("\n      at ").append(callerStack[i]);
            }
            LOGGER.error("Unprimed heightmap: {} {} {}（同 type 后续不再重复打印；调用栈如下）{}",
                new Object[]{type, x, z, stackBuilder});
         }

         Heightmap.primeHeightmaps(this, EnumSet.of(type));
         heightmap = this.heightmaps.get(type);
      }

      return heightmap.getFirstAvailable(x & 15, z & 15) - 1;
   }

   public ChunkPos getPos() {
      return this.chunkPos;
   }

   @Override
   public @Nullable StructureStart getStartForStructure(final Structure structure) {
      return this.structureStarts.get(structure);
   }

   @Override
   public void setStartForStructure(final Structure structure, final StructureStart structureStart) {
      this.structureStarts.put(structure, structureStart);
      this.markUnsaved();
   }

   public Map<Structure, StructureStart> getAllStarts() {
      return Collections.unmodifiableMap(this.structureStarts);
   }

   public void setAllStarts(final Map<Structure, StructureStart> starts) {
      this.structureStarts.clear();
      this.structureStarts.putAll(starts);
      this.markUnsaved();
   }

   @Override
   public Set<ChunkPos> getReferencesForStructure(final Structure structure) {
      return this.structuresRefences.getOrDefault(structure, EMPTY_REFERENCE_SET);
   }

   @Override
   public void addReferenceForStructure(final Structure structure, final ChunkPos reference) {
      this.structuresRefences.computeIfAbsent(structure, k -> new HashSet<>()).add(reference);
      this.markUnsaved();
   }

   @Override
   public Map<Structure, Set<ChunkPos>> getAllReferences() {
      return Collections.unmodifiableMap(this.structuresRefences);
   }

   @Override
   public void setAllReferences(final Map<Structure, Set<ChunkPos>> data) {
      this.structuresRefences.clear();
      this.structuresRefences.putAll(data);
      this.markUnsaved();
   }

   public boolean isYSpaceEmpty(int yStartInclusive, int yEndInclusive) {
      if (yStartInclusive < this.getMinY()) {
         yStartInclusive = this.getMinY();
      }

      if (yEndInclusive > this.getMaxY()) {
         yEndInclusive = this.getMaxY();
      }

      for (int y = yStartInclusive; y <= yEndInclusive; y += 16) {
         LevelChunkSection s = this.getSectionAt(y >> 4);
         if (s != null && !s.hasOnlyAir()) {
            return false;
         }
      }

      return true;
   }

   public void markUnsaved() {
      this.unsaved = true;
   }

   public boolean tryMarkSaved() {
      if (this.unsaved) {
         this.unsaved = false;
         return true;
      } else {
         return false;
      }
   }

   public boolean isUnsaved() {
      return this.unsaved;
   }

   public abstract ChunkStatus getPersistedStatus();

   public ChunkStatus getHighestGeneratedStatus() {
      ChunkStatus status = this.getPersistedStatus();
      BelowZeroRetrogen belowZeroRetrogen = this.getBelowZeroRetrogen();
      if (belowZeroRetrogen != null) {
         ChunkStatus targetStatus = belowZeroRetrogen.targetStatus();
         return ChunkStatus.max(targetStatus, status);
      } else {
         return status;
      }
   }

   public abstract void removeBlockEntity(BlockPos pos);

   public void markPosForPostProcessing(final BlockPos blockPos) {
      LOGGER.warn("Trying to mark a block for post processing @ {}, but this operation is not supported.", blockPos);
   }

   public void beginGenerationWrite() {
      int spins = 0;

      while (true) {
         int state = this.writeArbitration.get();
         if (state > 0) {
            Thread.onSpinWait();
            if ((++spins & 63) == 0) {
               Thread.yield();
            }
         } else if (this.writeArbitration.compareAndSet(state, state - 1)) {
            this.generationWriteThread = Thread.currentThread();
            return;
         }
      }
   }

   public void endGenerationWrite() {
      OwnerThreadAssertion.assertGenerationWriteOwner(this, "ChunkAccess.endGenerationWrite");
      this.generationWriteThread = null;
      this.writeArbitration.set(0);
   }

   public boolean tryBeginExternalWrite() {
      int state;
      do {
         state = this.writeArbitration.get();
         if (state < 0) {
            return false;
         }
      } while (!this.writeArbitration.compareAndSet(state, state + 1));

      OwnerThreadAssertion.assertNotOwnerThread(this.generationWriteThread, "ChunkAccess.tryBeginExternalWrite");
      return true;
   }

   public void endExternalWrite() {
      this.writeArbitration.decrementAndGet();
   }

   public boolean isGenerationWrite() {
      return this.generationWriteThread == Thread.currentThread();
   }

   public @Nullable Thread generationWriteOwner() {
      return this.generationWriteThread;
   }

   public @Nullable ShortList[] getPostProcessing() {
      return this.postProcessing;
   }

   public void addPackedPostProcess(final ShortList packedOffsets, final int sectionIndex) {
      if (sectionIndex >= 0 && sectionIndex < this.postProcessing.length) {
         getOrCreateOffsetList(this.getPostProcessing(), sectionIndex).addAll(packedOffsets);
      }
   }

   public void setBlockEntityNbt(final CompoundTag entityTag) {
      BlockPos posFromTag = BlockEntity.getPosFromTag(this.chunkPos, entityTag);
      if (!this.blockEntities.containsKey(posFromTag)) {
         this.pendingBlockEntities.put(posFromTag, entityTag);
      }
   }

   public @Nullable CompoundTag getBlockEntityNbt(final BlockPos blockPos) {
      return this.pendingBlockEntities.get(blockPos);
   }

   public abstract @Nullable CompoundTag getBlockEntityNbtForSaving(BlockPos blockPos, HolderLookup.Provider registryAccess);

   @Override
   public final void findBlockLightSources(final BiConsumer<BlockPos, BlockState> consumer) {
      this.findBlocks(state -> state.getLightEmission() != 0, consumer);
   }

   public void findBlocks(final Predicate<BlockState> predicate, final BiConsumer<BlockPos, BlockState> consumer) {
      BlockPos.MutableBlockPos mutablePos = new BlockPos.MutableBlockPos();
      boolean narrow = this.chunkPos.fitsInIntBlockCoordinates();
      List<Integer> sectionYs = new ArrayList<>(this.allSections.keySet());
      sectionYs.sort(Integer::compareTo);

      for (int sectionY : sectionYs) {
         LevelChunkSection section = this.allSections.get(sectionY);
         if (section != null && section.maybeHas(predicate)) {
            BlockPos origin = narrow
               ? SectionPos.of(this.chunkPos, sectionY).origin()
               : BlockPos.of(this.chunkPos.getBlockXExact(0), SectionPos.sectionToBlockCoord(sectionY), this.chunkPos.getBlockZExact(0));

            for (int y = 0; y < 16; y++) {
               for (int z = 0; z < 16; z++) {
                  for (int x = 0; x < 16; x++) {
                     BlockState state = section.getBlockState(x, y, z);
                     if (predicate.test(state)) {
                        consumer.accept(narrow ? mutablePos.setWithOffset(origin, x, y, z) : origin.offsetExact(x, y, z), state);
                     }
                  }
               }
            }
         }
      }
   }

   public abstract TickContainerAccess<Block> getBlockTicks();

   public abstract TickContainerAccess<Fluid> getFluidTicks();

   public void collectBiomesInPalette(final Set<Holder<Biome>> output) {
      for (LevelChunkSection section : this.sections) {
         section.getBiomes().forEachInPalette(output::add);
      }
   }

   public boolean canBeSerialized() {
      return true;
   }

   public abstract ChunkAccess.PackedTicks getTicksForSerialization(long currentTick);

   public UpgradeData getUpgradeData() {
      return this.upgradeData;
   }

   public boolean isOldNoiseGeneration() {
      return this.blendingData != null;
   }

   public @Nullable BlendingData getBlendingData() {
      return this.blendingData;
   }

   public long getInhabitedTime() {
      return this.inhabitedTime;
   }

   public void incrementInhabitedTime(final long inhabitedTimeDelta) {
      this.inhabitedTime += inhabitedTimeDelta;
   }

   public void setInhabitedTime(final long inhabitedTime) {
      this.inhabitedTime = inhabitedTime;
   }

   public static ShortList getOrCreateOffsetList(final @Nullable ShortList[] list, final int sectionIndex) {
      ShortList result = list[sectionIndex];
      if (result == null) {
         result = new ShortArrayList();
         list[sectionIndex] = result;
      }

      return result;
   }

   public boolean isLightCorrect() {
      return this.isLightCorrect;
   }

   public void setLightCorrect(final boolean isLightCorrect) {
      this.isLightCorrect = isLightCorrect;
      this.markUnsaved();
   }

   @Override
   public int getMinY() {
      return this.levelHeightAccessor.getMinY();
   }

   @Override
   public int getHeight() {
      return this.levelHeightAccessor.getHeight();
   }

   public NoiseChunk getOrCreateNoiseChunk(final Function<ChunkAccess, NoiseChunk> factory) {
      if (this.noiseChunk == null) {
         this.noiseChunk = factory.apply(this);
      }

      return this.noiseChunk;
   }

   public @Nullable NoiseChunk getCachedNoiseChunk() {
      return this.noiseChunk;
   }

   @Deprecated
   public BiomeGenerationSettings carverBiome(final Supplier<BiomeGenerationSettings> source) {
      if (this.carverBiomeSettings == null) {
         this.carverBiomeSettings = source.get();
      }

      return this.carverBiomeSettings;
   }

   @Override
   public Holder<Biome> getNoiseBiome(final long quartX, final long quartY, final long quartZ) {
      try {
         // 🔧 256bit 坐标链（宽化生成）：quart long 位运算（饱和 int 的 & 3 会取错低 2 位）
         LevelChunkSection s = this.allSections.get((int) (quartY >> 2));
         return s != null ? s.getNoiseBiome((int) (quartX & 3), (int) (quartY & 3), (int) (quartZ & 3)) : this.containerFactory.defaultBiome();
      } catch (Throwable t) {
         CrashReport report = CrashReport.forThrowable(t, "Getting biome");
         CrashReportCategory category = report.addCategory("Biome being got");
         category.setDetail("Location", () -> CrashReportCategory.formatLocation(this, quartX, quartY, quartZ));
         throw new ReportedException(report);
      }
   }

   public void fillBiomesFromNoise(final BiomeResolver biomeResolver, final Climate.Sampler sampler) {
      ChunkPos pos = this.getPos();
      // 🔧 256bit 坐标链（宽化生成）：quart 真值 long（原 saturateToInt 折叠到边界群系）
      long quartMinX = pos.getMinBlockX() >> 2;
      long quartMinZ = pos.getMinBlockZ() >> 2;
      LevelHeightAccessor heightAccessor = this.getHeightAccessorForGeneration();

      for (int sectionY = heightAccessor.getMinSectionY(); sectionY <= heightAccessor.getMaxSectionY(); sectionY++) {
         LevelChunkSection section = this.getSection(this.getSectionIndexFromSectionY(sectionY));
         int quartMinY = QuartPos.fromSection(sectionY);
         section.fillBiomesFromNoise(biomeResolver, sampler, quartMinX, quartMinY, quartMinZ);
      }
   }

   public boolean hasAnyStructureReferences() {
      return !this.getAllReferences().isEmpty();
   }

   public @Nullable BelowZeroRetrogen getBelowZeroRetrogen() {
      return null;
   }

   public boolean isUpgrading() {
      return this.getBelowZeroRetrogen() != null;
   }

   public LevelHeightAccessor getHeightAccessorForGeneration() {
      final int bandMin = this.generationBandMinY;
      if (bandMin != Integer.MIN_VALUE) {
         LevelHeightAccessor band = this.bandHeightAccessor;
         if (band == null) {
            final int bandMax = this.generationBandMaxY;
            band = new LevelHeightAccessor() {
               @Override
               public int getHeight() {
                  return (bandMax - bandMin + 1) * 16;
               }

               @Override
               public int getMinY() {
                  return bandMin * 16;
               }

               @Override
               public int getMinSectionY() {
                  return bandMin;
               }

               @Override
               public int getMaxSectionY() {
                  return bandMax;
               }
            };
            this.bandHeightAccessor = band;
         }

         return band;
      } else {
         if (this.windowedHeightAccessor == null) {
            this.windowedHeightAccessor = new LevelHeightAccessor() {
               @Override
               public int getHeight() {
                  return ChunkAccess.this.windowSections.length * 16;
               }

               @Override
               public int getMinY() {
                  return ChunkAccess.this.windowMinY * 16;
               }

               @Override
               public int getMinSectionY() {
                  return ChunkAccess.this.getWindowMinY();
               }

               @Override
               public int getMaxSectionY() {
                  return ChunkAccess.this.getWindowMaxY();
               }
            };
         }

         return this.windowedHeightAccessor;
      }
   }

   public void setGenerationBand(final int minSectionY, final int maxSectionY) {
      if (minSectionY > maxSectionY) {
         this.generationBandMinY = Integer.MIN_VALUE;
         this.generationBandMaxY = Integer.MIN_VALUE;
      } else {
         this.generationBandMinY = minSectionY;
         this.generationBandMaxY = maxSectionY;
      }

      this.bandHeightAccessor = null;
      this.noiseChunk = null;
   }

   public void clearGenerationBand() {
      this.setGenerationBand(Integer.MIN_VALUE, Integer.MIN_VALUE);
   }

   public boolean hasGenerationBand() {
      return this.generationBandMinY != Integer.MIN_VALUE;
   }

   public boolean isSectionGenerated(final int sectionY) {
      return this.generatedSectionYs.contains(sectionY);
   }

   public void markSectionGenerated(final int sectionY) {
      this.generatedSectionYs.add(sectionY);
   }

   public void markBandGenerated(final int minSectionY, final int maxSectionY) {
      for (int sy = minSectionY; sy <= maxSectionY; sy++) {
         this.generatedSectionYs.add(sy);
      }
   }

   public boolean isBandGenerated(final int minSectionY, final int maxSectionY) {
      for (int sy = minSectionY; sy <= maxSectionY; sy++) {
         if (!this.generatedSectionYs.contains(sy)) {
            return false;
         }
      }

      return true;
   }

   public void initializeLightSources() {
      this.skyLightSources.fillFrom(this);
   }

   @Override
   public ChunkSkyLightSources getSkyLightSources() {
      return this.skyLightSources;
   }

   public static ProblemReporter.PathElement problemPath(final ChunkPos pos) {
      return new ChunkAccess.ChunkPathElement(pos);
   }

   public ProblemReporter.PathElement problemPath() {
      return problemPath(this.getPos());
   }

   private record ChunkPathElement(ChunkPos pos) implements ProblemReporter.PathElement {
      @Override
      public String get() {
         return "chunk@" + this.pos;
      }
   }

   public record PackedTicks(List<SavedTick<Block>> blocks, List<SavedTick<Fluid>> fluids) {
   }
}
