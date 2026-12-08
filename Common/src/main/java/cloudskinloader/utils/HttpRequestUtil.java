package cloudskinloader.utils;

import cloudskinloader.CustomSkinLoader;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.GZIPInputStream;
import org.apache.commons.codec.digest.DigestUtils;
import org.apache.commons.lang3.StringUtils;

public class HttpRequestUtil {
    static final int MAX_RESPONSE_BYTES=32*1024*1024;
    private static final int MAX_REDIRECTS=4;
    public static class HttpRequest {
        public String url;
        public String userAgent=null;
        public String payload=null;
        public boolean loadContent=true;
        public boolean checkPNG=false;
        /** -1=no cache; 0=explicit always-cache override; positive=default lifetime in seconds. */
        public int cacheTime=600;
        public File cacheFile=null;
        private File automaticCacheFile;
        private String automaticCacheUrl;
        public HttpRequest(String url){this.url=url;}
        public HttpRequest setUserAgent(String value){userAgent=value;return this;}
        public HttpRequest setPayload(String value){payload=value;return this;}
        public HttpRequest setLoadContent(boolean value){loadContent=value;return this;}
        public HttpRequest setCheckPNG(boolean value){checkPNG=value;return this;}
        public HttpRequest setCacheTime(int value){cacheTime=value;return this;}
        public HttpRequest setCacheFile(File value){cacheFile=value;automaticCacheFile=null;automaticCacheUrl=null;return this;}
    }
    public static class HttpResponce {
        public String content=null;
        public int responceCode=-1;
        public boolean success=false;
        public boolean fromCache=false;
        public boolean noStore=false;
        // 网络正文没有对应的已提交文件；二进制调用方必须使用网络资产下载链。
        public boolean requiresNetworkAsset=false;
    }
    public static class CacheInfo {
        public String url;
        public String etag=null;
        public long lastModified=-1;
        public long expire=-1;
        public boolean noCache=false;
        public boolean noStore=false;
        public boolean mustRevalidate=false;
        public long lifetimeSeconds=-1;
        public String contentHash;
        public String generation;
    }
    public static final File CACHE_DIR=new File(CustomSkinLoader.DATA_DIR,"caches");
    private static final class Context {
        final HttpRequest request;
        final String url;
        final int cacheTime;
        final File body;
        final File metadata;
        final boolean policy;
        Context(HttpRequest request) {
            this.request=request;url=request.url;
            cacheTime=StringUtils.isNotEmpty(request.payload)||CustomSkinLoader.config.forceDisableCache?-1:request.cacheTime;
            boolean automatic=request.cacheFile==null || request.cacheFile.equals(request.automaticCacheFile);
            if(automatic && cacheTime>=0) {
                if(request.cacheFile==null || !Objects.equals(url,request.automaticCacheUrl)) {
                    request.cacheFile=getCacheFile(DigestUtils.sha1Hex(url));
                    request.automaticCacheFile=request.cacheFile;request.automaticCacheUrl=url;
                }
                body=request.cacheFile;metadata=new File(body.getPath()+".json");
            } else {body=automatic?null:request.cacheFile;metadata=null;}
            policy=metadata!=null && cacheTime>0;
        }
    }
    public static HttpResponce makeHttpRequest(HttpRequest request){return makeHttpRequest(request,0);}
    public static HttpResponce makeHttpRequest(HttpRequest request,int redirectTime) {
        if(request.url==null || request.url.isEmpty())return localOnly(request);
        return execute(new Context(request),redirectTime,false);
    }
    private static HttpResponce localOnly(HttpRequest request) {
        if(request.cacheFile==null)return new HttpResponce();
        try {return HttpCacheStorage.locked(request.cacheFile,()->fromCache(request,HttpCacheStorage.read(request.cacheFile,null),-1));}
        catch(Exception failure){logFailure(request.url,failure);return new HttpResponce();}
    }
    private static HttpResponce execute(Context context,int redirectTime,boolean unconditional) {
        HttpRequest request=context.request;
        HttpCacheStorage.Snapshot snapshot=null;
        boolean fallback=context.body!=null;
        try {
            if(context.body!=null) {
                snapshot=HttpCacheStorage.locked(context.body,()->HttpCacheStorage.read(context.body,context.metadata));
                if(context.policy && snapshot.info.noStore) {
                    HttpCacheStorage.locked(context.body,()->{HttpCacheStorage.discard(context.body,context.metadata);return null;});
                    snapshot=HttpCacheStorage.locked(context.body,()->HttpCacheStorage.read(context.body,context.metadata));
                    fallback=false;
                }
                if(context.cacheTime==0 || (!unconditional && context.policy && !snapshot.info.noCache && fresh(snapshot.info))) {
                    HttpResponce cached=fromCache(request,snapshot,-1);
                    if(cached.success)return cached;
                }
                if(context.policy && (snapshot.info.noCache || snapshot.info.noStore || snapshot.info.mustRevalidate && !fresh(snapshot.info)))fallback=false;
            }
            final HttpCacheStorage.Snapshot expected=snapshot;
            URL current=httpUrl(context.url);
            String payload=request.payload;
            for(int redirects=redirectTime;;redirects++) {
                HttpURLConnection connection=(HttpURLConnection)current.openConnection();
                long sent=System.currentTimeMillis();
                try {
                    connection.setConnectTimeout(10_000);connection.setReadTimeout(10_000);
                    connection.setUseCaches(false);connection.setInstanceFollowRedirects(false);
                    connection.setRequestProperty("Accept-Encoding","gzip");
                    connection.setRequestProperty("User-Agent",UserAgentUtil.expandUserAgent(request.userAgent));
                    if(!unconditional && expected!=null && valid(request,expected.bytes)) {
                        if(expected.info.etag!=null)connection.setRequestProperty("If-None-Match",expected.info.etag);
                        if(expected.info.lastModified>=0)connection.setIfModifiedSince(expected.info.lastModified);
                    }
                    if(StringUtils.isNotEmpty(payload)) {
                        connection.setRequestMethod("POST");connection.setDoOutput(true);
                        connection.setRequestProperty("Content-Type","application/json");
                        try(OutputStream output=connection.getOutputStream()){output.write(payload.getBytes(StandardCharsets.UTF_8));}
                    }
                    int status=connection.getResponseCode();
                    long received=System.currentTimeMillis();
                    HttpResponce response=new HttpResponce();response.responceCode=status;
                    if(isRedirect(status)) {
                        String location=connection.getHeaderField("Location");
                        if(redirects>=MAX_REDIRECTS || location==null)return response;
                        current=httpUrl(new URL(current,location).toExternalForm());
                        if(status==303 || (status==301 || status==302) && StringUtils.isNotEmpty(payload))payload=null;
                        continue;
                    }
                    if(status!=304 && (status<200 || status>=300))return response;
                    Directives directives=parseDirectives(connection);
                    boolean noStore=context.policy && directives.flag("no-store");
                    response.noStore=noStore;
                    response.requiresNetworkAsset=noStore || context.body==null;
                    if(context.policy && (noStore || directives.flag("no-cache") || directives.flag("must-revalidate")))fallback=false;
                    if(status==304) {
                        if(context.body==null || expected==null)return response;
                        HttpResponce validated=HttpCacheStorage.locked(context.body,()->{
                            var latest=HttpCacheStorage.read(context.body,context.metadata);
                            if(!latest.revision.equals(expected.revision) || !valid(request,latest.bytes))return null;
                            HttpResponce cached=fromCache(request,latest,status);cached.noStore=noStore;
                            if(noStore)HttpCacheStorage.discard(context.body,context.metadata);
                            else if(context.metadata!=null) {
                                updateCacheInfo(connection,context,latest.info,true,sent,received);
                                HttpCacheStorage.writeMetadata(context.body,context.metadata,latest.info);
                            }
                            return cached;
                        });
                        if(validated!=null)return validated;
                        // 304 只能验证请求开始时的正文代次，不能覆盖并发提交的新策略。
                        return unconditional?new HttpResponce():execute(context,redirectTime,true);
                    }
                    if(noStore && context.body!=null)HttpCacheStorage.locked(context.body,()->{HttpCacheStorage.discard(context.body,context.metadata);return null;});
                    byte[] bytes=readResponse(connection);
                    if(!valid(request,bytes))return response;
                    if(!noStore && context.body!=null) {
                        boolean committed=HttpCacheStorage.locked(context.body,()->{
                        var latest=HttpCacheStorage.read(context.body,context.metadata);
                        // 网络读取不持文件锁；迟到响应不能回滚已经提交的新代次。
                        if(context.metadata==null || expected!=null && latest.revision.equals(expected.revision)) {
                            CacheInfo info=new CacheInfo();updateCacheInfo(connection,context,info,false,sent,received);
                            HttpCacheStorage.commit(context.body,context.metadata,bytes,info);
                            return true;
                        }
                        return false;
                        });
                        response.requiresNetworkAsset=!committed;
                    }
                    response.success=true;
                    if(request.loadContent)response.content=new String(bytes,StandardCharsets.UTF_8);
                    return response;
                } finally {connection.disconnect();}
            }
        } catch(Exception failure) {
            logFailure(context.url,failure);
            if(fallback && context.body!=null) try {
                return HttpCacheStorage.locked(context.body,()->{
                    var latest=HttpCacheStorage.read(context.body,context.metadata);
                    if(context.policy && (latest.info.noCache || latest.info.noStore || latest.info.mustRevalidate && !fresh(latest.info)))return new HttpResponce();
                    return fromCache(request,latest,-1);
                });
            }catch(Exception cacheFailure){logFailure(context.url,cacheFailure);}
            return new HttpResponce();
        }
    }
    private static boolean isRedirect(int status){return status==301 || status==302 || status==303 || status==307 || status==308;}
    private static URL httpUrl(String value) throws Exception {
        URL raw=new URL(value);
        if(!"http".equalsIgnoreCase(raw.getProtocol()) && !"https".equalsIgnoreCase(raw.getProtocol()))throw new IOException("Unsupported HTTP protocol");
        URI uri=new URI(raw.getProtocol(),raw.getUserInfo(),raw.getHost(),raw.getPort(),raw.getPath(),raw.getQuery(),raw.getRef());
        // 只编码新增 Unicode，保留服务器签名 URL 中原有的百分号转义。
        return new URL(uri.toASCIIString().replaceAll("%25([0-9a-fA-F]{2})","%$1"));
    }
    private static boolean fresh(CacheInfo info){return info.expire>TimeUtil.getCurrentUnixTimestamp();}
    private static boolean valid(HttpRequest request,byte[] bytes){return bytes!=null && (!request.checkPNG || isPNG(bytes));}
    private static boolean isPNG(byte[] b){return b.length>=8 && b[0]==(byte)137 && b[1]=='P' && b[2]=='N' && b[3]=='G' && b[4]==13 && b[5]==10 && b[6]==26 && b[7]==10;}
    private static HttpResponce fromCache(HttpRequest request,HttpCacheStorage.Snapshot snapshot,int status) {
        HttpResponce response=new HttpResponce();response.responceCode=status;
        if(!valid(request,snapshot.bytes))return response;
        response.success=true;response.fromCache=true;
        if(request.loadContent)response.content=new String(snapshot.bytes,StandardCharsets.UTF_8);
        return response;
    }
    private static void logFailure(String url,Exception failure){CustomSkinLoader.logger.debug("Failed HTTP request "+url+" ("+failure+")");}
    public static File getCacheFile(String hash){return new File(CACHE_DIR,hash);}
    private static final class CountingInput extends FilterInputStream {
        long count;
        CountingInput(InputStream input){super(input);}
        @Override public int read() throws IOException {int n=in.read();if(n>=0)count++;check();return n;}
        @Override public int read(byte[] bytes,int offset,int length) throws IOException {int n=in.read(bytes,offset,length);if(n>0)count+=n;check();return n;}
        private void check() throws IOException {if(count>MAX_RESPONSE_BYTES)throw new IOException("HTTP wire response exceeds limit");}
    }
    private static byte[] readResponse(HttpURLConnection connection) throws IOException {
        long length=connection.getContentLengthLong();
        if(length>MAX_RESPONSE_BYTES)throw new IOException("HTTP Content-Length exceeds limit");
        try(CountingInput wire=new CountingInput(connection.getInputStream())) {
            String encoding=connection.getContentEncoding();
            try(InputStream decoded=encoding!=null && "gzip".equalsIgnoreCase(encoding.trim())?new GZIPInputStream(wire):wire) {
                byte[] bytes=readBounded(decoded);
                // 按传输字节校验长度，不能拿解压后的长度比较；Java21 不会自行拒绝部分早 EOF。
                if(length>=0 && connection.getHeaderField("Transfer-Encoding")==null && wire.count!=length)throw new EOFException("Incomplete HTTP response");
                return bytes;
            }
        }
    }
    static byte[] readBounded(InputStream input) throws IOException {
        ByteArrayOutputStream output=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int count;
        while((count=input.read(buffer))!=-1){if(output.size()>MAX_RESPONSE_BYTES-count)throw new IOException("HTTP response exceeds limit");output.write(buffer,0,count);}
        return output.toByteArray();
    }
    private static final class Directives {
        final Map<String,String> values=new HashMap<>();final Set<String> flags=new HashSet<>();
        boolean duplicateMaxAge;
        boolean flag(String key){return flags.contains(key);}
    }
    private static Directives parseDirectives(HttpURLConnection connection) {
        Directives result=new Directives();StringBuilder headers=new StringBuilder();
        for(var h:connection.getHeaderFields().entrySet())if("Cache-Control".equalsIgnoreCase(h.getKey()))for(String v:h.getValue()){if(headers.length()>0)headers.append(',');headers.append(v);}
        boolean quoted=false,escaped=false;int start=0;
        for(int i=0;i<=headers.length();i++) {
            if(i<headers.length()) {
                char c=headers.charAt(i);
                if(escaped){escaped=false;continue;}
                if(quoted && c=='\\'){escaped=true;continue;}
                if(c=='"')quoted=!quoted;
                if(c!=',' || quoted)continue;
            }
            String token=headers.substring(start,i).trim();start=i+1;if(token.isEmpty())continue;
            int equal=token.indexOf('=');String key=(equal<0?token:token.substring(0,equal)).trim().toLowerCase(Locale.ROOT);
            String argument=equal<0?null:token.substring(equal+1).trim();
            if("max-age".equals(key) && result.values.containsKey(key))result.duplicateMaxAge=true;
            result.values.put(key,argument);if(argument==null)result.flags.add(key);
        }
        return result;
    }
    private static long deltaSeconds(String value,long invalid) {
        if(value==null)return invalid;
        if(value.length()>=2 && value.charAt(0)=='"' && value.charAt(value.length()-1)=='"')value=value.substring(1,value.length()-1);
        if(value.isEmpty())return invalid;
        long seconds=0;
        for(int i=0;i<value.length();i++){char c=value.charAt(i);if(c<'0'||c>'9')return invalid;seconds=Math.min(2_147_483_648L,seconds*10+(c-'0'));}
        return seconds;
    }
    private static void updateCacheInfo(HttpURLConnection connection,Context context,CacheInfo info,boolean notModified,long sent,long received) throws IOException {
        info.url=context.url;
        if(!notModified || connection.getHeaderField("ETag")!=null)info.etag=connection.getHeaderField("ETag");
        if(!notModified || connection.getHeaderField("Last-Modified")!=null)info.lastModified=connection.getLastModified();
        Directives directives=parseDirectives(connection);
        boolean controlPresent=connection.getHeaderField("Cache-Control")!=null;
        if(!notModified || controlPresent) {
            info.noCache=context.policy && directives.flag("no-cache");
            info.mustRevalidate=context.policy && directives.flag("must-revalidate");
        }
        long date=connection.getDate();
        long lifetime;
        if(directives.values.containsKey("max-age"))lifetime=directives.duplicateMaxAge?0:deltaSeconds(directives.values.get("max-age"),0);
        else if(connection.getExpiration()>0)lifetime=Math.max(0,(connection.getExpiration()-(date>0?date:received))/1000);
        else if(notModified && !controlPresent && info.lifetimeSeconds>=0)lifetime=info.lifetimeSeconds;
        else lifetime=TimeUtil.getUnixTimestampRandomDelay(context.cacheTime==0?2_592_000:connection.getResponseCode()==204?3600:context.cacheTime)-TimeUtil.getCurrentUnixTimestamp();
        info.lifetimeSeconds=lifetime;
        long apparent=date>0?Math.max(0,received-date):0;
        long age=deltaSeconds(connection.getHeaderField("Age"),connection.getHeaderField("Age")==null?0:2_147_483_648L)*1000;
        long currentAge=Math.max(apparent,age+Math.max(0,received-sent));
        long ageSeconds=(currentAge+999)/1000;
        info.expire=received/1000+lifetime-ageSeconds;
    }
}
