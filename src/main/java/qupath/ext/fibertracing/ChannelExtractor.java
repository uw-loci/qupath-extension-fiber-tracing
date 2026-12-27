package qupath.ext.fibertracing;

import java.awt.image.BufferedImage;
import javafx.scene.image.Image;
import javafx.scene.image.PixelWriter;
import javafx.scene.image.WritableImage;

/**
 * Pulls a single channel out of a (possibly multi-channel / non-RGB) region as
 * an 8-bit grayscale image, reading raw raster samples so it works for ANY
 * color model.
 *
 * <p>The previous code PNG-encoded the region directly, which threw
 * {@code UnsupportedOperationException: This method is not supported by this
 * color model} for fluorescence / multi-channel images (their ColorModel has no
 * {@code getRGB}). The FIRE pipeline only uses one grayscale channel anyway, so
 * we extract the user-chosen channel here and send that.</p>
 */
public final class ChannelExtractor {

    private ChannelExtractor() {}

    /** Number of sample bands (channels) in the region's raster. */
    public static int numBands(BufferedImage region) {
        return region.getRaster().getNumBands();
    }

    /** Raw sample values of one channel (native units), for computing global stats. */
    public static double[] channelSamples(BufferedImage region, int channel) {
        var raster = region.getRaster();
        int w = region.getWidth();
        int h = region.getHeight();
        int nb = raster.getNumBands();
        int band = Math.min(Math.max(channel, 0), nb - 1);
        return raster.getSamples(0, 0, w, h, band, (double[]) null);
    }

    /** Convert an 8-bit grayscale BufferedImage to a JavaFX Image for preview. */
    public static Image toFxImage(BufferedImage gray) {
        int w = gray.getWidth();
        int h = gray.getHeight();
        int[] samples = gray.getRaster().getSamples(0, 0, w, h, 0, (int[]) null);
        WritableImage img = new WritableImage(w, h);
        PixelWriter pw = img.getPixelWriter();
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int g = samples[row + x] & 0xFF;
                int argb = 0xFF000000 | (g << 16) | (g << 8) | g;
                pw.setArgb(x, y, argb);
            }
        }
        return img;
    }
}
