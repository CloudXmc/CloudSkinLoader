package cloudskinloader.verification;

import cloudskinloader.bootstrap.mapping.Mappings;
import cloudskinloader.bootstrap.transformer.ClassTransformationContext;
import cloudskinloader.bootstrap.transformer.TransformationRule;
import cloudskinloader.bootstrap.transformer.patch.SkinTexturePatch;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import static org.junit.Assert.*;

/** 验证第三方必需注入点仍可定位，且保留锚点不会让下载重复执行。 */
public class TweakermoreTextureAnchorTest implements Opcodes {
    private static final String GAME = "net/minecraft/client/renderer/texture/SkinTextureDownloader";
    private static final String IDENTIFIER = "net/minecraft/resources/Identifier";
    private static final String SAFE = "cloudskinloader/fake/texture/TextureDownloader";
    private static final String FUTURE = "Ljava/util/concurrent/CompletableFuture;";
    private static final String SUPPLY = "(Ljava/util/function/Supplier;Ljava/util/concurrent/Executor;)" + FUTURE;
    private static final String DESC = "(L" + IDENTIFIER + ";Ljava/nio/file/Path;Ljava/lang/String;Z)" + FUTURE;
    private static final String TEST = TweakermoreTextureAnchorTest.class.getName().replace('.', '/');
    private static final AtomicInteger downloads = new AtomicInteger();
    private static final AtomicInteger safeCalls = new AtomicInteger();

    @Test public void instanceDownloaderKeepsRequiredAnchorAndRunsOnlySafeDownload() throws Exception {
        verify(false, false);
    }

    @Test public void staticDownloaderKeepsRequiredAnchorAndRunsOnlySafeDownload() throws Exception {
        verify(true, false);
    }

    @Test public void earlierThirdPartyInjectionDoesNotBreakSafeDownload() throws Exception {
        verify(false, true);
    }

    private static void verify(boolean isStatic, boolean injectedBefore) throws Exception {
        downloads.set(0);
        safeCalls.set(0);
        ClassNode node = type(GAME);
        MethodNode method = new MethodNode(ACC_PUBLIC | (isStatic ? ACC_STATIC : 0),
            "downloadAndRegisterSkin", DESC, null, null);
        method.instructions.add(new MethodInsnNode(INVOKESTATIC, TEST, "supplier", "()Ljava/util/function/Supplier;", false));
        method.instructions.add(new MethodInsnNode(INVOKESTATIC, TEST, "executor", "()Ljava/util/concurrent/Executor;", false));
        MethodInsnNode anchor = new MethodInsnNode(INVOKESTATIC, "java/util/concurrent/CompletableFuture", "supplyAsync", SUPPLY, false);
        method.instructions.add(anchor);
        method.instructions.add(new InsnNode(ARETURN));
        node.methods.add(method);
        if (injectedBefore) injectIdentity(method, anchor);

        TransformationRule rule = new SkinTexturePatch().getTransformationRules().stream()
            .filter(candidate -> candidate.getId().endsWith("skin-texture-downloader.then-compose"))
            .findFirst().orElseThrow();
        assertTrue(rule.getOperation().apply(ClassTransformationContext.create(GAME, node, Mappings.EMPTY)));
        int anchors = 0;
        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (instruction instanceof MethodInsnNode call && call.getOpcode() == INVOKESTATIC
                && call.owner.equals("java/util/concurrent/CompletableFuture")
                && call.name.equals("supplyAsync") && call.desc.equals(SUPPLY)) anchors++;
        }
        // 对应 Tweakermore 正式 JAR 的 @ModifyExpressionValue 的必需 selector。
        assertEquals("Tweakermore must find exactly one vanilla invocation", 1, anchors);
        if (!injectedBefore) injectIdentity(method, anchor);

        ClassNode bridge = type(SAFE);
        MethodNode supply = new MethodNode(ACC_PUBLIC | ACC_STATIC, "supplyAsync", SUPPLY, null, null);
        supply.instructions.add(new VarInsnNode(ALOAD, 0));
        supply.instructions.add(new VarInsnNode(ALOAD, 1));
        supply.instructions.add(new MethodInsnNode(INVOKESTATIC, TEST, "safeSupply", SUPPLY, false));
        supply.instructions.add(new InsnNode(ARETURN));
        bridge.methods.add(supply);
        Map<String, byte[]> definitions = Map.of(GAME.replace('/', '.'), bytes(node),
            SAFE.replace('/', '.'), bytes(bridge), IDENTIFIER.replace('/', '.'), bytes(type(IDENTIFIER)));
        ClassLoader loader = new ClassLoader(TweakermoreTextureAnchorTest.class.getClassLoader()) {
            @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
                byte[] data = definitions.get(name);
                if (data == null) throw new ClassNotFoundException(name);
                return defineClass(name, data, 0, data.length);
            }
        };
        Class<?> target = loader.loadClass(GAME.replace('/', '.'));
        Object receiver = isStatic ? null : target.getConstructor().newInstance();
        CompletableFuture<?> result = (CompletableFuture<?>) target.getMethod("downloadAndRegisterSkin",
            loader.loadClass(IDENTIFIER.replace('/', '.')), java.nio.file.Path.class, String.class, boolean.class)
            .invoke(receiver, null, null, null, false);
        assertEquals("downloaded", result.join());
        assertEquals("The safe implementation must execute", 1, safeCalls.get());
        assertEquals("The original anchor must not duplicate the supplier", 1, downloads.get());
    }

    private static void injectIdentity(MethodNode method, AbstractInsnNode anchor) {
        method.instructions.insert(anchor, new MethodInsnNode(INVOKESTATIC, TEST, "identity", "(" + FUTURE + ")" + FUTURE, false));
    }

    public static CompletableFuture<?> identity(CompletableFuture<?> future) { return future; }
    public static Supplier<String> supplier() { return () -> { downloads.incrementAndGet(); return "downloaded"; }; }
    public static Executor executor() { return Runnable::run; }
    public static <T> CompletableFuture<T> safeSupply(Supplier<T> supplier, Executor executor) {
        safeCalls.incrementAndGet();
        return CompletableFuture.supplyAsync(supplier, executor);
    }

    private static ClassNode type(String name) {
        ClassNode node = new ClassNode();
        node.version = V21; node.access = ACC_PUBLIC; node.name = name; node.superName = "java/lang/Object";
        MethodNode constructor = new MethodNode(ACC_PUBLIC, "<init>", "()V", null, null);
        constructor.instructions.add(new VarInsnNode(ALOAD, 0));
        constructor.instructions.add(new MethodInsnNode(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false));
        constructor.instructions.add(new InsnNode(RETURN));
        node.methods.add(constructor);
        return node;
    }

    private static byte[] bytes(ClassNode node) {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        node.accept(writer);
        return writer.toByteArray();
    }
}
