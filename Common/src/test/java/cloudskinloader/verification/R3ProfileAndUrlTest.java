package cloudskinloader.verification;

import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import com.sun.net.httpserver.HttpServer;
import cloudskinloader.profile.ModelManager0;
import cloudskinloader.profile.UserProfile;
import cloudskinloader.utils.HttpRequestUtil;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.EnumMap;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

public class R3ProfileAndUrlTest {
    private HttpServer server;private String root;
    @Before public void server()throws Exception{
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",exchange->{
            byte[] body=exchange.getRequestURI().toASCIIString().getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200,body.length);try(var output=exchange.getResponseBody()){output.write(body);}
        });server.start();root="http://127.0.0.1:"+server.getAddress().getPort();
    }
    @After public void stop(){if(server!=null)server.stop(0);}
    @Test public void convertsIndependentElytra(){
        Map<MinecraftProfileTexture.Type,MinecraftProfileTexture> textures=new EnumMap<>(MinecraftProfileTexture.Type.class);
        textures.put(MinecraftProfileTexture.Type.ELYTRA,new MinecraftProfileTexture("https://r3.invalid/wing.png",Map.of()));
        UserProfile converted=ModelManager0.toUserProfile(textures);
        assertEquals("https://r3.invalid/wing.png",converted.elytraUrl);assertFalse(converted.isEmpty());
    }
    @Test public void leavesSkinAndCapeIntact(){
        Map<MinecraftProfileTexture.Type,MinecraftProfileTexture> textures=new EnumMap<>(MinecraftProfileTexture.Type.class);
        textures.put(MinecraftProfileTexture.Type.SKIN,new MinecraftProfileTexture("https://r3.invalid/skin.png",Map.of("model","slim")));
        textures.put(MinecraftProfileTexture.Type.CAPE,new MinecraftProfileTexture("https://r3.invalid/cape.png",Map.of()));
        UserProfile converted=ModelManager0.toUserProfile(textures);
        assertEquals("https://r3.invalid/skin.png",converted.skinUrl);assertEquals("slim",converted.model);assertEquals("https://r3.invalid/cape.png",converted.capeUrl);
    }
    @Test public void preservesEscapedPathAndSignature(){url("/skin%20name?signature=a%2Fb%3D","/skin%20name?signature=a%2Fb%3D");}
    @Test public void preservesEncodedLiteralPercent(){url("/skin%2520?value=%252F","/skin%2520?value=%252F");}
    @Test public void encodesSpacesUnicodeAndInvalidPercent(){url("/皮肤 image?name=100%","/%E7%9A%AE%E8%82%A4%20image?name=100%25");}
    @Test public void keepsPlainQueryPlusAndDelimiterEncoding(){url("/plain?x=a+b&y=%26%3d%23","/plain?x=a+b&y=%26%3d%23");}
    private void url(String path,String expected){
        HttpRequestUtil.HttpResponce response=HttpRequestUtil.makeHttpRequest(new HttpRequestUtil.HttpRequest(root+path).setCacheTime(-1));
        assertTrue(response.success);assertEquals(expected,response.content);
    }
}
