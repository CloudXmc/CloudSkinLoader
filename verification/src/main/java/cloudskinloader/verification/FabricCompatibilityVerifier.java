package cloudskinloader.verification;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import cloudskinloader.bootstrap.mapping.Loader;
import cloudskinloader.bootstrap.mapping.Mappings;
import cloudskinloader.bootstrap.mapping.VersionMetadataReader;
import cloudskinloader.bootstrap.transformer.ClassTransformationReport;
import cloudskinloader.bootstrap.transformer.RuntimeVersion;
import cloudskinloader.bootstrap.transformer.TransformationObserver;
import cloudskinloader.bootstrap.transformer.TransformationPlan;
import cloudskinloader.bootstrap.transformer.TransformationRule;
import cloudskinloader.bootstrap.transformer.TransformationRuleProvider;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.analysis.Analyzer;
import org.objectweb.asm.tree.analysis.BasicValue;
import org.objectweb.asm.tree.analysis.BasicVerifier;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.jar.JarEntry;
import java.util.jar.JarInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** 在独立 JVM 中验证官方客户端字节码，不启动游戏或访问账号。 */
public final class FabricCompatibilityVerifier {
    private final List<Map<String, Object>> checks = new ArrayList<>();
    private final Map<String, ClassNode> runtimeClasses = new HashMap<>();
    private int failures;
    private int errors;
    private int analyzedMethods;
    private int transformedTargets;
    private int selectedRuleCount;
    private int appliedRuleCount;

    public static void main(String[] arguments) throws Exception {
        if (arguments.length != 4 && arguments.length != 5) {
            throw new IllegalArgumentException("Usage: <minecraft-version> <named-client.jar> <installable-mod.jar> <report.json> [mapping-namespace]");
        }
        FabricCompatibilityVerifier verifier = new FabricCompatibilityVerifier();
        String mappingNamespace = arguments.length == 5 ? arguments[4] : "intermediary";
        verifier.run(arguments[0], Paths.get(arguments[1]), Paths.get(arguments[2]), mappingNamespace);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("minecraft", arguments[0]);
        result.put("mappingNamespace", mappingNamespace);
        result.put("total", verifier.checks.size());
        result.put("failures", verifier.failures);
        result.put("errors", verifier.errors);
        result.put("skipped", 0);
        result.put("transformedTargets", verifier.transformedTargets);
        result.put("analyzedMethods", verifier.analyzedMethods);
        result.put("selectedRules", verifier.selectedRuleCount);
        result.put("appliedRules", verifier.appliedRuleCount);
        result.put("scope", "Official client ASM transformation, data-flow and injected runtime method linkage; no in-game rendering test");
        result.put("checks", verifier.checks);
        Path report = Paths.get(arguments[3]);
        if (report.getParent() != null) Files.createDirectories(report.getParent());
        Files.write(report, new GsonBuilder().setPrettyPrinting().create().toJson(result).getBytes(StandardCharsets.UTF_8));
        System.out.println("TOTAL " + verifier.checks.size() + ", FAILURES " + verifier.failures + ", ERRORS " + verifier.errors + ", SKIPPED 0");
        if (verifier.failures != 0 || verifier.errors != 0) System.exit(1);
    }

    private void run(String expectedVersion, Path clientPath, Path modPath, String mappingNamespace) throws Exception {
        // 明确禁止通过忽略补丁失败，让不兼容版本假通过。
        System.setProperty("cloudskinloader.ignorePatchFailure", "false");
        try (ZipFile client = new ZipFile(clientPath.toFile()); ZipFile mod = new ZipFile(modPath.toFile())) {
            JsonObject version;
            try (Reader reader = new InputStreamReader(client.getInputStream(requiredEntry(client, "version.json")), StandardCharsets.UTF_8)) {
                version = new JsonParser().parse(reader).getAsJsonObject();
            }
            check("official-client-version", expectedVersion.equals(version.get("id").getAsString()), version.get("id").getAsString());
            int protocol = version.get("protocol_version").getAsInt();
            int world = version.get("world_version").getAsInt();
            check("bootstrap-protocol-detection", protocol == VersionMetadataReader.PROTOCOL_VERSION,
                "expected=" + protocol + ", actual=" + VersionMetadataReader.PROTOCOL_VERSION);
            check("bootstrap-world-detection", world == VersionMetadataReader.WORLD_VERSION,
                "expected=" + world + ", actual=" + VersionMetadataReader.WORLD_VERSION);

            List<TransformationRuleProvider> providers = new ArrayList<>();
            for (TransformationRuleProvider provider : ServiceLoader.load(TransformationRuleProvider.class)) providers.add(provider);
            check("patch-providers-discovered", providers.size() == 4, "providers=" + providers.size());
            Mappings mappings = Loader.load(FabricCompatibilityVerifier.class.getClassLoader(), mappingNamespace);
            RuntimeVersion runtimeVersion = new RuntimeVersion(protocol, world);
            Set<String> expectedRules = new LinkedHashSet<>();
            for (TransformationRuleProvider provider : providers) {
                for (TransformationRule rule : provider.getTransformationRules()) {
                    if (rule.getVersionSelector().matches(runtimeVersion)) expectedRules.add(rule.getId());
                }
            }
            TransformationPlan plan = new TransformationPlan(providers, runtimeVersion, mappings, new TransformationObserver() {
                @Override public void ruleApplied(String ruleId, String internalClassName) { }
                @Override public void optionalRuleSkipped(String message) { throw new AssertionError(message); }
                @Override public void classTransformed(String internalClassName, Iterable<String> ruleIds) { }
            });
            check("active-rules-exist", plan.getActiveRuleCount() > 0, "rules=" + plan.getActiveRuleCount());
            selectedRuleCount = expectedRules.size();
            check("official-namespace-selected", plan.getTargetClassNames().stream().noneMatch(name -> name.startsWith("net/minecraft/class_")),
                "Named client class names must match the selected runtime namespace");
            indexNestedRuntime(mod);
            Set<String> appliedRules = new LinkedHashSet<>();
            for (String target : plan.getTargetClassNames()) {
                ZipEntry entry = client.getEntry(target + ".class");
                check("target-present:" + target, entry != null, target);
                if (entry == null) continue;
                try {
                    byte[] original;
                    try (InputStream input = client.getInputStream(entry)) { original = readAll(input); }
                    ClassTransformationReport transformed = plan.transform(target, original);
                    appliedRules.addAll(transformed.getAppliedRuleNames());
                    check("target-transformed:" + target, transformed.isModified(), transformed.getAppliedRuleNames().toString());
                    if (transformed.isModified()) transformedTargets++;
                    ClassNode node = new ClassNode();
                    new ClassReader(transformed.getTransformedBytecode()).accept(node, ClassReader.EXPAND_FRAMES);
                    verifyRuntimeContracts(node);
                    for (MethodNode method : node.methods) {
                        if ((method.access & (Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE)) != 0) continue;
                        analyzedMethods++;
                        try {
                            new Analyzer<BasicValue>(new BasicVerifier()).analyze(node.name, method);
                            check("data-flow:" + target + "." + method.name + method.desc, true, "ASM BasicVerifier");
                        } catch (Exception exception) {
                            check("data-flow:" + target + "." + method.name + method.desc, false, exception.toString());
                        }
                        verifyInjectedMethods(target, method);
                    }
                } catch (Throwable failure) {
                    error("transform:" + target, failure);
                }
            }
            for (String rule : expectedRules) check("selected-rule-applied:" + rule, appliedRules.contains(rule), rule);
            appliedRuleCount = appliedRules.size();
            check("applied-rule-count", expectedRules.size() == appliedRules.size(), "expected=" + expectedRules.size() + ", applied=" + appliedRules.size());
        }
    }

    private void indexNestedRuntime(ZipFile mod) throws Exception {
        ZipEntry common = requiredEntry(mod, "META-INF/jar-jar/CloudSkinLoader-Common.jar");
        try (JarInputStream input = new JarInputStream(mod.getInputStream(common))) {
            JarEntry entry;
            while ((entry = input.getNextJarEntry()) != null) {
                if (entry.getName().endsWith(".class") && !entry.getName().startsWith("META-INF/versions/")) {
                    ClassNode node = new ClassNode();
                    new ClassReader(readAll(input)).accept(node, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
                    runtimeClasses.put(node.name, node);
                }
            }
        }
        check("nested-runtime-classes", runtimeClasses.containsKey("cloudskinloader/fake/FakeSkinManager"), "classes=" + runtimeClasses.size());
    }

    private void verifyInjectedMethods(String target, MethodNode method) {
        for (AbstractInsnNode instruction : method.instructions.toArray()) {
            if (instruction instanceof MethodInsnNode) {
                MethodInsnNode invocation = (MethodInsnNode) instruction;
                verifyInjectedMethod(target, invocation.owner, invocation.name, invocation.desc);
            } else if (instruction instanceof InvokeDynamicInsnNode) {
                for (Object argument : ((InvokeDynamicInsnNode) instruction).bsmArgs) {
                    if (argument instanceof Handle) {
                        Handle handle = (Handle) argument;
                        if (handle.getTag() >= Opcodes.H_INVOKEVIRTUAL) verifyInjectedMethod(target, handle.getOwner(), handle.getName(), handle.getDesc());
                    }
                }
            }
        }
    }

    private void verifyRuntimeContracts(ClassNode node) {
        if ("net/minecraft/client/resources/SkinManager$CacheKey".equals(node.name)) {
            check("cache-key-public-non-final", (node.access & Opcodes.ACC_PUBLIC) != 0 && (node.access & Opcodes.ACC_FINAL) == 0,
                "Common FakeCacheKey subclasses the originally private/final Minecraft cache key");
            check("cache-key-constructor-public", hasPublicConstructor(node, "(Ljava/util/UUID;Lcom/mojang/authlib/properties/Property;)V"),
                "Common must be able to invoke the cache key constructor");
        }
        if ("net/minecraft/resources/Identifier".equals(node.name)) {
            check("identifier-constructor-public", hasPublicConstructor(node, "(Ljava/lang/String;Ljava/lang/String;)V"),
                "Runtime constructs identifiers using namespace and path");
        }
        if ("com/mojang/blaze3d/platform/NativeImage".equals(node.name)) {
            check("native-image-bridge-interface", node.interfaces.contains("cloudskinloader/fake/itf/IFakeNativeImage"),
                "Common texture code uses its bridge interface; native getPixel/setPixel remain the game implementation");
        }
        if ("net/minecraft/server/packs/resources/Resource".equals(node.name)) {
            check("resource-bridge-interfaces", node.interfaces.contains("cloudskinloader/fake/itf/IFakeIResource$V1")
                && node.interfaces.contains("cloudskinloader/fake/itf/IFakeIResource$V2"), "Both resource bridge generations must be declared");
        }
        if ("net/minecraft/server/packs/resources/ResourceManager".equals(node.name)) {
            check("resource-manager-bridge-interfaces", node.interfaces.contains("cloudskinloader/fake/itf/IFakeIResourceManager$V1")
                && node.interfaces.contains("cloudskinloader/fake/itf/IFakeIResourceManager$V2"), "Both resource manager bridge generations must be declared");
        }
    }

    private static boolean hasPublicConstructor(ClassNode node, String descriptor) {
        for (MethodNode method : node.methods) {
            if ("<init>".equals(method.name) && descriptor.equals(method.desc)) {
                return (method.access & Opcodes.ACC_PUBLIC) != 0 && (method.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED)) == 0;
            }
        }
        return false;
    }

    private void verifyInjectedMethod(String target, String owner, String name, String descriptor) {
        if (!owner.startsWith("cloudskinloader/")) return;
        check("runtime-link:" + target + "->" + owner + "." + name + descriptor,
            findMethod(owner, name, descriptor, new LinkedHashSet<String>()), "Injected hook must exist in nested Common runtime");
    }

    private boolean findMethod(String owner, String name, String descriptor, Set<String> visited) {
        if (!visited.add(owner)) return false;
        ClassNode node = runtimeClasses.get(owner);
        if (node == null) return false;
        for (MethodNode method : node.methods) if (method.name.equals(name) && method.desc.equals(descriptor)) return true;
        if (node.superName != null && findMethod(node.superName, name, descriptor, visited)) return true;
        for (String interfaceName : node.interfaces) if (findMethod(interfaceName, name, descriptor, visited)) return true;
        return false;
    }

    private void check(String name, boolean passed, String detail) {
        Map<String, Object> check = new LinkedHashMap<>();
        check.put("name", name);
        check.put("passed", passed);
        check.put("detail", detail);
        checks.add(check);
        if (!passed) failures++;
        if (!passed) System.err.println("FAIL " + name + ": " + detail);
    }

    private void error(String name, Throwable failure) {
        errors++;
        Map<String, Object> check = new LinkedHashMap<>();
        check.put("name", name);
        check.put("passed", false);
        check.put("error", failure.toString());
        checks.add(check);
        failure.printStackTrace(System.err);
    }

    private static ZipEntry requiredEntry(ZipFile archive, String name) {
        ZipEntry entry = archive.getEntry(name);
        if (entry == null) throw new AssertionError("Missing archive entry: " + name);
        return entry;
    }

    private static byte[] readAll(InputStream input) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        return output.toByteArray();
    }
}
