package cloudskinloader.config;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** 启动清理必须覆盖 HTTP、纹理和档案三类本地缓存目录。 */
public class StartupCacheClearTest {
    @Test
    public void clearsAllCacheRootsIndependently() throws Exception {
        Path root = Files.createTempDirectory("cloudskinloader-cache-clear-");
        try {
            Path http = Files.createDirectory(root.resolve("http"));
            Path textures = Files.createDirectory(root.resolve("textures"));
            Path profiles = Files.createDirectory(root.resolve("profiles"));
            Files.writeString(http.resolve("body"), "cached");
            Files.writeString(textures.resolve("skin.png"), "cached");
            Files.writeString(profiles.resolve("player.json"), "cached");

            Config.clearLocalCaches(http.toFile(), textures.toFile(), profiles.toFile());

            assertFalse(Files.exists(http));
            assertFalse(Files.exists(textures));
            assertFalse(Files.exists(profiles));
        } finally {
            if (Files.exists(root)) {
                try (var paths = Files.walk(root)) {
                    paths.sorted((left, right) -> right.compareTo(left)).forEach(path -> {
                        try { Files.deleteIfExists(path); } catch (Exception ignored) { }
                    });
                }
            }
        }
    }

    @Test
    public void oneUnavailableRootDoesNotPreventOtherRootsFromBeingCleared() throws Exception {
        Path root = Files.createTempDirectory("cloudskinloader-cache-clear-partial-");
        try {
            Path unavailable = Files.writeString(root.resolve("not-a-directory"), "kept");
            Path textures = Files.createDirectory(root.resolve("textures"));
            Path profiles = Files.createDirectory(root.resolve("profiles"));
            Files.writeString(textures.resolve("skin.png"), "cached");
            Files.writeString(profiles.resolve("player.json"), "cached");

            Config.clearLocalCaches(unavailable.toFile(), textures.toFile(), profiles.toFile());

            assertTrue(Files.isRegularFile(unavailable));
            assertFalse(Files.exists(textures));
            assertFalse(Files.exists(profiles));
        } finally {
            if (Files.exists(root)) {
                try (var paths = Files.walk(root)) {
                    paths.sorted((left, right) -> right.compareTo(left)).forEach(path -> {
                        try { Files.deleteIfExists(path); } catch (Exception ignored) { }
                    });
                }
            }
        }
    }

}
