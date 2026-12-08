package cloudskinloader.verification;

import cloudskinloader.CustomSkinLoader;
import cloudskinloader.fake.FakeMinecraftProfileTexture;
import cloudskinloader.fake.FakeSkinBuffer;
import cloudskinloader.fake.texture.FakeBufferedImage;
import cloudskinloader.fake.texture.FakeImage;
import cloudskinloader.fake.texture.FakeNativeImage;
import com.mojang.blaze3d.platform.NativeImage;
import cloudskinloader.utils.HttpTextureUtil;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

/** Regression coverage for review 03/04/07 and the bounded model-cache adjunct. */
public class R3SkinValidationAndIdentityTest {
    @Test public void rejectsSmallSkinAndClosesInput() { invalid(32, 16); }
    @Test public void rejectsNonIntegralHdWidthAndClosesInput() { invalid(96, 48); }
    @Test public void rejectsUnsupportedHeightAndClosesInput() { invalid(64, 48); }

    private static void invalid(int width, int height) {
        TrackedImage input = new TrackedImage(width, height);
        try {
            assertNull("Invalid skin must be rejected before allocation", FakeSkinBuffer.parseUserSkin0(input));
            assertEquals("No conversion allocation for invalid dimensions", 0, input.allocations);
        } finally { assertEquals("Rejected input remains parser-owned", 1, input.closes); }
    }

    @Test public void conversionAllocationFailureClosesInput() {
        TrackedImage input = new TrackedImage(64, 32);
        input.allocateFailure = new IllegalStateException("test allocation failure");
        expectFailure(input, input.allocateFailure);
        assertEquals(1, input.closes);
    }

    @Test public void conversionCopyFailureClosesBothImages() {
        TrackedImage input = new TrackedImage(64, 32);
        TrackedImage converted = new TrackedImage(64, 64);
        input.next = converted;
        converted.copyFailure = new IllegalStateException("test copy failure");
        expectFailure(input, converted.copyFailure);
        assertEquals(1, input.closes); assertEquals(1, converted.closes);
    }

    @Test public void conversionTransformFailureClosesBothImages() {
        TrackedImage input = new TrackedImage(64, 32);
        TrackedImage converted = new TrackedImage(64, 64);
        input.next = converted;
        converted.fillFailure = new IllegalStateException("test transform failure");
        expectFailure(input, converted.fillFailure);
        assertEquals(1, input.closes); assertEquals(1, converted.closes);
    }

    @Test public void squareTransformFailureClosesInput() {
        TrackedImage input = new TrackedImage(64, 64);
        input.readFailure = new IllegalStateException("test pixel failure");
        expectFailure(input, input.readFailure);
        assertEquals(1, input.closes);
    }

    private static void expectFailure(TrackedImage input, RuntimeException failure) {
        try { FakeSkinBuffer.parseUserSkin0(input); fail("Expected injected failure"); }
        catch (RuntimeException actual) { assertSame(failure, actual); }
    }

    @Test public void acceptsStandardAndHdLegacyAndSquareSkins() {
        assertNotNull(CustomSkinLoader.config);
        for (int scale : new int[] { 1, 2, 4 }) {
            for (int heightUnits : new int[] { 32, 64 }) {
                TrackedImage input = new TrackedImage(64 * scale, heightUnits * scale);
                FakeImage output = FakeSkinBuffer.parseUserSkin0(input);
                try {
                    assertNotNull(output); assertEquals(64 * scale, output.getWidth());
                    assertEquals(64 * scale, output.getHeight());
                    assertEquals(heightUnits == 32 ? 1 : 0, input.closes);
                } finally { output.close(); }
            }
        }
    }

    @Test public void nativeLegacyAdapterPreservesPixelsAndClosesOriginal() {
        NativeImage input = new NativeImage(64, 32, true);
        FakeImage output = null;
        input.setPixelRGBA(1, 1, 0xff123456);
        try {
            output = FakeSkinBuffer.parseUserSkin0(new FakeNativeImage(input));
            assertNotNull(output); assertEquals(64, output.getHeight());
            assertEquals(0xff123456, output.getRGBA(1, 1));
            assertTrue(input.isClosed());
        } finally {
            if (output != null) output.close();
            input.close();
        }
    }

    @Test public void hdAutoIncludesTrailingColumn() { modelMarker(111, 50); }
    @Test public void hdAutoIncludesTrailingRow() { modelMarker(109, 63); }
    @Test public void hdAutoIncludesBottomRightPixel() { modelMarker(111, 63); }

    private static void modelMarker(int x, int y) {
        FakeImage image = new FakeBufferedImage(128, 128);
        try {
            image.setRGBA(x, y, 0xff123456);
            FakeImage parsed = FakeSkinBuffer.parseUserSkin0(image);
            assertSame(image, parsed);
            assertEquals("Full scaled arm rectangle must be scanned", "default", FakeSkinBuffer.judgeType0(parsed));
        } finally { image.close(); }
    }

    @Test public void classicResolutionAndTransparentHdRemainSlim() {
        for (int scale : new int[] { 1, 2, 4 }) {
            FakeImage image = new FakeBufferedImage(64 * scale, 64 * scale);
            try {
                assertEquals("slim", FakeSkinBuffer.judgeType0(image));
                image.setRGBA(55 * scale, 31 * scale, 0xff123456);
                assertEquals("default", FakeSkinBuffer.judgeType0(image));
            } finally { image.close(); }
        }
    }

    @Test public void differentHostsDoNotShareTextureIdentity() {
        distinct("https://one.invalid/skin.png", "https://two.invalid/skin.png");
    }
    @Test public void differentQueriesDoNotShareTextureIdentity() {
        distinct("https://one.invalid/skin.png?revision=1", "https://one.invalid/skin.png?revision=2");
    }
    private static void distinct(String first, String second) {
        FakeMinecraftProfileTexture a = new FakeMinecraftProfileTexture(first, new HashMap<>());
        FakeMinecraftProfileTexture b = new FakeMinecraftProfileTexture(second, new HashMap<>());
        assertNotEquals("TextureCache/Future identities must include the URL", a.getHash(), b.getHash());
        assertNotEquals("Disk cache files must be distinct", a.getCacheFile(), b.getCacheFile());
        assertEquals(first, a.getUrl()); assertEquals(second, b.getUrl());
    }

    @Test public void identicalUrlHasStableFilesystemSafeIdentity() {
        String url = "https://one.invalid/skin.png?signature=a%2Fb%3D&revision=1";
        HttpTextureUtil.HttpTextureInfo a = HttpTextureUtil.toHttpTextureInfo(url);
        HttpTextureUtil.HttpTextureInfo b = HttpTextureUtil.toHttpTextureInfo(url);
        assertEquals(a.hash, b.hash); assertEquals(a.cacheFile, b.cacheFile);
        assertTrue("Cache identity is a digest, not a basename", a.hash.matches("[0-9a-f]{64}"));
        assertEquals(url, a.url);
    }

    @Test public void autoModelDoesNotLeakAcrossUrlBasenames() throws Exception {
        modelCache().clear();
        FakeMinecraftProfileTexture a = new FakeMinecraftProfileTexture("https://one.invalid/shared.png", new HashMap<>(Map.of("model", "auto")));
        FakeMinecraftProfileTexture b = new FakeMinecraftProfileTexture("https://two.invalid/shared.png", new HashMap<>(Map.of("model", "auto")));
        a.setModel("slim");
        assertEquals("slim", a.getMetadata("model"));
        assertEquals("auto", b.getMetadata("model"));
    }

    @Test public void modelCacheCannotGrowBeyondItsBound() throws Exception {
        Map<String, String> cache = modelCache(); cache.clear();
        for (int i = 0; i < 5000; i++) {
            FakeMinecraftProfileTexture texture = new FakeMinecraftProfileTexture("https://one.invalid/models/" + i + ".png", new HashMap<>(Map.of("model", "auto")));
            texture.setModel("default");
        }
        assertTrue("auto-model cache must remain bounded", cache.size() <= 4096);
        cache.clear();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> modelCache() throws Exception {
        Field field = FakeMinecraftProfileTexture.class.getDeclaredField("MODEL_CACHE");
        field.setAccessible(true); return (Map<String, String>) field.get(null);
    }

    private static class TrackedImage extends FakeBufferedImage {
        int closes, allocations;
        RuntimeException allocateFailure, copyFailure, fillFailure, readFailure;
        TrackedImage next;
        TrackedImage(int width, int height) { super(width, height); }
        @Override public FakeImage createImage(int width, int height) {
            allocations++;
            if (allocateFailure != null) throw allocateFailure;
            if (width <= 0 || height <= 0) throw new IllegalArgumentException("NativeImage requires positive dimensions");
            return next != null ? next : new TrackedImage(width, height);
        }
        @Override public void copyImageData(FakeImage image) {
            if (copyFailure != null) throw copyFailure; super.copyImageData(image);
        }
        @Override public void fillArea(int x, int y, int width, int height) {
            if (fillFailure != null) throw fillFailure; super.fillArea(x, y, width, height);
        }
        @Override public int getRGBA(int x, int y) {
            if (readFailure != null) throw readFailure; return super.getRGBA(x, y);
        }
        @Override public void close() { closes++; super.close(); }
    }
}
