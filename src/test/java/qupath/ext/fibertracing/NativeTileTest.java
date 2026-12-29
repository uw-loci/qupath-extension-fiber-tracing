package qupath.ext.fibertracing;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BandedSampleModel;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferFloat;
import java.awt.image.Raster;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import org.junit.jupiter.api.Test;

class NativeTileTest {

    private static BufferedImage ushort(int... v) {
        BufferedImage b = new BufferedImage(v.length, 1, BufferedImage.TYPE_USHORT_GRAY);
        b.getRaster().setSamples(0, 0, v.length, 1, 0, v);
        return b;
    }

    private static BufferedImage floats(float... v) {
        var sm = new BandedSampleModel(DataBuffer.TYPE_FLOAT, v.length, 1, 1);
        var cm = new ComponentColorModel(java.awt.color.ColorSpace.getInstance(java.awt.color.ColorSpace.CS_GRAY),
                false, false, BufferedImage.OPAQUE, DataBuffer.TYPE_FLOAT);
        return new BufferedImage(cm, Raster.createWritableRaster(sm, new DataBufferFloat(v, v.length), null), false, null);
    }

    private static ByteBuffer body(byte[] block, int type, int w, int h) {
        ByteBuffer b = ByteBuffer.wrap(block);
        byte[] magic = new byte[8];
        b.get(magic);
        assertEquals("FTNV0001", new String(magic, java.nio.charset.StandardCharsets.US_ASCII));
        assertEquals(type, b.getInt());
        assertEquals(w, b.getInt());
        assertEquals(h, b.getInt());
        return b.order(ByteOrder.LITTLE_ENDIAN);
    }

    @Test
    void sixteenBitValuesAreSentUnchanged() {
        int[] v = {0, 1, 255, 256, 32768, 65535};
        ByteBuffer b = body(NativeTile.of(ushort(v), 0).encode(), 2, 6, 1);
        for (int x : v) {
            assertEquals(x, b.getShort() & 0xFFFF);
        }
        assertFalse(b.hasRemaining());
    }

    @Test
    void eightBitAndRgbAreSentAsBytes() {
        BufferedImage gray = new BufferedImage(3, 1, BufferedImage.TYPE_BYTE_GRAY);
        gray.getRaster().setSamples(0, 0, 3, 1, 0, new int[] {0, 128, 255});
        ByteBuffer b = body(NativeTile.of(gray, 0).encode(), 1, 3, 1);
        assertArrayEquals(new int[] {0, 128, 255}, new int[] {b.get() & 0xFF, b.get() & 0xFF, b.get() & 0xFF});
        BufferedImage rgb = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        rgb.setRGB(0, 0, 0x0A64FF);
        assertEquals(0x64, body(NativeTile.of(rgb, 1).encode(), 1, 1, 1).get() & 0xFF);
    }

    @Test
    void floatValuesKeepTheirFractionsAndNanBecomesZero() {
        ByteBuffer b = body(NativeTile.of(floats(0.125f, -3.5f, Float.NaN, 1e6f), 0).encode(), 3, 4, 1);
        assertArrayEquals(new float[] {0.125f, -3.5f, 0f, 1e6f},
                new float[] {b.getFloat(), b.getFloat(), b.getFloat(), b.getFloat()});
    }

    @Test
    void theMaskIsExactlyAboveTheTypedThreshold() {
        assertArrayEquals(new boolean[] {false, false, true, true},
                NativeTile.of(ushort(4, 5, 6, 60000), 0).above(5, 0));
        assertArrayEquals(new boolean[] {false, false, true}, NativeTile.of(ushort(259, 260, 261), 0).above(260, 0));
        // A constant image does not change when blurred, whatever the rounding.
        assertArrayEquals(new boolean[] {true, true, true}, NativeTile.of(ushort(261, 261, 261), 0).above(260, 1.5));
    }

    @Test
    void theDisplayPictureStopsAtTheWhitePoint() {
        var d = NativeTile.of(ushort(0, 500, 1000, 5000), 0).toDisplay(1000).getRaster();
        assertArrayEquals(new int[] {0, 128, 255, 255}, d.getSamples(0, 0, 4, 1, 0, (int[]) null));
    }

    @Test
    void aSavedWhitePointAppliesOnlyToFlowAndRidgeEnhancement() {
        assertEquals(38000, FiberParams.whitePointFor("flow", false, 1000, 38000));
        assertEquals(5000, FiberParams.whitePointFor("flow", false, 1000, 0));
        assertEquals(5000, FiberParams.whitePointFor("fire", false, 1000, 38000));
        assertEquals(5000, FiberParams.whitePointFor("centerline", false, 1000, 38000));
        assertEquals(38000, FiberParams.whitePointFor("fire", true, 1000, 38000));
    }

    @Test
    void outsideTheObjectIsSetToZero() {
        BufferedImage mask = new BufferedImage(3, 1, BufferedImage.TYPE_BYTE_GRAY);
        mask.getRaster().setSample(1, 0, 0, 255);
        NativeTile t = NativeTile.of(ushort(7, 8, 9), 0);
        assertEquals(1, t.keepInside(mask));
        assertArrayEquals(new float[] {0, 8, 0}, new float[] {t.value(0, 0), t.value(1, 0), t.value(2, 0)});
    }

    @Test
    void theRequestNamesOnlySeamsBetweenTiles() {
        // The middle tile of a 3 x 1 grid over 2304 x 768, read with 96 px of overlap.
        JsonObject m = JsonParser.parseString(FiberParams.withSeams("{\"a\":1}", 768, 1536, 0, 768, 672, 0, 2304, 768))
                .getAsJsonObject();
        assertEquals(List.of(96.0, 864.0),
                List.of(m.getAsJsonArray("seams_x").get(0).getAsDouble(), m.getAsJsonArray("seams_x").get(1).getAsDouble()));
        assertTrue(m.getAsJsonArray("seams_y").isEmpty());
        assertEquals("[96.0,0.0,864.0,768.0]", m.getAsJsonArray("core").toString());
        assertEquals("{\"a\":1}", FiberParams.withSeams("{\"a\":1}", 0, 768, 0, 768, 0, 0, 768, 768));
        assertEquals("{\"a\":1}", FiberParams.withSeams("{\"a\":1}", 768, 1536, 0, 768, 672, 0, 0, 0));
    }

    @Test
    void theJoiningRequestNamesTheInnerTileBorders() {
        // 3 x 2 tiles over 2304 x 1536.
        var tiles = List.of(new int[] {0, 0}, new int[] {768, 0}, new int[] {1536, 0},
                new int[] {0, 768}, new int[] {768, 768}, new int[] {1536, 768});
        JsonObject m = new JsonObject();
        TileBorders.of(tiles, t -> t[0], t -> t[1]).addTo(m);
        assertEquals("{\"seams_x\":[768,1536],\"seams_y\":[768]}", m.toString());
        JsonObject single = new JsonObject();
        TileBorders.of(tiles.subList(0, 1), t -> t[0], t -> t[1]).addTo(single);
        assertEquals("{}", single.toString());
    }

    @Test
    void shortFibersAreDroppedAfterStitchingAndTheRestRenumbered() {
        List<FiberSocketClient.Fiber> in = new java.util.ArrayList<>();
        for (double len : new double[] {50, 20, 80}) {
            FiberSocketClient.Fiber f = new FiberSocketClient.Fiber();
            f.lengthArc = len;
            f.id = 9;
            in.add(f);
        }
        var out = FiberEngine.dropShort(in, 20);
        assertEquals(List.of(50.0, 80.0), out.stream().map(f -> f.lengthArc).toList());
        assertEquals(List.of(0, 1), out.stream().map(f -> f.id).toList());
    }

    @Test
    void aServerThatIsNotRunningStopsTheRunAndSaysSo() throws Exception {
        int port;
        try (var free = new java.net.ServerSocket(0)) {
            port = free.getLocalPort();
        }
        var client = new FiberSocketClient("127.0.0.1", port, 500, 500);
        var ex = org.junit.jupiter.api.Assertions.assertThrows(FiberSocketClient.RunStoppedException.class,
                () -> client.analyze(NativeTile.of(ushort(1, 2), 0), "{}", null));
        assertTrue(ex.getMessage().contains("Could not reach the fiber server"), ex.getMessage());
    }

    @Test
    void distancesInMicronsStayTheSameAndOnlyTheirPixelsFollowThePixelSize() {
        FiberParams p = new FiberParams();
        p.tracer = "fire";
        p.minLengthUserUnit = 40;
        p.seedSpacingUserUnit = 16;
        p.linkDistanceUserUnit = 4;
        p.maxWidthUserUnit = 40;
        JsonObject at10x = JsonParser.parseString(p.buildDetectMeta(0, 0, 100, 100, 1, true, 1.0, null, null))
                .getAsJsonObject().getAsJsonObject("overrides");
        JsonObject at40x = JsonParser.parseString(p.buildDetectMeta(0, 0, 100, 100, 1, true, 0.25, null, null))
                .getAsJsonObject().getAsJsonObject("overrides");
        for (String key : new String[] {"LL1", "thresh_LMPdist", "thresh_linkd", "widMAX"}) {
            assertEquals(4 * at10x.get(key).getAsDouble(), at40x.get(key).getAsDouble(), 1e-9, key);
        }
        assertEquals(40, at10x.get("LL1").getAsDouble());
    }
}
