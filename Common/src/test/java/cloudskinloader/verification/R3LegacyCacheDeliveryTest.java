package cloudskinloader.verification;

import com.mojang.authlib.GameProfile;
import com.sun.net.httpserver.HttpServer;
import cloudskinloader.config.SkinSiteProfile;
import cloudskinloader.loader.LegacyLoader;
import cloudskinloader.profile.UserProfile;
import cloudskinloader.utils.HttpTextureUtil;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

/** The HTTP no-store fix must not leave Legacy pointing at an absent delivery file. */
public class R3LegacyCacheDeliveryTest {
    private HttpServer server;
    private String root;
    @Before public void start() throws Exception {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(64, 32, BufferedImage.TYPE_INT_ARGB), "png", data);
        byte[] png = data.toByteArray();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            exchange.getResponseHeaders().set("Cache-Control", exchange.getRequestURI().getPath().contains("private") ? "no-store, max-age=3600" : "max-age=3600");
            exchange.sendResponseHeaders(200, png.length);
            try (var output = exchange.getResponseBody()) { output.write(png); }
        });
        server.start(); root = "http://127.0.0.1:" + server.getAddress().getPort();
    }
    @After public void stop() { if (server != null) server.stop(0); }

    private UserProfile load(String path) {
        SkinSiteProfile site = new SkinSiteProfile();
        site.skin = root + path; site.model = "auto"; site.checkPNG = true;
        return new LegacyLoader().loadProfile(site, new GameProfile(UUID.randomUUID(), "RegressionPlayer"));
    }
    @Test public void noStoreLegacyPassesNetworkUrlToAssetDownloader() {
        UserProfile profile = load("/private.png");
        assertNotNull(profile);
        assertEquals("A no-store body is not a durable Legacy delivery file", root + "/private.png", profile.skinUrl);
        assertEquals("auto", profile.model);
        assertFalse(HttpTextureUtil.toHttpTextureInfo(HttpTextureUtil.getLegacyFakeUrl(root + "/private.png")).cacheFile.isFile());
    }
    @Test public void ordinaryLegacyKeepsExistingDiskDelivery() {
        UserProfile profile = load("/normal.png");
        assertNotNull(profile);
        assertEquals(HttpTextureUtil.getLegacyFakeUrl(root + "/normal.png"), profile.skinUrl);
        assertTrue(HttpTextureUtil.toHttpTextureInfo(profile.skinUrl).cacheFile.isFile());
    }
}
