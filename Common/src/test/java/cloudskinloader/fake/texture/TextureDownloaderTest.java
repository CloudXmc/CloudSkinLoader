package cloudskinloader.fake.texture;

import com.mojang.blaze3d.platform.NativeImage;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class TextureDownloaderTest {
    private static final byte[] PNG = {(byte)137,80,78,71,13,10,26,10,0,0,0,0};

    @Test public void invalidRemoteBodyIsNeverCachedAndHealthyRetrySucceeds() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        try (Fixture fixture = new Fixture(() -> requests.incrementAndGet()==1 ? "bad response".getBytes(StandardCharsets.UTF_8) : PNG)) {
            Path cache=fixture.dir.resolve("skin.png");
            fails(() -> TextureDownloader.downloadSkin(cache,fixture.url,Proxy.NO_PROXY));
            assertFalse(Files.exists(cache));
            NativeImage image=TextureDownloader.downloadSkin(cache,fixture.url,Proxy.NO_PROXY);image.close();
            assertArrayEquals(PNG,Files.readAllBytes(cache));assertEquals(2,requests.get());
        }
    }
    @Test public void corruptRemoteCacheIsReplacedWithoutManualDeletion() throws Exception {
        AtomicInteger requests=new AtomicInteger();
        try(Fixture fixture=new Fixture(()->{requests.incrementAndGet();return PNG;})){
            Path cache=fixture.dir.resolve("skin.png");Files.writeString(cache,"poisoned cache");
            TextureDownloader.downloadSkin(cache,fixture.url,Proxy.NO_PROXY).close();
            assertEquals(1,requests.get());assertArrayEquals(PNG,Files.readAllBytes(cache));
            TextureDownloader.downloadSkin(cache,fixture.url,Proxy.NO_PROXY).close();assertEquals(1,requests.get());
        }
    }
    @Test public void invalidLocalUserFileIsPreserved() throws Exception {
        Path dir=Files.createTempDirectory("csl-local-preserved"),file=dir.resolve("cape.png");
        try{byte[] source="user-owned invalid image".getBytes(StandardCharsets.UTF_8);Files.write(file,source);
            fails(()->TextureDownloader.downloadSkin(file,"",Proxy.NO_PROXY));assertArrayEquals(source,Files.readAllBytes(file));
        }finally{Files.deleteIfExists(file);Files.deleteIfExists(dir);}
    }
    @Test public void declaredBodyLimitRejectsBeforeCacheWrite() throws Exception {
        byte[] body=new byte[256];System.arraycopy(PNG,0,body,0,PNG.length);
        try(Fixture fixture=new Fixture(()->body)){
            ExecutorService executor=Executors.newSingleThreadExecutor();
            try{CompletableFuture<NativeImage> task=download(fixture,executor,5000,64,new CountDownLatch(0));
                exceptional(task);assertFalse(Files.exists(fixture.dir.resolve("skin.png")));
            }finally{executor.shutdownNow();assertTrue(executor.awaitTermination(3,TimeUnit.SECONDS));}
        }
    }
    @Test public void chunkedBodyLimitRejectsWithoutContentLength() throws Exception {
        byte[] body=new byte[256];System.arraycopy(PNG,0,body,0,PNG.length);
        try(Fixture fixture=new Fixture(()->body,true)){
            ExecutorService executor=Executors.newSingleThreadExecutor();
            try{exceptional(download(fixture,executor,5000,64,new CountDownLatch(0)));assertFalse(Files.exists(fixture.dir.resolve("skin.png")));}
            finally{executor.shutdownNow();assertTrue(executor.awaitTermination(3,TimeUnit.SECONDS));}
        }
    }
    @Test public void cancelledComposedFutureClosesActualSocketAndEndsSupplier() throws Exception {
        try(HeldBody body=new HeldBody(false)){
            ExecutorService executor=Executors.newSingleThreadExecutor();CountDownLatch exited=new CountDownLatch(1);
            try{
                CompletableFuture<NativeImage> source=TextureDownloader.supplyAsync(()->read(body,exited),executor,5000,1024*1024);
                CompletableFuture<NativeImage> result=TextureDownloader.compose(source,CompletableFuture::completedFuture);
                assertTrue(body.started.await(2,TimeUnit.SECONDS));assertTrue(result.cancel(true));
                assertTrue("Cancellation must end actual IO supplier",exited.await(2,TimeUnit.SECONDS));
                assertTrue("Cancellation must close the actual peer socket",body.disconnected.await(2,TimeUnit.SECONDS));
                assertTrue(source.isCancelled());assertFalse(Files.exists(body.dir.resolve("skin.png")));
            }finally{executor.shutdownNow();assertTrue(executor.awaitTermination(3,TimeUnit.SECONDS));}
        }
    }
    @Test public void deadlineStopsDrippingBodyAndClosesActualSocket() throws Exception {
        try(HeldBody body=new HeldBody(true)){
            ExecutorService executor=Executors.newSingleThreadExecutor();CountDownLatch exited=new CountDownLatch(1);
            try{
                long before=System.nanoTime();
                CompletableFuture<NativeImage> task=TextureDownloader.supplyAsync(()->read(body,exited),executor,250,1024*1024);
                exceptional(task);assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-before)<1500);
                assertTrue("Deadline must end underlying supplier",exited.await(2,TimeUnit.SECONDS));
                assertTrue("Deadline closes actual peer socket",body.disconnected.await(2,TimeUnit.SECONDS));
                assertFalse(Files.exists(body.dir.resolve("skin.png")));
            }finally{executor.shutdownNow();assertTrue(executor.awaitTermination(3,TimeUnit.SECONDS));}
        }
    }
    @Test public void cancellationBeforeQueuedTaskAvoidsIoAndAllocation() throws Exception {
        AtomicReference<Runnable> queued=new AtomicReference<>();AtomicInteger called=new AtomicInteger();
        CompletableFuture<Object> task=TextureDownloader.supplyAsync(()->{called.incrementAndGet();return new Object();},queued::set,5000,64);
        assertTrue(task.cancel(true));queued.get().run();assertEquals(0,called.get());
    }
    @Test public void synchronousRegistrationRejectionReleasesUntransferredImage() throws Exception {
        NativeImage image=new NativeImage(64,64,true);
        try {
            CompletableFuture<Object> result=TextureDownloader.compose(CompletableFuture.completedFuture(image),value->{throw new RejectedExecutionException("client executor stopped");});
            exceptional(result);assertTrue("Registration did not take ownership",image.isClosed());
        } finally { image.close(); }
    }
    private static NativeImage read(HeldBody body,CountDownLatch exited){try{return TextureDownloader.downloadSkin(body.dir.resolve("skin.png"),body.url,Proxy.NO_PROXY);}catch(IOException failure){throw new CompletionException(failure);}finally{exited.countDown();}}
    private static CompletableFuture<NativeImage> download(Fixture fixture,Executor executor,int timeout,int bytes,CountDownLatch exited){
        return TextureDownloader.supplyAsync(()->{try{return TextureDownloader.downloadSkin(fixture.dir.resolve("skin.png"),fixture.url,Proxy.NO_PROXY);}catch(IOException failure){throw new CompletionException(failure);}finally{exited.countDown();}},executor,timeout,bytes);
    }
    private static void exceptional(CompletableFuture<?> future)throws Exception{try{future.get(3,TimeUnit.SECONDS);fail("Expected bounded IO failure");}catch(ExecutionException expected){assertNotNull(expected.getCause());}}
    private interface IoAction{void run()throws Exception;}
    private static void fails(IoAction action)throws Exception{try{action.run();fail("Expected invalid PNG failure");}catch(IOException expected){}}
    private static final class Fixture implements AutoCloseable{
        final HttpServer server;final Path dir;final String url;
        Fixture(java.util.function.Supplier<byte[]> body)throws IOException{this(body,false);}
        Fixture(java.util.function.Supplier<byte[]> body,boolean chunked)throws IOException{
            dir=Files.createTempDirectory("csl-texture-io");server=HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(),0),0);
            server.createContext("/skin.png",exchange->{byte[] bytes=body.get();exchange.sendResponseHeaders(200,chunked?0:bytes.length);try(var out=exchange.getResponseBody()){out.write(bytes);}finally{exchange.close();}});server.start();
            url="http://127.0.0.1:"+server.getAddress().getPort()+"/skin.png";
        }
        public void close()throws IOException{server.stop(0);try(var files=Files.list(dir)){for(Path path:files.toList())Files.deleteIfExists(path);}Files.deleteIfExists(dir);}
    }
    private static final class HeldBody implements AutoCloseable{
        final ServerSocket server;final Thread thread;final Path dir;final String url;
        final CountDownLatch started=new CountDownLatch(1),disconnected=new CountDownLatch(1);
        volatile Socket peer;volatile boolean closed;
        HeldBody(boolean drip)throws IOException{
            dir=Files.createTempDirectory("csl-texture-held");server=new ServerSocket(0,1,InetAddress.getLoopbackAddress());
            url="http://127.0.0.1:"+server.getLocalPort()+"/skin.png";
            thread=new Thread(()->{try(Socket socket=server.accept()){
                peer=socket;socket.setSoTimeout(4000);InputStream input=socket.getInputStream();int state=0;
                while(state<4){int b=input.read();if(b<0)throw new IOException("EOF before headers");state=(state==0&&b==13)||(state==2&&b==13)?state+1:(state==1&&b==10)||(state==3&&b==10)?state+1:0;}
                var out=socket.getOutputStream();out.write("HTTP/1.1 200 OK\r\nContent-Length: 1000000\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));out.write(PNG);out.flush();started.countDown();
                if(drip){while(!closed){out.write(new byte[16]);out.flush();Thread.sleep(20);}}
                else if(input.read()==-1)disconnected.countDown();
            }catch(Exception expected){if(!closed)disconnected.countDown();}},"CSL-test-held-body");thread.setDaemon(true);thread.start();
        }
        public void close()throws Exception{closed=true;server.close();if(peer!=null)peer.close();thread.join(2000);try(var files=Files.list(dir)){for(Path path:files.toList())Files.deleteIfExists(path);}Files.deleteIfExists(dir);}
    }
}
