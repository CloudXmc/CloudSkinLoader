package cloudskinloader.verification;

import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.datafixers.util.Function4;
import cloudskinloader.fake.FakeCapeBuffer;
import cloudskinloader.fake.itf.IFakeIResource;
import cloudskinloader.fake.itf.IFakeIResourceManager;
import cloudskinloader.fake.texture.FakeBufferedImage;
import cloudskinloader.fake.texture.FakeHttpTexture;
import cloudskinloader.fake.texture.FakeImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.AbstractMap;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.ReloadableTexture;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

/** CPU/owner-boundary regressions; these adapters are never installed in the mod. */
public class R3ElytraReloadRegressionTest {
    private static final int RED = 0xffff0000;
    private static final int BLUE = 0xff0000ff;
    private static final int GREEN = 0xff00ff00;
    private static final int SOLID = 0xff3478ab;

    @Before public void reset() throws Exception {
        NativeImage.ALLOCATIONS.clear();
        NativeImage.decodedWidth = 64; NativeImage.decodedHeight = 32; NativeImage.decodeFailure = null;
        Minecraft.getInstance().executor = Runnable::run;
        Minecraft.getInstance().resources = new StubResources();
        resetCache();
    }
    @After public void closeImages() {
        for (NativeImage image : NativeImage.ALLOCATIONS) image.close();
        Minecraft.getInstance().executor = Runnable::run;
    }

    @Test public void explicitElytraRetainsSolidWingPixels() throws Exception {
        checkRegistered(MinecraftProfileTexture.Type.ELYTRA, false);
    }
    @Test public void explicitCapeStillUsesCapeConversionAndWingFill() throws Exception {
        checkRegistered(MinecraftProfileTexture.Type.CAPE, true);
    }
    @Test public void independentElytraReloadDoesNotOpenDefaultWingResource() throws Exception {
        StubResources resources = new StubResources(); Minecraft.getInstance().resources = resources;
        FakeHttpTexture.V2 texture = register(MinecraftProfileTexture.Type.ELYTRA, false);
        for (int pass = 0; pass < 3; pass++) {
            TextureContents contents = texture.loadContents(null);
            try { assertWingPixels(contents.image, SOLID); } finally { contents.image.close(); }
        }
        assertEquals("Independent wings never consult cape fallback resources", 0, resources.opens.get());
    }
    @Test public void typeIsCapturedBeforeAsynchronousImageCompletion() throws Exception {
        FakeHttpTexture.V2 texture = register(MinecraftProfileTexture.Type.ELYTRA, true);
        TextureContents contents = texture.loadContents(null);
        try { assertWingPixels(contents.image, SOLID); } finally { contents.image.close(); }
    }
    @Test public void failedDownloadRestoresDefaultContext() throws Exception {
        IllegalStateException failure = new IllegalStateException("expected download failure");
        try {
            typedDownload((location, path, url, skin) -> { throw failure; }, MinecraftProfileTexture.Type.ELYTRA);
            fail("Expected original download failure");
        } catch (IllegalStateException expected) { assertSame(failure, expected); }
        // A later legacy caller has no explicit type and must retain its established cape behavior.
        FakeHttpTexture.V2 texture = registerLegacy();
        TextureContents contents = texture.loadContents(null);
        try { assertWingPixels(contents.image, 0); } finally { contents.image.close(); }
    }
    @Test public void nestedDownloadRestoresOuterType() throws Exception {
        AtomicReference<FakeHttpTexture.V2> captured = captureRegistrations();
        typedDownload((location, path, url, skin) -> {
            try {
                typedDownload((nestedLocation, nestedPath, nestedUrl, nestedSkin) ->
                    CompletableFuture.completedFuture(null), MinecraftProfileTexture.Type.CAPE);
                NativeImage input = solidInput();
                Function<NativeImage, CompletableFuture<?>> hook = FakeHttpTexture.V2.createTexture(image -> {
                    image.close(); return CompletableFuture.completedFuture(location);
                }, location, false);
                return cast(hook.apply(input));
            } catch (Exception failure) { throw new RuntimeException(failure); }
        }, MinecraftProfileTexture.Type.ELYTRA).join();
        TextureContents contents = captured.get().loadContents(null);
        try { assertWingPixels(contents.image, SOLID); } finally { contents.image.close(); }
    }
    @Test public void concurrentReloadNeverAcknowledgesNewGenerationWithOldPixels() throws Exception {
        PaintedResources resources = new PaintedResources(RED); Minecraft.getInstance().resources = resources;
        FakeCapeBuffer a = new FakeCapeBuffer(), b = new FakeCapeBuffer();
        checkAwt(a.parseUserSkin(new FakeBufferedImage(64, 32)), RED);
        checkAwt(b.parseUserSkin(new FakeBufferedImage(64, 32)), RED);
        resources.png = png(BLUE); resources.block = true;
        ExecutorService executor = Executors.newSingleThreadExecutor(r -> new Thread(r, "reload-A"));
        try {
            var pending = executor.submit(() -> a.parseUserSkin(new FakeBufferedImage(64, 32)));
            assertTrue("A reaches resource-open window", resources.entered.await(5, TimeUnit.SECONDS));
            // B must neither block on A nor combine the new generation with the previous pixels.
            checkAwt(b.parseUserSkin(new FakeBufferedImage(64, 32)), BLUE);
            resources.release.countDown();
            checkAwt(pending.get(5, TimeUnit.SECONDS), BLUE);
            checkAwt(new FakeCapeBuffer().parseUserSkin(new FakeBufferedImage(64, 32)), BLUE);
        } finally {
            resources.release.countDown(); executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
        assertEquals(resources.opens.get(), resources.closes.get());
    }
    @Test public void sequentialReloadPublishesEachNewResourceSnapshot() throws Exception {
        PaintedResources resources = new PaintedResources(RED); Minecraft.getInstance().resources = resources;
        FakeCapeBuffer parser = new FakeCapeBuffer();
        checkAwt(parser.parseUserSkin(new FakeBufferedImage(64, 32)), RED);
        resources.png = png(BLUE); checkAwt(parser.parseUserSkin(new FakeBufferedImage(64, 32)), BLUE);
        resources.png = png(GREEN); checkAwt(parser.parseUserSkin(new FakeBufferedImage(64, 32)), GREEN);
        assertEquals(3, resources.opens.get()); assertEquals(3, resources.closes.get());
    }

    @Test public void resourceSetChangeRefreshesEvenWhenNoOldParserSurvives() throws Exception {
        PaintedResources resources = new PaintedResources(RED); Minecraft.getInstance().resources = resources;
        checkAwt(new FakeCapeBuffer().parseUserSkin(new FakeBufferedImage(64, 32)), RED);
        resources.png = png(BLUE);
        checkAwt(new FakeCapeBuffer().parseUserSkin(new FakeBufferedImage(64, 32)), BLUE);
        assertEquals(2, resources.opens.get()); assertEquals(2, resources.closes.get());
    }

    @Test public void unchangedResourceSetDoesNotReloadForEveryParserPass() throws Exception {
        PaintedResources resources = new PaintedResources(RED); Minecraft.getInstance().resources = resources;
        FakeCapeBuffer parser = new FakeCapeBuffer();
        for (int pass=0;pass<3;pass++) checkAwt(parser.parseUserSkin(new FakeBufferedImage(64, 32)), RED);
        assertEquals(1, resources.opens.get()); assertEquals(1, resources.closes.get());
    }

    private static void checkRegistered(MinecraftProfileTexture.Type type, boolean cape) throws Exception {
        FakeHttpTexture.V2 texture = register(type, false);
        TextureContents contents = texture.loadContents(null);
        try { assertWingPixels(contents.image, cape ? 0 : SOLID); } finally { contents.image.close(); }
    }
    private static FakeHttpTexture.V2 register(MinecraftProfileTexture.Type type, boolean delayed) throws Exception {
        AtomicReference<FakeHttpTexture.V2> captured = captureRegistrations();
        AtomicReference<Function<NativeImage, CompletableFuture<?>>> pendingHook = new AtomicReference<>();
        CompletableFuture<AbstractMap.SimpleEntry<NativeImage, CompletableFuture<?>>> delayedResult = new CompletableFuture<>();
        CompletableFuture<?> result = typedDownload((location, path, url, skin) -> {
            Function<NativeImage, CompletableFuture<?>> hook = FakeHttpTexture.V2.createTexture(image -> {
                image.close(); return CompletableFuture.completedFuture(location);
            }, location, false);
            if (delayed) { pendingHook.set(hook); return delayedResult; }
            return cast(hook.apply(solidInput()));
        }, type);
        if (delayed) {
            CompletableFuture<?> finished = pendingHook.get().apply(solidInput());
            finished.join(); delayedResult.complete(null);
        }
        result.join(); assertNotNull("Texture registered", captured.get());
        return captured.get();
    }
    private static FakeHttpTexture.V2 registerLegacy() {
        AtomicReference<FakeHttpTexture.V2> captured = captureRegistrations();
        Identifier location = new Identifier("regression", "unclassified-cape");
        FakeHttpTexture.V2.createTexture(image -> { image.close(); return CompletableFuture.completedFuture(location); }, location, false)
            .apply(solidInput()).join();
        return captured.get();
    }
    private static AtomicReference<FakeHttpTexture.V2> captureRegistrations() {
        AtomicReference<FakeHttpTexture.V2> captured = new AtomicReference<>();
        Minecraft.getInstance().textures = new TextureManager() {
            @Override public void registerAndLoad(Identifier id, ReloadableTexture texture) { captured.set((FakeHttpTexture.V2) texture); }
        };
        return captured;
    }
    private static NativeImage solidInput() {
        NativeImage image = new NativeImage(64, 32, true); image.fillRect(0, 0, 64, 32, SOLID); return image;
    }
    @SuppressWarnings({"rawtypes", "unchecked"}) private static CompletableFuture<AbstractMap.SimpleEntry<NativeImage, CompletableFuture<?>>> cast(CompletableFuture<?> value) { return (CompletableFuture) value; }
    private static CompletableFuture<?> typedDownload(Function4<Identifier, Path, String, Boolean, CompletableFuture<AbstractMap.SimpleEntry<NativeImage, CompletableFuture<?>>>> original, MinecraftProfileTexture.Type type) throws Exception {
        try {
            Method method = FakeHttpTexture.V2.class.getMethod("downloadAndRegisterSkin", Function4.class, Identifier.class, Path.class, String.class, boolean.class, MinecraftProfileTexture.class, MinecraftProfileTexture.Type.class);
            try { return (CompletableFuture<?>) method.invoke(null, original, new Identifier("regression", "arbitrary-texture"), Path.of("unused"), "unused", false, null, type); }
            catch (InvocationTargetException failure) { if (failure.getCause() instanceof RuntimeException runtime) throw runtime; throw failure; }
        } catch (NoSuchMethodException previousRevision) {
            // The red phase still executes the actual old production path instead of failing compilation.
            return FakeHttpTexture.V2.downloadAndRegisterSkin(original, new Identifier("regression", "arbitrary-texture"), Path.of("unused"), "unused", false, null);
        }
    }
    private static void assertWingPixels(NativeImage image, int expected) {
        for (int x = 22; x < 46; x++) for (int y = 0; y < 22; y++) {
            if (y < 2 && (x < 24 || x >= 44)) continue;
            assertEquals("Wing pixel " + x + "," + y, expected, image.getPixelRGBA(x, y));
        }
    }
    private static void checkAwt(FakeImage image, int expected) {
        try {
            for (int x = 22; x < 46; x++) for (int y = 0; y < 22; y++) {
                if (y < 2 && (x < 24 || x >= 44)) continue;
                assertEquals("Wing pixel " + x + "," + y, expected, image.getRGBA(x, y));
            }
        } finally { image.close(); }
    }
    private static void resetCache() throws Exception {
        try {
            Field cache = FakeCapeBuffer.class.getDeclaredField("ELYTRA_CACHE"); cache.setAccessible(true);
            ((AtomicReference<?>) cache.get(null)).set(null);
        } catch (NoSuchFieldException previousRevision) {
            Field generation = FakeCapeBuffer.class.getDeclaredField("loadedGlobal"); generation.setAccessible(true); generation.setInt(null, 0);
            Field image = FakeCapeBuffer.class.getDeclaredField("elytraImage"); image.setAccessible(true); image.set(null, null);
        }
    }
    private static byte[] png(int color) throws Exception {
        BufferedImage image = new BufferedImage(64, 32, BufferedImage.TYPE_INT_ARGB);
        for (int x = 0; x < 64; x++) for (int y = 0; y < 32; y++) image.setRGB(x, y, color);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(); assertTrue(ImageIO.write(image, "png", bytes)); return bytes.toByteArray();
    }
    private static final class StubResources implements ResourceManager, IFakeIResourceManager.V2 {
        final AtomicInteger opens = new AtomicInteger();
        public Optional<Resource> getResource(Identifier id) { return Optional.of(new StubResource()); }
        private final class StubResource extends Resource implements IFakeIResource.V2 {
            public InputStream open() { opens.incrementAndGet(); return new ByteArrayInputStream(new byte[0]); }
        }
    }
    private static final class PaintedResources implements ResourceManager, IFakeIResourceManager.V2, IFakeIResourceManager.ResourceSet {
        volatile byte[] png; volatile boolean block;
        PaintedSet current;
        public synchronized Object skinLoaderResourceSet() {
            if (current == null || current.png != png) current = new PaintedSet(png);
            return current;
        }
        final CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        final AtomicInteger opens = new AtomicInteger(), closes = new AtomicInteger();
        PaintedResources(int color) throws Exception { png = png(color); }
        public Optional<Resource> getResource(Identifier id) { return Optional.of(new PaintedResource(png)); }
        private final class PaintedSet implements ResourceManager, IFakeIResourceManager.V2 {
            final byte[] png;
            PaintedSet(byte[] png) { this.png = png; }
            public Optional<Resource> getResource(Identifier id) { return Optional.of(new PaintedResource(png)); }
        }
        private final class PaintedResource extends Resource implements IFakeIResource.V2 {
            final byte[] png;
            PaintedResource(byte[] png) { this.png = png; }
            public InputStream open() {
                opens.incrementAndGet();
                if (block && Thread.currentThread().getName().equals("reload-A")) {
                    entered.countDown();
                    try { if (!release.await(5, TimeUnit.SECONDS)) throw new AssertionError("Release timeout"); }
                    catch (InterruptedException failure) { Thread.currentThread().interrupt(); throw new AssertionError(failure); }
                }
                return new ByteArrayInputStream(png) { @Override public void close() { closes.incrementAndGet(); } };
            }
        }
    }
}
