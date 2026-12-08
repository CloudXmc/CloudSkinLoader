package cloudskinloader.verification;

import cloudskinloader.bootstrap.mapping.Mappings;
import cloudskinloader.bootstrap.transformer.*;
import cloudskinloader.bootstrap.transformer.patch.*;
import java.util.List;
import org.junit.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import static org.junit.Assert.*;

public class R4TextureSafetyTransformationTest implements Opcodes {
    private static final String MANAGER="net/minecraft/client/resources/SkinManager";
    private static final String MODEL="net/minecraft/world/entity/player/PlayerModelType";
    private static final String TEXTURES="com/mojang/authlib/minecraft/MinecraftProfileTextures";
    private static final String DOWNLOADER="net/minecraft/client/renderer/texture/SkinTextureDownloader";
    private static final String FUTURE="Ljava/util/concurrent/CompletableFuture;";
    @Test public void completedTextureCallbackRefreshesCapturedModel(){
        ClassNode node=node(MANAGER);
        MethodNode initial=new MethodNode(ACC_STATIC,"readModel","(Ljava/lang/String;)L"+MODEL+";",null,null);
        initial.instructions.add(new VarInsnNode(ALOAD,0));initial.instructions.add(new MethodInsnNode(INVOKESTATIC,MODEL,"byLegacyServicesName","(Ljava/lang/String;)L"+MODEL+";",false));initial.instructions.add(new InsnNode(ARETURN));node.methods.add(initial);
        MethodNode callback=new MethodNode(ACC_STATIC,"lambda$registerTextures$0","("+FUTURE+FUTURE+FUTURE+"L"+MODEL+";L"+TEXTURES+";Ljava/lang/Void;)Ljava/lang/Object;",null,null);
        callback.instructions.add(new VarInsnNode(ALOAD,3));callback.instructions.add(new InsnNode(ARETURN));node.methods.add(callback);
        transform(node,new SkinManagerPatch(),"skin-manager.completed-model");
        MethodInsnNode hook=call(callback,"cloudskinloader/fake/FakeSkinManager","resolveModel");assertNotNull(hook);
        assertTrue(hook.getPrevious() instanceof InvokeDynamicInsnNode);
        assertEquals(ASTORE,hook.getNext().getNext().getOpcode());assertEquals(3,((VarInsnNode)hook.getNext().getNext()).var);
        assertNotNull(call(callback,TEXTURES,"skin"));assertNull(call(callback,"java/util/concurrent/CompletableFuture","join"));
    }
    @Test public void resourceSetGetterReturnsTheActualReplaceableField(){
        String manager="net/minecraft/server/packs/resources/ReloadableResourceManager";ClassNode node=node(manager);
        node.fields.add(new FieldNode(ACC_PRIVATE,"resources","Lnet/minecraft/server/packs/resources/CloseableResourceManager;",null,null));
        transform(node,new SkinTexturePatch(),"resource-manager.current-resource-set");
        assertTrue(node.interfaces.contains("cloudskinloader/fake/itf/IFakeIResourceManager$ResourceSet"));
        MethodNode getter=node.methods.stream().filter(m->m.name.equals("skinLoaderResourceSet")).findFirst().orElseThrow();
        FieldInsnNode field=(FieldInsnNode)getter.instructions.get(1);assertEquals(GETFIELD,field.getOpcode());assertEquals("resources",field.name);
    }
    @Test public void supplyAndCompositionBothPropagateDownloadCancellation(){
        ClassNode node=node(DOWNLOADER);MethodNode method=new MethodNode(ACC_PUBLIC,"downloadAndRegisterSkin","(Lnet/minecraft/resources/Identifier;Ljava/nio/file/Path;Ljava/lang/String;Z)"+FUTURE,null,null);
        method.instructions.add(new InsnNode(ACONST_NULL));method.instructions.add(new InsnNode(ACONST_NULL));
        method.instructions.add(new MethodInsnNode(INVOKESTATIC,"java/util/concurrent/CompletableFuture","supplyAsync","(Ljava/util/function/Supplier;Ljava/util/concurrent/Executor;)"+FUTURE,false));
        method.instructions.add(new InsnNode(ACONST_NULL));method.instructions.add(new MethodInsnNode(INVOKEVIRTUAL,"java/util/concurrent/CompletableFuture","thenCompose","(Ljava/util/function/Function;)"+FUTURE,false));method.instructions.add(new InsnNode(ARETURN));node.methods.add(method);
        transform(node,new SkinTexturePatch(),"skin-texture-downloader.then-compose");
        assertNotNull(call(method,"cloudskinloader/fake/texture/TextureDownloader","supplyAsync"));assertNotNull(call(method,"cloudskinloader/fake/texture/TextureDownloader","compose"));
        assertNull(call(method,"java/util/concurrent/CompletableFuture","thenCompose"));
    }
    @Test public void downloadUsesTheGameProxyAndBoundedIoImplementation(){
        ClassNode node=node(DOWNLOADER);node.fields.add(new FieldNode(ACC_PRIVATE,"proxy","Ljava/net/Proxy;",null,null));
        MethodNode method=new MethodNode(ACC_PRIVATE,"downloadSkin","(Ljava/nio/file/Path;Ljava/lang/String;)Lcom/mojang/blaze3d/platform/NativeImage;",null,null);method.instructions.add(new InsnNode(ACONST_NULL));method.instructions.add(new InsnNode(ARETURN));node.methods.add(method);
        transform(node,new SkinTexturePatch(),"skin-texture-downloader.bounded-download");
        MethodInsnNode hook=call(method,"cloudskinloader/fake/texture/TextureDownloader","downloadSkin");assertNotNull(hook);assertTrue(hook.getPrevious() instanceof FieldInsnNode);assertTrue(hook.desc.contains("Ljava/net/Proxy;"));
    }
    private static ClassNode node(String name){ClassNode node=new ClassNode();node.name=name;node.version=V21;node.access=ACC_PUBLIC;node.superName="java/lang/Object";return node;}
    private static MethodInsnNode call(MethodNode method,String owner,String name){for(AbstractInsnNode instruction:method.instructions.toArray())if(instruction instanceof MethodInsnNode call&&call.owner.equals(owner)&&call.name.equals(name))return call;return null;}
    private static void transform(ClassNode node,TransformationRuleProvider provider,String id){
        TransformationRuleProvider selected=()->provider.getTransformationRules().stream().filter(rule->rule.getId().endsWith(id)).toList();
        new TransformationPlan(List.of(selected),new RuntimeVersion(777,0),Mappings.EMPTY,new TransformationObserver(){public void ruleApplied(String rule,String name){}public void optionalRuleSkipped(String message){throw new AssertionError(message);}public void classTransformed(String name,Iterable<String> rules){}}).transform(node.name,node);
    }
}
