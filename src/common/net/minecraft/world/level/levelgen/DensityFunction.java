package net.minecraft.world.level.levelgen;

import com.mojang.serialization.Codec;
import net.MinecraftTools.Math.DynamicAccuracy.BigDecimal;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryFileCodec;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import org.jspecify.annotations.Nullable;

public interface DensityFunction {
   Codec<DensityFunction> CODEC = RegistryFileCodec.create(Registries.DENSITY_FUNCTION, DensityFunctions.DIRECT_CODEC).xmap(holder -> {
      return switch (holder) {
         case Holder.Direct<DensityFunction> direct -> (DensityFunction)direct.value();
         case Holder.Reference<DensityFunction> reference -> new DensityFunctions.HolderHolder(reference);
         default -> throw new MatchException(null, null);
      };
   }, value -> {
      return switch (value) {
         case DensityFunctions.HolderHolder(Holder<DensityFunction> function) -> function;
         default -> Holder.direct(value);
      };
   });

   double compute(final DensityFunction.FunctionContext context);

   void fillArray(final double[] output, final DensityFunction.ContextProvider contextProvider);

   DensityFunction mapChildren(final DensityFunction.Visitor visitor);

   default DensityFunction mapAll(final DensityFunction.Visitor visitor) {
      class RecursiveVisitor implements DensityFunction.Visitor {
         @Override
         public DensityFunction apply(final DensityFunction input) {
            return visitor.apply(input.mapChildren(this));
         }

         @Override
         public DensityFunction.NoiseHolder visitNoise(final DensityFunction.NoiseHolder noise) {
            return visitor.visitNoise(noise);
         }
      }

      return new RecursiveVisitor().apply(this);
   }

   double minValue();

   double maxValue();

   KeyDispatchDataCodec<? extends DensityFunction> codec();

   default DensityFunction clamp(final double min, final double max) {
      return new DensityFunctions.Clamp(this, min, max);
   }

   default DensityFunction abs() {
      return DensityFunctions.map(this, DensityFunctions.Mapped.Type.ABS);
   }

   default DensityFunction square() {
      return DensityFunctions.map(this, DensityFunctions.Mapped.Type.SQUARE);
   }

   default DensityFunction cube() {
      return DensityFunctions.map(this, DensityFunctions.Mapped.Type.CUBE);
   }

   default DensityFunction halfNegative() {
      return DensityFunctions.map(this, DensityFunctions.Mapped.Type.HALF_NEGATIVE);
   }

   default DensityFunction quarterNegative() {
      return DensityFunctions.map(this, DensityFunctions.Mapped.Type.QUARTER_NEGATIVE);
   }

   default DensityFunction invert() {
      return DensityFunctions.map(this, DensityFunctions.Mapped.Type.INVERT);
   }

   default DensityFunction squeeze() {
      return DensityFunctions.map(this, DensityFunctions.Mapped.Type.SQUEEZE);
   }

   interface ContextProvider {
      DensityFunction.FunctionContext forIndex(int index);

      void fillAllDirectly(double[] output, DensityFunction function);
   }

   interface FunctionContext {
      // 🔧 256bit 坐标链：采样坐标用 long（int 版在超 2^31 格时截断 ⇒ 密度场与插值网格错位）
      long blockX();

      int blockY();

      long blockZ();

      default long blockXAsLong() {
         return this.blockX();
      }

      default long blockZAsLong() {
         return this.blockZ();
      }

      default BigDecimal blockXExact() {
         return BigDecimal.valueOf(this.blockX());
      }

      default BigDecimal blockYExact() {
         return BigDecimal.valueOf(this.blockY());
      }

      default BigDecimal blockZExact() {
         return BigDecimal.valueOf(this.blockZ());
      }
   }

   record NoiseHolder(Holder<NormalNoise.NoiseParameters> noiseData, @Nullable NormalNoise noise) {
      public static final Codec<DensityFunction.NoiseHolder> CODEC = NormalNoise.NoiseParameters.CODEC
         .xmap(data -> new DensityFunction.NoiseHolder((Holder<NormalNoise.NoiseParameters>)data, null), DensityFunction.NoiseHolder::noiseData);

      public NoiseHolder(final Holder<NormalNoise.NoiseParameters> noiseData) {
         this(noiseData, null);
      }

      public double getValue(final double x, final double y, final double z) {
         return this.noise == null ? 0.0 : this.noise.getValue(x, y, z);
      }

      public double getValueExact(final BigDecimal x, final BigDecimal y, final BigDecimal z) {
         return this.noise == null ? 0.0 : this.noise.getValueExact(x, y, z);
      }

      public double maxValue() {
         return this.noise == null ? 2.0 : this.noise.maxValue();
      }
   }

   interface SimpleFunction extends DensityFunction {
      @Override
      default void fillArray(final double[] output, final DensityFunction.ContextProvider contextProvider) {
         contextProvider.fillAllDirectly(output, this);
      }

      @Override
      default DensityFunction mapChildren(final DensityFunction.Visitor visitor) {
         return this;
      }
   }

   record SinglePointContext(long blockX, int blockY, long blockZ) implements DensityFunction.FunctionContext {
      public static DensityFunction.FunctionContext at(final long x, final int y, final long z) {
         // 🔧 256bit 坐标链：long 坐标直存（原先超 int 时另建 WidePointContext，现在记录本身就是 long）
         return new DensityFunction.SinglePointContext(x, y, z);
      }

      private record WidePointContext(long blockXAsLong, int blockY, long blockZAsLong) implements DensityFunction.FunctionContext {
         @Override
         public long blockX() {
            return this.blockXAsLong;
         }

         @Override
         public long blockZ() {
            return this.blockZAsLong;
         }

         @Override
         public BigDecimal blockXExact() {
            return BigDecimal.valueOf(this.blockXAsLong);
         }

         @Override
         public BigDecimal blockZExact() {
            return BigDecimal.valueOf(this.blockZAsLong);
         }
      }
   }

   interface Visitor {
      DensityFunction apply(DensityFunction input);

      default DensityFunction.NoiseHolder visitNoise(final DensityFunction.NoiseHolder noise) {
         return noise;
      }
   }
}
