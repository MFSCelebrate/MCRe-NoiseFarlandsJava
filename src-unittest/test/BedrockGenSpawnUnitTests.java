package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Queue;

import org.junit.jupiter.api.Test;

import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.fill.BedrockProtoChunk;
import net.MinecraftTools.terrain.pipeline.bedrockgen.overworld.terrain.BedrockOverworldBackend;

/**
 * 🔧 Perlite 移植逐位对照（阶段 4）：Overworld 主流程——SpawnColumn → FindSpawn → Build(cx,cz) 全链
 * （Biomes → Surfaces → Aquifer → NoiseChunk → fill → surface → carvers）方块哈希。
 * 参考：tmp/bedrock_ref/diag_findspawn.cpp → reference4.txt（seed=12345）。
 */
public class BedrockGenSpawnUnitTests {

    private static Queue<String[]> loadReference() throws Exception {
        final Queue<String[]> rows = new ArrayDeque<>();
        try (InputStream in = BedrockGenSpawnUnitTests.class.getResourceAsStream("/bedrockgen/reference4.txt")) {
            assertTrue(in != null, "reference4.txt missing on classpath");
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    final String t = line.trim();
                    if (!t.isEmpty() && t.startsWith("spawn")) {
                        rows.add(t.split(" "));
                    }
                }
            }
        }
        return rows;
    }

    private static void checkLong(final Queue<String[]> rows, final String tag, final long actual) {
        final String[] row = rows.poll();
        assertTrue(row != null, "reference exhausted at " + tag);
        assertEquals(tag, row[0] + " " + row[1], "tag mismatch");
        assertEquals("l", row[2], "type mismatch at " + tag);
        assertEquals(Long.parseLong(row[3]), actual, tag);
    }

    @Test
    public void spawnBitwiseAgainstPerliteReference() throws Exception {
        final Queue<String[]> ref = loadReference();
        final BedrockOverworldBackend backend = new BedrockOverworldBackend(12345);
        final int[] spawn = backend.findSpawn();
        checkLong(ref, "spawn x", spawn[0]);
        checkLong(ref, "spawn y", spawn[1]);
        checkLong(ref, "spawn z", spawn[2]);
        // 同一 chunk 的 Build 哈希（findSpawn 内部 Build 的同一 chunk）
        final BedrockOverworldBackend.Built built = backend.build(spawn[0] >> 4, spawn[2] >> 4);
        long h = 0xcbf29ce484222325L;
        for (final int b : built.blocks().blocks) {
            h = (h ^ b) * 0x100000001b3L;
        }
        checkLong(ref, "spawn hash", h);
        assertTrue(ref.isEmpty(), () -> "unconsumed reference rows, first = " + (ref.isEmpty() ? "-" : ref.peek()[0]));
    }
}
