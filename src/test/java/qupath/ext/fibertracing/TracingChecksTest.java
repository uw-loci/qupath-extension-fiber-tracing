package qupath.ext.fibertracing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import qupath.ext.fibertracing.checks.RegionMeasure;
import qupath.ext.fibertracing.checks.RunChecks.Finding;
import qupath.ext.fibertracing.checks.RunChecks.Guard;
import qupath.ext.fibertracing.checks.RunChecks.Settings;
import qupath.ext.fibertracing.checks.RunChecks.Status;

class TracingChecksTest {

    private static final Settings ON = Settings.defaults();

    private static BufferedImage tile(int w, int h, java.util.function.IntBinaryOperator f) {
        BufferedImage b = new BufferedImage(w, h, BufferedImage.TYPE_USHORT_GRAY);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                b.getRaster().setSample(x, y, 0, f.applyAsInt(x, y));
            }
        }
        return b;
    }

    private static List<FiberSocketClient.Fiber> fibers(double... angles) {
        List<FiberSocketClient.Fiber> l = new ArrayList<>();
        for (double a : angles) {
            FiberSocketClient.Fiber f = new FiberSocketClient.Fiber();
            f.angle = a;
            l.add(f);
        }
        return l;
    }

    private static List<Finding> run(BufferedImage t, double threshold, int typeMax, boolean ridge,
            List<FiberSocketClient.Fiber> fibers) {
        RegionMeasure m = new RegionMeasure(t.getWidth(), t.getHeight(), TracingChecks.maskCut(threshold, true),
                typeMax, true);
        TracingChecks.addTile(m, t, 0, null, null, 0, 0, 0, t.getWidth(), 0, t.getHeight());
        return TracingChecks.region("image", m, ridge, fibers, ON);
    }

    private static Status status(List<Finding> l, Guard g) {
        return l.stream().filter(f -> f.guard() == g).findFirst().orElseThrow().status();
    }

    /** The checks count the pixels the tracers' mask keeps: above the typed threshold, not at it. */
    @Test
    void cutMatchesTheTracersMask() {
        BufferedImage ramp = tile(6000, 1, (x, y) -> x);
        for (double threshold : new double[] {5.5, 5, 260, 398, 5500}) {
            boolean[] above = NativeTile.of(ramp, 0).above(threshold, 0);
            for (int v = 0; v < 6000; v++) {
                assertEquals(v > threshold, above[v], "mask, threshold " + threshold + " value " + v);
                assertEquals(v > threshold, v >= TracingChecks.maskCut(threshold, true), threshold + " " + v);
            }
        }
    }

    @Test
    void cleanImagePassesEveryCheck() {
        var l = run(tile(320, 320, (x, y) -> x % 8 < 3 ? 300 + (x * 7 + y) % 100 : 20), 100, 65535, false,
                fibers(80, 85, 90, 88, 92, 90, 89, 91));
        for (Finding f : l) {
            assertEquals(Status.PASSED, f.status(), f.toString());
        }
        assertEquals("", TracingChecks.brief(l));
    }

    @Test
    void eachProblemFiresItsOwnCheck() {
        assertEquals(Status.FIRED, status(run(tile(320, 320, (x, y) -> x % 8 < 3 ? 95 + (x + y) % 12 : 20), 100, 65535,
                false, null), Guard.THRESHOLD_SENSITIVE));
        assertEquals(Status.FIRED, status(run(tile(320, 320, (x, y) -> x < 12 && y < 12 ? 9000 : x % 8 < 3 ? 300 : 20),
                100, 65535, false, null), Guard.DEBRIS));
        assertEquals(Status.FIRED, status(run(tile(320, 320, (x, y) -> x < 64 ? 0 : x % 8 < 3 ? 300 : 20), 100, 65535,
                false, null), Guard.EMPTY_AREA));
        assertEquals(Status.FIRED, status(run(tile(320, 320, (x, y) -> 20), 100, 65535, false, null), Guard.NO_FIBER));
        assertEquals(Status.FIRED, status(run(tile(320, 320, (x, y) -> 300), 100, 65535, false, fibers(0, 45, 90, 135)),
                Guard.FEW_FIBERS));
    }

    @Test
    void onlySaturatedPixelsCountAsClipped() {
        BufferedImage bright = tile(320, 320, (x, y) -> x % 8 < 3 ? 600 : 20);
        assertEquals(Status.PASSED, status(run(bright, 100, 65535, false, null), Guard.CLIPPED));
        var l = run(bright, 100, 600, false, null);
        assertEquals(Status.FIRED, status(l, Guard.CLIPPED));
        assertTrue(TracingChecks.message(l).contains("saturated"), TracingChecks.message(l));
    }

    @Test
    void theFewFibersMessageGivesTheAlignmentNotAShare() {
        String m = TracingChecks.message(run(tile(320, 320, (x, y) -> 300), 100, 65535, false, fibers(0, 45, 90, 135)));
        assertTrue(m.contains("alignment 0.00 with 4 fibers; random directions reach 0.87"), m);
        assertFalse(m.contains("100.0 %") || m.contains("1 of 1"), m);
    }

    @Test
    void whatCannotBeComputedSaysNotChecked() {
        var ridge = run(tile(64, 64, (x, y) -> 0), 100, 65535, true, null);
        for (Guard g : List.of(Guard.THRESHOLD_SENSITIVE, Guard.DEBRIS, Guard.CLIPPED, Guard.NO_FIBER,
                Guard.FEW_FIBERS)) {
            assertEquals(Status.NOT_CHECKED, status(ridge, g), g.name());
        }
        var none = TracingChecks.region("image", null, false, null, ON);
        assertTrue(none.stream().allMatch(f -> f.status() == Status.NOT_CHECKED && !f.note().isEmpty()));
    }

    @Test
    void angleZeroAnd180AreOneDirection() {
        assertEquals(1.0, TracingChecks.alignment(fibers(0, 180, 0, 179.999)), 1e-6);
        assertEquals(0.0, TracingChecks.alignment(fibers(0, 90)), 1e-9);
    }

    @Test
    void recordNamesEveryCheckEvenWhenNothingFires() {
        Settings off = new Settings(false, ON.on(), 0.5, 15, 0.01, 0.05, 0.5, 0.02);
        for (Settings s : List.of(ON, off)) {
            var l = TracingChecks.region("image", null, false, null, s);
            var o = JsonParser.parseString(TracingChecks.record(l, s)).getAsJsonObject();
            assertEquals(s.enabled(), o.get("enabled").getAsBoolean());
            assertEquals(7, o.getAsJsonArray("checks").size()); // G1, G2, BG, G4, G5, G6, G7
            for (var c : o.getAsJsonArray("checks")) {
                assertFalse(c.getAsJsonObject().get("fired").getAsBoolean());
                assertEquals(s.enabled(), c.getAsJsonObject().get("on").getAsBoolean());
            }
        }
    }
}
