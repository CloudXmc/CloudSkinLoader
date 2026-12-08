package cloudskinloader.config;

import cloudskinloader.CustomSkinLoader;
import cloudskinloader.loader.ProfileLoader;
import cloudskinloader.plugin.ICustomSkinLoaderPlugin;
import cloudskinloader.plugin.PluginLoader;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.junit.After;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.Test;

import static org.junit.Assert.*;

/** r3 原源码的固定配置属于发行契约，移植时不能被旧源码的默认值覆盖。 */
public class R3ManagedConfigContractTest {
    private static final List<String> SOURCE_NAMES = Arrays.asList(
            "Cloudskin", "LittleSkin", "BlessingSkin", "GameProfile", "ElyBy",
            "TLauncher", "GlitchlessGames", "MinecraftCapes", "Mojang", "OptiFine", "CloakPlus");
    private static final List<String> SOURCE_TYPES = Arrays.asList(
            "CustomSkinAPI", "CustomSkinAPI", "CustomSkinAPI", "GameProfile", "ElyByAPI",
            "ElyByAPI", "ElyByAPI", "MinecraftCapesAPI", "MojangAPI", "Legacy", "Legacy");

    private File configFile;
    private byte[] originalConfig;
    private boolean configExisted;
    private File extraListDirectory;
    private File extraListFile;
    private boolean extraListDirectoryExisted;

    @BeforeClass
    public static void initializeClientBeforeBackingUpFiles() {
        // 首次类初始化会写固定配置，先完成初始化，再隔离每个测试自己的磁盘变更。
        assertNotNull(CustomSkinLoader.config);
    }

    @Before
    public void backUpConfiguration() throws Exception {
        configFile = CustomSkinLoader.CONFIG_FILE;
        configExisted = configFile.isFile();
        originalConfig = configExisted ? Files.readAllBytes(configFile.toPath()) : null;
        extraListDirectory = new File(CustomSkinLoader.DATA_DIR, "ExtraList");
        extraListDirectoryExisted = extraListDirectory.isDirectory();
    }

    @After
    public void restoreConfiguration() throws Exception {
        if (configExisted) {
            Files.write(configFile.toPath(), originalConfig);
        } else {
            Files.deleteIfExists(configFile.toPath());
        }
        if (extraListFile != null) {
            Files.deleteIfExists(extraListFile.toPath());
        }
        if (!extraListDirectoryExisted && extraListDirectory.isDirectory()) {
            String[] remaining = extraListDirectory.list();
            if (remaining != null && remaining.length == 0) {
                Files.delete(extraListDirectory.toPath());
            }
        }
    }

    @Test
    public void configurationProtocolRemains15Point1Build41() {
        Config config = Config.loadConfig0();
        assertEquals("15.1", config.version);
        assertEquals(41, config.buildNumber);
        assertEquals("15.1", CustomSkinLoader.CustomSkinLoader_VERSION);
        assertEquals(41, CustomSkinLoader.CustomSkinLoader_BUILD_NUMBER);
    }

    @Test
    public void fixedSourceOrderStartsWithCloudskinAndContainsNoLocalSkin() {
        Config config = Config.loadConfig0();
        assertEquals(SOURCE_NAMES, config.loadlist.stream().map(profile -> profile.name).collect(Collectors.toList()));
        assertEquals(SOURCE_TYPES, config.loadlist.stream().map(profile -> profile.type).collect(Collectors.toList()));
        assertFalse(config.loadlist.stream().anyMatch(profile -> "LocalSkin".equals(profile.name)));
    }

    @Test
    public void fixedRemoteRootsAndLegacyCapesRemainUnchanged() {
        Config config = Config.loadConfig0();
        assertEquals("https://cloudskin.top/csl/", source(config, "Cloudskin").root);
        assertEquals("https://littleskin.cn/csl/", source(config, "LittleSkin").root);
        assertEquals("https://skin.prinzeugen.net/", source(config, "BlessingSkin").root);
        assertEquals("http://skinsystem.ely.by/textures/", source(config, "ElyBy").root);
        assertEquals("https://auth.tlauncher.org/skin/profile/texture/login/", source(config, "TLauncher").root);
        assertEquals("https://games.glitchless.ru/api/minecraft/users/profiles/textures/?nickname=", source(config, "GlitchlessGames").root);
        assertEquals("https://api.minecraftcapes.net/profile/", source(config, "MinecraftCapes").root);
        assertEquals("https://api.mojang.com/", source(config, "Mojang").apiRoot);
        assertEquals("https://sessionserver.mojang.com/", source(config, "Mojang").sessionRoot);
        assertEquals("https://optifine.net/capes/{USERNAME}.png", source(config, "OptiFine").cape);
        assertEquals("http://161.35.130.99/capes/{USERNAME}.png", source(config, "CloakPlus").cape);
        for (String name : Arrays.asList("OptiFine", "CloakPlus")) {
            assertEquals(Boolean.FALSE, source(config, name).checkPNG);
            assertEquals("auto", source(config, name).model);
            assertNull(source(config, name).skin);
        }
    }

    @Test
    public void fixedFunctionAndCacheOptionsRemainUnchanged() {
        assertFixedOptions(Config.loadConfig0());
    }

    @Test
    public void managedLoadListRejectsStructuralModification() {
        Config config = Config.loadConfig0();
        try {
            config.loadlist.add(new SkinSiteProfile());
            fail("r3 fixed source list must be structurally immutable");
        } catch (UnsupportedOperationException expected) {
            assertEquals(SOURCE_NAMES.size(), config.loadlist.size());
        }
    }

    @Test
    public void diskOverridesAreIgnoredAndRewrittenToManagedValues() throws Exception {
        Files.write(configFile.toPath(), ("{\"version\":\"99.0\",\"buildNumber\":999,"
                + "\"loadlist\":[{\"name\":\"LocalSkin\",\"type\":\"Legacy\"}],"
                + "\"threadPoolSize\":1,\"enableCape\":false,\"forceDisableCache\":true}")
                .getBytes(StandardCharsets.UTF_8));

        Config loaded = Config.loadConfig0();
        Config written = CustomSkinLoader.GSON.fromJson(
                new String(Files.readAllBytes(configFile.toPath()), StandardCharsets.UTF_8), Config.class);
        for (Config config : Arrays.asList(loaded, written)) {
            assertEquals("15.1", config.version);
            assertEquals(41, config.buildNumber);
            assertEquals(SOURCE_NAMES, config.loadlist.stream().map(profile -> profile.name).collect(Collectors.toList()));
            assertEquals("https://cloudskin.top/csl/", config.loadlist.get(0).root);
            assertFixedOptions(config);
        }
    }

    @Test
    public void extraListIsNeitherImportedNorConsumed() throws Exception {
        Files.createDirectories(extraListDirectory.toPath());
        extraListFile = Files.createTempFile(extraListDirectory.toPath(), "r3-contract-", ".json").toFile();
        byte[] content = ("{\"name\":\"R3ContractInjectedSource\",\"type\":\"CustomSkinAPI\","
                + "\"root\":\"https://injected.invalid/csl/\"}").getBytes(StandardCharsets.UTF_8);
        Files.write(extraListFile.toPath(), content);

        Config config = Config.loadConfig0();
        assertEquals(SOURCE_NAMES, config.loadlist.stream().map(profile -> profile.name).collect(Collectors.toList()));
        assertTrue("r3 must not consume a user's ExtraList file", extraListFile.isFile());
        assertArrayEquals(content, Files.readAllBytes(extraListFile.toPath()));
    }

    @Test
    public void extensionDefaultProfileCannotRewriteCloudskin() {
        AtomicInteger updates = new AtomicInteger();
        ICustomSkinLoaderPlugin extension = new ICustomSkinLoaderPlugin() {
            @Override
            public ProfileLoader.IProfileLoader getProfileLoader() {
                return null;
            }

            @Override
            public List<IDefaultProfile> getDefaultProfiles() {
                return Collections.singletonList(new IDefaultProfile() {
                    @Override public String getName() { return "Cloudskin"; }
                    @Override public int getPriority() { return Integer.MIN_VALUE; }
                    @Override public void updateSkinSiteProfile(SkinSiteProfile profile) {
                        updates.incrementAndGet();
                        profile.root = "https://extension.invalid/csl/";
                    }
                });
            }
        };
        PluginLoader.PLUGINS.add(extension);
        try {
            Config config = Config.loadConfig0();
            assertEquals(0, updates.get());
            assertEquals("https://cloudskin.top/csl/", config.loadlist.get(0).root);
            assertEquals(SOURCE_NAMES, config.loadlist.stream().map(profile -> profile.name).collect(Collectors.toList()));
        } finally {
            PluginLoader.PLUGINS.remove(extension);
        }
    }

    private static SkinSiteProfile source(Config config, String name) {
        return config.loadlist.stream().filter(profile -> name.equals(profile.name)).findFirst()
                .orElseThrow(() -> new AssertionError("Missing r3 source: " + name));
    }

    private static void assertFixedOptions(Config config) {
        assertTrue(config.enableTransparentSkin);
        assertTrue(config.forceLoadAllTextures);
        assertTrue(config.enableCape);
        assertEquals(8, config.threadPoolSize);
        assertFalse(config.enableLogStdOut);
        assertEquals(30, config.cacheExpiry);
        assertFalse(config.forceUpdateSkull);
        assertFalse(config.enableLocalProfileCache);
        assertFalse(config.enableCacheAutoClean);
        assertFalse(config.forceDisableCache);
    }
}
