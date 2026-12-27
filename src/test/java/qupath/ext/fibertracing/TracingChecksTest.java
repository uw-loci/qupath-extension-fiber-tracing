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

    private static List<Finding> run(BufferedImage t, double threshold, double white, boolean ridge,
            List<FiberSocketClient.Fiber> fibers) {
        RegionMeasure m = new RegionMeasure(t.getWidth(), t.getHeight(), TracingChecks.maskCut(threshold, white),
                white, 65535, true);
        TracingChecks.addTile(m, t, 0, null, null, 0, 0, 0, t.getWidth(), 0, t.getHeight());
        return TracingChecks.region("image", m, ridge, "flow", fibers, ON, 0.05);
    }

    private static List<Finding> clipping(String tracer, int typeMax, int per100) {
        BufferedImage t = tile(400, 100, (x, y) -> x % 4 == 0 ? (x / 4 < per100 ? 600 : 300) : 20);
        RegionMeasure m = new RegionMeasure(400, 100, TracingChecks.maskCut(100, 500), 500, typeMax, true);
        TracingChecks.addTile(m, t, 0, null, null, 0, 0, 0, 400, 0, 100);
        return TracingChecks.region("image", m, false, tracer, null, ON, 0.05).stream()
                .filter(f -> f.guard() == Guard.CLIPPED).toList();
    }

    private static Status status(List<Finding> l, Guard g) {
        return l.stream().filter(f -> f.guard() == g).findFirst().orElseThrow().status();
    }

    /** The check's fiber pixels must be the tracers' own mask: 8-bit level above the rounded threshold. */
    @Test
    void cutMatchesTheTracersMask() {
        for (double[] tw : new double[][] {{5.5, 27.5}, {5, 25}, {5.5, 200}, {5.5, 210}, {260, 1300}, {398, 5000}}) {
            double cut = TracingChecks.maskCut(tw[0], tw[1]);
            BufferedImage ramp = tile(6000, 1, (x, y) -> x);
            var gray = ChannelExtractor.toGray(ramp, 0, 0, tw[1]).getRaster();
            int im2 = FiberParams.threshIm2(tw[0], tw[1]);
            for (int v = 0; v < 6000; v++) {
                assertEquals(gray.getSample(v, 0, 0) > im2, v >= cut, "threshold " + tw[0] + " white " + tw[1] + " value " + v);
            }
        }
    }

    @Test
    void cleanImagePassesEveryCheck() {
        var l = run(tile(320, 320, (x, y) -> x % 8 < 3 ? 300 + (x * 7 + y) % 100 : 20), 100, 500, false,
                fibers(80, 85, 90, 88, 92, 90, 89, 91));
        for (Finding f : l) {
            assertEquals(Status.PASSED, f.status(), f.toString());
        }
        assertEquals("", TracingChecks.brief(l));
    }

    @Test
    void eachProblemFiresItsOwnCheck() {
        assertEquals(Status.FIRED, status(run(tile(320, 320, (x, y) -> x % 8 < 3 ? 95 + (x + y) % 12 : 20), 100, 500,
                false, null), Guard.THRESHOLD_SENSITIVE));
        assertEquals(Status.FIRED, status(run(tile(320, 320, (x, y) -> x < 12 && y < 12 ? 9000 : x % 8 < 3 ? 300 : 20),
                100, 500, false, null), Guard.DEBRIS));
        assertEquals(Status.FIRED, status(run(tile(320, 320, (x, y) -> x < 64 ? 0 : x % 8 < 3 ? 300 : 20), 100, 500,
                false, null), Guard.EMPTY_AREA));
        assertEquals(Status.FIRED, status(run(tile(320, 320, (x, y) -> 20), 100, 500, false, null), Guard.NO_FIBER));
        assertEquals(Status.FIRED, status(run(tile(320, 320, (x, y) -> 300), 100, 500, false, fibers(0, 45, 90, 135)),
                Guard.FEW_FIBERS));
    }

    /** G4: saturated (first finding) at 1 % for every tracer, the White point (second) at 5 % for Flow only. */
    @Test
    void whitePointClippingIsForFlowOnlyAndSaturationForAll() {
        for (String tracer : List.of("fire", "centerline", "flow")) {
            boolean flow = tracer.equals("flow");
            var bright = clipping(tracer, 65535, 10);
            assertEquals(Status.PASSED, bright.get(0).status(), tracer);
            assertEquals(flow ? Status.FIRED : Status.NOT_CHECKED, bright.get(1).status(), tracer);
            assertEquals(Status.FIRED, clipping(tracer, 600, 2).get(0).status(), tracer);
        }
        assertEquals(Status.PASSED, clipping("flow", 65535, 4).get(1).status());
    }

    @Test
    void theClippingMessageGivesEachLimitAndSaysWhatToCompare() {
        String white = TracingChecks.message(clipping("flow", 65535, 10));
        assertTrue(white.contains("10.0 %") && white.contains("White point, limit 5.0 %"), white);
        assertTrue(white.contains("second White point") && !white.contains("saturated"), white);
        String saturated = TracingChecks.message(clipping("fire", 600, 2));
        assertTrue(saturated.contains("limit 1.0 %") && saturated.contains("saturated"), saturated);
        assertFalse(saturated.contains("White point"), saturated);
        String both = TracingChecks.message(clipping("flow", 600, 10));
        assertTrue(both.contains("limit 1.0 %") && both.contains("limit 5.0 %"), both);
    }

    @Test
    void theFewFibersMessageGivesTheAlignmentNotAShare() {
        String m = TracingChecks.message(run(tile(320, 320, (x, y) -> 300), 100, 500, false, fibers(0, 45, 90, 135)));
        assertTrue(m.contains("alignment 0.00 with 4 fibers; random directions reach 0.87"), m);
        assertFalse(m.contains("100.0 %") || m.contains("1 of 1"), m);
    }

    @Test
    void whatCannotBeComputedSaysNotChecked() {
        var ridge = run(tile(64, 64, (x, y) -> 0), 100, 500, true, null);
        for (Guard g : List.of(Guard.THRESHOLD_SENSITIVE, Guard.DEBRIS, Guard.CLIPPED, Guard.NO_FIBER,
                Guard.FEW_FIBERS)) {
            assertEquals(Status.NOT_CHECKED, status(ridge, g), g.name());
        }
        var none = TracingChecks.region("image", null, false, "flow", null, ON, 0.05);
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
            var l = TracingChecks.region("image", null, false, "flow", null, s, 0.05);
            var o = JsonParser.parseString(TracingChecks.record(l, s, 0.05)).getAsJsonObject();
            assertEquals(s.enabled(), o.get("enabled").getAsBoolean());
            assertEquals(8, o.getAsJsonArray("checks").size()); // G1, G2, BG, G4 twice, G5, G6, G7
            for (var c : o.getAsJsonArray("checks")) {
                assertFalse(c.getAsJsonObject().get("fired").getAsBoolean());
                assertEquals(s.enabled(), c.getAsJsonObject().get("on").getAsBoolean());
            }
        }
    }
}
