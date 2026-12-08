package cloudskinloader.fake.texture;

import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.Path;
import java.util.AbstractMap;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import com.mojang.authlib.minecraft.MinecraftProfileTexture;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.datafixers.util.Function4;
import cloudskinloader.fake.FakeCapeBuffer;
import cloudskinloader.fake.FakeMinecraftProfileTexture;
import cloudskinloader.fake.FakeSkinBuffer;
import cloudskinloader.fake.FakeSkinManager;
import cloudskinloader.fake.itf.FakeHttpTextureProcessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.HttpTexture;
import net.minecraft.client.renderer.texture.SimpleTexture;
import net.minecraft.client.renderer.texture.TextureContents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.ResourceManager;

public class FakeHttpTexture {
    public static class V1 extends HttpTexture {
        // 19w37a-
        public V1(File cacheFileIn, String imageUrlIn, Identifier textureResourceLocation, FakeHttpTextureProcessor processor, MinecraftProfileTexture texture, MinecraftProfileTexture.Type textureType) {
            super(setCacheFile(cacheFileIn, texture), imageUrlIn, textureResourceLocation, (FakeHttpTextureProcessor) setProcessor(processor, texture, textureType));
        }

        // 19w38a ~ 24w45a
        public V1(File cacheFileIn, String imageUrlIn, Identifier textureResourceLocation, boolean isSkin, Runnable processor, MinecraftProfileTexture texture, MinecraftProfileTexture.Type textureType) {
            super(setCacheFile(cacheFileIn, texture), imageUrlIn, textureResourceLocation, texture instanceof FakeMinecraftProfileTexture || isSkin, setProcessor(processor, texture, textureType));
        }

        @Override
        public void upload(BufferedImage bufferedImageIn) {
            // TextureID won't be regenerated when changing resource packs before 1.12.2
            this.uploaded = false;
            super.upload(bufferedImageIn);
        }

        private static File setCacheFile(File cacheFile, MinecraftProfileTexture texture) {
            return texture instanceof FakeMinecraftProfileTexture ? ((FakeMinecraftProfileTexture) texture).getCacheFile() : cacheFile;
        }

        private static Runnable setProcessor(Runnable processor, MinecraftProfileTexture texture, MinecraftProfileTexture.Type textureType) {
            return texture instanceof FakeMinecraftProfileTexture ? new FakeSkinManager.BaseBuffer(processor, textureType, (FakeMinecraftProfileTexture) texture) : processor;
        }
    }

    public static class V2 extends SimpleTexture {
        private static final String DOMAIN = "cloudskinloader";
        private static final ThreadLocal<MinecraftProfileTexture.Type> DOWNLOAD_TYPE = new ThreadLocal<>();
        private static final ThreadLocal<MinecraftProfileTexture> DOWNLOAD_TEXTURE = new ThreadLocal<>();

        private final FakeCapeBuffer buffer;
        private final ImageSnapshot image;

        public static Function<NativeImage, CompletableFuture<?>> createTexture(Function<NativeImage, CompletableFuture<?>> function, Identifier location, boolean isSkin) {
            // 下载方法同步创建此闭包；只在这里捕获分类，异步回调不能再读取 ThreadLocal。
            MinecraftProfileTexture.Type type = DOWNLOAD_TYPE.get();
            MinecraftProfileTexture texture = DOWNLOAD_TEXTURE.get();
            boolean processCape = type == null || type == MinecraftProfileTexture.Type.CAPE;
            return isSkin ? _image -> {
                if (location.toString().startsWith(DOMAIN + ":")) {
                    // 注册函数可能立即转交/关闭图像；臂型必须在交接所有权之前判断。
                    if (texture instanceof FakeMinecraftProfileTexture) FakeSkinManager.BaseBuffer.judgeType(
                        (FakeMinecraftProfileTexture) texture, () -> FakeSkinBuffer.judgeType0(new FakeNativeImage(_image)));
                    return CompletableFuture.completedFuture(new AbstractMap.SimpleEntry<>(_image, function.apply(_image)));
                }
                return function.apply(_image);
            } : _image -> {
                ImageSnapshot snapshot;
                try {
                    // 原注册函数取得下载图所有权后可能立刻关闭它，必须先保存堆内像素。
                    snapshot = ImageSnapshot.capture(new FakeNativeImage(_image));
                } catch (RuntimeException | Error failure) {
                    _image.close();
                    throw failure;
                }
                return TextureDownloader.compose(function.apply(_image), _location -> CompletableFuture.supplyAsync(() -> {
                    Minecraft.getInstance().getTextureManager().registerAndLoad(location, new V2(location, snapshot, processCape));
                    return _location;
                }, Minecraft.getInstance()));
            };
        }

        public V2(Identifier location, FakeNativeImage image) {
            this(location, ImageSnapshot.capture(image), true);
        }

        private V2(Identifier location, ImageSnapshot image, boolean processCape) {
            super(location);
            this.buffer = processCape ? new FakeCapeBuffer() : null;
            this.image = image;
        }

        @Override
        public TextureContents loadContents(ResourceManager resourceManager) {
            FakeImage decoded = this.image.createImage(FakeNativeImage::new);
            FakeImage parsed = this.buffer == null ? decoded : this.buffer.parseUserSkin(decoded);
            try {
                // TextureContents 接管本次独立分配，重载只保留堆内快照。
                return new TextureContents(((FakeNativeImage) parsed).getImage(), null);
            } catch (RuntimeException | Error failure) {
                parsed.close();
                throw failure;
            }
        }

        // 24w46a+
        public static CompletableFuture<?> downloadAndRegisterSkin(
            Function4<Identifier, Path, String, Boolean, CompletableFuture<AbstractMap.SimpleEntry<NativeImage, CompletableFuture<?>>>> downloadAndRegisterSkin, Identifier location, Path cacheFile, String imageUrl, boolean isSkin, MinecraftProfileTexture texture) {
            return downloadAndRegisterSkin(downloadAndRegisterSkin, location, cacheFile, imageUrl, isSkin, texture,
                isSkin ? MinecraftProfileTexture.Type.SKIN : MinecraftProfileTexture.Type.CAPE);
        }

        public static CompletableFuture<?> downloadAndRegisterSkin(
            Function4<Identifier, Path, String, Boolean, CompletableFuture<AbstractMap.SimpleEntry<NativeImage, CompletableFuture<?>>>> downloadAndRegisterSkin, Identifier location, Path cacheFile, String imageUrl, boolean isSkin, MinecraftProfileTexture texture, MinecraftProfileTexture.Type type) {
            MinecraftProfileTexture.Type previous = DOWNLOAD_TYPE.get();
            MinecraftProfileTexture previousTexture = DOWNLOAD_TEXTURE.get();
            DOWNLOAD_TYPE.set(type);
            DOWNLOAD_TEXTURE.set(texture);
            try {
                return downloadAndRegisterSkin0(downloadAndRegisterSkin, location, cacheFile, imageUrl, isSkin, texture);
            } finally {
                // 同步原方法已经捕获分类；异常和嵌套调用也不能污染线程的下一次下载。
                if (previous == null) DOWNLOAD_TYPE.remove();
                else DOWNLOAD_TYPE.set(previous);
                if (previousTexture == null) DOWNLOAD_TEXTURE.remove();
                else DOWNLOAD_TEXTURE.set(previousTexture);
            }
        }

        private static CompletableFuture<?> downloadAndRegisterSkin0(
            Function4<Identifier, Path, String, Boolean, CompletableFuture<AbstractMap.SimpleEntry<NativeImage, CompletableFuture<?>>>> downloadAndRegisterSkin, Identifier location, Path cacheFile, String imageUrl, boolean isSkin, MinecraftProfileTexture texture) {
            if (isSkin && texture instanceof FakeMinecraftProfileTexture) {
                location = new Identifier(DOMAIN, location.toString().split(":")[1]);
                return TextureDownloader.compose(downloadAndRegisterSkin.apply(location, setCacheFile(cacheFile, texture), imageUrl, isSkin), AbstractMap.SimpleEntry::getValue);
            }
            return downloadAndRegisterSkin.apply(location, setCacheFile(cacheFile, texture), imageUrl, isSkin);
        }

        private static Path setCacheFile(Path cacheFile, MinecraftProfileTexture texture) {
            return texture instanceof FakeMinecraftProfileTexture ? ((FakeMinecraftProfileTexture) texture).getCacheFile().toPath() : cacheFile;
        }
    }
}
