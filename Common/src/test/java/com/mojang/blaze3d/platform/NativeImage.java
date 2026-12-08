package com.mojang.blaze3d.platform;

import cloudskinloader.fake.itf.IFakeNativeImage;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** Test-only pixel ownership recorder, never packaged in the mod. */
public class NativeImage implements IFakeNativeImage {
    public static final List<NativeImage> ALLOCATIONS = new ArrayList<>();
    public static int decodedWidth=64,decodedHeight=32;
    public static RuntimeException decodeFailure;
    private final int width;
    private final int height;
    private int[] pixels;
    public int closeCalls;

    public NativeImage(int width, int height, boolean clear) {
        this.width=width; this.height=height; this.pixels=new int[width*height];
        ALLOCATIONS.add(this);
    }
    public static NativeImage read(InputStream stream) { if(decodeFailure!=null)throw decodeFailure;return new NativeImage(decodedWidth,decodedHeight,true); }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    private void requireOpen() { if(pixels==null) throw new IllegalStateException("closed test image"); }
    public int getPixelRGBA(int x,int y) { requireOpen(); return pixels[y*width+x]; }
    public void setPixelRGBA(int x,int y,int color) { requireOpen();pixels[y*width+x]=color; }
    public void copyFrom(NativeImage other) {
        requireOpen();other.requireOpen();
        // 五版原版在相同宽度时复制较小分配；不同宽度按相交矩形逐行复制。
        if(width==other.width){System.arraycopy(other.pixels,0,pixels,0,Math.min(pixels.length,other.pixels.length));}
        else for(int y=0;y<Math.min(height,other.height);y++)
            System.arraycopy(other.pixels,y*other.width,pixels,y*width,Math.min(width,other.width));
    }
    public void fillRect(int x,int y,int w,int h,int color) { for(int row=y;row<y+h;row++)for(int col=x;col<x+w;col++)setPixelRGBA(col,row,color); }
    public void copyRect(int x,int y,int dx,int dy,int w,int h,boolean flipX,boolean flipY) { }
    public void close() { if(pixels!=null) {pixels=null;closeCalls++;} }
    public boolean isClosed() { return pixels==null; }
}
