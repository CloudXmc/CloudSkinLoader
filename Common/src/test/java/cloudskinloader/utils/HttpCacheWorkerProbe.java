package cloudskinloader.utils;

import cloudskinloader.CustomSkinLoader;
import java.io.File;
import net.minecraft.client.Minecraft;

/** A second real JVM used only by the cache transaction regression. */
public final class HttpCacheWorkerProbe {
    public static void main(String[] args) {
        Minecraft.getInstance().gameDirectory=new File(args[0]);
        try {
            var response=HttpRequestUtil.makeHttpRequest(new HttpRequestUtil.HttpRequest(args[1]).setCacheTime(90));
            if(!response.success || !args[2].equals(response.content))throw new AssertionError("Unexpected worker response");
            if(args.length > 3 && Boolean.parseBoolean(args[3])) {
                var refreshed=HttpRequestUtil.makeHttpRequest(new HttpRequestUtil.HttpRequest(args[1]).setCacheTime(90));
                if(!refreshed.success)throw new AssertionError("Unexpected refreshed worker response");
            }
        } finally {
            CustomSkinLoader.THREAD_POOL.shutdownNow();CustomSkinLoader.PROFILE_THREAD_POOL.shutdownNow();CustomSkinLoader.logger.close();
        }
    }
}
