package test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.lang.ref.Cleaner;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.FilePackResources;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackCompatibility;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.FallbackResourceManager;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.util.Unit;
import net.minecraft.world.flag.FeatureFlagSet;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PackResourceLifecycleTests {
    private static final Identifier RESOURCE = Identifier.fromNamespaceAndPath("test", "value.txt");
    private static final PackLocationInfo LOCATION = new PackLocationInfo("zip-test", Component.literal("test"), PackSource.DEFAULT, Optional.empty());

    @TempDir
    Path tempDir;

    @Test
    void reloadClosesZipSharedByPrimaryAndOverlay() throws Exception {
        Path zip = createPack();
        var supplier = new FilePackResources.FileResourcesSupplier(zip);
        var metadata = new Pack.Metadata(LOCATION.title(), PackCompatibility.COMPATIBLE, FeatureFlagSet.of(), List.of("overlay"));
        try (var manager = new ReloadableResourceManager(PackType.SERVER_DATA)) {
            manager.createReload(Runnable::run, Runnable::run, CompletableFuture.completedFuture(Unit.INSTANCE), List.of(supplier.openFull(LOCATION, metadata)))
                .done().join();
            Resource resource = manager.getResource(RESOURCE).orElseThrow();
            try (InputStream stream = resource.open()) {
                assertEquals("overlay", new String(stream.readAllBytes(), StandardCharsets.UTF_8));
            }
            manager.createReload(Runnable::run, Runnable::run, CompletableFuture.completedFuture(Unit.INSTANCE), List.of()).done().join();
            assertThrows(IllegalStateException.class, resource::open);
            Files.move(zip, this.tempDir.resolve("moved.zip"));
        }
    }

    @Test
    void failedZipOpenRemainsUnavailableUntilPackIsReopened() throws Exception {
        Path zip = this.tempDir.resolve("pack.zip");
        Files.writeString(zip, "invalid zip");
        var supplier = new FilePackResources.FileResourcesSupplier(zip);
        try (var pack = supplier.openPrimary(LOCATION)) {
            assertNull(pack.getResource(PackType.SERVER_DATA, RESOURCE));
            createPack();
            assertNull(pack.getResource(PackType.SERVER_DATA, RESOURCE));
        }
        try (var pack = supplier.openPrimary(LOCATION); InputStream stream = pack.getResource(PackType.SERVER_DATA, RESOURCE).get()) {
            assertEquals("primary", new String(stream.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    @Test
    void cleanerReportsUnclosedStreamWithResourceAndPackNames() throws Exception {
        Logger logger = (Logger)LogManager.getLogger(FallbackResourceManager.class);
        Level originalLevel = logger.getLevel();
        List<String> warnings = new ArrayList<>();
        var appender = new AbstractAppender("resource-leak-test", null, null, true, org.apache.logging.log4j.core.config.Property.EMPTY_ARRAY) {
            @Override
            public void append(final LogEvent event) {
                if (event.getLevel() == Level.WARN) {
                    warnings.add(event.getMessage().getFormattedMessage());
                }
            }
        };
        appender.start();
        logger.addAppender(appender);
        logger.setLevel(Level.DEBUG);
        try (var pack = new FilePackResources.FileResourcesSupplier(createPack()).openPrimary(LOCATION)) {
            var manager = new FallbackResourceManager(PackType.SERVER_DATA, RESOURCE.getNamespace());
            manager.push(pack);
            Resource resource = manager.getResource(RESOURCE).orElseThrow();
            try (InputStream stream = resource.open()) {
                stream.close();
                triggerCleanup(stream);
            }
            assertTrue(warnings.isEmpty());
            try (InputStream stream = resource.open()) {
                triggerCleanup(stream);
            }
            assertEquals(1, warnings.size());
            assertTrue(warnings.getFirst().contains("Leaked resource: 'test:value.txt' loaded from pack: 'zip-test'"));
            assertTrue(warnings.getFirst().contains("Stacktrace"));
        } finally {
            logger.setLevel(originalLevel);
            logger.removeAppender(appender);
            appender.stop();
        }
    }

    private static void triggerCleanup(final InputStream stream) throws ReflectiveOperationException {
        // 直接执行清理操作，避免测试依赖 GC 的调度。
        Field cleanable = stream.getClass().getDeclaredField("cleanable");
        cleanable.setAccessible(true);
        ((Cleaner.Cleanable)cleanable.get(stream)).clean();
    }

    private Path createPack() throws Exception {
        Path zip = this.tempDir.resolve("pack.zip");
        try (var output = new ZipOutputStream(Files.newOutputStream(zip))) {
            writeEntry(output, "data/test/value.txt", "primary");
            writeEntry(output, "overlay/data/test/value.txt", "overlay");
        }
        return zip;
    }

    private static void writeEntry(final ZipOutputStream output, final String path, final String content) throws Exception {
        output.putNextEntry(new ZipEntry(path));
        output.write(content.getBytes(StandardCharsets.UTF_8));
        output.closeEntry();
    }
}
