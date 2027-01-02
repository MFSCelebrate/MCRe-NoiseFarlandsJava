package net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** 🔧 Perlite 数据表逐位转译：bedrock/ClimatePoints.cpp 的 kClimateBoxes。
 *  数据文件 = src/resources/bedrockgen/climate_boxes.txt（每行 12 个 int16 边界 + biome 索引，空格分隔），
 *  运行时从 classpath 解析（7594 行超出 Java 字节码单方法上限，故不内联为数组字面量）。 */
public final class BedrockClimateBoxes {
    private BedrockClimateBoxes() {
    }

    public static final int COLS = 13;
    public static final int[][] BOXES;

    static {
        int[][] parsed;
        try (InputStream in = BedrockClimateBoxes.class.getResourceAsStream("/bedrockgen/climate_boxes.txt")) {
            if (in == null) {
                throw new IllegalStateException("bedrockgen/climate_boxes.txt missing on classpath");
            }
            final java.util.List<int[]> rows = new java.util.ArrayList<>();
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.US_ASCII))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    final String t = line.trim();
                    if (t.isEmpty()) {
                        continue;
                    }
                    final String[] parts = t.split(" ");
                    final int[] row = new int[COLS];
                    for (int i = 0; i < COLS; i++) {
                        row[i] = Integer.parseInt(parts[i]);
                    }
                    rows.add(row);
                }
            }
            parsed = rows.toArray(new int[0][]);
        } catch (final Exception e) {
            throw new IllegalStateException("failed to load climate boxes", e);
        }
        BOXES = parsed;
    }

    public static int count() {
        return BOXES.length;
    }
}
