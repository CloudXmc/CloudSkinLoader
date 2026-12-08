package cloudskinloader.verification;

import cloudskinloader.bootstrap.mapping.Mappings;
import cloudskinloader.bootstrap.mapping.Parser;
import cloudskinloader.bootstrap.transformer.ClassTransformationReport;
import cloudskinloader.bootstrap.transformer.RuntimeVersion;
import cloudskinloader.bootstrap.transformer.TransformationObserver;
import cloudskinloader.bootstrap.transformer.TransformationPlan;
import cloudskinloader.bootstrap.transformer.TransformationRule;
import cloudskinloader.bootstrap.transformer.TransformationRuleProvider;
import org.junit.Test;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.*;

public class MappingAndTransformationContractTest {
    private static final TransformationObserver OBSERVER = new TransformationObserver() {
        @Override public void ruleApplied(String ruleId, String internalClassName) { }
        @Override public void optionalRuleSkipped(String message) { }
        @Override public void classTransformed(String internalClassName, Iterable<String> ruleIds) { }
    };

    @Test public void absentNamespaceKeepsOfficialClassNames() throws Exception {
        Mappings mappings = parse("<mapping><class name='net/minecraft/client/Minecraft'>"
            + "<name type='srg'>example/LegacyMinecraft</name></class></mapping>");
        assertEquals("net/minecraft/client/Minecraft", mappings.remapClassName("net/minecraft/client/Minecraft"));
    }

    @Test public void descriptorRemappingPreservesArraysAndReturnTypes() {
        Mappings mappings = new Mappings(Collections.singletonList(new Mappings.ClassMapping(
            "net/minecraft/client/Minecraft", "net/minecraft/class_310")));
        String original = "([Lnet/minecraft/client/Minecraft;I)Lnet/minecraft/client/Minecraft;";
        String mapped = "([Lnet/minecraft/class_310;I)Lnet/minecraft/class_310;";
        assertEquals(mapped, mappings.remapMethodDescriptor(original));
        assertEquals(original, mappings.unmapMethodDescriptor(mapped));
    }

    @Test public void methodOverloadsKeepTheirOwnDescriptors() throws Exception {
        Mappings mappings = parse("<mapping><class name='net/minecraft/client/Minecraft'>"
            + "<method name='get()V'><name type='intermediary'>method_one</name></method>"
            + "<method name='get(I)V'><name type='intermediary'>method_two</name></method>"
            + "</class></mapping>");
        assertEquals("method_one", mappings.remapMethodName("net/minecraft/client/Minecraft", "get", "()V"));
        assertEquals("method_two", mappings.remapMethodName("net/minecraft/client/Minecraft", "get", "(I)V"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void conflictingMappingsFailInsteadOfPickingRandomNamespace() throws Exception {
        parse("<mapping><class name='net/minecraft/client/Minecraft'>"
            + "<name type='intermediary'>net/minecraft/class_310</name>"
            + "<name type='intermediary'>net/minecraft/class_other</name></class></mapping>");
    }

    @Test(expected = IllegalStateException.class)
    public void simultaneouslySelectedApiVariantsFailClosed() {
        TransformationRule first = rule("skin.v1", context -> true);
        TransformationRule second = rule("skin.v2", context -> true);
        TransformationRuleProvider provider = () -> Arrays.asList(first, second);
        new TransformationPlan(Collections.singletonList(provider), new RuntimeVersion(777, 0), Mappings.EMPTY, OBSERVER);
    }

    @Test public void requiredPatchMismatchCannotSilentlySucceed() {
        String previous = System.getProperty("cloudskinloader.ignorePatchFailure");
        System.clearProperty("cloudskinloader.ignorePatchFailure");
        try {
            TransformationPlan plan = plan(rule("required", context -> false));
            ClassNode node = node();
            try {
                plan.transform(node.name, node);
                fail("Missing required patch must throw");
            } catch (IllegalStateException expected) {
                assertTrue(expected.getMessage().contains("did not modify any bytecode"));
            }
        } finally {
            if (previous == null) System.clearProperty("cloudskinloader.ignorePatchFailure");
            else System.setProperty("cloudskinloader.ignorePatchFailure", previous);
        }
    }

    @Test public void successfulTransformationRecordsRuleAndPreservesBytecode() {
        TransformationPlan plan = plan(rule("public", context -> {
            context.getCurrentClassNode().access |= Opcodes.ACC_PUBLIC;
            return true;
        }));
        ClassNode node = node();
        ClassTransformationReport report = plan.transform(node.name, node);
        assertTrue(report.isModified());
        assertEquals(Collections.singletonList("verification/public"), report.getAppliedRuleNames());
        assertTrue(report.getTransformedBytecode().length > 0);
        byte[] copy = report.getTransformedBytecode();
        copy[0] = 0;
        assertEquals((byte) 0xca, report.getTransformedBytecode()[0]);
    }

    private static Mappings parse(String xml) throws Exception {
        return new Parser().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), "intermediary");
    }

    private static TransformationRule rule(String name, TransformationRule.Operation operation) {
        return new TransformationRule("verification", name, 1, 0, "verification/Target", "", true, operation);
    }

    private static TransformationPlan plan(TransformationRule rule) {
        return new TransformationPlan(Collections.singletonList(() -> Collections.singletonList(rule)),
            new RuntimeVersion(777, 0), Mappings.EMPTY, OBSERVER);
    }

    private static ClassNode node() {
        ClassNode node = new ClassNode();
        node.version = Opcodes.V21;
        node.name = "verification/Target";
        node.superName = "java/lang/Object";
        return node;
    }
}
