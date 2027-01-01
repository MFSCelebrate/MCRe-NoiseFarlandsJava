package net.minecraft.world.level;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableList.Builder;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.Map.Entry;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.StructureAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureCheck;
import net.minecraft.world.level.levelgen.structure.StructureCheckResult;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import org.jspecify.annotations.Nullable;

public class StructureManager {
    private final LevelAccessor level;
    private final WorldOptions worldOptions;
    private final StructureCheck structureCheck;

    public StructureManager(final LevelAccessor level, final WorldOptions worldOptions, final StructureCheck structureCheck) {
        this.level = level;
        this.worldOptions = worldOptions;
        this.structureCheck = structureCheck;
    }

    public StructureManager forWorldGenRegion(final WorldGenRegion region) {
        if (region.getLevel() != this.level) {
            throw new IllegalStateException("Using invalid structure manager (source level: " + region.getLevel() + ", region: " + region);
        } else {
            return new StructureManager(region, this.worldOptions, this.structureCheck);
        }
    }

    public List<StructureStart> startsForStructure(final ChunkPos pos, final Predicate<Structure> matcher) {
        // 🔧 2^35 突破：四参 long 查询（原 (int) 强转在 2^31 区块处镜像 ⇒ getChunk 返回 null ⇒ NPE）
        // 🔧 MCRe：极端坐标（2^63 附近）区块未加载 / 加载失败时 getChunk 返回 null ——
        //    玩家 tick 的 advancement 位置谓词（LocationPredicate.matches → getStructureWithPieceAt）会走到这里
        final ChunkAccess chunk = this.level.getChunk(pos.x(), pos.z(), ChunkStatus.STRUCTURE_REFERENCES, false);
        if (chunk == null) {
            return ImmutableList.of();
        }
        Map<Structure, Set<ChunkPos>> allReferences = chunk.getAllReferences();
        Builder<StructureStart> result = ImmutableList.builder();

        for (Entry<Structure, Set<ChunkPos>> entry : allReferences.entrySet()) {
            Structure structure = entry.getKey();
            if (matcher.test(structure)) {
                this.fillStartsForStructure(structure, entry.getValue(), result::add);
            }
        }

        return result.build();
    }

    public List<StructureStart> startsForStructure(final SectionPos pos, final Structure structure) {
        // 🔧 2^35 突破：wide section 的 x()/z() 走 toIntExact 抛异常——long 四参查询
        final ChunkAccess chunk = this.level.getChunk(pos.xExact().toLong(), pos.zExact().toLong(), ChunkStatus.STRUCTURE_REFERENCES, false);
        if (chunk == null) {
            return ImmutableList.of();
        }
        Set<ChunkPos> referencesForStructure = chunk.getReferencesForStructure(structure);
        Builder<StructureStart> result = ImmutableList.builder();
        this.fillStartsForStructure(structure, referencesForStructure, result::add);
        return result.build();
    }

    public void fillStartsForStructure(final Structure structure, final Set<ChunkPos> referencesForStructure, final Consumer<StructureStart> consumer) {
        for (ChunkPos key : referencesForStructure) {
            // 🔧 2^35 突破：宽区块坐标（原 (int) 强转在 2^31 区块外镜像）
            SectionPos sectionPos = SectionPos.of(key.x(), this.level.getMinSectionY(), key.z());
            // 🔧 2^35 突破：chunk() 宽安全访问器（wide 的 x() toIntExact 抛）
            final ChunkAccess startChunk = this.level.getChunk(sectionPos.xExact().toLong(), sectionPos.zExact().toLong(), ChunkStatus.STRUCTURE_STARTS, true);
            if (startChunk == null) {
                continue;
            }
            StructureStart start = this.getStartForStructure(sectionPos, structure, startChunk);
            if (start != null && start.isValid()) {
                consumer.accept(start);
            }
        }
    }

    public @Nullable StructureStart getStartForStructure(final SectionPos pos, final Structure structure, final StructureAccess chunk) {
        return chunk.getStartForStructure(structure);
    }

    public void setStartForStructure(final SectionPos pos, final Structure structure, final StructureStart start, final StructureAccess chunk) {
        chunk.setStartForStructure(structure, start);
    }

    public void addReferenceForStructure(final SectionPos pos, final Structure structure, final ChunkPos reference, final StructureAccess chunk) {
        chunk.addReferenceForStructure(structure, reference);
    }

    public boolean shouldGenerateStructures() {
        return this.worldOptions.generateStructures();
    }

    public StructureStart getStructureAt(final BlockPos blockPos, final Structure structure) {
        for (StructureStart structureStart : this.startsForStructure(SectionPos.of(blockPos), structure)) {
            if (structureStart.getBoundingBox().isInside(blockPos)) {
                return structureStart;
            }
        }

        return StructureStart.INVALID_START;
    }

    public StructureStart getStructureWithPieceAt(final BlockPos blockPos, final TagKey<Structure> structureTag) {
        return this.getStructureWithPieceAt(blockPos, structure -> structure.is(structureTag));
    }

    public StructureStart getStructureWithPieceAt(final BlockPos blockPos, final HolderSet<Structure> structures) {
        return this.getStructureWithPieceAt(blockPos, structures::contains);
    }

    public StructureStart getStructureWithPieceAt(final BlockPos blockPos, final Predicate<Holder<Structure>> predicate) {
        Registry<Structure> structures = this.registryAccess().lookupOrThrow(Registries.STRUCTURE);

        for (StructureStart structureStart : this.startsForStructure(
            ChunkPos.containing(blockPos), s -> structures.get(structures.getId(s)).map(predicate::test).orElse(false)
        )) {
            if (this.structureHasPieceAt(blockPos, structureStart)) {
                return structureStart;
            }
        }

        return StructureStart.INVALID_START;
    }

    public StructureStart getStructureWithPieceAt(final BlockPos blockPos, final Structure structure) {
        for (StructureStart structureStart : this.startsForStructure(SectionPos.of(blockPos), structure)) {
            if (this.structureHasPieceAt(blockPos, structureStart)) {
                return structureStart;
            }
        }

        return StructureStart.INVALID_START;
    }

    public boolean structureHasPieceAt(final BlockPos blockPos, final StructureStart structureStart) {
        for (StructurePiece piece : structureStart.getPieces()) {
            if (piece.getBoundingBox().isInside(blockPos)) {
                return true;
            }
        }

        return false;
    }

    public boolean hasAnyStructureAt(final BlockPos pos) {
        SectionPos sectionPos = SectionPos.of(pos);
        // 🔧 2^35 突破：chunk() 宽安全访问器
        final ChunkAccess chunk = this.level.getChunk(sectionPos.xExact().toLong(), sectionPos.zExact().toLong(), ChunkStatus.STRUCTURE_REFERENCES, false);
        return chunk != null && chunk.hasAnyStructureReferences();
    }

    public Map<Structure, Set<ChunkPos>> getAllStructuresAt(final BlockPos pos) {
        SectionPos sectionPos = SectionPos.of(pos);
        final ChunkAccess chunk = this.level.getChunk(sectionPos.xExact().toLong(), sectionPos.zExact().toLong(), ChunkStatus.STRUCTURE_REFERENCES, false);
        return chunk == null ? Map.of() : chunk.getAllReferences();
    }

    public StructureCheckResult checkStructurePresence(
        final ChunkPos pos, final Structure structure, final StructurePlacement placement, final boolean createReference
    ) {
        return this.structureCheck.checkStart(pos, structure, placement, createReference);
    }

    public void addReference(final StructureStart start) {
        start.addReference();
        this.structureCheck.incrementReference(start.getChunkPos(), start.getStructure());
    }

    public RegistryAccess registryAccess() {
        return this.level.registryAccess();
    }
}