package qupath.ext.fibertracing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import qupath.ext.fibertracing.checks.RegionMeasure;
import qupath.ext.fibertracing.checks.RunChecks.Finding;
import qupath.ext.fibertracing.checks.RunChecks.Guard;
import qupath.ext.fibertracing.checks.RunChecks.ImageKind;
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
        return TracingChecks.region("image", m, ridge, fibers, ON);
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
        assertEquals(Status.FIRED, status(run(tile(320, 320, (x, y) -> x % 8 < 3 ? 600 : 20), 100, 500, false, null),
                Guard.CLIPPED));
        assertEquals(Status.FIRED, status(run(tile(320, 320, (x, y) -> x < 64 ? 0 : x % 8 < 3 ? 300 : 20), 100, 500,
                false, null), Guard.EMPTY_AREA));
        assertEquals(Status.FIRED, status(run(tile(320, 320, (x, y) -> 20), 100, 500, false, null), Guard.NO_FIBER));
        assertEquals(Status.FIRED, status(run(tile(320, 320, (x, y) -> 300), 100, 500, false, fibers(0, 45, 90, 135)),
                Guard.FEW_FIBERS));
    }

    @Test
    void whatCannotBeComputedSaysNotChecked() {
        var ridge = run(tile(64, 64, (x, y) -> 0), 100, 500, true, null);
        for (Guard g : List.of(Guard.THRESHOLD_SENSITIVE, Guard.DEBRIS, Guard.CLIPPED, Guard.NO_FIBER,
                Guard.FEW_FIBERS)) {
            assertEquals(Status.NOT_CHECKED, status(ridge, g), g.name());
        }
        var none = TracingChecks.region("image", null, false, null, ON);
        assertTrue(none.stream().allMatch(f -> f.status() == Status.NOT_CHECKED && !f.note().isEmpty()));
    }

    @Test
    void anImageTypeThatIsNotSetIsNotADifference() {
        var set = new ImageKind("biref", "UINT16", "FLUORESCENCE");
        var unset = new ImageKind("biref", "UINT16", "UNSET");
        var other = new ImageKind("SHG", "UINT16", "UNSET");
        assertEquals(Status.PASSED, TracingChecks.kinds(set, "a", Map.of("b", unset), ON).get(0).status());
        assertEquals(Status.PASSED, TracingChecks.kinds(unset, "a", Map.of("b", set), ON).get(0).status());
        assertEquals(Status.FIRED, TracingChecks.kinds(set, "a", Map.of("b", other), ON).get(0).status());
        assertEquals(Status.NOT_CHECKED, TracingChecks.kinds(null, "", Map.of("b", set), ON).get(0).status());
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
            assertEquals(l.size(), o.getAsJsonArray("checks").size());
            for (var c : o.getAsJsonArray("checks")) {
                assertFalse(c.getAsJsonObject().get("fired").getAsBoolean());
                assertEquals(s.enabled(), c.getAsJsonObject().get("on").getAsBoolean());
            }
        }
    }
}
