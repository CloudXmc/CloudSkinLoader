package cloudskinloader.utils;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import com.google.gson.JsonParser;
import cloudskinloader.CustomSkinLoader;
import java.io.File;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

/** 真实 loopback HTTP；不访问皮肤站，也不需要游戏窗口或 GPU。 */
public class R3HttpCacheContractTest {
    private static final byte[] PNG = {(byte) 137, 'P', 'N', 'G', 13, 10, 26, 10};
    private HttpServer server;
    private String url;
    private File body;
    private File metadata;
    private boolean previousDisableCache;
    private final AtomicInteger hits = new AtomicInteger();
    private final List<File> extraFiles = new ArrayList<>();

    @Before
    public void start() throws Exception {
        previousDisableCache = CustomSkinLoader.config.forceDisableCache;
        CustomSkinLoader.config.forceDisableCache = false;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        url = "http://127.0.0.1:" + server.getAddress().getPort() + "/cache";
        body = HttpRequestUtil.getCacheFile(DigestUtils.sha1Hex(url));
        metadata = new File(body.getPath() + ".json");
        server.start();
    }

    @After
    public void stop() throws Exception {
        if (server != null) server.stop(0);
        CustomSkinLoader.config.forceDisableCache = previousDisableCache;
        Files.deleteIfExists(body.toPath());
        Files.deleteIfExists(metadata.toPath());
        for (File file : extraFiles) Files.deleteIfExists(file.toPath());
    }

    @Test
    public void maxAgeFreshHitIsPositiveControl() throws Exception {
        respond(exchange -> send(exchange, 200, "max-age=600", "fresh"));
        assertNetwork("fresh", request());
        assertCached("fresh", request());
        assertEquals(1, hits.get());
    }

    @Test
    public void malformedMetadataRecoversFromOrigin() throws Exception {
        seed("obsolete", "{invalid-json");
        respond(exchange -> send(exchange, 200, "max-age=600", "recovered"));
        assertNetwork("recovered", request());
        assertEquals(1, hits.get());
        assertEquals(url, readMetadata().url);
    }

    @Test
    public void futureMetadataWithoutBodyRecoversFromOrigin() throws Exception {
        seed(null, cacheInfo("\"old\"", 600));
        respond(exchange -> {
            assertNull(exchange.getRequestHeaders().getFirst("If-None-Match"));
            send(exchange, 200, "max-age=600", "recovered");
        });
        assertNetwork("recovered", request());
        assertEquals(1, hits.get());
    }

    @Test
    public void invalidCachedPngRecoversEvenWithoutContentLoading() throws Exception {
        seed("not-png", cacheInfo("\"bad\"", 600));
        respond(exchange -> {
            assertNull(exchange.getRequestHeaders().getFirst("If-None-Match"));
            sendBytes(exchange, 200, "max-age=600", PNG);
        });
        HttpRequestUtil.HttpResponce response = request(new HttpRequestUtil.HttpRequest(url)
                .setCheckPNG(true).setLoadContent(false));
        assertTrue(response.success);
        assertFalse(response.fromCache);
        assertNull(response.content);
        assertArrayEquals(PNG, Files.readAllBytes(body.toPath()));
        assertEquals(1, hits.get());
    }

    @Test
    public void missingMetadataIsRebuiltOnSuccessfulResponse() throws Exception {
        seed("old", null);
        respond(exchange -> send(exchange, 200, "max-age=600", "new"));
        assertNetwork("new", request());
        assertTrue(metadata.isFile());
        assertEquals(url, readMetadata().url);
    }

    @Test
    public void notModifiedRefreshesExpiryAndPresentValidators() throws Exception {
        seed("unchanged", cacheInfo("\"first\"", -60));
        long oldModified = readMetadata().lastModified;
        respond(exchange -> {
            assertEquals("\"first\"", exchange.getRequestHeaders().getFirst("If-None-Match"));
            exchange.getResponseHeaders().set("ETag", "\"second\"");
            send(exchange, 304, "max-age=600", null);
        });
        assertCached("unchanged", request());
        HttpRequestUtil.CacheInfo refreshed = readMetadata();
        assertTrue(refreshed.expire >= TimeUtil.getCurrentUnixTimestamp() + 590);
        assertEquals("\"second\"", refreshed.etag);
        assertEquals(oldModified, refreshed.lastModified);
        assertCached("unchanged", request());
        assertEquals(1, hits.get());
    }

    @Test
    public void notModifiedRetainsValidatorsAbsentFromResponse() throws Exception {
        seed("unchanged", cacheInfo("\"first\"", -60));
        respond(exchange -> send(exchange, 304, "max-age=600", null));
        assertCached("unchanged", request());
        assertEquals("\"first\"", readMetadata().etag);
        assertTrue(readMetadata().expire >= TimeUtil.getCurrentUnixTimestamp() + 590);
    }

    @Test
    public void bodyLostDuringConditionalRequestRetriesWithoutValidators() throws Exception {
        seed("old", cacheInfo("\"first\"", -60));
        respond(exchange -> {
            if (hits.get() == 1) {
                Files.delete(body.toPath());
                send(exchange, 304, "max-age=600", null);
            } else {
                assertNull(exchange.getRequestHeaders().getFirst("If-None-Match"));
                assertNull(exchange.getRequestHeaders().getFirst("If-Modified-Since"));
                send(exchange, 200, "max-age=600", "recovered");
            }
        });
        assertNetwork("recovered", request());
        assertEquals(2, hits.get());
    }

    @Test
    public void noCacheRevalidatesEveryUseIncludingAfter304() throws Exception {
        respond(exchange -> {
            exchange.getResponseHeaders().set("ETag", "\"version\"");
            if (hits.get() == 1) send(exchange, 200, "max-age=600, no-cache", "current");
            else {
                assertEquals("\"version\"", exchange.getRequestHeaders().getFirst("If-None-Match"));
                send(exchange, 304, null, null);
            }
        });
        assertNetwork("current", request());
        assertCached("current", request());
        assertCached("current", request());
        assertEquals(3, hits.get());
    }

    @Test
    public void noCacheCannotDowngradeToUnvalidatedBodyOnNetworkFailure() throws Exception {
        respond(exchange -> send(exchange, 200, "no-cache", "must-revalidate"));
        assertNetwork("must-revalidate", request());
        server.stop(0);
        assertFalse(request().success);
    }

    @Test
    public void noStoreDoesNotCreateBodyOrMetadata() throws Exception {
        respond(exchange -> send(exchange, 200, "max-age=600, no-store", "transient"));
        HttpRequestUtil.HttpResponce response = request();
        assertNetwork("transient", response);
        assertTrue(response.noStore);
        assertFalse(body.exists());
        assertFalse(metadata.exists());
        assertNetwork("transient", request());
        assertEquals(2, hits.get());
    }

    @Test
    public void noStoreDiscardsOldBodyAndPreventsNetworkFailureFallback() throws Exception {
        seed("old", cacheInfo("\"first\"", -60));
        respond(exchange -> send(exchange, 200, "NO-STORE", "transient"));
        assertNetwork("transient", request());
        assertFalse(body.exists());
        assertFalse(metadata.exists());
        server.stop(0);
        assertFalse(request().success);
    }

    @Test
    public void noStoreOn304DeliversValidatedBodyThenDiscardsStorage() throws Exception {
        seed("validated", cacheInfo("\"first\"", -60));
        respond(exchange -> send(exchange, 304, "no-store", null));
        HttpRequestUtil.HttpResponce response = request();
        assertCached("validated", response);
        assertTrue(response.noStore);
        assertFalse(body.exists());
        assertFalse(metadata.exists());
        server.stop(0);
        assertFalse(request().success);
    }

    @Test
    public void explicitAlwaysCacheKeepsItsDocumentedOverride() throws Exception {
        respond(exchange -> send(exchange, 200, "no-store, no-cache", "always"));
        HttpRequestUtil.HttpResponce response = request(new HttpRequestUtil.HttpRequest(url).setCacheTime(0));
        assertNetwork("always", response);
        assertFalse(response.noStore);
        assertCached("always", request(new HttpRequestUtil.HttpRequest(url).setCacheTime(0)));
        assertEquals(1, hits.get());
    }

    @Test
    public void ordinaryExpiredBodyStillFallsBackOnConnectionFailure() throws Exception {
        seed("offline-copy", cacheInfo("\"first\"", -60));
        server.stop(0);
        assertCached("offline-copy", request());
    }

    @Test
    public void serverErrorStillDoesNotDowngradeToStaleCache() throws Exception {
        seed("offline-copy", cacheInfo("\"first\"", -60));
        respond(exchange -> send(exchange, 503, null, "unavailable"));
        HttpRequestUtil.HttpResponce response = request();
        assertFalse(response.success);
        assertFalse(response.fromCache);
        assertEquals(503, response.responceCode);
    }

    @Test
    public void forceDisableCacheBypassesFreshAutomaticCache() throws Exception {
        seed("old", cacheInfo("\"first\"", 600));
        CustomSkinLoader.config.forceDisableCache = true;
        respond(exchange -> send(exchange, 200, "max-age=600", "uncached"));
        assertNetwork("uncached", request());
        assertEquals("old", Files.readString(body.toPath()));
    }

    @Test
    public void explicitCacheFileAndLoadContentFalseKeepDownloadContract() throws Exception {
        File explicit = Files.createTempFile("csl-r3-http-", ".png").toFile();
        extraFiles.add(explicit);
        respond(exchange -> sendBytes(exchange, 200, "max-age=600", PNG));
        HttpRequestUtil.HttpResponce response = request(new HttpRequestUtil.HttpRequest(url)
                .setCacheFile(explicit).setLoadContent(false).setCheckPNG(true));
        assertTrue(response.success);
        assertFalse(response.fromCache);
        assertNull(response.content);
        assertArrayEquals(PNG, Files.readAllBytes(explicit.toPath()));
        assertFalse(new File(explicit.getPath() + ".json").exists());
    }

    @Test
    public void cacheOnlyReadKeepsExplicitFileContract() throws Exception {
        File explicit = Files.createTempFile("csl-r3-http-", ".txt").toFile();
        extraFiles.add(explicit);
        Files.writeString(explicit.toPath(), "local");
        assertCached("local", request(new HttpRequestUtil.HttpRequest(null).setCacheFile(explicit)));
        assertEquals(0, hits.get());
    }

    @Test
    public void explicitDownloadDestinationStillWritesNoStoreResponsesEveryTime() throws Exception {
        File explicit = Files.createTempFile("csl-r3-http-", ".txt").toFile();
        extraFiles.add(explicit);
        respond(exchange -> send(exchange, 200, "max-age=600, no-store, no-cache", "download-" + hits.get()));
        HttpRequestUtil.HttpResponce response = request(new HttpRequestUtil.HttpRequest(url).setCacheFile(explicit));
        assertNetwork("download-1", response);
        assertFalse(response.noStore);
        assertNetwork("download-2", request(new HttpRequestUtil.HttpRequest(url).setCacheFile(explicit)));
        assertEquals("download-2", Files.readString(explicit.toPath()));
        assertEquals(2, hits.get());
        assertFalse(new File(explicit.getPath() + ".json").exists());
    }

    @Test
    public void noStoreDiscardsOldCacheEvenWhenPngResponseIsRejected() throws Exception {
        seed("old", cacheInfo("\"first\"", -60));
        respond(exchange -> send(exchange, 200, "no-store", "not-png"));
        assertFalse(request(new HttpRequestUtil.HttpRequest(url).setCheckPNG(true)).success);
        assertFalse(body.exists());
        assertFalse(metadata.exists());
    }

    @Test
    public void noStoreCannotFallbackWhenResponseDecompressionFails() throws Exception {
        seed("old", cacheInfo("\"first\"", -60));
        respond(exchange -> {
            exchange.getResponseHeaders().set("Content-Encoding", "gzip");
            send(exchange, 200, "no-store", "invalid gzip");
        });
        HttpRequestUtil.HttpResponce response = request();
        assertFalse(response.success);
        assertFalse(response.fromCache);
        assertFalse(body.exists());
        assertFalse(metadata.exists());
    }

    @Test
    public void splitCacheControlHeadersStillRequireRevalidation() throws Exception {
        respond(exchange -> {
            exchange.getResponseHeaders().add("Cache-Control", "no-cache");
            exchange.getResponseHeaders().add("Cache-Control", "max-age=600");
            send(exchange, 200, null, "current");
        });
        assertNetwork("current", request());
        assertNetwork("current", request());
        assertEquals(2, hits.get());
    }

    @Test
    public void newCacheControlAfterRevalidationCanReplaceNoCache() throws Exception {
        respond(exchange -> send(exchange, 200, hits.get() == 1 ? "no-cache" : "max-age=600", "current"));
        assertNetwork("current", request());
        assertNetwork("current", request());
        assertCached("current", request());
        assertEquals(2, hits.get());
    }

    @Test
    public void malformedMetadataWithoutBodyRecoversFromOrigin() throws Exception {
        seed(null, "{");
        respond(exchange -> send(exchange, 200, "max-age=600", "recovered"));
        assertNetwork("recovered", request());
        assertEquals(1, hits.get());
        assertTrue(metadata.isFile());
    }

    @Test
    public void notModifiedRefreshesLastModifiedWhenProvided() throws Exception {
        seed("unchanged", cacheInfo("\"first\"", -60));
        respond(exchange -> {
            exchange.getResponseHeaders().set("Last-Modified", "Wed, 15 Nov 2023 00:00:00 GMT");
            send(exchange, 304, "max-age=600", null);
        });
        assertCached("unchanged", request());
        assertEquals(1_700_006_400_000L, readMetadata().lastModified);
    }

    @Test
    public void reusedAutomaticRequestStillObeysNoCache() throws Exception {
        respond(exchange -> send(exchange, 200, "no-cache", "current"));
        HttpRequestUtil.HttpRequest request = new HttpRequestUtil.HttpRequest(url).setCacheTime(90);
        assertNetwork("current", request(request));
        assertNetwork("current", request(request));
        server.stop(0);
        assertFalse(request(request).success);
    }

    @Test
    public void reusedAutomaticRequestStillObeysNoStore() throws Exception {
        respond(exchange -> send(exchange, 200, "no-store", "current"));
        HttpRequestUtil.HttpRequest request = new HttpRequestUtil.HttpRequest(url).setCacheTime(90);
        assertNetwork("current", request(request));
        assertNetwork("current", request(request));
        assertFalse(body.exists());
        assertFalse(metadata.exists());
    }

    @Test
    public void noStoreCleanupMarkerCannotBecomeAFreshHitOrOfflineFallback() throws Exception {
        var blocked = JsonParser.parseString(cacheInfo("\"first\"", 600)).getAsJsonObject();
        blocked.addProperty("noStore", true);
        seed("forbidden", CustomSkinLoader.GSON.toJson(blocked));
        server.stop(0);
        assertFalse(request().success);
        assertFalse(body.exists());
        assertFalse(metadata.exists());
    }

    @Test
    public void negativeCacheTimeDoesNotReadAnAutomaticCacheOnFailure() throws Exception {
        seed("old", cacheInfo("\"first\"", 600));
        server.stop(0);
        assertFalse(request(new HttpRequestUtil.HttpRequest(url).setCacheTime(-1)).success);
        assertEquals("old", Files.readString(body.toPath()));
    }

    @Test
    public void negativeCacheTimeRetainsExplicitDestinationFailureFallback() throws Exception {
        File explicit = Files.createTempFile("csl-r3-http-", ".txt").toFile();
        extraFiles.add(explicit);
        Files.writeString(explicit.toPath(), "explicit-offline-copy");
        server.stop(0);
        assertCached("explicit-offline-copy", request(new HttpRequestUtil.HttpRequest(url)
                .setCacheFile(explicit).setCacheTime(-1)));
    }

    @Test
    public void noStoreWithoutContentLoadingSignalsNetworkAssetDelivery() throws Exception {
        respond(exchange -> sendBytes(exchange, 200, "no-store", PNG));
        HttpRequestUtil.HttpResponce response = request(new HttpRequestUtil.HttpRequest(url)
                .setCheckPNG(true).setLoadContent(false));
        assertTrue(response.success);
        assertTrue(response.noStore);
        assertNull(response.content);
        assertFalse(body.exists());
        assertFalse(metadata.exists());
    }

    @Test
    public void quotedFieldListDoesNotBecomeAnUnqualifiedDirective() throws Exception {
        respond(exchange -> send(exchange, 200, "no-cache=\"X-Header, no-store, Other\", max-age=600", "current"));
        HttpRequestUtil.HttpResponce response = request();
        assertNetwork("current", response);
        assertFalse(response.noStore);
        assertCached("current", request());
        assertEquals(1, hits.get());
    }

    private HttpRequestUtil.HttpResponce request() {
        return request(new HttpRequestUtil.HttpRequest(url).setCacheTime(90));
    }

    private HttpRequestUtil.HttpResponce request(HttpRequestUtil.HttpRequest request) {
        return HttpRequestUtil.makeHttpRequest(request);
    }

    private void respond(HttpHandler handler) {
        server.createContext("/cache", exchange -> {
            hits.incrementAndGet();
            try { handler.handle(exchange); }
            finally { exchange.close(); }
        });
    }

    private void seed(String content, String json) throws Exception {
        Files.createDirectories(body.getParentFile().toPath());
        if (content != null) Files.writeString(body.toPath(), content);
        if (json != null) Files.writeString(metadata.toPath(), json);
    }

    private String cacheInfo(String etag, long expiryOffset) {
        HttpRequestUtil.CacheInfo info = new HttpRequestUtil.CacheInfo();
        info.url = url;
        info.etag = etag;
        info.lastModified = 1_700_000_000_000L;
        info.expire = TimeUtil.getUnixTimestamp(expiryOffset);
        return CustomSkinLoader.GSON.toJson(info);
    }

    private HttpRequestUtil.CacheInfo readMetadata() throws Exception {
        return CustomSkinLoader.GSON.fromJson(Files.readString(metadata.toPath()), HttpRequestUtil.CacheInfo.class);
    }

    private static void send(HttpExchange exchange, int status, String control, String text) throws IOException {
        sendBytes(exchange, status, control, text == null ? null : text.getBytes(StandardCharsets.UTF_8));
    }

    private static void sendBytes(HttpExchange exchange, int status, String control, byte[] bytes) throws IOException {
        if (control != null) exchange.getResponseHeaders().set("Cache-Control", control);
        exchange.sendResponseHeaders(status, bytes == null ? -1 : bytes.length);
        if (bytes != null) try (var output = exchange.getResponseBody()) { output.write(bytes); }
    }

    private static void assertNetwork(String content, HttpRequestUtil.HttpResponce response) {
        assertTrue(response.success);
        assertFalse(response.fromCache);
        assertEquals(content, response.content);
    }

    private static void assertCached(String content, HttpRequestUtil.HttpResponce response) {
        assertTrue(response.success);
        assertTrue(response.fromCache);
        assertEquals(content, response.content);
    }
}
