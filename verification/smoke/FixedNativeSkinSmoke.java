import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import javax.imageio.ImageIO;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;

/** Real NativeImage/production parser CPU checks, with a minimal allocated client context only. */
public final class FixedNativeSkinSmoke {
    public static void main(String[] args) throws Exception {
        Path game = Path.of(args[1]).toAbsolutePath(); Files.createDirectories(game);
        ClassLoader target = new Knot(EnvType.CLIENT).init(new String[] { "--version", args[0], "--gameDir", game.toString() });
        Thread.currentThread().setContextClassLoader(target);
        Class<?> minecraft = Class.forName("net.minecraft.client.Minecraft", true, target);
        Class<?> unsafeType = Class.forName("sun.misc.Unsafe");
        Field singleton = unsafeType.getDeclaredField("theUnsafe"); singleton.setAccessible(true);
        Object unsafe = singleton.get(null);
        Object client = unsafeType.getMethod("allocateInstance", Class.class).invoke(unsafe, minecraft);
        Field gameDirectory = minecraft.getDeclaredField("gameDirectory"); gameDirectory.setAccessible(true); gameDirectory.set(client, game.toFile());
        Field instance = minecraft.getDeclaredField("instance"); instance.setAccessible(true); instance.set(null, client);

        Class<?> core = null;
        List<Object> allocations = new ArrayList<>();
        Class<?> nativeType = Class.forName("com.mojang.blaze3d.platform.NativeImage", true, target);
        Method close = nativeType.getMethod("close");
        Field pixels = nativeType.getDeclaredField("pixels"); pixels.setAccessible(true);
        try {
            core = Class.forName("cloudskinloader.CustomSkinLoader", true, target);
            if (!net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("cloudskinloader-bootstrap")
                    || net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("customskinloader-bootstrap")) {
                throw new AssertionError("Fabric identity did not change with the new source");
            }
            if (!((java.io.File) core.getField("DATA_DIR").get(null)).toPath().equals(game.resolve("CloudSkinLoader"))) {
                throw new AssertionError("The new source data directory was not used");
            }
            if (!((java.io.File) core.getField("CONFIG_FILE").get(null)).getName().equals("CustomSkinLoader.json")
                    || !((java.io.File) core.getField("LOG_FILE").get(null)).getName().equals("CustomSkinLoader.log")
                    || Files.exists(game.resolve("CustomSkinLoader"))) {
                throw new AssertionError("Configuration contract or data isolation changed");
            }
            String payloadResource=core.getResource("CustomSkinLoader.class").toString().replace('\\','/');
            if (!payloadResource.contains("/CloudSkinLoader/Core/CloudSkinLoader-Common-")) {
                throw new AssertionError("The actual remapped payload bypassed the new Core path: "+payloadResource);
            }
            Class<?> parser = Class.forName("cloudskinloader.fake.FakeSkinBuffer", true, target);
            Class<?> wrapper = Class.forName("cloudskinloader.fake.texture.FakeNativeImage", true, target);
            Class<?> fakeImage = Class.forName("cloudskinloader.fake.texture.FakeImage", true, target);
            Constructor<?> construct = nativeType.getConstructor(int.class, int.class, boolean.class);
            Constructor<?> wrap = wrapper.getConstructor(nativeType);
            Method get = wrapper.getMethod("getRGBA", int.class, int.class);
            Method set = wrapper.getMethod("setRGBA", int.class, int.class, int.class);
            Method parse = parser.getMethod("processLegacySkin", nativeType, String.class);
            Method judge = parser.getMethod("judgeType0", fakeImage);
            int rejected = 0, valid = 0, edgeChecks = 0;
            for (int[] size : new int[][] { {32,16}, {96,48}, {64,48} }) {
                ByteArrayOutputStream encoded = new ByteArrayOutputStream();
                if (!ImageIO.write(new BufferedImage(size[0], size[1], BufferedImage.TYPE_INT_ARGB), "png", encoded)) throw new AssertionError("No PNG encoder");
                Object image = nativeType.getMethod("read", byte[].class).invoke(null, (Object) encoded.toByteArray());
                allocations.add(image);
                if (parse.invoke(null, image, "https://regression.invalid/invalid.png") != null) throw new AssertionError("Invalid skin accepted");
                if (pixels.getLong(image) != 0) throw new AssertionError("Rejected native image leaked");
                rejected++;
            }
            for (int[] size : new int[][] { {64,32}, {128,64}, {64,64}, {128,128} }) {
                Object input = construct.newInstance(size[0], size[1], true); allocations.add(input);
                set.invoke(wrap.newInstance(input), 1, 1, 0xff123456);
                Object output = parse.invoke(null, input, "https://regression.invalid/valid.png");
                if (output == null || (Integer) nativeType.getMethod("getWidth").invoke(output) != size[0]
                        || (Integer) nativeType.getMethod("getHeight").invoke(output) != size[0]) throw new AssertionError("Valid skin dimensions changed");
                if (output != input) allocations.add(output);
                if (output != input && pixels.getLong(input) != 0) throw new AssertionError("Converted input leaked");
                if ((Integer) get.invoke(wrap.newInstance(output), 1, 1) != 0xff123456) throw new AssertionError("Conversion lost pixels");
                close.invoke(output);
                if (pixels.getLong(output) != 0) throw new AssertionError("Output not released");
                valid++;
            }
            Object hd = construct.newInstance(128, 128, true); allocations.add(hd);
            Object hdWrapper = wrap.newInstance(hd);
            if (!"slim".equals(judge.invoke(null, hdWrapper))) throw new AssertionError("Transparent HD control changed");
            for (int[] marker : new int[][] { {111,50}, {109,63}, {111,63} }) {
                set.invoke(hdWrapper, marker[0], marker[1], 0xff123456);
                if (!"default".equals(judge.invoke(null, hdWrapper))) throw new AssertionError("HD edge still omitted");
                set.invoke(hdWrapper, marker[0], marker[1], 0); edgeChecks++;
            }
            Class<?> texture = Class.forName("cloudskinloader.fake.FakeMinecraftProfileTexture", true, target);
            Constructor<?> textureCtor = texture.getConstructor(String.class, Map.class);
            String a = (String) texture.getMethod("getHash").invoke(textureCtor.newInstance("https://one.invalid/skin.png?rev=1", Map.of()));
            String b = (String) texture.getMethod("getHash").invoke(textureCtor.newInstance("https://two.invalid/skin.png?rev=2", Map.of()));
            if (a.equals(b) || !a.matches("[0-9a-f]{64}") || !b.matches("[0-9a-f]{64}")) throw new AssertionError("Texture identity collision");
            System.out.printf("FIXED_NATIVE_SKIN_OK minecraft=%s invalidRejectedAndFreed=%d validConversions=%d hdEdgeChecks=%d urlIdentity=true isolatedId=true isolatedDataDirectory=true actualMappedPayload=true actualNative=true knot=true minimalClientContext=true minecraftMain=false gpu=false networkRequests=0%n", args[0], rejected, valid, edgeChecks);
        } finally {
            for (Object image : allocations) close.invoke(image);
            if (core != null) for (String name : new String[] { "THREAD_POOL", "PROFILE_THREAD_POOL" }) ((ExecutorService) core.getField(name).get(null)).shutdownNow();
            instance.set(null, null);
        }
    }
}
