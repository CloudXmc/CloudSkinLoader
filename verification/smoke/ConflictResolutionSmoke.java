import java.nio.file.Path;
import java.util.stream.Collectors;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;
import net.fabricmc.loader.impl.launch.knot.Knot;

/** 仅执行真实 Loader 解析；拒绝必须由 Loader 完成，不由测试自行拒绝旧 ID。 */
public final class ConflictResolutionSmoke {
    public static void main(String[] args) {
        if (args.length != 2) throw new IllegalArgumentException("version gameDirectory");
        new Knot(EnvType.CLIENT).init(new String[] {
            "--version", args[0], "--gameDir", Path.of(args[1]).toAbsolutePath().toString()
        });
        String loaded = FabricLoader.getInstance().getAllMods().stream()
            .map(mod -> mod.getMetadata().getId() + "@" + mod.getMetadata().getVersion().getFriendlyString())
            .sorted().collect(Collectors.joining(","));
        System.out.println("FABRIC_RESOLUTION_ACCEPTED " + loaded);
    }
}
