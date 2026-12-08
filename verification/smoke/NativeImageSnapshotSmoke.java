import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.function.BiFunction;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.impl.launch.knot.Knot;

/** Real CPU native allocations and injected pixel bridge; no game main, window or GPU. */
public final class NativeImageSnapshotSmoke {
    public static void main(String[] args) throws Exception {
        ClassLoader target = new Knot(EnvType.CLIENT).init(new String[]{
                "--version", args[0], "--gameDir", Path.of(args[1]).toAbsolutePath().toString()});
        Thread.currentThread().setContextClassLoader(target);
        Class<?> nativeType = Class.forName("com.mojang.blaze3d.platform.NativeImage", true, target);
        Class<?> fakeType = Class.forName("cloudskinloader.fake.texture.FakeNativeImage", true, target);
        Class<?> imageType = Class.forName("cloudskinloader.fake.texture.FakeImage", true, target);
        Class<?> snapshotType = Class.forName("cloudskinloader.fake.texture.ImageSnapshot", true, target);
        if (nativeType.getClassLoader() != target || snapshotType.getClassLoader() != target) {
            throw new AssertionError("Real target or production snapshot bypassed Knot");
        }
        Constructor<?> nativeCtor = nativeType.getConstructor(int.class, int.class, boolean.class);
        Constructor<?> wrapperCtor = fakeType.getConstructor(nativeType);
        Constructor<?> restoreCtor = fakeType.getConstructor(int.class, int.class);
        Method get = fakeType.getMethod("getRGBA", int.class, int.class);
        Method set = fakeType.getMethod("setRGBA", int.class, int.class, int.class);
        Method close = fakeType.getMethod("close");
        Method unwrap = fakeType.getMethod("getImage");
        Field pixels = nativeType.getDeclaredField("pixels");
        pixels.setAccessible(true);
        Object nativeSource = nativeCtor.newInstance(2, 2, true);
        Object source = wrapperCtor.newInstance(nativeSource);
        Object restored = null;
        int checked = 0;
        try {
            int[] colors = {0xA1123456, 0xFFABCDEF, 0x00010203, 0x7F00FF11};
            for (int i = 0; i < colors.length; i++) set.invoke(source, i % 2, i / 2, colors[i]);
            Object snapshot = snapshotType.getMethod("capture", imageType).invoke(null, source);
            close.invoke(source);
            if (pixels.getLong(nativeSource) != 0) throw new AssertionError("Source native allocation not freed");
            BiFunction<Integer, Integer, Object> factory = (width, height) -> {
                try { return restoreCtor.newInstance(width, height); }
                catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
            };
            for (int pass = 0; pass < 2; pass++) {
                restored = snapshotType.getMethod("createImage", BiFunction.class).invoke(snapshot, factory);
                Object restoredNative = unwrap.invoke(restored);
                if (pixels.getLong(restoredNative) == 0) throw new AssertionError("No real native image allocated");
                for (int i = 0; i < colors.length; i++) {
                    int actual = (Integer) get.invoke(restored, i % 2, i / 2);
                    if (actual != colors[i]) throw new AssertionError("RGBA roundtrip changed at " + i);
                    checked++;
                }
                close.invoke(restored);
                close.invoke(restored);
                if (pixels.getLong(restoredNative) != 0) throw new AssertionError("Restored native allocation not freed");
                restored = null;
            }
            Class<?> brandType = Class.forName("net.minecraft.client.ClientBrandRetriever", true, target);
            String brand = (String) brandType.getMethod("getClientModName").invoke(null);
            if (!brand.contains("|cloudskinloader:15.1.41-r3|") || brand.contains("|cloudskinloader:15.1.41|") || brand.contains("|cloudskinloader:15.1.3-r3|")) {
                throw new AssertionError("The native smoke must run the r3 client, got: " + brand);
            }
            System.out.println("NATIVE_IMAGE_SMOKE_OK version=" + args[0]
                    + " loader=0.20.1 pixelAssertions=" + checked
                    + " allocations=3 freed=3 native=true knot=true gpu=false minecraftMain=false brand=" + brand);
        } finally {
            if (restored != null) close.invoke(restored);
            close.invoke(source);
        }
    }
}
