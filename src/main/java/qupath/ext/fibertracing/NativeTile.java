package qupath.ext.fibertracing;

import java.awt.image.BufferedImage;
import java.awt.image.DataBuffer;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * One channel of an image region in its own values, as the tracers get it: not scaled, clipped or
 * rounded. 8- and 16-bit images are sent as whole numbers, everything else as 32-bit floats.
 */
final class NativeTile {

    /** Start of a native image block; see {@code _decode_pixels} in the fiber server. */
    private static final byte[] MAGIC = "FTNV0001".getBytes(StandardCharsets.US_ASCII);

    private static final int UINT8 = 1;
    private static final int UINT16 = 2;
    private static final int FLOAT32 = 3;

    private final float[] values;
    private final int width;
    private final int height;
    private final int type;

    private NativeTile(float[] values, int width, int height, int type) {
        this.values = values;
        this.width = width;
        this.height = height;
        this.type = type;
    }

    /**
     * @param region  pixels as read from the image server
     * @param channel channel to take; clamped to the channels there are
     * @return that channel, unchanged (NaN and infinite values become 0)
     */
    static NativeTile of(BufferedImage region, int channel) {
        var raster = region.getRaster();
        int w = region.getWidth();
        int h = region.getHeight();
        int band = Math.min(Math.max(channel, 0), raster.getNumBands() - 1);
        float[] v = raster.getSamples(0, 0, w, h, band, (float[]) null);
        for (int i = 0; i < v.length; i++) {
            if (!Float.isFinite(v[i])) {
                v[i] = 0f;
            }
        }
        int data = raster.getDataBuffer().getDataType();
        // Packed RGB is stored as int but each band is 8-bit.
        int type = data == DataBuffer.TYPE_BYTE || (data == DataBuffer.TYPE_INT && raster.getSampleModel()
                .getSampleSize(band) == 8) ? UINT8 : data == DataBuffer.TYPE_USHORT ? UINT16 : FLOAT32;
        return new NativeTile(v, w, h, type);
    }

    int width() {
        return width;
    }

    int height() {
        return height;
    }

    /** @return the value at (x, y) */
    float value(int x, int y) {
        return values[y * width + x];
    }

    /**
     * Sets everything outside a mask to 0, in place.
     *
     * @param mask same size, below 128 = outside
     * @return pixels inside
     */
    int keepInside(BufferedImage mask) {
        int[] m = mask.getRaster().getSamples(0, 0, width, height, 0, (int[]) null);
        int inside = 0;
        for (int i = 0; i < values.length; i++) {
            if (m[i] < 128) {
                values[i] = 0f;
            } else {
                inside++;
            }
        }
        return inside;
    }

    /**
     * The tracers' mask: which pixels are above the threshold.
     *
     * @param threshold Background threshold, in the image's values
     * @param sigma     Smoothing applied first, in pixels; 0 = none
     * @return true above the threshold, row by row
     */
    boolean[] above(double threshold, double sigma) {
        boolean[] out = new boolean[values.length];
        if (sigma > 0.05) {
            double[] b = blur(sigma);
            for (int i = 0; i < out.length; i++) {
                out[i] = b[i] > threshold;
            }
        } else {
            float t = (float) threshold;
            for (int i = 0; i < out.length; i++) {
                out[i] = values[i] > t;
            }
        }
        return out;
    }

    /** Separable Gaussian blur; the border repeats the edge pixels. */
    private double[] blur(double sigma) {
        int radius = Math.max(1, (int) Math.ceil(sigma * 3));
        double[] k = new double[radius * 2 + 1];
        double sum = 0;
        for (int i = -radius; i <= radius; i++) {
            k[i + radius] = Math.exp(-(i * i) / (2 * sigma * sigma));
            sum += k[i + radius];
        }
        for (int i = 0; i < k.length; i++) {
            k[i] /= sum;
        }
        double[] rows = new double[values.length];
        double[] out = new double[values.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                double acc = 0;
                for (int i = -radius; i <= radius; i++) {
                    acc += values[y * width + Math.min(width - 1, Math.max(0, x + i))] * k[i + radius];
                }
                rows[y * width + x] = acc;
            }
        }
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                double acc = 0;
                for (int i = -radius; i <= radius; i++) {
                    acc += rows[Math.min(height - 1, Math.max(0, y + i)) * width + x] * k[i + radius];
                }
                out[y * width + x] = acc;
            }
        }
        return out;
    }

    /**
     * An 8-bit picture for the screen. Never used for tracing.
     *
     * @param whitePoint value drawn as white
     * @return the picture
     */
    BufferedImage toDisplay(double whitePoint) {
        double scale = whitePoint > 0 ? 255.0 / whitePoint : 1.0;
        int[] out = new int[values.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = (int) Math.max(0, Math.min(255, Math.round(values[i] * scale)));
        }
        BufferedImage gray = new BufferedImage(width, height, BufferedImage.TYPE_BYTE_GRAY);
        gray.getRaster().setSamples(0, 0, width, height, 0, out);
        return gray;
    }

    /** @return the values as the fiber server reads them; see {@code _decode_pixels} there */
    byte[] encode() {
        int bytes = type == UINT8 ? 1 : type == UINT16 ? 2 : 4;
        ByteBuffer b = ByteBuffer.allocate(MAGIC.length + 12 + values.length * bytes);
        b.put(MAGIC).putInt(type).putInt(width).putInt(height).order(ByteOrder.LITTLE_ENDIAN);
        for (float v : values) {
            switch (type) {
                case UINT8 -> b.put((byte) Math.round(v));
                case UINT16 -> b.putShort((short) Math.round(v));
                default -> b.putFloat(v);
            }
        }
        return b.array();
    }
}
