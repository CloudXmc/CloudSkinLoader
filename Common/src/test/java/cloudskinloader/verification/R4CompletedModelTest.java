package cloudskinloader.verification;

import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import cloudskinloader.fake.FakeMinecraftProfileTexture;
import cloudskinloader.fake.FakeSkinManager;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.junit.Test;
import static org.junit.Assert.*;

public class R4CompletedModelTest {
    @Test public void coldAutoIsResolvedAfterTextureFutureWithoutBlocking(){
        FakeMinecraftProfileTexture texture=new FakeMinecraftProfileTexture("https://model.invalid/cold-"+System.nanoTime()+".png",new HashMap<>(Map.of("model","auto")));
        CompletableFuture<Object> download=new CompletableFuture<>();
        CompletableFuture<String> skin=download.thenApply(unused->FakeSkinManager.resolveModel("WIDE",texture,name->"slim".equals(name)?"SLIM":"WIDE"));
        assertFalse(skin.isDone());texture.setModel("slim");download.complete(new Object());assertEquals("SLIM",skin.getNow(null));
    }
    @Test public void unresolvedAutoAndVanillaKeepTheOfficialFallback(){
        FakeMinecraftProfileTexture texture=new FakeMinecraftProfileTexture("https://model.invalid/pending-"+System.nanoTime()+".png",new HashMap<>(Map.of("model","auto")));
        assertEquals("fallback",FakeSkinManager.resolveModel("fallback",texture,name->{throw new AssertionError("No resolved model");}));
        assertEquals("fallback",FakeSkinManager.resolveModel("fallback",new MinecraftProfileTexture("https://vanilla.invalid/a.png",Map.of("model","slim")),name->{throw new AssertionError("Vanilla must stay official");}));
    }
}
