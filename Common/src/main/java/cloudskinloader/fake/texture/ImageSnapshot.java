package cloudskinloader.fake.texture;

import java.util.function.BiFunction;

/** Immutable heap pixels; native images remain owned by their current consumer. */
public final class ImageSnapshot {
    private final int width;
    private final int height;
    private final int[] pixels;

    private ImageSnapshot(int width, int height, int[] pixels) {
        this.width = width;
        this.height = height;
        this.pixels = pixels;
    }

    /** Borrows the input and never closes or retains it. */
    public static ImageSnapshot capture(FakeImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        int[] pixels = new int[Math.multiplyExact(width, height)];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                pixels[y * width + x] = image.getRGBA(x, y);
            }
        }
        return new ImageSnapshot(width, height, pixels);
    }

    /** The returned image has exactly one owner: the caller. */
    public FakeImage createImage(BiFunction<Integer, Integer, FakeImage> factory) {
        FakeImage image = factory.apply(width, height);
        boolean success = false;
        try {
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    image.setRGBA(x, y, pixels[y * width + x]);
                }
            }
            success = true;
            return image;
        } finally {
            if (!success) image.close();
        }
    }
}
