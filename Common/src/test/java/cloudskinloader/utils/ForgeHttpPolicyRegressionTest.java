package cloudskinloader.utils;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import cloudskinloader.CustomSkinLoader;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.GZIPOutputStream;
import org.apache.commons.codec.digest.DigestUtils;
import org.junit.*;
import static org.junit.Assert.*;

/** Real loopback regressions for the three Forge review rounds; no public hosts. */
public class ForgeHttpPolicyRegressionTest {
    private HttpServer server;
    private ExecutorService executor;
    private String root;
    private boolean disabled;
    private final List<Path> files = new ArrayList<>();

    @Before public void start() throws Exception {
        disabled = CustomSkinLoader.config.forceDisableCache;
        CustomSkinLoader.config.forceDisableCache = false;
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newCachedThreadPool(); server.setExecutor(executor); server.start();
        root = "http://127.0.0.1:" + server.getAddress().getPort();
    }
    @After public void stop() throws Exception {
        server.stop(0); executor.shutdownNow(); CustomSkinLoader.config.forceDisableCache = disabled;
        for (Path p : files) Files.deleteIfExists(p);
    }
    private String url(String path) {
        String url=root+path;
        Path p=HttpRequestUtil.getCacheFile(DigestUtils.sha1Hex(url)).toPath();
        files.add(p); files.add(Path.of(p+".json")); files.add(Path.of(p+".rev"));
        return url;
    }
    private HttpRequestUtil.HttpResponce get(String url) {return HttpRequestUtil.makeHttpRequest(new HttpRequestUtil.HttpRequest(url).setCacheTime(90));}
    private Path body(String url) {return HttpRequestUtil.getCacheFile(DigestUtils.sha1Hex(url)).toPath();}
    private Path meta(String url) {return Path.of(body(url)+".json");}
    private HttpRequestUtil.CacheInfo info(String url) throws Exception {return CustomSkinLoader.GSON.fromJson(Files.readString(meta(url)),HttpRequestUtil.CacheInfo.class);}
    private void expire(String url) throws Exception {
        HttpRequestUtil.CacheInfo i=info(url);i.expire=1; Files.writeString(meta(url),CustomSkinLoader.GSON.toJson(i));
    }
    private static void send(HttpExchange e,int status,String policy,String etag,String body) throws IOException {
        if(policy!=null)e.getResponseHeaders().set("Cache-Control",policy);
        if(etag!=null)e.getResponseHeaders().set("ETag",etag);
        byte[] bytes=body==null?null:body.getBytes(StandardCharsets.UTF_8);
        e.sendResponseHeaders(status,bytes==null?-1:bytes.length);
        if(bytes!=null)try(OutputStream out=e.getResponseBody()){out.write(bytes);}e.close();
    }
    @Test public void followsRelative308AndCachesOnlyTheTargetBody() {
        AtomicInteger target=new AtomicInteger(); String u=url("/redirect");
        server.createContext("/redirect",e->{e.getResponseHeaders().set("Location","target");send(e,308,null,null,"wrong");});
        server.createContext("/target",e->{target.incrementAndGet();send(e,200,"max-age=600",null,"profile");});
        var first=get(u); assertTrue(first.success); assertEquals("profile",first.content);
        assertEquals(1,target.get());assertEquals("profile",get(u).content);assertEquals(1,target.get());
    }
    @Test public void follows307WithoutChangingPostPayload() {
        String u=url("/post");
        server.createContext("/post",e->{e.getResponseHeaders().set("Location","/post-target");send(e,307,null,null,null);});
        server.createContext("/post-target",e->{String p=new String(e.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);send(e,200,null,null,e.getRequestMethod()+":"+p);});
        var r=HttpRequestUtil.makeHttpRequest(new HttpRequestUtil.HttpRequest(u).setPayload("payload"));
        assertTrue(r.success);assertEquals("POST:payload",r.content);
    }
    @Test public void refusesUnsupportedRedirectAndLoops() {
        String u=url("/loop"); AtomicInteger hits=new AtomicInteger();
        server.createContext("/loop",e->{hits.incrementAndGet();e.getResponseHeaders().set("Location","/loop");send(e,308,null,null,"redirect");});
        assertFalse(get(u).success);assertTrue(hits.get()<=5);assertFalse(Files.exists(body(u)));
    }
    @Test public void agedResponseDoesNotReceiveANewFullLifetime() throws Exception {
        String u=url("/aged");AtomicInteger hits=new AtomicInteger();
        server.createContext("/aged",e->{hits.incrementAndGet();e.getResponseHeaders().set("Age","601");send(e,200,"max-age=600",null,"old");});
        assertTrue(get(u).success);assertTrue(info(u).expire<=TimeUtil.getCurrentUnixTimestamp());
        assertFalse(get(u).fromCache);assertEquals(2,hits.get());
    }
    @Test public void quotedZeroMaxAgeIsConservativelyImmediatelyStale() {
        String u=url("/quoted");AtomicInteger hits=new AtomicInteger();
        server.createContext("/quoted",e->{hits.incrementAndGet();send(e,200,"max-age=\"0\"",null,"profile");});
        assertTrue(get(u).success);assertFalse(get(u).fromCache);assertEquals(2,hits.get());
    }
    @Test public void mustRevalidateFreshHitWorksButExpiredOfflineCopyIsRejected() throws Exception {
        String u=url("/must");AtomicInteger hits=new AtomicInteger();
        server.createContext("/must",e->{hits.incrementAndGet();send(e,200,"max-age=600, must-revalidate",null,"profile");});
        assertTrue(get(u).success);assertTrue(get(u).fromCache);assertEquals(1,hits.get());
        expire(u);server.stop(0);assertFalse(get(u).success);
    }
    @Test public void reusedAutomaticRequestCannotFallbackWhenCachingIsDisabled() {
        String u=url("/disabled");AtomicInteger hits=new AtomicInteger();
        server.createContext("/disabled",e->{if(hits.incrementAndGet()>1)e.getResponseHeaders().set("Content-Encoding","gzip");send(e,200,"max-age=600",null,"profile");});
        var request=new HttpRequestUtil.HttpRequest(u).setCacheTime(90);
        assertTrue(HttpRequestUtil.makeHttpRequest(request).success);
        CustomSkinLoader.config.forceDisableCache=true;
        assertFalse(HttpRequestUtil.makeHttpRequest(request).success);
    }
    @Test public void rejectsTruncatedContentLengthOnBothJava21And25() throws Exception {
        try(ServerSocket raw=new ServerSocket(0,1,InetAddress.getByName("127.0.0.1"))) {
            String u="http://127.0.0.1:"+raw.getLocalPort()+"/partial";
            files.add(body(u));files.add(meta(u));files.add(Path.of(body(u)+".rev"));
            Future<?> peer=executor.submit(()->{
                try(Socket socket=raw.accept()) {
                    var in=new BufferedReader(new InputStreamReader(socket.getInputStream(),StandardCharsets.ISO_8859_1));
                    while(!in.readLine().isEmpty()){}
                    socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\nCache-Control: max-age=600\r\nConnection: close\r\n\r\n{\"skin\":".getBytes(StandardCharsets.ISO_8859_1));
                }catch(IOException e){throw new UncheckedIOException(e);}
            });
            assertFalse(get(u).success);peer.get(5,TimeUnit.SECONDS);assertFalse(Files.exists(body(u)));
        }
    }
    @Test public void gzipIntegrityUsesWireLengthRatherThanDecodedLength() throws Exception {
        String u=url("/gzip");ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(GZIPOutputStream gzip=new GZIPOutputStream(bytes)){gzip.write("compressed-profile".getBytes(StandardCharsets.UTF_8));}
        server.createContext("/gzip",e->{e.getResponseHeaders().set("Content-Encoding","gzip");e.sendResponseHeaders(200,bytes.size());try(var out=e.getResponseBody()){out.write(bytes.toByteArray());}});
        var r=get(u);assertTrue(r.success);assertEquals("compressed-profile",r.content);
    }
    @Test public void late304CannotRollbackANewerNoCacheGeneration() throws Exception { race(true,false); }
    @Test public void late200CannotRollbackANewerNoCacheGeneration() throws Exception { race(false,false); }
    @Test public void late200CannotResurrectANewerNoStoreGeneration() throws Exception { race(false,true); }
    @Test public void cacheGenerationIsSharedBySeparateClientProcesses() throws Exception {
        String u=url("/process");AtomicInteger hits=new AtomicInteger();
        CountDownLatch started=new CountDownLatch(1),release=new CountDownLatch(1);
        server.createContext("/process",e->{
            int n=hits.incrementAndGet();
            if(n==1){send(e,200,"max-age=0","\"old\"","old");return;}
            if(n==2){started.countDown();try{if(!release.await(10,TimeUnit.SECONDS))throw new IOException("release timeout");}catch(InterruptedException x){Thread.currentThread().interrupt();throw new IOException(x);}send(e,304,"max-age=600",null,null);return;}
            send(e,200,"no-cache","\"new\"","new");
        });
        Path childOutput=Files.createTempFile("cloudskinloader-http-worker-", ".log");
        Process a=worker(u,"old",true,childOutput);
        try {
            boolean requestStarted=started.await(10,TimeUnit.SECONDS);
            assertTrue("Worker did not reach the HTTP server. Output: " + Files.readString(childOutput),requestStarted);
            var newer=get(u);assertTrue(newer.success);assertEquals("new",newer.content);
            release.countDown();assertTrue(a.waitFor(10,TimeUnit.SECONDS));assertEquals(0,a.exitValue());
            assertTrue(info(u).noCache);assertEquals("\"new\"",info(u).etag);assertEquals("new",Files.readString(body(u)));
        }finally{release.countDown();a.destroyForcibly();Files.deleteIfExists(childOutput);}
    }
    private Process worker(String url,String expected,boolean refresh,Path output) throws IOException {
        String classpath=System.getProperty("cloudskinloader.test.runtimeClasspath",System.getProperty("java.class.path"));
        String java=Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win")?"java.exe":"java").toString();
        return new ProcessBuilder(java,"-cp",classpath,HttpCacheWorkerProbe.class.getName(),CustomSkinLoader.DATA_DIR.getParentFile().getAbsolutePath(),url,expected,Boolean.toString(refresh))
            .redirectErrorStream(true).redirectOutput(output.toFile()).start();
    }
    private void race(boolean notModified,boolean noStore) throws Exception {
        String u=url("/race"); AtomicInteger hits=new AtomicInteger();
        CountDownLatch started=new CountDownLatch(1),release=new CountDownLatch(1);
        server.createContext("/race",e->{
            int n=hits.incrementAndGet();
            if(n==1){send(e,200,"max-age=0","\"old\"","old");return;}
            if(n==2){started.countDown();try{if(!release.await(8,TimeUnit.SECONDS))throw new IOException("release timeout");}catch(InterruptedException x){Thread.currentThread().interrupt();throw new IOException(x);}
                send(e,notModified?304:200,"max-age=600","\"old\"",notModified?null:"late-old");return;}
            send(e,200,noStore?"no-store":"no-cache","\"new\"","new");
        });
        assertTrue(get(u).success);expire(u);
        Future<HttpRequestUtil.HttpResponce> late=executor.submit(()->noStore?HttpRequestUtil.makeHttpRequest(new HttpRequestUtil.HttpRequest(u).setCacheTime(90).setLoadContent(false)):get(u));
        try {
            assertTrue(started.await(3,TimeUnit.SECONDS));assertEquals("new",get(u).content);
            release.countDown();var lateResult=late.get(8,TimeUnit.SECONDS);assertTrue(lateResult.success);
            if(noStore)assertTrue("An unpublished binary must not point at a deleted Legacy cache file",lateResult.requiresNetworkAsset);
            if(noStore){assertFalse(Files.exists(body(u)));assertFalse(Files.exists(meta(u)));}
            else {assertTrue(info(u).noCache);assertEquals("\"new\"",info(u).etag);assertEquals("new",Files.readString(body(u)));assertFalse(get(u).fromCache);}
        }finally{release.countDown();}
    }
}
