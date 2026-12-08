package cloudskinloader.loader;

import com.mojang.authlib.GameProfile;
import com.sun.nio.file.ExtendedOpenOption;
import cloudskinloader.CustomSkinLoader;
import cloudskinloader.config.SkinSiteProfile;
import cloudskinloader.plugin.ICustomSkinLoaderPlugin;
import cloudskinloader.profile.UserProfile;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

/** Real local-loader reads; the API fixture only observes file-handle ownership. */
public class JsonAPILoaderLocalFileTest {
    private Path directory;
    private Path file;

    @Before public void createLocalProfile() throws Exception {
        assertNotNull(CustomSkinLoader.config);
        directory = Files.createTempDirectory(CustomSkinLoader.DATA_DIR.toPath(), "json-close-");
        file = directory.resolve("player.json");
        Files.writeString(file, "{}", StandardCharsets.UTF_8);
        assertFileClosed();
    }

    @After public void cleanupFixture() throws Exception {
        if (file != null) Files.deleteIfExists(file);
        if (directory != null) Files.deleteIfExists(directory);
    }

    @Test public void detectorDistinguishesAnOpenInputFromAClosedFile() throws Exception {
        try (InputStream input = Files.newInputStream(file)) {
            assertEquals('{', input.read());
            assertTrue("The test must actually detect an open read handle", hasReadHandle());
        }
        assertFileClosed();
    }

    @Test public void successfulReadClosesFileBeforeCallingTheApi() throws Exception {
        UserProfile expected = new UserProfile(); expected.skinUrl = "https://example.invalid/local.json.png";
        assertSame(expected, loader(() -> { assertFileClosed(); return expected; }).loadProfile(site(), player()));
        assertFileClosed();
    }

    @Test public void malformedJsonDoesNotRetainTheFileHandle() throws Exception {
        Files.writeString(file, "{", StandardCharsets.UTF_8);
        try {
            loader(() -> { fail("Malformed JSON must be rejected before API processing"); return null; }).loadProfile(site(), player());
            fail("Expected invalid JSON to fail");
        } catch (com.google.gson.JsonParseException expected) { assertFileClosed(); }
    }

    @Test public void anApiFailureDoesNotRetainTheFileHandle() throws Exception {
        IllegalStateException expected = new IllegalStateException("controlled API failure");
        try {
            loader(() -> { assertFileClosed(); throw expected; }).loadProfile(site(), player());
            fail("Expected API processing to fail");
        } catch (IllegalStateException actual) {
            assertSame(expected, actual); assertFileClosed();
        }
    }

    private JsonAPILoader loader(CheckedProfile profile) {
        String relative = CustomSkinLoader.DATA_DIR.toPath().toAbsolutePath().normalize().relativize(file.toAbsolutePath().normalize()).toString();
        return new JsonAPILoader(new JsonAPILoader.IJsonAPI() {
            @Override public List<ICustomSkinLoaderPlugin.IDefaultProfile> getDefaultProfiles(JsonAPILoader loader) { return List.of(); }
            @Override public String toJsonUrl(String root, String username) { return relative; }
            @Override public UserProfile toUserProfile(String root, String json, boolean local) {
                assertTrue("This must exercise the local-file branch", local);
                try { return profile.get(); } catch (IOException failure) { throw new AssertionError(failure); }
            }
            @Override public String getName() { return "LocalFileCloseFixture"; }
        });
    }

    private SkinSiteProfile site() { SkinSiteProfile site = new SkinSiteProfile(); site.root = "LocalSkin/"; return site; }
    private GameProfile player() { return new GameProfile(UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa"), "LocalCloseFixture"); }
    private void assertFileClosed() throws IOException { assertFalse("The local JSON input handle must already be closed", hasReadHandle()); }

    private boolean hasReadHandle() throws IOException {
        if (System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("windows")) {
            try (FileChannel ignored = FileChannel.open(file, StandardOpenOption.READ, ExtendedOpenOption.NOSHARE_READ,
                    ExtendedOpenOption.NOSHARE_WRITE, ExtendedOpenOption.NOSHARE_DELETE)) {
                return false;
            } catch (java.nio.file.FileSystemException sharingViolation) { return true; }
        }
        Path descriptors = Path.of("/proc/self/fd");
        if (!Files.isDirectory(descriptors)) throw new IOException("The file-handle regression requires Windows sharing checks or Linux /proc/self/fd");
        Path actual = file.toRealPath();
        try (var paths = Files.list(descriptors)) {
            for (Path descriptor : paths.toList()) {
                try { if (Files.readSymbolicLink(descriptor).equals(actual)) return true; }
                catch (java.nio.file.NoSuchFileException closedDuringEnumeration) { /* A descriptor may close during enumeration. */ }
            }
        }
        return false;
    }

    @FunctionalInterface private interface CheckedProfile { UserProfile get() throws IOException; }
}
