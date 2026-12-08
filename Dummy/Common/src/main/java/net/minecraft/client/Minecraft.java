package net.minecraft.client;

import java.io.File;
import java.util.concurrent.Executor;

import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.client.resources.SkinManager;

public class Minecraft implements Executor {
    public File gameDirectory;
    public static Minecraft getInstance() { return null; }
    public ServerData getCurrentServer() { return null; }
    public ResourceManager getResourceManager() { return null; }
    public SkinManager getSkinManager() { return null; }
    public TextureManager getTextureManager() { return null; }
    @Override public void execute(Runnable task) { }
}
