package cloudskinloader.bootstrap.installer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.zip.ZipFile;
import org.junit.Test;
import static org.junit.Assert.*;

/** Uses the actual installer with only its embedded input resources replaced by tiny fixtures. */
public class CommonJarInstallerPublicationTest {
    private static final String INSTALLER = "cloudskinloader.bootstrap.installer.CommonJarInstaller";

    @Test public void publishedNameContainsTheHashOfItsCompleteBytes() throws Exception {
        Path directory = Files.createTempDirectory("csl-content-name");
        Path jar = release(loader("one", "<mappings/>", null, null), directory);
        String digest = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(jar)));
        assertEquals("CloudSkinLoader-Common-" + digest + ".jar", jar.getFileName().toString());
    }

    @Test public void aSecondReleaseCannotTruncateAnAlreadyReturnedPath() throws Exception {
        Path directory = Files.createTempDirectory("csl-publish-reader");
        Path first = release(loader("one", "<mappings/>", null, null), directory);
        byte[] original = Files.readAllBytes(first);
        CountDownLatch preparing = new CountDownLatch(1), proceed = new CountDownLatch(1);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        Future<Path> second = worker.submit(() -> release(loader("one", "<mappings/>", preparing, proceed), directory));
        try {
            assertTrue("Second release did not reach parser", preparing.await(10, TimeUnit.SECONDS));
            assertArrayEquals("The published JAR must remain intact while another release prepares", original, Files.readAllBytes(first));
            try (ZipFile jar = new ZipFile(first.toFile())) { assertNotNull(jar.getEntry("fixture.txt")); }
        } finally {
            proceed.countDown();
            second.get(10, TimeUnit.SECONDS);
            worker.shutdownNow();
        }
    }

    @Test public void differentPayloadsKeepBothPublishedPathsReadable() throws Exception {
        Path directory = Files.createTempDirectory("csl-publish-generations");
        Path first = release(loader("one", "<mappings/>", null, null), directory);
        byte[] original = Files.readAllBytes(first);
        Path second = release(loader("two", "<mappings/>", null, null), directory);
        assertNotEquals(first, second);
        assertArrayEquals(original, Files.readAllBytes(first));
        assertEquals("one", content(first)); assertEquals("two", content(second));
    }

    @Test public void identicalPayloadsReuseTheSameImmutablePath() throws Exception {
        Path directory = Files.createTempDirectory("csl-publish-reuse");
        Path first = release(loader("same", "<mappings/>", null, null), directory);
        byte[] original = Files.readAllBytes(first);
        Path second = release(loader("same", "<mappings/>", null, null), directory);
        assertEquals(first, second); assertArrayEquals(original, Files.readAllBytes(first));
    }

    @Test public void remappedBytesDoNotDependOnTheWallClock() throws Exception {
        Path directory = Files.createTempDirectory("csl-publish-clock");
        Path first = release(loader("same", "<mappings/>", null, null), directory);
        byte[] original = Files.readAllBytes(first);
        Thread.sleep(2100); // ZIP timestamps have two-second resolution.
        Path second = release(loader("same", "<mappings/>", null, null), directory);
        assertArrayEquals("The same remapped input must keep the same content identity", original, Files.readAllBytes(second));
    }

    @Test public void mappingFailureLeavesExistingJarAndNoTemporaryFile() throws Exception {
        Path directory = Files.createTempDirectory("csl-publish-failure");
        Path first = release(loader("one", "<mappings/>", null, null), directory);
        byte[] original = Files.readAllBytes(first);
        try { release(loader("two", "not-xml", null, null), directory); fail("Invalid mapping must fail"); }
        catch (Exception expected) { /* Failure must not expose partial final bytes. */ }
        assertArrayEquals(original, Files.readAllBytes(first));
        try (var files = Files.list(first.getParent())) {
            assertFalse(files.anyMatch(path -> path.getFileName().toString().endsWith(".tmp")));
        }
    }

    @Test public void corruptedContentAddressIsRejectedInsteadOfOverwritten() throws Exception {
        Path directory = Files.createTempDirectory("csl-publish-corrupt");
        Path first = release(loader("one", "<mappings/>", null, null), directory);
        byte[] bad = {1, 2, 3}; Files.write(first, bad);
        try { release(loader("one", "<mappings/>", null, null), directory); fail("Corrupt immutable content must be rejected"); }
        catch (java.io.IOException expected) { assertArrayEquals(bad, Files.readAllBytes(first)); }
    }

    @Test public void extractionPreservesTheMultiReleaseManifest() throws Exception {
        Path jar = release(loader("one", "<mappings/>", null, null), Files.createTempDirectory("csl-publish-manifest"));
        try (java.util.jar.JarFile file = new java.util.jar.JarFile(jar.toFile())) {
            assertEquals("true", file.getManifest().getMainAttributes().getValue("Multi-Release"));
        }
    }

    private static String content(Path jar) throws Exception {
        try (ZipFile zip = new ZipFile(jar.toFile()); InputStream stream = zip.getInputStream(zip.getEntry("fixture.txt"))) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static Path release(ClassLoader loader, Path directory) throws Exception {
        try {
            return (Path) Class.forName(INSTALLER, true, loader).getMethod("releaseCommonJar", Path.class, String.class).invoke(null, directory, "official");
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof Exception exception) throw exception;
            throw failure;
        }
    }

    private static ClassLoader loader(String payload, String mapping, CountDownLatch preparing, CountDownLatch proceed) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Manifest manifest = new Manifest(); manifest.getMainAttributes().put(Attributes.Name.MANIFEST_VERSION, "1.0");
        manifest.getMainAttributes().putValue("Multi-Release", "true");
        try (JarOutputStream jar = new JarOutputStream(bytes)) {
            JarEntry manifestEntry = new JarEntry("META-INF/MANIFEST.MF"); manifestEntry.setTime(0);
            jar.putNextEntry(manifestEntry); manifest.write(jar); jar.closeEntry();
            JarEntry entry = new JarEntry("fixture.txt"); entry.setTime(0);
            jar.putNextEntry(entry); jar.write(payload.getBytes(StandardCharsets.UTF_8)); jar.closeEntry();
        }
        byte[] fixture = bytes.toByteArray();
        return new ClassLoader(CommonJarInstallerPublicationTest.class.getClassLoader()) {
            @Override protected synchronized Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (!name.startsWith("cloudskinloader.bootstrap.installer.") || name.startsWith(CommonJarInstallerPublicationTest.class.getName())) return super.loadClass(name, resolve);
                Class<?> found = findLoadedClass(name);
                if (found == null) {
                    try (InputStream stream = getParent().getResourceAsStream(name.replace('.', '/') + ".class")) {
                        if (stream == null) throw new ClassNotFoundException(name);
                        byte[] input = stream.readAllBytes(); found = defineClass(name, input, 0, input.length);
                    } catch (java.io.IOException failure) { throw new ClassNotFoundException(name, failure); }
                }
                if (resolve) resolveClass(found); return found;
            }
            @Override public InputStream getResourceAsStream(String name) {
                if (name.equals("META-INF/jar-jar/CloudSkinLoader-Common.jar")) return new ByteArrayInputStream(fixture);
                if (name.equals("cloudskinloader/mapping.xml")) return new ByteArrayInputStream(mapping.getBytes(StandardCharsets.UTF_8)) {
                    private boolean gated;
                    private void gate() {
                        if (gated || preparing == null) return; gated = true; preparing.countDown();
                        try { if (!proceed.await(10, TimeUnit.SECONDS)) throw new AssertionError("Parser gate timed out"); }
                        catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new AssertionError(failure); }
                    }
                    @Override public synchronized int read() { gate(); return super.read(); }
                    @Override public synchronized int read(byte[] output, int offset, int length) { gate(); return super.read(output, offset, length); }
                };
                return super.getResourceAsStream(name);
            }
        };
    }
}
