package cloudskinloader.bootstrap.installer;

import cloudskinloader.bootstrap.mapping.Mappings;
import cloudskinloader.bootstrap.mapping.Parser;
import cloudskinloader.bootstrap.util.XmlUtils;
import org.junit.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.w3c.dom.Document;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** 无成员映射时不应打开 Forge 已补丁化、仍带原始摘要的游戏类。 */
public class EmptyMemberMappingsTest {
    @Test public void emptyMethodMappingsDoNotReadRuntimeClass() throws Exception {
        assertWithoutRuntimeResources(new BytecodeRemapper(Mappings.EMPTY), false);
    }

    @Test public void emptyFieldMappingsDoNotReadRuntimeClass() throws Exception {
        assertWithoutRuntimeResources(new BytecodeRemapper(Mappings.EMPTY), true);
    }

    @Test public void classOnlyMappingsStillRemapDescriptorsWithoutReadingMembers() throws Exception {
        BytecodeRemapper remapper = new BytecodeRemapper(parse("<mapping><class name='source/Owner'>"
            + "<name type='test'>target/Owner</name></class></mapping>"));
        assertEquals("target/Owner", remapper.map("source/Owner"));
        assertEquals("(Ltarget/Owner;)Ltarget/Owner;", remapper.mapMethodDesc("(Lsource/Owner;)Lsource/Owner;"));
        assertWithoutRuntimeResources(remapper, false);
        assertWithoutRuntimeResources(remapper, true);
    }

    @Test public void fieldMappingsDoNotForceUnmappedMethodResourceReads() throws Exception {
        BytecodeRemapper remapper = new BytecodeRemapper(parse("<mapping><class name='source/Parent'>"
            + "<field name='field'><name type='test'>mappedField</name></field></class></mapping>"));
        assertWithoutRuntimeResources(remapper, false);
    }

    @Test public void methodMappingsDoNotForceUnmappedFieldResourceReads() throws Exception {
        BytecodeRemapper remapper = new BytecodeRemapper(parse("<mapping><class name='source/Parent'>"
            + "<method name='method()V'><name type='test'>mappedMethod</name></method></class></mapping>"));
        assertWithoutRuntimeResources(remapper, true);
    }

    @Test public void inheritedMethodMappingsStillResolveWhenPresent() throws Exception {
        BytecodeRemapper remapper = new BytecodeRemapper(parse("<mapping><class name='source/Parent'>"
            + "<method name='method()V'><name type='test'>mappedMethod</name></method></class></mapping>"));
        remapper.addClassInheritance(type("source/Child", "source/Parent"));
        remapper.addClassInheritance(type("source/Parent", "java/lang/Object"));
        assertEquals("mappedMethod", remapper.mapMethodName("source/Child", "method", "()V"));
    }

    @Test public void inheritedFieldMappingsStillResolveWhenPresent() throws Exception {
        BytecodeRemapper remapper = new BytecodeRemapper(parse("<mapping><class name='source/Parent'>"
            + "<field name='field'><name type='test'>mappedField</name></field></class></mapping>"));
        remapper.addClassInheritance(type("source/Child", "source/Parent"));
        remapper.addClassInheritance(type("source/Parent", "java/lang/Object"));
        assertEquals("mappedField", remapper.mapFieldName("source/Child", "field", "I"));
    }

    @Test public void forge12111OfficialMappingsNeedNoRuntimeMemberResources() throws Exception { assertOfficialMappings(774, 4671); }
    @Test public void forge261OfficialMappingsNeedNoRuntimeMemberResources() throws Exception { assertOfficialMappings(775, 4786); }
    @Test public void forge2611OfficialMappingsNeedNoRuntimeMemberResources() throws Exception { assertOfficialMappings(775, 4788); }
    @Test public void forge2612OfficialMappingsNeedNoRuntimeMemberResources() throws Exception { assertOfficialMappings(775, 4790); }
    @Test public void forge262OfficialMappingsNeedNoRuntimeMemberResources() throws Exception { assertOfficialMappings(776, 4903); }
    @Test public void forge263OfficialMappingsNeedNoRuntimeMemberResources() throws Exception { assertOfficialMappings(777, 5023); }

    private static void assertOfficialMappings(int protocol, int world) throws Exception {
        Document document;
        try (InputStream input = EmptyMemberMappingsTest.class.getResourceAsStream("/cloudskinloader/mapping.xml")) {
            assertTrue("Bundled production mappings must exist", input != null);
            document = XmlUtils.parseDocument(new InputStreamReader(input, StandardCharsets.UTF_8), "production mapping.xml");
        }
        Method build = Parser.class.getDeclaredMethod("buildMappings", Document.class, String.class, int.class, int.class);
        build.setAccessible(true);
        Mappings mappings = (Mappings) build.invoke(new Parser(), document, "official", protocol, world);
        for (Mappings.ClassMapping mapping : mappings.getClassMappings()) {
            assertTrue("Unexpected field mapping at protocol " + protocol, mapping.getFieldMappings().isEmpty());
            assertTrue("Unexpected method mapping at protocol " + protocol, mapping.getMethodMappings().isEmpty());
        }
        BytecodeRemapper remapper = new BytecodeRemapper(mappings);
        assertWithoutRuntimeResources(remapper, false);
        assertWithoutRuntimeResources(remapper, true);
    }

    private static void assertWithoutRuntimeResources(BytecodeRemapper remapper, boolean field) throws Exception {
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        Thread.currentThread().setContextClassLoader(new ClassLoader(null) {
            @Override public InputStream getResourceAsStream(String name) {
                throw new SecurityException("SHA-384 digest error for " + name);
            }
        });
        try {
            if (field) assertEquals("value", remapper.mapFieldName("net/minecraft/client/Minecraft", "value", "I"));
            else assertEquals("getInstance", remapper.mapMethodName("net/minecraft/client/Minecraft", "getInstance", "()Lnet/minecraft/client/Minecraft;"));
        } finally {
            Thread.currentThread().setContextClassLoader(original);
        }
    }

    private static Mappings parse(String xml) throws Exception {
        return new Parser().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), "test");
    }

    private static byte[] type(String name, String parent) {
        ClassWriter writer = new ClassWriter(0);
        writer.visit(Opcodes.V21, Opcodes.ACC_PUBLIC, name, null, parent, null);
        writer.visitEnd();
        return writer.toByteArray();
    }
}
