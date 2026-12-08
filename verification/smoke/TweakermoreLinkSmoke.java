import java.nio.file.Path;
import java.util.Arrays;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.impl.launch.knot.Knot;

/** 正式第三方 JAR 的联合 Mixin / JVM 链接检查；不启动游戏窗口、录像或渲染。 */
public final class TweakermoreLinkSmoke {
    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("gameDirectory");
        ClassLoader target = new Knot(EnvType.CLIENT).init(new String[] {
            "--version", "26.3", "--gameDir", Path.of(args[0]).toAbsolutePath().toString()
        });
        Thread.currentThread().setContextClassLoader(target);
        for (String mod : new String[] {"cloudskinloader-bootstrap", "tweakermore", "malilib"}) {
            if (!FabricLoader.getInstance().isModLoaded(mod)) throw new AssertionError("Missing mod: " + mod);
        }
        Class<?> downloader = Class.forName("net.minecraft.client.renderer.texture.SkinTextureDownloader", false, target);
        if (downloader.getClassLoader() != target) throw new AssertionError("Target bypassed Knot");
        boolean injected = Arrays.stream(downloader.getDeclaredMethods()).anyMatch(method ->
            method.getName().contains("playerSkinBlockingLoading_blockingTextureDownloading"));
        if (!injected) throw new AssertionError("The required Tweakermore texture Mixin was not applied");
        downloader.getDeclaredFields();
        downloader.getDeclaredConstructors();
        Class<?> profiles = Class.forName("net.minecraft.client.resources.SkinManager$1", false, target);
        if (Arrays.stream(profiles.getDeclaredMethods()).noneMatch(method ->
                method.getName().contains("playerSkinBlockingLoading_blockingProfileFetching"))) {
            throw new AssertionError("The required Tweakermore profile Mixin was not applied");
        }
        System.out.println("TWEAKERMORE_LINK_OK minecraft=26.3 textureMixin=true profileMixin=true");
    }
}
