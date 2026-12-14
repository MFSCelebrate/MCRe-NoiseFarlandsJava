package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.SharedConstants;
import net.minecraft.data.PackOutput;
import net.minecraft.data.recipes.packs.VanillaRecipeProvider;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RecipeAdvancementTests {
    @Test
    void generatesSameRootAndChildAdvancements(@TempDir final Path output) throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        Set<Path> checked = Set.of(
            Path.of("data/minecraft/advancement/recipes/root.json"),
            Path.of("data/minecraft/advancement/recipes/building_blocks/oak_planks.json")
        );
        Map<Path, JsonElement> generated = new ConcurrentHashMap<>();
        var runner = new VanillaRecipeProvider.Runner(new PackOutput(output), CompletableFuture.completedFuture(VanillaRegistries.createLookup()));
        runner.run((path, input, hash) -> {
            Path relative = output.relativize(path);
            if (checked.contains(relative)) {
                generated.put(relative, JsonParser.parseString(new String(input, StandardCharsets.UTF_8)));
            }
        }).join();
        for (Path relative : checked) {
            String resource = "/" + relative.toString().replace('\\', '/');
            try (InputStream bundled = this.getClass().getResourceAsStream(resource)) {
                assertNotNull(bundled, resource);
                assertEquals(JsonParser.parseReader(new InputStreamReader(bundled, StandardCharsets.UTF_8)), generated.get(relative), resource);
            }
        }
    }
}
