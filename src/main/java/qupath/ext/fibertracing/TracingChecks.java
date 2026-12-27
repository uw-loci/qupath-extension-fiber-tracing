package qupath.ext.fibertracing;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.awt.image.BufferedImage;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import qupath.ext.fibertracing.checks.RegionMeasure;
import qupath.ext.fibertracing.checks.RunChecks;
import qupath.ext.fibertracing.checks.RunChecks.Finding;
import qupath.ext.fibertracing.checks.RunChecks.Guard;
import qupath.ext.fibertracing.checks.RunChecks.ImageKind;
import qupath.ext.fibertracing.checks.RunChecks.Settings;
import qupath.ext.fibertracing.checks.RunChecks.Status;
import qupath.lib.images.ImageData;
import qupath.lib.images.servers.ImageServer;

/**
 * Fiber Tracing's side of the run checks: measures the analyzed pixels, collects the
 * {@link RunChecks} findings of a run or batch, and writes the record. The checks warn and record;
 * nothing here changes a pixel, a setting or a fiber. No JavaFX.
 */
final class TracingChecks {

    private static final Logger logger = LoggerFactory.getLogger(TracingChecks.class);

    /** What to do, worded for this extension; the other checks use the shared wording. */
    static final Map<Guard, String> ADVICE = advice();

    private static Map<Guard, String> advice() {
        Map<Guard, String> m = new EnumMap<>(Guard.class);
        m.put(Guard.DEBRIS, "Look for debris, dust or folds. To leave them out, mark them and use \"Exclude regions\""
                + " in the Trace Fibers dialog.");
        return m;
    }

    private static final String AT_WHITE_POINT = "at or above the White point";
    private static final String AT_TYPE_MAX = "at the image's largest value";

    private static final String WHITE_POINT_ADVICE = "Flow's traces can change where fibers are brighter than the"
            + " White point: compare the result at a second White point, and use one value for every image. Raising it"
            + " also moves the threshold up slightly, so check the \"% above\" readout.";
    private static final String SATURATED_ADVICE = "The image is saturated: the brightness of these pixels was lost"
            + " when it was taken, and no setting brings it back.";

    private TracingChecks() {}

    /**
     * Lowest native value the tracers see as fiber. They work on an 8-bit image and keep levels
     * above the rounded threshold, so this is slightly above the threshold itself.
     *
     * @param threshold  Background threshold (native units)
     * @param whitePoint white point (native units)
     * @return the value
     */
    static double maskCut(double threshold, double whitePoint) {
        return (FiberParams.threshIm2(threshold, whitePoint) + 0.5) * whitePoint / 255.0;
    }

    /**
     * @param server     the image
     * @param w          region width in analysis pixels
     * @param h          region height in analysis pixels
     * @param threshold  Background threshold
     * @param whitePoint white point
     * @return an empty measurement for the region, or null when the checks are switched off
     */
    static RegionMeasure newMeasure(ImageServer<BufferedImage> server, int w, int h, double threshold,
            double whitePoint) {
        if (!RunCheckPreferences.settings().enabled()) {
            return null;
        }
        var type = server.getPixelType();
        double max = type.isFloatingPoint() ? Double.POSITIVE_INFINITY : type.getUpperBound().doubleValue();
        return new RegionMeasure(w, h, maskCut(threshold, whitePoint), whitePoint, max, !type.isFloatingPoint());
    }

    /**
     * Adds one tile's pixels, as read for tracing. Never throws: a check must not fail a run.
     *
     * @param m       the measurement, or null to do nothing
     * @param tile    the pixels read
     * @param channel analyzed channel
     * @param inside  0 outside the object the run is restricted to, or null
     * @param exclude not 0 in excluded regions, or null
     * @param tileX   region x of the tile's first column (analysis pixels)
     * @param tileY   region y of the tile's first row
     * @param core    {x0, x1, y0, y1} of the part this tile owns
     */
    static void addTile(RegionMeasure m, BufferedImage tile, int channel, BufferedImage inside,
            BufferedImage exclude, int tileX, int tileY, int... core) {
        if (m == null) {
            return;
        }
        try {
            var raster = tile.getRaster();
            int w = tile.getWidth();
            int h = tile.getHeight();
            boolean[] nonzero = new boolean[w * h];
            double[] band = null;
            for (int b = 0; b < raster.getNumBands(); b++) {
                band = raster.getSamples(0, 0, w, h, b, band);
                for (int i = 0; i < band.length; i++) {
                    nonzero[i] |= band[i] != 0;
                }
            }
            boolean[] zone = null;
            if (inside != null || exclude != null) {
                int[] in = inside == null ? null : inside.getRaster().getSamples(0, 0, w, h, 0, (int[]) null);
                int[] ex = exclude == null ? null : exclude.getRaster().getSamples(0, 0, w, h, 0, (int[]) null);
                zone = new boolean[w * h];
                for (int i = 0; i < zone.length; i++) {
                    zone[i] = (in == null || in[i] != 0) && (ex == null || ex[i] == 0);
                }
            }
            m.add(ChannelExtractor.channelSamples(tile, channel), nonzero, zone, w, h, tileX, tileY,
                    core[0], core[1], core[2], core[3]);
        } catch (RuntimeException ex) {
            logger.warn("Run checks: could not measure a tile", ex);
        }
    }

    /**
     * G1, G2, the background level, G4, G5, G6 and G7 of one region.
     *
     * @param subject image (and region) name, as the message shows it
     * @param m       the measurement, or null when nothing was measured
     * @param ridge   true when ridge enhancement replaced the image, so the threshold did not cut it
     * @param tracer  server tracer key: "fire", "flow" or "centerline"
     * @param fibers  the traced fibers
     * @param s       settings
     * @param whiteShare G4: share of fiber pixels at or above the White point a Flow run may have
     * @return the findings; G4 twice, for a saturated image and for the White point
     */
    static List<Finding> region(String subject, RegionMeasure m, boolean ridge, String tracer,
            List<FiberSocketClient.Fiber> fibers, Settings s, double whiteShare) {
        List<Finding> out = new ArrayList<>();
        if (m == null || ridge) {
            String why = m == null ? "not measured" : "ridge enhancement is on: the threshold did not cut these pixels";
            for (Guard g : List.of(Guard.THRESHOLD_SENSITIVE, Guard.DEBRIS, Guard.BACKGROUND, Guard.CLIPPED,
                    Guard.CLIPPED, Guard.NO_FIBER)) {
                out.add(notChecked(g, subject, why, s));
            }
            out.add(m == null ? notChecked(Guard.EMPTY_AREA, subject, why, s)
                    : RunChecks.emptyArea(subject, m.emptyPixels(), m.zonePixels(), s));
        } else {
            out.addAll(RunChecks.intensity(subject, m.histogram(), m.cut(), s));
            out.add(withNote(RunChecks.clipped(subject, m.saturatedPixels(), m.fiberPixels(), s), AT_TYPE_MAX));
            out.add(whitePoint(subject, m, tracer, s, whiteShare));
            out.add(RunChecks.emptyArea(subject, m.emptyPixels(), m.zonePixels(), s));
            out.add(RunChecks.noFiber(subject, m.fiberPixels(), m.zonePixels(), s));
        }
        int n = fibers == null ? 0 : fibers.size();
        double alignment = alignment(fibers);
        out.add(withNote(RunChecks.fewFibers(subject, new double[] {alignment}, new double[] {n}, s),
                String.format(Locale.ROOT, "alignment %.2f with %d fibers; random directions reach %.2f",
                        alignment, n, RunChecks.randomAlignment(n))));
        return out;
    }

    /** G4 for the White point: only Flow traces change with it, so the other tracers are not checked. */
    private static Finding whitePoint(String subject, RegionMeasure m, String tracer, Settings s,
            double whiteShare) {
        if (!"flow".equals(tracer)) {
            return notChecked(Guard.CLIPPED, subject, "White point: only the Flow tracer depends on it", s);
        }
        Settings w = new Settings(s.enabled(), s.on(), s.sensitivityLimit(), s.debrisRatio(),
                whiteShare, s.emptyShare(), s.randomAlignedShare(), s.pixelSizeTolerance());
        return withNote(RunChecks.clipped(subject, m.whitePixels(), m.fiberPixels(), w), AT_WHITE_POINT);
    }

    private static Finding withNote(Finding f, String note) {
        return f.status() == Status.FIRED || f.status() == Status.PASSED
                ? new Finding(f.guard(), f.subject(), f.status(), f.value(), f.limit(), f.unit(), note) : f;
    }

    /**
     * @param g       a check
     * @param subject what it would have been computed on
     * @param why     why it was not
     * @param s       settings
     * @return the finding: "not checked", or "off" when the check is switched off
     */
    static Finding notChecked(Guard g, String subject, String why, Settings s) {
        return s.isOn(g)
                ? new Finding(g, subject, Status.NOT_CHECKED, Double.NaN, Double.NaN, "", why)
                : new Finding(g, subject, Status.OFF, Double.NaN, Double.NaN, "", "check off");
    }

    /** @return how strongly the fiber angles share one direction, 0 to 1; each fiber counts once */
    static double alignment(List<FiberSocketClient.Fiber> fibers) {
        if (fibers == null || fibers.isEmpty()) {
            return Double.NaN;
        }
        double c = 0;
        double d = 0;
        for (FiberSocketClient.Fiber f : fibers) {
            c += Math.cos(Math.toRadians(2 * f.angle));
            d += Math.sin(Math.toRadians(2 * f.angle));
        }
        return Math.hypot(c, d) / fibers.size();
    }

    /**
     * @param data    an image
     * @param server  its server
     * @param channel analyzed channel
     * @return what kind of image it is
     */
    static ImageKind kindOf(ImageData<BufferedImage> data, ImageServer<BufferedImage> server, int channel) {
        int c = Math.max(0, Math.min(channel, server.nChannels() - 1));
        var type = data == null ? null : data.getImageType();
        return new ImageKind(server.getChannel(c).getName(), server.getPixelType().name(),
                type == null ? "UNSET" : type.name());
    }

    /**
     * Remembers the image a threshold was set on. Called at the start of a run from the dialog: a
     * threshold that differs from the remembered one was set on the image now open.
     *
     * @param threshold the threshold about to be used
     * @param kind      the open image
     * @param name      its name
     */
    static void rememberThreshold(double threshold, ImageKind kind, String name) {
        JsonObject o = remembered();
        if (o != null && o.has("threshold") && o.get("threshold").getAsDouble() == threshold) {
            return;
        }
        JsonObject n = new JsonObject();
        n.addProperty("threshold", threshold);
        n.addProperty("channel", kind.channel());
        n.addProperty("pixel_type", kind.bitDepth());
        n.addProperty("image_type", kind.imageType());
        n.addProperty("name", name);
        RunCheckPreferences.thresholdImageProperty().set(n.toString());
    }

    private static JsonObject remembered() {
        try {
            String s = RunCheckPreferences.thresholdImageProperty().get();
            return s == null || s.isBlank() ? null : JsonParser.parseString(s).getAsJsonObject();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /**
     * G3 for the images of a run.
     *
     * @param threshold the threshold used
     * @param images    kind of each image
     * @param s         settings
     * @return one finding per image; "not checked" when this threshold's image is not known
     */
    static List<Finding> kinds(double threshold, Map<String, ImageKind> images, Settings s) {
        JsonObject o = remembered();
        ImageKind ref = null;
        String name = "";
        if (o != null && o.has("threshold") && o.get("threshold").getAsDouble() == threshold && o.has("channel")
                && o.has("pixel_type") && o.has("image_type")) {
            ref = new ImageKind(o.get("channel").getAsString(), o.get("pixel_type").getAsString(),
                    o.get("image_type").getAsString());
            name = o.has("name") ? o.get("name").getAsString() : "an unrecorded image";
        }
        return RunChecks.wrongImage(ref, name, images, s);
    }

    /**
     * @param findings every finding of a run
     * @param s        settings
     * @param whiteShare G4 limit for the White point
     * @return the {@code checks} block of the run record, as one line of JSON
     */
    static String record(List<Finding> findings, Settings s, double whiteShare) {
        Map<String, Object> rec = new LinkedHashMap<>();
        rec.put("enabled", s.enabled());
        Map<String, Object> limits = new LinkedHashMap<>();
        limits.put("G1_area_change", s.sensitivityLimit());
        limits.put("G2_p999_over_median", s.debrisRatio());
        limits.put("G4_clipped_share", s.clippedShare());
        limits.put("G4_white_point_share", whiteShare);
        limits.put("G5_empty_share", s.emptyShare());
        limits.put("G6_random_window_share", s.randomAlignedShare());
        rec.put("limits", limits);
        List<Map<String, Object>> list = new ArrayList<>();
        for (Finding f : findings) {
            list.add(f.toRecord());
        }
        rec.put("checks", list);
        return new GsonBuilder().serializeNulls().create().toJson(rec);
    }

    /**
     * Ends a run: writes the record and logs the one message.
     *
     * @param findings every finding of the run
     * @param s        settings
     * @param logDir   the project's log folder, or null when the run is not logged
     * @param stamp    the run's stamp
     * @param runId    the run's ID
     * @return the message, or null when nothing fired
     */
    static String finish(List<Finding> findings, Settings s, Path logDir, String stamp, double runId) {
        RunLog.appendRunChecks(logDir, stamp, runId, record(findings, s, RunCheckPreferences.whitePointShare()));
        String text = message(findings);
        if (text != null) {
            logger.warn("Run checks:\n{}", text);
        } else {
            logger.info(s.enabled() ? "Run checks: nothing to report" : "Run checks: switched off");
        }
        return text;
    }

    /** @return the one message for these findings, or null when nothing fired */
    static String message(List<Finding> findings) {
        boolean white = findings.stream().anyMatch(f -> f.fired() && AT_WHITE_POINT.equals(f.note()));
        boolean saturated = findings.stream().anyMatch(f -> f.fired() && AT_TYPE_MAX.equals(f.note()));
        List<Finding> shown = new ArrayList<>();
        for (Finding f : findings) {
            if (f.fired() && f.guard() == Guard.CLIPPED) {
                // The two kinds of clipping have different limits, and the shared text prints one
                // limit per check, so each finding carries its own.
                f = new Finding(f.guard(), f.subject(), f.status(), f.value(), Double.NaN, f.unit(),
                        String.format(Locale.ROOT, "%s, limit %.1f %%", f.note(), 100 * f.limit()));
            } else if (f.fired() && f.guard() == Guard.FEW_FIBERS) {
                // One alignment per region here, so a share of pieces ("100 %") would mean nothing.
                f = new Finding(f.guard(), f.subject(), f.status(), Double.NaN, Double.NaN, f.unit(), f.note());
            }
            shown.add(f);
        }
        Map<Guard, String> say = new EnumMap<>(ADVICE);
        if (white || saturated) {
            say.put(Guard.CLIPPED, (white ? WHITE_POINT_ADVICE : "") + (white && saturated ? " " : "")
                    + (saturated ? SATURATED_ADVICE : ""));
        }
        return RunChecks.message(shown, say);
    }

    /** @return the checks that fired, in one short line for a preview, or "" */
    static String brief(List<Finding> findings) {
        String names = String.join(", ", findings.stream().filter(Finding::fired)
                .map(f -> f.guard().title() + " (" + f.guard().code() + ")").distinct().toList());
        return names.isEmpty() ? "" : " Checks: " + names + ".";
    }
}
