package net.minecraft.world.level.levelgen.structure;

import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.ColorResolver;
import net.minecraft.world.level.EntityGetter;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkSource;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.ticks.ScheduledTick;
import net.minecraft.world.ticks.TickPriority;

/**
 * 🔧 256bit 坐标链（Structure 锚点平移宽化生成）：世界坐标平移包装。
 *
 * <p>结构 piece 的坐标全部是「局部锚点域」（相对 {@code ChunkPos(0,0)} 的小数值，永不溢出）；
 * 本包装把 piece 的查询/写入平移到真实世界域（局部 + 宽偏移），piece 类零改动。
 *
 * <p>平移方法（piece 实际使用的坐标接口）：方块读写/流体/方块实体/高度图/写入许可/声音/群系；
 * 其余方法直通（非坐标或 piece 未使用）。
 */
public final class OffsetWorldGenLevel implements WorldGenLevel {
    private final WorldGenLevel delegate;
    private final long offsetX;
    private final long offsetZ;

    public OffsetWorldGenLevel(final WorldGenLevel delegate, final long offsetX, final long offsetZ) {
        this.delegate = delegate;
        this.offsetX = offsetX;
        this.offsetZ = offsetZ;
    }

    private BlockPos shift(final BlockPos pos) {
        return BlockPos.of(pos.getXAsLong() + this.offsetX, pos.getY(), pos.getZAsLong() + this.offsetZ);
    }

    private long shiftX(final long x) {
        return x + this.offsetX;
    }

    private long shiftZ(final long z) {
        return z + this.offsetZ;
    }

    // ===== 坐标平移方法（piece 的写入/查询）=====

    @Override
    public BlockState getBlockState(final BlockPos pos) {
        return this.delegate.getBlockState(this.shift(pos));
    }

    @Override
    public boolean setBlock(final BlockPos pos, final BlockState state, final int flags) {
        return this.delegate.setBlock(this.shift(pos), state, flags);
    }

    @Override
    public boolean setBlock(final BlockPos pos, final BlockState state, final int flags, final int updateLimit) {
        return this.delegate.setBlock(this.shift(pos), state, flags, updateLimit);
    }

    @Override
    public boolean removeBlock(final BlockPos pos, final boolean isMoving) {
        return this.delegate.removeBlock(this.shift(pos), isMoving);
    }

    @Override
    public boolean destroyBlock(final BlockPos pos, final boolean drop, final Entity entity, final int limit) {
        return this.delegate.destroyBlock(this.shift(pos), drop, entity, limit);
    }

    @Override
    public FluidState getFluidState(final BlockPos pos) {
        return this.delegate.getFluidState(this.shift(pos));
    }

    @Override
    public BlockEntity getBlockEntity(final BlockPos pos) {
        return this.delegate.getBlockEntity(this.shift(pos));
    }

    @Override
    public int getHeight(final Heightmap.Types type, final int x, final int z) {
        return (int) this.delegate.getHeight(type, this.shiftX(x), this.shiftZ(z));
    }

    @Override
    public int getHeight(final Heightmap.Types type, final long x, final long z) {
        return this.delegate.getHeight(type, this.shiftX(x), this.shiftZ(z));
    }

    @Override
    public int getHeight(final Heightmap.Types type, final BlockPos pos) {
        return this.delegate.getHeight(type, this.shift(pos));
    }

    @Override
    public boolean ensureCanWrite(final BlockPos pos) {
        return this.delegate.ensureCanWrite(this.shift(pos));
    }

    @Override
    public Holder<Biome> getBiome(final BlockPos pos) {
        return this.delegate.getBiome(this.shift(pos));
    }

    @Override
    public Holder<Biome> getNoiseBiome(final long quartX, final long quartY, final long quartZ) {
        // 群系四分位：块域偏移换算 quart 域（offsetX 16 对齐 ⇒ 精确整除）
        return this.delegate.getNoiseBiome(quartX + (this.offsetX >> 2), quartY, quartZ + (this.offsetZ >> 2));
    }

    @Override
    public Holder<Biome> getUncachedNoiseBiome(final long quartX, final long quartY, final long quartZ) {
        return this.delegate.getUncachedNoiseBiome(quartX + (this.offsetX >> 2), quartY, quartZ + (this.offsetZ >> 2));
    }

    @Override
    public net.minecraft.world.level.lighting.LevelLightEngine getLightEngine() {
        // ⚠ 直通：光照查询未平移（piece 不做光照查询；如需可后续加 shift）
        return this.delegate.getLightEngine();
    }

    @Override
    public net.minecraft.world.level.border.WorldBorder getWorldBorder() {
        // ⚠ 直通：piece 的方块写入不查 border；碰撞查询由 BlockCollisions（load=false）兜底
        return this.delegate.getWorldBorder();
    }

    @Override
    public boolean isFluidAtPosition(final BlockPos pos, final Predicate<FluidState> predicate) {
        return this.delegate.isFluidAtPosition(this.shift(pos), predicate);
    }

    @Override
    public boolean isStateAtPosition(final BlockPos pos, final Predicate<BlockState> predicate) {
        return this.delegate.isStateAtPosition(this.shift(pos), predicate);
    }

    @Override
    public void playSound(final Entity source, final BlockPos pos, final SoundEvent sound, final SoundSource category, final float volume, final float pitch) {
        this.delegate.playSound(source, this.shift(pos), sound, category, volume, pitch);
    }

    @Override
    public void levelEvent(final Entity entity, final int eventId, final BlockPos pos, final int data) {
        this.delegate.levelEvent(entity, eventId, this.shift(pos), data);
    }

    @Override
    public void addParticle(final ParticleOptions options, final double x, final double y, final double z, final double xSpeed, final double ySpeed, final double zSpeed) {
        this.delegate.addParticle(options, this.shiftX((long) x), y, this.shiftZ((long) z), xSpeed, ySpeed, zSpeed);
    }

    // ===== 区块家族（piece 的跨界读取）=====

    @Override
    public ChunkAccess getChunk(final int chunkX, final int chunkZ, final ChunkStatus status, final boolean load) {
        long shiftedChunkX = this.shiftX((long) chunkX << 4) >> 4;
        long shiftedChunkZ = this.shiftZ((long) chunkZ << 4) >> 4;
        if (shiftedChunkX < -2147483648L || shiftedChunkX > 2147483647L || shiftedChunkZ < -2147483648L || shiftedChunkZ > 2147483647L) {
            return null;
        }
        return this.delegate.getChunk((int) shiftedChunkX, (int) shiftedChunkZ, status, load);
    }

    @Override
    public boolean hasChunk(final int chunkX, final int chunkZ) {
        long shiftedChunkX = this.shiftX((long) chunkX << 4) >> 4;
        long shiftedChunkZ = this.shiftZ((long) chunkZ << 4) >> 4;
        if (shiftedChunkX < -2147483648L || shiftedChunkX > 2147483647L || shiftedChunkZ < -2147483648L || shiftedChunkZ > 2147483647L) {
            return false;
        }
        return this.delegate.hasChunk((int) shiftedChunkX, (int) shiftedChunkZ);
    }

    // ===== 直通方法（非坐标语义）=====

    @Override
    public <T extends Entity> List<T> getEntities(final net.minecraft.world.level.entity.EntityTypeTest<Entity, T> type, final AABB box, final Predicate<? super T> predicate) {
        return this.delegate.getEntities(type, box, predicate);
    }

    @Override
    public List<Entity> getEntities(final Entity except, final AABB box, final Predicate<? super Entity> predicate) {
        return this.delegate.getEntities(except, box, predicate);
    }

    @Override
    public List<? extends Player> players() {
        return this.delegate.players();
    }

    @Override
    public long getSeed() {
        return this.delegate.getSeed();
    }

    @Override
    public RegistryAccess registryAccess() {
        return this.delegate.registryAccess();
    }

    @Override
    public MinecraftServer getServer() {
        return this.delegate.getServer();
    }

    @Override
    public ServerLevel getLevel() {
        // ⚠ 语义边界：返回真实 ServerLevel（未平移坐标系）——piece 不应使用
        return this.delegate.getLevel();
    }

    @Override
    public RandomSource getRandom() {
        return this.delegate.getRandom();
    }

    @Override
    public int getMinY() {
        return this.delegate.getMinY();
    }

    @Override
    public int getMaxY() {
        return this.delegate.getMaxY();
    }

    @Override
    public int getSeaLevel() {
        return this.delegate.getSeaLevel();
    }

    @Override
    public int getSkyDarken() {
        return this.delegate.getSkyDarken();
    }

    @Override
    public boolean isClientSide() {
        return this.delegate.isClientSide();
    }

    @Override
    public FeatureFlagSet enabledFeatures() {
        return this.delegate.enabledFeatures();
    }

    @Override
    public BiomeManager getBiomeManager() {
        return this.delegate.getBiomeManager();
    }

    @Override
    public net.minecraft.world.level.storage.LevelData getLevelData() {
        return this.delegate.getLevelData();
    }

    @Override
    public long nextSubTickCount() {
        return this.delegate.nextSubTickCount();
    }

    @Override
    public net.minecraft.world.ticks.LevelTickAccess<net.minecraft.world.level.block.Block> getBlockTicks() {
        return this.delegate.getBlockTicks();
    }

    @Override
    public net.minecraft.world.ticks.LevelTickAccess<net.minecraft.world.level.material.Fluid> getFluidTicks() {
        return this.delegate.getFluidTicks();
    }

    @Override
    public <T> ScheduledTick<T> createTick(final BlockPos pos, final T type, final int delay, final TickPriority priority) {
        return this.delegate.createTick(this.shift(pos), type, delay, priority);
    }

    @Override
    public <T> ScheduledTick<T> createTick(final BlockPos pos, final T type, final int delay) {
        return this.delegate.createTick(this.shift(pos), type, delay);
    }

    @Override
    public <T extends BlockEntity> java.util.Optional<T> getBlockEntity(final BlockPos pos, final BlockEntityType<T> type) {
        return this.delegate.getBlockEntity(this.shift(pos), type);
    }

    @Override
    public BlockPos getHeightmapPos(final Heightmap.Types type, final BlockPos pos) {
        // 🔧 XZ 保持局部域、Y 用平移后的高度查询（getHeight(Types,BlockPos) 已 shift）
        return BlockPos.of(pos.getXAsLong(), this.getHeight(type, pos), pos.getZAsLong());
    }

    @Override
    public DifficultyInstance getCurrentDifficultyAt(final BlockPos pos) {
        return this.delegate.getCurrentDifficultyAt(this.shift(pos));
    }

    @Override
    public net.minecraft.world.attribute.EnvironmentAttributeReader environmentAttributes() {
        return this.delegate.environmentAttributes();
    }

    @Override
    public DimensionType dimensionType() {
        return this.delegate.dimensionType();
    }

    @Override
    public ChunkSource getChunkSource() {
        return this.delegate.getChunkSource();
    }

    @Override
    public void gameEvent(final Holder<GameEvent> event, final Vec3 position, final GameEvent.Context context) {
        this.delegate.gameEvent(event, position, context);
    }
}
