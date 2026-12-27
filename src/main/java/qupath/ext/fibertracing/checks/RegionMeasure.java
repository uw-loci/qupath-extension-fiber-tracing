package qupath.ext.fibertracing.checks;

/**
 * What the run checks need from one region, added up tile by tile.
 *
 * <p>Counts each region pixel once: a tile adds only its core, and empty blocks sit on one grid
 * from the region's top-left corner, so the numbers do not depend on how the region was tiled.
 * Plain Java; safe to call from several tile threads.
 */
public final class RegionMeasure {

    /** Side of a never-imaged block, in analysis pixels. Tiles must overlap by at least this much. */
    public static final int BLOCK = 16;

    /** Most bins kept; higher values are counted in the last one. */
    private static final int MAX_BINS = 1 << 20;

    private final int regionW;
    private final int regionH;
    private final double cut;
    private final double whitePoint;
    private final double typeMax;
    private final double binWidth;

    private long[] counts = new long[1024];
    private long zonePx;
    private long emptyPx;
    private long fiberPx;
    private long whitePx;
    private long saturatedPx;

    /**
     * @param regionW    region width in analysis pixels
     * @param regionH    region height in analysis pixels
     * @param cut        lowest value that counts as fiber (native units)
     * @param whitePoint value drawn as white, and above which contrast is lost (native units)
     * @param typeMax    largest value the pixel type holds, or infinity
     * @param integer    true for whole-number pixel types (one bin per value)
     */
    public RegionMeasure(int regionW, int regionH, double cut, double whitePoint, double typeMax, boolean integer) {
        this.regionW = regionW;
        this.regionH = regionH;
        this.cut = cut;
        this.whitePoint = whitePoint;
        this.typeMax = typeMax;
        this.binWidth = integer || !(cut > 0) ? 1.0 : cut / 256.0;
    }

    /**
     * Adds one tile.
     *
     * @param values  the analyzed channel, row by row, {@code w * h}
     * @param nonzero true where any channel is not 0, same layout
     * @param zone    true where the pixel is analyzed (inside the object, not excluded); null = all
     * @param w       tile width
     * @param h       tile height
     * @param tileX   region x of the tile's first column
     * @param tileY   region y of the tile's first row
     * @param coreX0  first region x this tile owns
     * @param coreX1  region x after the last one it owns
     * @param coreY0  first region y it owns
     * @param coreY1  region y after the last one it owns
     */
    public void add(double[] values, boolean[] nonzero, boolean[] zone, int w, int h, int tileX, int tileY,
            int coreX0, int coreX1, int coreY0, int coreY1) {
        int bx0 = coreX0 / BLOCK;
        int by0 = coreY0 / BLOCK;
        int bw = Math.max(0, (coreX1 - 1) / BLOCK - bx0 + 1);
        int bh = Math.max(0, (coreY1 - 1) / BLOCK - by0 + 1);
        boolean[] empty = new boolean[bw * bh];
        for (int by = 0; by < bh; by++) {
            for (int bx = 0; bx < bw; bx++) {
                empty[by * bw + bx] = blockIsEmpty(nonzero, w, h, (bx0 + bx) * BLOCK, (by0 + by) * BLOCK, tileX, tileY);
            }
        }
        long[] local = new long[1024];
        long z = 0;
        long e = 0;
        long f = 0;
        long wh = 0;
        long sat = 0;
        for (int y = Math.max(coreY0, tileY); y < Math.min(coreY1, tileY + h); y++) {
            for (int x = Math.max(coreX0, tileX); x < Math.min(coreX1, tileX + w); x++) {
                int i = (y - tileY) * w + (x - tileX);
                if (zone != null && !zone[i]) {
                    continue;
                }
                z++;
                if (empty[(y / BLOCK - by0) * bw + (x / BLOCK - bx0)]) {
                    e++;
                    continue;
                }
                double v = Double.isFinite(values[i]) ? values[i] : 0.0;
                int bin = (int) Math.min(MAX_BINS - 1, Math.max(0, Math.rint(v / binWidth)));
                if (bin >= local.length) {
                    local = java.util.Arrays.copyOf(local, Math.min(MAX_BINS, Math.max(bin + 1, local.length * 2)));
                }
                local[bin]++;
                if (v >= cut) {
                    f++;
                    if (v >= whitePoint) {
                        wh++;
                    }
                    if (v >= typeMax) {
                        sat++;
                    }
                }
            }
        }
        synchronized (this) {
            if (local.length > counts.length) {
                counts = java.util.Arrays.copyOf(counts, local.length);
            }
            for (int i = 0; i < local.length; i++) {
                counts[i] += local[i];
            }
            zonePx += z;
            emptyPx += e;
            fiberPx += f;
            whitePx += wh;
            saturatedPx += sat;
        }
    }

    /** A block counts only when all of it is in the region, in this tile, and 0 in every channel. */
    private boolean blockIsEmpty(boolean[] nonzero, int w, int h, int x0, int y0, int tileX, int tileY) {
        if (x0 + BLOCK > regionW || y0 + BLOCK > regionH
                || x0 < tileX || y0 < tileY || x0 + BLOCK > tileX + w || y0 + BLOCK > tileY + h) {
            return false;
        }
        for (int y = y0 - tileY; y < y0 - tileY + BLOCK; y++) {
            for (int x = x0 - tileX; x < x0 - tileX + BLOCK; x++) {
                if (nonzero[y * w + x]) {
                    return false;
                }
            }
        }
        return true;
    }

    /** @return histogram of the analyzed values, never-imaged blocks left out */
    public synchronized RunChecks.Histogram histogram() {
        return new RunChecks.Histogram(counts, binWidth);
    }

    /** @return lowest value that counts as fiber */
    public double cut() {
        return cut;
    }

    /** @return analyzed pixels */
    public synchronized long zonePixels() {
        return zonePx;
    }

    /** @return analyzed pixels in never-imaged blocks */
    public synchronized long emptyPixels() {
        return emptyPx;
    }

    /** @return fiber pixels */
    public synchronized long fiberPixels() {
        return fiberPx;
    }

    /** @return fiber pixels at or above the white point */
    public synchronized long whitePixels() {
        return whitePx;
    }

    /** @return fiber pixels at the pixel type's largest value */
    public synchronized long saturatedPixels() {
        return saturatedPx;
    }
}
