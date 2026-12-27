package qupath.ext.fibertracing.checks;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;
import org.junit.jupiter.api.Test;

class RegionMeasureTest {

    private static final int W = 203;
    private static final int H = 170;

    private static double[] image() {
        double[] a = new double[W * H];
        Random r = new Random(1);
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                boolean neverImaged = x >= 90 && x < 150 && y >= 40;
                a[y * W + x] = neverImaged ? 0 : 1 + r.nextInt(300);
            }
        }
        return a;
    }

    private static RegionMeasure measure(double[] a, boolean[] zone, int core, int overlap) {
        RegionMeasure m = new RegionMeasure(W, H, 100, 250, 65535, true);
        for (int cy = 0; cy < H; cy += core) {
            for (int cx = 0; cx < W; cx += core) {
                int x0 = Math.max(0, cx - overlap);
                int y0 = Math.max(0, cy - overlap);
                int x1 = Math.min(W, cx + core + overlap);
                int y1 = Math.min(H, cy + core + overlap);
                int w = x1 - x0;
                int h = y1 - y0;
                double[] v = new double[w * h];
                boolean[] nz = new boolean[w * h];
                boolean[] z = zone == null ? null : new boolean[w * h];
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int s = (y + y0) * W + x + x0;
                        v[y * w + x] = a[s];
                        nz[y * w + x] = a[s] != 0;
                        if (z != null) {
                            z[y * w + x] = zone[s];
                        }
                    }
                }
                m.add(v, nz, z, w, h, x0, y0, cx, Math.min(W, cx + core), cy, Math.min(H, cy + core));
            }
        }
        return m;
    }

    @Test
    void tilingDoesNotChangeTheCounts() {
        double[] a = image();
        RegionMeasure whole = measure(a, null, 1000, 0);
        RegionMeasure tiled = measure(a, null, 53, 16);
        assertEquals((long) W * H, whole.zonePixels());
        assertEquals(whole.zonePixels(), tiled.zonePixels());
        assertEquals(whole.emptyPixels(), tiled.emptyPixels());
        assertEquals(whole.fiberPixels(), tiled.fiberPixels());
        assertEquals(whole.whitePixels(), tiled.whitePixels());
        assertArrayEquals(whole.histogram().counts(), tiled.histogram().counts());
    }

    @Test
    void countsMatchAPlainLoop() {
        double[] a = image();
        long fiber = 0;
        long clipped = 0;
        for (double v : a) {
            fiber += v >= 100 ? 1 : 0;
            clipped += v >= 250 ? 1 : 0;
        }
        RegionMeasure m = measure(a, null, 1000, 0);
        assertEquals(fiber, m.fiberPixels());
        assertEquals(clipped, m.whitePixels());
        assertEquals(0, m.saturatedPixels());
        // Whole 16 px blocks inside x 90-149, y 40-169: x 96-143 (3), y 48-159 (7). The 10 rows below
        // are a partial block and never count.
        assertEquals(3 * 7 * 256, m.emptyPixels());
        assertEquals(m.zonePixels() - m.emptyPixels(), m.histogram().total());
    }

    @Test
    void pixelsOutsideTheObjectOrExcludedAreNotCounted() {
        double[] a = image();
        boolean[] zone = new boolean[a.length];
        for (int i = 0; i < zone.length; i++) {
            zone[i] = i % W < 50;
        }
        RegionMeasure m = measure(a, zone, 53, 16);
        assertEquals(50L * H, m.zonePixels());
        assertEquals(0, m.emptyPixels());
    }

    @Test
    void saturationAndTheWhitePointAreCountedSeparately() {
        RegionMeasure m = new RegionMeasure(4, 1, 100, 1000, 255, true);
        double[] v = {50, 150, 255, 255};
        m.add(v, new boolean[] {true, true, true, true}, null, 4, 1, 0, 0, 0, 4, 0, 1);
        assertEquals(3, m.fiberPixels());
        assertEquals(2, m.saturatedPixels());
        assertEquals(0, m.whitePixels());
    }
}
