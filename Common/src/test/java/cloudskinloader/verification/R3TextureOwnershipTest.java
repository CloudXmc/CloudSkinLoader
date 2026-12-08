package cloudskinloader.verification;

import com.mojang.blaze3d.platform.NativeImage;
import cloudskinloader.fake.FakeCapeBuffer;
import cloudskinloader.fake.itf.IFakeIResource;
import cloudskinloader.fake.itf.IFakeIResourceManager;
import cloudskinloader.fake.texture.FakeHttpTexture;
import cloudskinloader.fake.texture.FakeNativeImage;
import java.lang.reflect.Field;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Queue;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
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

public class R3TextureOwnershipTest {
    @Before public void reset() throws Exception {
        NativeImage.ALLOCATIONS.clear();
        NativeImage.decodedWidth=64;NativeImage.decodedHeight=32;NativeImage.decodeFailure=null;
        Minecraft.getInstance().resources=new Minecraft.EmptyResources();
        Minecraft.getInstance().executor=Runnable::run;
        Field cache=FakeCapeBuffer.class.getDeclaredField("ELYTRA_CACHE");cache.setAccessible(true);((AtomicReference<?>)cache.get(null)).set(null);
    }
    @After public void releaseTestImages(){
        for(NativeImage image:NativeImage.ALLOCATIONS)image.close();
        Minecraft.getInstance().executor=Runnable::run;
    }
    @Test public void optifineSmallClosesOldImage(){conversion(1);}
    @Test public void optifineDoubleClosesOldImage(){conversion(2);}
    @Test public void optifineQuadClosesOldImage(){conversion(4);}
    private void conversion(int factor){
        NativeImage original=new NativeImage(46*factor,22*factor,true);
        FakeNativeImage converted=(FakeNativeImage)new FakeCapeBuffer().parseUserSkin(new FakeNativeImage(original));
        assertEquals(64*factor,converted.getWidth());assertEquals(32*factor,converted.getHeight());
        converted.close();assertTrue("Parser consumes superseded input",original.isClosed());
    }
    @Test public void reloadSurvivesBorrowedImageRetirement(){
        NativeImage source=new NativeImage(2,2,true);source.setPixelRGBA(1,1,0x7f123456);
        FakeHttpTexture.V2 texture=new FakeHttpTexture.V2(new Identifier("r3","reload"),new FakeNativeImage(source));
        source.close();
        for(int i=0;i<2;i++){
            TextureContents contents=texture.loadContents(null);
            assertEquals(0x7f123456,contents.image.getPixelRGBA(1,1));contents.image.close();
        }
        assertTrue(NativeImage.ALLOCATIONS.stream().allMatch(NativeImage::isClosed));
    }
    @Test public void alreadyCompleteRegistrationUsesClientExecutor(){registration(true);}
    @Test public void laterCompletionUsesClientExecutor(){registration(false);}
    @Test public void failedCaptureClosesDownloadBeforeOwnershipTransfer(){
        RuntimeException failure=new IllegalStateException("pixel capture failed");
        NativeImage input=new NativeImage(64,32,true){
            @Override public int getPixelRGBA(int x,int y){throw failure;}
        };
        AtomicInteger originalCalls=new AtomicInteger();
        Function<NativeImage,CompletableFuture<?>> hook=FakeHttpTexture.V2.createTexture(image->{originalCalls.incrementAndGet();return CompletableFuture.completedFuture(new Object());},new Identifier("r3","failure"),false);
        try{hook.apply(input);fail("Expected capture failure");}
        catch(IllegalStateException expected){assertSame(failure,expected);}
        assertEquals(0,originalCalls.get());assertTrue(input.isClosed());
    }
    @Test public void resourceReloadClosesStreamsAndLeavesNoNativeCache(){
        FakeCapeBuffer parser=new FakeCapeBuffer();
        for(int pass=0;pass<2;pass++){
            StreamResources resources=new StreamResources();Minecraft.getInstance().resources=resources;
            FakeNativeImage contents=(FakeNativeImage)parser.parseUserSkin(new FakeNativeImage(64,32));contents.close();
            assertEquals(1,resources.streamCloses);
            assertTrue("No decoded NativeImage retained as resource cache",NativeImage.ALLOCATIONS.stream().allMatch(NativeImage::isClosed));
        }
    }
    @Test public void invalidResourceReleasesDecodedImage(){
        NativeImage.decodedWidth=31;NativeImage.decodedHeight=15;
        StreamResources resources=new StreamResources();Minecraft.getInstance().resources=resources;
        FakeNativeImage contents=(FakeNativeImage)new FakeCapeBuffer().parseUserSkin(new FakeNativeImage(64,32));contents.close();
        assertEquals(1,resources.streamCloses);assertTrue(NativeImage.ALLOCATIONS.stream().allMatch(NativeImage::isClosed));
    }
    @Test public void resourceDecodeFailureReleasesOwnedInput(){
        NativeImage.decodeFailure=new IllegalStateException("malformed test resource");
        StreamResources resources=new StreamResources();Minecraft.getInstance().resources=resources;
        NativeImage input=new NativeImage(64,32,true);
        try{new FakeCapeBuffer().parseUserSkin(new FakeNativeImage(input));fail("Expected resource decode failure");}
        catch(IllegalStateException expected){assertSame(NativeImage.decodeFailure,expected);}
        assertEquals(1,resources.streamCloses);assertTrue(input.isClosed());
    }
    private void registration(boolean completed){
        Queue<Runnable> tasks=new ArrayDeque<>();AtomicInteger registrations=new AtomicInteger();
        Minecraft.getInstance().executor=tasks::add;
        Minecraft.getInstance().textures=new TextureManager(){@Override public void registerAndLoad(Identifier id,ReloadableTexture texture){registrations.incrementAndGet();}};
        CompletableFuture<Object> original=new CompletableFuture<>();Object result=new Object();
        if(completed)original.complete(result);
        Function<NativeImage,CompletableFuture<?>> hook=FakeHttpTexture.V2.createTexture(image->original,new Identifier("r3","cape"),false);
        NativeImage input=new NativeImage(64,32,true);CompletableFuture<?> overall=hook.apply(input);
        if(!completed)original.complete(result);
        assertEquals("No registration before Minecraft executes it",0,registrations.get());
        assertFalse(overall.isDone());assertEquals(1,tasks.size());tasks.remove().run();
        assertSame(result,overall.join());assertEquals(1,registrations.get());
        assertFalse("Original function owns the download",input.isClosed());
    }
    private static final class StreamResources implements ResourceManager,IFakeIResourceManager.V2,IFakeIResourceManager.ResourceSet {
        public Object skinLoaderResourceSet(){return this;}
        int streamCloses;
        public Optional<Resource> getResource(Identifier id){return Optional.of(new TestResource());}
        private final class TestResource extends Resource implements IFakeIResource.V2 {
            @Override public InputStream open(){return new ByteArrayInputStream(new byte[0]){
                @Override public void close()throws IOException{streamCloses++;super.close();}
            };}
        }
    }
}
