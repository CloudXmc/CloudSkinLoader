package cloudskinloader.fake.texture;

import com.mojang.blaze3d.platform.NativeImage;
import cloudskinloader.CustomSkinLoader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

/** 纹理专用 IO：有界读取、端到端截止时间，以及取消时关闭实际流。 */
public final class TextureDownloader {
    public static final int TIMEOUT_MILLIS = 15_000;
    public static final int MAX_TEXTURE_BYTES = 16 * 1024 * 1024;
    private static final ThreadLocal<Transfer> CURRENT = new ThreadLocal<>();
    private static final ScheduledThreadPoolExecutor DEADLINES = new ScheduledThreadPoolExecutor(1, task -> {
        Thread thread = new Thread(task, "CSL-Texture-Deadline"); thread.setDaemon(true); return thread;
    });
    static { DEADLINES.setRemoveOnCancelPolicy(true); }
    private TextureDownloader() { }

    public static <T> CompletableFuture<T> supplyAsync(Supplier<T> supplier, Executor executor) {
        return supplyAsync(supplier, executor, TIMEOUT_MILLIS, MAX_TEXTURE_BYTES);
    }

    static <T> CompletableFuture<T> supplyAsync(Supplier<T> supplier, Executor executor, int timeoutMillis, int maxBytes) {
        Transfer transfer = new Transfer(timeoutMillis, maxBytes);
        CompletableFuture<T> result = new CompletableFuture<>() {
            @Override public boolean cancel(boolean mayInterruptIfRunning) {
                boolean cancelled = super.cancel(mayInterruptIfRunning);
                if (cancelled) transfer.abort();
                return cancelled;
            }
        };
        transfer.start(result);
        try {
            executor.execute(() -> {
                if (result.isDone()) { transfer.finish(); return; }
                Transfer previous = CURRENT.get(); CURRENT.set(transfer);
                try {
                    transfer.check();
                    T value = supplier.get();
                    // 取消与解码完成相遇时，没有下游取得图像所有权。
                    if (!result.complete(value) && value instanceof NativeImage) ((NativeImage) value).close();
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                } finally {
                    if (previous == null) CURRENT.remove(); else CURRENT.set(previous);
                    transfer.finish();
                }
            });
        } catch (RuntimeException failure) {
            transfer.finish(); result.completeExceptionally(failure);
        }
        return result;
    }

    /** 与原 thenCompose 同样异步组合，但把取消传回仍在进行的下载。 */
    public static <T, R> CompletableFuture<R> compose(CompletableFuture<T> source, Function<T, CompletableFuture<R>> function) {
        CompletableFuture<R> result = new CompletableFuture<>() {
            @Override public boolean cancel(boolean mayInterruptIfRunning) {
                boolean cancelled = super.cancel(mayInterruptIfRunning);
                if (cancelled) source.cancel(mayInterruptIfRunning);
                return cancelled;
            }
        };
        source.whenComplete((value, failure) -> {
            if (failure != null) { result.completeExceptionally(failure); return; }
            if (result.isCancelled()) {
                if (value instanceof NativeImage) ((NativeImage) value).close();
                return;
            }
            try {
                // 下游一旦取得图像，继续由其释放；不能取消排队上传而遗失原生图像。
                function.apply(value).whenComplete((registered, registrationFailure) -> {
                    if (registrationFailure == null) result.complete(registered);
                    else result.completeExceptionally(registrationFailure);
                });
            } catch (Throwable registrationFailure) {
                // 同步拒绝（例如客户端执行器关闭）发生在所有权移交之前。
                if (value instanceof NativeImage) {
                    try { ((NativeImage) value).close(); }
                    catch (Throwable closeFailure) { registrationFailure.addSuppressed(closeFailure); }
                }
                result.completeExceptionally(registrationFailure);
            }
        });
        return result;
    }

    public static NativeImage downloadSkin(Path cacheFile, String imageUrl, Proxy proxy) throws IOException {
        Transfer transfer = CURRENT.get();
        boolean standalone = transfer == null;
        if (standalone) { transfer = new Transfer(TIMEOUT_MILLIS, MAX_TEXTURE_BYTES); transfer.start(new CompletableFuture<>()); }
        try {
            transfer.check();
            boolean remote = imageUrl != null && (imageUrl.startsWith("http://") || imageUrl.startsWith("https://"));
            if (cacheFile != null && Files.isRegularFile(cacheFile)) {
                byte[] cached;
                try (InputStream stream = Files.newInputStream(cacheFile)) { cached = transfer.read(stream); }
                catch (IOException failure) {
                    if (!remote) throw failure;
                    transfer.check(); cached = null;
                }
                if (cached != null) {
                    try { return decode(cached); }
                    catch (IOException | RuntimeException invalidCache) {
                        // 只修复远程缓存；本地皮肤/披风原文件绝不删除或覆盖。
                        if (!remote) throw invalidCache;
                        transfer.check();
                    }
                }
                try { Files.deleteIfExists(cacheFile); }
                catch (IOException cacheFailure) { CustomSkinLoader.logger.warning("Unable to remove invalid texture cache."); }
            }
            if (!remote) throw new IOException("Local texture is missing or invalid");
            HttpURLConnection connection = (HttpURLConnection) URI.create(imageUrl).toURL().openConnection(proxy == null ? Proxy.NO_PROXY : proxy);
            transfer.connection.set(connection);
            connection.setConnectTimeout(Math.min(5_000, transfer.remainingMillis()));
            connection.setReadTimeout(Math.min(1_000, transfer.remainingMillis()));
            connection.setDoInput(true); connection.setDoOutput(false);
            transfer.check();
            int status = connection.getResponseCode();
            if (status / 100 != 2) throw new IOException("Texture HTTP status " + status);
            long length = connection.getContentLengthLong();
            if (length > transfer.maxBytes) throw new IOException("Texture body exceeds limit");
            byte[] body;
            try (InputStream stream = connection.getInputStream()) { body = transfer.read(stream); }
            transfer.check();
            NativeImage image = decode(body);
            boolean handedOff = false;
            try {
                transfer.check();
                if (cacheFile != null) cacheValidated(cacheFile, body);
                transfer.check(); handedOff = true; return image;
            } finally { if (!handedOff) image.close(); }
        } finally { if (standalone) transfer.finish(); }
    }

    private static NativeImage decode(byte[] bytes) throws IOException {
        byte[] magic = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
        if (bytes.length < magic.length) throw new IOException("Invalid PNG texture");
        for (int i = 0; i < magic.length; i++) if (bytes[i] != magic[i]) throw new IOException("Invalid PNG texture");
        try (InputStream stream = new ByteArrayInputStream(bytes)) { return NativeImage.read(stream); }
    }

    private static void cacheValidated(Path target, byte[] bytes) {
        Path temporary = null;
        try {
            Path absolute = target.toAbsolutePath();
            Files.createDirectories(absolute.getParent());
            temporary = Files.createTempFile(absolute.getParent(), "csl-texture-", ".tmp");
            Files.write(temporary, bytes);
            try { Files.move(temporary, absolute, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unsupported) { Files.move(temporary, absolute, StandardCopyOption.REPLACE_EXISTING); }
        } catch (IOException cacheFailure) { CustomSkinLoader.logger.warning("Unable to cache validated texture."); }
        finally { if (temporary != null) try { Files.deleteIfExists(temporary); } catch (IOException ignored) { } }
    }

    private static final class Transfer {
        final long deadline;
        final int maxBytes;
        final AtomicBoolean aborted = new AtomicBoolean();
        final AtomicReference<InputStream> stream = new AtomicReference<>();
        final AtomicReference<HttpURLConnection> connection = new AtomicReference<>();
        ScheduledFuture<?> expiry;
        Transfer(int timeoutMillis, int maxBytes) {
            if (timeoutMillis <= 0 || maxBytes <= 0) throw new IllegalArgumentException("Texture limits must be positive");
            deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis); this.maxBytes = maxBytes;
        }
        void start(CompletableFuture<?> result) {
            expiry = DEADLINES.schedule(() -> {
                if (result.completeExceptionally(new SocketTimeoutException("Texture deadline exceeded"))) abort();
            }, Math.max(1, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
        }
        int remainingMillis() throws IOException {
            check(); return (int) Math.max(1, Math.min(Integer.MAX_VALUE, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
        }
        void check() throws IOException {
            if (aborted.get()) throw new IOException("Texture transfer cancelled");
            if (System.nanoTime() >= deadline) throw new SocketTimeoutException("Texture deadline exceeded");
        }
        byte[] read(InputStream input) throws IOException {
            stream.set(input); check();
            try {
                ByteArrayOutputStream output = new ByteArrayOutputStream(); byte[] buffer = new byte[8192];
                int count;
                while ((count = input.read(buffer)) >= 0) {
                    check();
                    if (count > maxBytes - output.size()) throw new IOException("Texture body exceeds limit");
                    output.write(buffer, 0, count);
                }
                check(); return output.toByteArray();
            } finally { stream.compareAndSet(input, null); }
        }
        void abort() {
            if (!aborted.compareAndSet(false, true)) return;
            // 关闭 socket/流可能涉及底层锁；不能让取消调用阻塞客户端线程。
            InputStream active = stream.getAndSet(null); HttpURLConnection activeConnection = connection.getAndSet(null);
            Thread.ofVirtual().name("CSL-Texture-Abort").start(() -> { if (activeConnection != null) activeConnection.disconnect(); close(active); });
        }
        void finish() {
            if (expiry != null) expiry.cancel(false);
            HttpURLConnection active = connection.getAndSet(null); if (active != null) active.disconnect();
            close(stream.getAndSet(null));
        }
        static void close(Closeable closeable) { if (closeable != null) try { closeable.close(); } catch (IOException ignored) { } }
    }
}
