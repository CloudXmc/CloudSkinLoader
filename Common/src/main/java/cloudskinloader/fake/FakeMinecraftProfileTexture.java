package cloudskinloader.fake;

import java.io.File;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.google.common.cache.CacheBuilder;
import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import cloudskinloader.utils.HttpTextureUtil;

public class FakeMinecraftProfileTexture extends MinecraftProfileTexture {
    // URL身份现在包含完整地址；模型旁路缓存也必须有界，避免长期会话积累。
    private final static Map<String, String> MODEL_CACHE = CacheBuilder.newBuilder()
        .maximumSize(4096).expireAfterAccess(30, TimeUnit.MINUTES)
        .<String, String>build().asMap();

    private final HttpTextureUtil.HttpTextureInfo info;
    private final Map<String, String> metadata;
    private final CompletableFuture<Object> model = new CompletableFuture<>();

    public FakeMinecraftProfileTexture(String url, Map<String, String> metadata) {
        super(url, metadata);
        this.info = HttpTextureUtil.toHttpTextureInfo(url);
        this.metadata = metadata;
    }

    @Override
    public String getUrl() {
        return this.info.url;
    }

    @Override
    public String getMetadata(String key) {
        return this.getMetadata(key, true);
    }

    public String getMetadata(String key, boolean lock) {
        String value = super.getMetadata(key);
        if ("model".equals(key) && "auto".equals(value)) {
            String model = MODEL_CACHE.get(this.getHash());
            if (model != null) {
                return model;
            } else {
                if (lock && this.model.isDone()) {
                    return this.getMetadata(key, false);
                }
            }
        }
        return value;
    }

    public void setModel(String model) {
        if (this.metadata != null) {
            MODEL_CACHE.put(this.getHash(), model);
            this.metadata.put("model", model);
            this.model.complete(null);
        }
    }

    @Override
    public String getHash() {
        return this.info.hash == null ? super.getHash() : this.info.hash;
    }

    public File getCacheFile() {
        return this.info.cacheFile;
    }
}
