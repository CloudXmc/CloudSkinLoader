package cloudskinloader.verification;

import cloudskinloader.bootstrap.mapping.Mappings;
import cloudskinloader.bootstrap.transformer.RuntimeVersion;
import cloudskinloader.bootstrap.transformer.TransformationObserver;
import cloudskinloader.bootstrap.transformer.TransformationPlan;
import cloudskinloader.bootstrap.transformer.patch.SkinManagerPatch;
import java.util.Collections;
import org.junit.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import static org.junit.Assert.*;

/** The modern hook must carry the enum provided by TextureCache, not infer a path name. */
public class R3TextureTypeTransformationTest implements Opcodes {
    private static final String CACHE = "net/minecraft/client/resources/SkinManager$TextureCache";
    private static final String MANAGER = "net/minecraft/client/resources/SkinManager";
    private static final String DOWNLOADER = "net/minecraft/client/renderer/texture/SkinTextureDownloader";
    private static final String TYPE = "Lcom/mojang/authlib/minecraft/MinecraftProfileTexture$Type;";

    @Test public void modernCacheSuppliesExplicitTextureType() {
        ClassNode node = textureCache();
        new TransformationPlan(Collections.singletonList(new SkinManagerPatch()), new RuntimeVersion(777, 0), Mappings.EMPTY,
            new TransformationObserver() {
                public void ruleApplied(String rule, String name) { }
                public void optionalRuleSkipped(String message) { }
                public void classTransformed(String name, Iterable<String> rules) { }
            }).transform(node.name, node);
        MethodNode method = node.methods.get(0);
        MethodInsnNode hook = null;
        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (instruction instanceof MethodInsnNode call && call.owner.equals("cloudskinloader/fake/texture/FakeHttpTexture$V2")) hook = call;
        }
        assertNotNull("Texture downloader redirected", hook);
        assertTrue("The explicit enum is the last hook argument", hook.desc.contains(TYPE + ")"));
        assertTrue(hook.getPrevious() instanceof FieldInsnNode);
        FieldInsnNode enumLoad = (FieldInsnNode) hook.getPrevious();
        assertEquals(GETFIELD, enumLoad.getOpcode()); assertEquals(CACHE, enumLoad.owner);
        assertEquals("type", enumLoad.name); assertEquals(TYPE, enumLoad.desc);
    }

    private static ClassNode textureCache() {
        ClassNode node = new ClassNode(); node.version = V21; node.access = ACC_PUBLIC; node.name = CACHE; node.superName = "java/lang/Object";
        node.fields.add(new FieldNode(ACC_PRIVATE, "this$0", "L" + MANAGER + ";", null, null));
        node.fields.add(new FieldNode(ACC_PRIVATE, "type", TYPE, null, null));
        MethodNode method = new MethodNode(ACC_PRIVATE, "registerTexture", "(Lcom/mojang/authlib/minecraft/MinecraftProfileTexture;)Ljava/util/concurrent/CompletableFuture;", null, null);
        method.instructions.add(new VarInsnNode(ALOAD, 0));
        method.instructions.add(new FieldInsnNode(GETFIELD, CACHE, "this$0", "L" + MANAGER + ";"));
        method.instructions.add(new FieldInsnNode(GETFIELD, MANAGER, "skinTextureDownloader", "L" + DOWNLOADER + ";"));
        method.instructions.add(new InsnNode(ACONST_NULL)); method.instructions.add(new InsnNode(ACONST_NULL));
        method.instructions.add(new LdcInsnNode("unused")); method.instructions.add(new InsnNode(ICONST_0));
        method.instructions.add(new MethodInsnNode(INVOKEVIRTUAL, DOWNLOADER, "downloadAndRegisterSkin", "(Lnet/minecraft/resources/Identifier;Ljava/nio/file/Path;Ljava/lang/String;Z)Ljava/util/concurrent/CompletableFuture;", false));
        method.instructions.add(new InsnNode(ARETURN)); method.maxStack = 5; method.maxLocals = 2;
        node.methods.add(method); return node;
    }
}
