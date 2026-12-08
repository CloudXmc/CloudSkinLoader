import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Path;
import java.util.Set;

import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;

/** 只启动真实 Fabric 类加载器；不运行 Minecraft Main 或创建游戏窗口。 */
public final class DeepLinkSmoke {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("version loaderVersion gameDirectory");
        String version = args[0];
        String loaderVersion = args[1];
        ClassLoader target = new Knot(EnvType.CLIENT).init(new String[] {
            "--version", version, "--gameDir", Path.of(args[2]).toAbsolutePath().toString()
        });
        Thread.currentThread().setContextClassLoader(target);
        if (!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("cloudskinloader-bootstrap")
                || net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("customskinloader-bootstrap")) {
            throw new AssertionError("The isolated Fabric identity was not discovered");
        }
        try {
            Class.forName("customskinloader.CustomSkinLoader", false, target);
            throw new AssertionError("Old runtime namespace leaked into the new package");
        } catch (ClassNotFoundException expected) { }

        Class<?> bootstrap = Class.forName("cloudskinloader.bootstrap.fabric.v1.TransformerBootstrap", false, target);
        Field supportField = bootstrap.getDeclaredField("SUPPORT");
        supportField.setAccessible(true);
        Object support = supportField.get(null);
        @SuppressWarnings("unchecked")
        Set<String> targets = (Set<String>) support.getClass().getMethod("getTargetClassNames").invoke(support);
        if (targets.isEmpty()) throw new AssertionError("No transformer targets were registered");
        int checked = 0;
        for (String name : targets) {
            Class<?> transformed = Class.forName(name.replace('/', '.'), false, target);
            if (transformed.getClassLoader() != target) {
                throw new AssertionError("Target bypassed Knot: " + name);
            }
            transformed.getDeclaredMethods(); transformed.getDeclaredConstructors(); transformed.getDeclaredFields(); checked++;
        }

        Class<?> nativeImage = Class.forName("com.mojang.blaze3d.platform.NativeImage", false, target);
        Class<?> nativeImageBridge = Class.forName("cloudskinloader.fake.itf.IFakeNativeImage", false, target);
        if (!nativeImageBridge.isAssignableFrom(nativeImage)) throw new AssertionError("NativeImage bridge missing");
        Class<?> key = Class.forName("net.minecraft.client.resources.SkinManager$CacheKey", false, target);
        if (!Modifier.isPublic(key.getModifiers()) || Modifier.isFinal(key.getModifiers())) {
            throw new AssertionError("CacheKey access patch missing");
        }
        Class<?> fakeKey = Class.forName("cloudskinloader.fake.FakeSkinManager$FakeCacheKey", false, target);
        if (fakeKey.getSuperclass() != key) throw new AssertionError("Common payload did not link to transformed CacheKey");
        Class<?> gameProfile = Class.forName("com.mojang.authlib.GameProfile", false, target);
        Class<?> property = Class.forName("com.mojang.authlib.properties.Property", false, target);
        java.util.UUID uuid = java.util.UUID.fromString("1b107d75-e036-468d-bafc-038801739e46");
        Object profile = gameProfile.getConstructor(java.util.UUID.class, String.class).newInstance(uuid, "ReviewProbe");
        Object fakeKeyInstance = fakeKey.getMethod("createFakeCacheKey", java.util.UUID.class, property, gameProfile).invoke(null, uuid, null, profile);
        if (fakeKey.getMethod("profile").invoke(fakeKeyInstance) != profile) throw new AssertionError("Fake cache key lost profile");
        Object emptyTextures = fakeKey.getMethod("createMinecraftProfileTextures", java.util.Map.class).invoke(null, java.util.Collections.emptyMap());
        if (!emptyTextures.getClass().getName().equals("com.mojang.authlib.minecraft.MinecraftProfileTextures")) throw new AssertionError("Wrong texture hook result");

        // 修复后的纹理类也必须链接到各版真实 Minecraft，而非编译桩。
        Class<?> textureHook = Class.forName("cloudskinloader.fake.texture.FakeHttpTexture$V2", false, target);
        textureHook.getDeclaredMethods(); textureHook.getDeclaredConstructors(); textureHook.getDeclaredFields();
        if (!java.util.concurrent.Executor.class.isAssignableFrom(Class.forName("net.minecraft.client.Minecraft", false, target))) {
            throw new AssertionError("Minecraft cannot provide the explicit texture registration executor");
        }

        Class<?> texture = Class.forName("com.mojang.authlib.minecraft.MinecraftProfileTexture", false, target);
        Class<?> type = Class.forName("com.mojang.authlib.minecraft.MinecraftProfileTexture$Type", false, target);
        Object elytraType = java.util.Arrays.stream(type.getEnumConstants())
            .filter(value -> ((Enum<?>) value).name().equals("ELYTRA")).findFirst().orElseThrow();
        Object elytraTexture = texture.getConstructor(String.class, java.util.Map.class)
            .newInstance("https://example.invalid/regression-elytra.png", java.util.Map.of());
        Class<?> models = Class.forName("cloudskinloader.profile.ModelManager0", true, target);
        Object converted = models.getMethod("toUserProfile", java.util.Map.class)
            .invoke(null, java.util.Map.of(elytraType, elytraTexture));
        if (!"https://example.invalid/regression-elytra.png".equals(converted.getClass().getField("elytraUrl").get(converted))) {
            throw new AssertionError("ELYTRA texture was lost during profile conversion");
        }

        // 此类没有 Minecraft/GLFW 初始化，允许实际调用来验证 brand Mixin。
        Class<?> brandRetriever = Class.forName("net.minecraft.client.ClientBrandRetriever", true, target);
        String brand = (String) brandRetriever.getMethod("getClientModName").invoke(null);
        if (!brand.contains("|cloudskinloader:15.1.41-r3|")) throw new AssertionError("CloudSkinLoader brand marker missing: " + brand);
        if (brand.contains("|cloudskinloader:15.1.41|")) throw new AssertionError("Previous non-r3 marker leaked into this build: " + brand);
        if (brand.contains("|cloudskinloader:15.1.3-r3|")) throw new AssertionError("Release version incorrectly replaced the fixed r3 protocol marker: " + brand);
        System.out.println("DEEP_LINK_SMOKE_OK version=" + version + " loader=" + loaderVersion
            + " transformedTargets=" + checked + " bridge=true cacheKey=true hookInvocations=3 textureExecutor=true elytra=true brand=" + brand);
    }
}
