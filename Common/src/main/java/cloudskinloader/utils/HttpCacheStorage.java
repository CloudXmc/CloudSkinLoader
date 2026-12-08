package cloudskinloader.utils;

import cloudskinloader.CustomSkinLoader;
import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.UUID;
import org.apache.commons.codec.digest.DigestUtils;

/** 只保护短文件事务；持锁期间禁止发起网络请求。 */
final class HttpCacheStorage {
    private static final Object[] LOCKS = new Object[64];
    static { for (int i=0;i<LOCKS.length;i++) LOCKS[i]=new Object(); }
    private HttpCacheStorage() {}
    interface Operation<T> { T run() throws Exception; }
    private static int stripe(File body) throws IOException {
        return (body.getCanonicalPath().hashCode() & Integer.MAX_VALUE)%LOCKS.length;
    }
    private static Path epochFile(File body) throws IOException {
        return HttpRequestUtil.CACHE_DIR.toPath().resolve(".locks").resolve(stripe(body)+".rev");
    }
    static <T> T locked(File body, Operation<T> operation) throws Exception {
        int stripe=stripe(body);
        synchronized(LOCKS[stripe]) {
            Path directory=HttpRequestUtil.CACHE_DIR.toPath().resolve(".locks");
            Files.createDirectories(directory);
            try (FileChannel channel=FileChannel.open(directory.resolve(stripe+".lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
                 var ignored=channel.lock()) { return operation.run(); }
        }
    }
    static final class Snapshot {
        final byte[] bytes;
        final HttpRequestUtil.CacheInfo info;
        final String revision;
        Snapshot(byte[] bytes,HttpRequestUtil.CacheInfo info,String revision){this.bytes=bytes;this.info=info;this.revision=revision;}
    }
    static Snapshot read(File body,File metadata) throws IOException {
        byte[] bytes=body.isFile()?readFile(body.toPath()):null;
        byte[] json=metadata!=null && metadata.isFile()?readFile(metadata.toPath()):null;
        HttpRequestUtil.CacheInfo info=new HttpRequestUtil.CacheInfo();
        if(json!=null) try {
            HttpRequestUtil.CacheInfo parsed=CustomSkinLoader.GSON.fromJson(new String(json,java.nio.charset.StandardCharsets.UTF_8),HttpRequestUtil.CacheInfo.class);
            if(parsed!=null)info=parsed;
        } catch(RuntimeException invalid) { CustomSkinLoader.logger.debug("Ignoring invalid HTTP cache metadata: "+invalid); }
        Path generation=epochFile(body);
        String epoch="";
        if(Files.isRegularFile(generation))try(var input=Files.newInputStream(generation)) {
            byte[] value=input.readNBytes(129);
            epoch=value.length>128?"invalid":new String(value,java.nio.charset.StandardCharsets.US_ASCII);
        }
        String token=epoch+":"
            +(json==null?"":DigestUtils.sha256Hex(json))+":"+(bytes==null?"":DigestUtils.sha256Hex(bytes));
        // 原子替换之间崩溃只产生 miss，不能把不同代次的正文和元数据当作有效缓存。
        if(bytes!=null && info.contentHash!=null && !info.contentHash.equals(DigestUtils.sha256Hex(bytes)))bytes=null;
        return new Snapshot(bytes,info,token);
    }
    private static byte[] readFile(Path file) throws IOException {
        if(Files.size(file)>HttpRequestUtil.MAX_RESPONSE_BYTES)throw new IOException("HTTP cache body exceeds limit");
        try(var input=Files.newInputStream(file)){return HttpRequestUtil.readBounded(input);}
    }
    static void commit(File body,File metadata,byte[] bytes,HttpRequestUtil.CacheInfo info) throws IOException {
        atomicWrite(body.toPath(),bytes);
        if(metadata!=null) {
            info.contentHash=DigestUtils.sha256Hex(bytes);
            writeMetadata(body,metadata,info);
        }
    }
    static void writeMetadata(File body,File metadata,HttpRequestUtil.CacheInfo info) throws IOException {
        info.generation=UUID.randomUUID().toString();
        atomicWrite(metadata.toPath(),CustomSkinLoader.GSON.toJson(info).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    static void discard(File body,File metadata) throws IOException {
        // 固定64条带的代次侧车不含URL/正文，避免no-store为每个地址遗留无界标记。
        // 同带其他地址至多保守放弃一次旧提交；缓存命中不受影响。
        atomicWrite(epochFile(body),UUID.randomUUID().toString().getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        if(metadata!=null && body.exists()) {
            HttpRequestUtil.CacheInfo blocked=new HttpRequestUtil.CacheInfo();blocked.noStore=true;
            atomicWrite(metadata.toPath(),CustomSkinLoader.GSON.toJson(blocked).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        Files.deleteIfExists(body.toPath());
        if(metadata!=null)Files.deleteIfExists(metadata.toPath());
    }
    private static void atomicWrite(Path target,byte[] bytes) throws IOException {
        Path absolute=target.toAbsolutePath();Files.createDirectories(absolute.getParent());
        Path temp=Files.createTempFile(absolute.getParent(),".csl-http-",".tmp");
        try {
            Files.write(temp,bytes);
            try {Files.move(temp,absolute,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException unsupported){Files.move(temp,absolute,StandardCopyOption.REPLACE_EXISTING);}
        } finally {Files.deleteIfExists(temp);}
    }
}
