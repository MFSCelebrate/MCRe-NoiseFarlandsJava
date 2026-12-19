package net.minecraft.world.level.chunk;

import net.minecraft.core.SectionPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import org.jspecify.annotations.Nullable;

public interface LightChunkGetter {
   @Nullable LightChunk getChunkForLighting(final int x, final int z);

   /** 🔧 2^35 突破：宽区块坐标版（2^31 区块外的光照查询）。 */
   default @Nullable LightChunk getChunkForLighting(final long x, final long z) {
      return this.getChunkForLighting(new ChunkPos(x, z));
   }

   default @Nullable LightChunk getChunkForLighting(final ChunkPos pos) {
      // 🔧 2^35 突破：宽区块坐标（原 fitsInIntBlockCoordinates 防护在 2^31 区块外返回 null ⇒ 光照失效）
        return this.getChunkForLighting(pos.x(), pos.z());
   }

   default void onLightUpdate(final LightLayer layer, final SectionPos pos) {
   }

   BlockGetter getLevel();
}
