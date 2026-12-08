package cloudskinloader.profile;

import cloudskinloader.loader.jsonapi.CustomSkinAPI;
import cloudskinloader.loader.jsonapi.ElyByAPI;
import cloudskinloader.loader.LegacyLoader;
import cloudskinloader.utils.HttpTextureUtil;
import cloudskinloader.utils.HttpUtil0;
import cloudskinloader.utils.MinecraftUtil;
import cloudskinloader.CustomSkinLoader;
import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.UUID;
import org.junit.BeforeClass;
import org.junit.Test;
import static org.junit.Assert.*;

/** Regressions for reviewed URL/merge and opaque profile identity failures. */
public class ForgeReviewSourceFixTest {
    @BeforeClass public static void initializeThroughTheRealEntryPoint() { assertNotNull(CustomSkinLoader.config); }
    @Test public void uppercaseHttpsHasUsableCachePathAndPreservesSignature() {
        String url="HTTPS://example.invalid/skin%2Fhash.png?sig=A%2Bb";
        var info=HttpTextureUtil.toHttpTextureInfo(url);
        assertEquals("https://example.invalid/skin%2Fhash.png?sig=A%2Bb",info.url);
        assertNotNull(info.cacheFile);
        assertFalse(HttpUtil0.isLocal(url));
    }
    @Test public void blankSkinDoesNotBlockTheNextSource() {
        UserProfile bad=new UserProfile(); bad.skinUrl="  "; bad.capeUrl="\t";
        UserProfile good=new UserProfile(); good.skinUrl="https://example.invalid/valid"; good.model="slim";
        bad.mix(good);
        assertEquals(good.skinUrl,bad.skinUrl); assertEquals("slim",bad.model);
        assertFalse(bad.isEmpty());
    }
    @Test public void malformedTextureFieldsCannotReachTextureRegistration() {
        UserProfile bad=new UserProfile();bad.skinUrl=" ";bad.capeUrl="ftp://example.invalid/cape";
        assertTrue(bad.isEmpty());
        assertTrue(ModelManager0.fromUserProfile(bad).isEmpty());
        UserProfile good=new UserProfile();good.capeUrl="https://example.invalid/cape";
        bad.mix(good);assertEquals(good.capeUrl,bad.capeUrl);
    }
    @Test public void usernamesAreEncodedBeforeTheyBecomeUrlSyntax() throws Exception {
        assertEquals("https://example.invalid/csl/A%23B.json",new CustomSkinAPI().toJsonUrl("https://example.invalid/csl/","A#B"));
        assertEquals("https://example.invalid/csl/A%2541.json",new CustomSkinAPI().toJsonUrl("https://example.invalid/csl/","A%41"));
        assertEquals("https://example.invalid/?nickname=A%2BB%26C",new ElyByAPI().toJsonUrl("https://example.invalid/?nickname=","A+B&C"));
        Method expand=LegacyLoader.class.getDeclaredMethod("expandURL",String.class,String.class);expand.setAccessible(true);
        assertEquals("https://example.invalid/capes/A%23B.png",expand.invoke(new LegacyLoader(),"https://example.invalid/capes/{USERNAME}.png","A#B"));
    }
    @Test public void ordinaryAndLocalNamesKeepTheirExistingMeaning() {
        assertEquals("https://example.invalid/Alice_123.json",new CustomSkinAPI().toJsonUrl("https://example.invalid/","Alice_123"));
        assertEquals("LocalSkin/A#B.json",new CustomSkinAPI().toJsonUrl("LocalSkin/","A#B"));
        assertEquals("https://example.invalid/%E6%B5%8B%E8%AF%95.json",new CustomSkinAPI().toJsonUrl("https://example.invalid/","测试"));
    }
    @Test public void opaqueCredentialCaseMustRemainSignificant() {
        ProfileCache cache=new ProfileCache();
        UserProfile a=new UserProfile();a.skinUrl="https://example.invalid/skin-alpha";
        UserProfile b=new UserProfile();b.skinUrl="https://example.invalid/skOn-alpha";
        UUID id=UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
        String keyA=MinecraftUtil.getCredential(new GameProfile(id,"ReviewPlayer",new PropertyMap(ImmutableMultimap.of("textures",new Property("textures","c2tp")))));
        String keyB=MinecraftUtil.getCredential(new GameProfile(id,"ReviewPlayer",new PropertyMap(ImmutableMultimap.of("textures",new Property("textures","c2tP")))));
        cache.updateCache(keyA,a,false);cache.updateCache(keyB,b,false);
        assertSame(a,cache.getProfile(keyA));assertSame(b,cache.getProfile(keyB));
    }
}
