import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;

/** Real Knot/classes and synchronous capture; no downloaded image, game Main/window/GPU. */
public final class TextureTypeContextSmoke {
    public static void main(String[] args) throws Exception {
        ClassLoader target = new Knot(EnvType.CLIENT).init(new String[]{"--version", args[0], "--gameDir", Path.of(args[1]).toAbsolutePath().toString()});
        Thread.currentThread().setContextClassLoader(target);
        Class.forName("net.minecraft.client.resources.SkinManager", true, target);
        Class<?> hook = Class.forName("cloudskinloader.fake.texture.FakeHttpTexture$V2", true, target);
        Class<?> identifier = Class.forName("net.minecraft.resources.Identifier", true, target);
        Class<?> texture = Class.forName("com.mojang.authlib.minecraft.MinecraftProfileTexture", true, target);
        Class<?> type = Class.forName("com.mojang.authlib.minecraft.MinecraftProfileTexture$Type", true, target);
        Class<?> function4 = Class.forName("com.mojang.datafixers.util.Function4", true, target);
        Object location = identifier.getMethod("fromNamespaceAndPath", String.class, String.class).invoke(null, "regression", "arbitrary");
        Method download = hook.getMethod("downloadAndRegisterSkin", function4, identifier, Path.class, String.class, boolean.class, texture, type);
        Method create = hook.getMethod("createTexture", Function.class, identifier, boolean.class);
        Field contextField = hook.getDeclaredField("DOWNLOAD_TYPE"); contextField.setAccessible(true);
        ThreadLocal<?> context = (ThreadLocal<?>) contextField.get(null);
        int checks = 0;
        for (String expected : new String[]{"ELYTRA", "CAPE"}) {
            Object enumValue = java.util.Arrays.stream(type.getEnumConstants()).filter(value -> ((Enum<?>) value).name().equals(expected)).findFirst().orElseThrow();
            Object original = Proxy.newProxyInstance(target, new Class<?>[]{function4}, (proxy, method, values) -> {
                if (!method.getName().equals("apply")) throw new UnsupportedOperationException(method.getName());
                Function<Object, CompletableFuture<?>> register = image -> CompletableFuture.completedFuture(location);
                Object captured = create.invoke(null, register, location, false);
                Boolean processCape = null;
                for (Field field : captured.getClass().getDeclaredFields()) {
                    if (field.getType() == boolean.class) { field.setAccessible(true); processCape = field.getBoolean(captured); }
                }
                if (processCape == null || processCape != expected.equals("CAPE")) throw new AssertionError("Wrong captured type for " + expected);
                return CompletableFuture.completedFuture(null);
            });
            ((CompletableFuture<?>) download.invoke(null, original, location, Path.of("unused"), "unused", false, null, enumValue)).join();
            if (context.get() != null) throw new AssertionError("Synchronous type context leaked");
            checks++;
        }
        Object elytra = java.util.Arrays.stream(type.getEnumConstants()).filter(value -> ((Enum<?>) value).name().equals("ELYTRA")).findFirst().orElseThrow();
        IllegalStateException expectedFailure = new IllegalStateException("diagnostic download failure");
        Object failedOriginal = Proxy.newProxyInstance(target, new Class<?>[]{function4}, (proxy, method, values) -> { throw expectedFailure; });
        try {
            download.invoke(null, failedOriginal, location, Path.of("unused"), "unused", false, null, elytra);
            throw new AssertionError("Expected original download failure");
        } catch (InvocationTargetException failure) {
            if (failure.getCause() != expectedFailure) throw failure;
        }
        if (context.get() != null) throw new AssertionError("Failed synchronous download leaked type context");
        Class<?> cache = Class.forName("net.minecraft.client.resources.SkinManager$TextureCache", false, target);
        cache.getDeclaredMethods();
        if (hook.getClassLoader() != target || cache.getClassLoader() != target) throw new AssertionError("Bypassed Knot");
        System.out.println("TEXTURE_TYPE_CONTEXT_SMOKE_OK minecraft=" + args[0] + " classifiedCalls=" + checks + " typeCapturedSynchronously=true contextCleared=true failedDownloadContextCleared=true productionHook=true knot=true gameMain=false gpu=false");
    }
}
