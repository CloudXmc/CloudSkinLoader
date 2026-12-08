package net.minecraft.client;

import cloudskinloader.fake.itf.IFakeIResourceManager;
import java.io.File;
import java.util.Optional;
import java.util.concurrent.Executor;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.resources.SkinManager;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;

/** Isolated r3 test client context. No real client, window, or GPU. */
public final class Minecraft implements Executor {
    private static final Minecraft INSTANCE=new Minecraft();
    public File gameDirectory=new File("build/tmp/r3-client-tests");
    public Executor executor=Runnable::run;
    public TextureManager textures=new TextureManager();
    public ResourceManager resources=new EmptyResources();
    public static Minecraft getInstance() {return INSTANCE;}
    public ServerData getCurrentServer(){return null;}
    public ResourceManager getResourceManager(){return resources;}
    public SkinManager getSkinManager(){return null;}
    public TextureManager getTextureManager(){return textures;}
    public void execute(Runnable task){executor.execute(task);}
    public static final class EmptyResources implements ResourceManager,IFakeIResourceManager.V2 {
        public Optional<Resource> getResource(Identifier location){return Optional.empty();}
    }
}
