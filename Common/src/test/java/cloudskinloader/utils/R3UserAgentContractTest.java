package cloudskinloader.utils;

import cloudskinloader.CustomSkinLoader;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

/** 保留原源码的动态 UA 与六种占位符，不误回退为旧的固定请求头。 */
public class R3UserAgentContractTest {
    private static final String LOADER_NAME = "cloudskinloader.modLoader.name";
    private static final String LOADER_VERSION = "cloudskinloader.modLoader.version";
    private String oldLoaderName;
    private String oldLoaderVersion;
    private String oldJavaVersion;

    @Before
    public void saveProperties() {
        oldLoaderName = System.getProperty(LOADER_NAME);
        oldLoaderVersion = System.getProperty(LOADER_VERSION);
        oldJavaVersion = System.getProperty("java.version");
        System.setProperty(LOADER_NAME, "Fabric");
        System.setProperty(LOADER_VERSION, "0.19.5");
        System.setProperty("java.version", "25.0.4.1");
    }

    @After
    public void restoreProperties() {
        restoreProperty(LOADER_NAME, oldLoaderName);
        restoreProperty(LOADER_VERSION, oldLoaderVersion);
        restoreProperty("java.version", oldJavaVersion);
    }

    @Test
    public void nullUserAgentIncludesRuntimeVersions() {
        assertEquals(expectedDefault(), UserAgentUtil.expandUserAgent(null));
    }

    @Test
    public void allSixPlaceholdersExpandWithoutChangingCustomLiteralText() {
        String template = "prefix [{DEFAULT_USER_AGENT}] / {CSL_VERSION} / {MINECRAFT_VERSION}"
                + " / {MOD_LOADER_NAME} / {MOD_LOADER_VERSION} / {JAVA_VERSION} / {UNRECOGNIZED}";
        String expected = "prefix [" + expectedDefault() + "] / "
                + token(CustomSkinLoader.CustomSkinLoader_FULL_VERSION) + " / "
                + token(MinecraftUtil.getMinecraftMainVersion())
                + " / Fabric / 0.19.5 / 25.0.4.1 / {UNRECOGNIZED}";
        assertEquals(expected, UserAgentUtil.expandUserAgent(template));
    }

    @Test
    public void emptyAndLiteralUserAgentsRemainUserControlled() {
        assertEquals("", UserAgentUtil.expandUserAgent(""));
        assertEquals("R3-Client/1.0", UserAgentUtil.expandUserAgent("R3-Client/1.0"));
    }

    @Test
    public void runtimeComponentsCannotInjectControlCharactersIntoHeader() {
        System.setProperty(LOADER_NAME, " Fabric\r\nInjected: x ");
        System.setProperty(LOADER_VERSION, " 0.19/5; 中文 ");
        System.setProperty("java.version", " 25.0\tbuild ");
        assertEquals("Fabric__Injected__x|0.19_5____|25.0_build",
                UserAgentUtil.expandUserAgent("{MOD_LOADER_NAME}|{MOD_LOADER_VERSION}|{JAVA_VERSION}"));
        String expanded = UserAgentUtil.expandUserAgent(null);
        assertFalse(expanded.contains("\r"));
        assertFalse(expanded.contains("\n"));
    }

    @Test
    public void missingAndBlankComponentsUseUnknown() {
        System.clearProperty(LOADER_NAME);
        System.setProperty(LOADER_VERSION, " \t ");
        System.setProperty("java.version", "");
        assertEquals("unknown|unknown|unknown",
                UserAgentUtil.expandUserAgent("{MOD_LOADER_NAME}|{MOD_LOADER_VERSION}|{JAVA_VERSION}"));
    }

    private static String expectedDefault() {
        return "CustomSkinLoader/" + token(CustomSkinLoader.CustomSkinLoader_FULL_VERSION)
                + " (Minecraft/" + token(MinecraftUtil.getMinecraftMainVersion())
                + "; Fabric/0.19.5; Java/25.0.4.1)";
    }

    private static String token(String component) {
        return component == null || component.trim().isEmpty() ? "unknown"
                : component.trim().replaceAll("[^A-Za-z0-9!#$%&'*+.^_`|~-]", "_");
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) System.clearProperty(key);
        else System.setProperty(key, value);
    }
}
