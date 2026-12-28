package qupath.ext.fibertracing;

import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * An FX-free snapshot of the frozen Fiber Tracing tuning parameters, plus the exact parameter math the
 * interactive dialog uses to turn them into the FIRE request meta. This is the single description of
 * the knobs a headless run ({@link FiberTracing} / {@link FiberEngine}) needs, so a scripted run
 * reproduces what the dialog would send.
 *
 * <p>The conversion/threshold formulas here are copied verbatim from
 * {@code FiberAnalysisDialog} ({@code toAnalysedPx}, the {@code *AnalysedPx} clamps,
 * {@code extToCos}/{@code linkaToCos}, {@link #fixedWhitePoint}, and
 * {@code buildMeta}/{@code buildPostMeta}). If the dialog's formulas ever change, update them here
 * too (a future refactor should have the dialog delegate to this class to remove the duplication).</p>
 *
 * <p>Treated as immutable: construct via {@link #fromPreferences(boolean)} and derive with
 * {@link #withOverrides(Map)}; fields are not mutated after creation.</p>
 *
 * <p>Field names carry their unit: {@code Native} = the image's own intensity units;
 * {@code UserUnit} = microns on a calibrated image, full-resolution pixels on an uncalibrated one
 * (the unit the dialog shows); {@code AnalysedPx} = pixels of the image FIRE receives, i.e. at the
 * analysis downsample; {@code Vertices} = a count of trace vertices; {@code Deg} = degrees. A name
 * with no unit is a plain number (a ratio, a fraction, a FIRE weight).</p>
 */
public final class FiberParams {

    private static final Gson GSON =
            new GsonBuilder().serializeSpecialFloatingPointValues().create();


    // Frozen tuning knobs, each in the unit its name gives (see the class comment).
    public int channel;
    public double downsample;
    public double thresholdNative;
    /** Saved white point (native units); 0 = 5 x threshold. */
    public double whitePointNative;
    /** Let the server raise the threshold on dense or crashed tiles (else they fail). */
    public boolean adaptiveDenseTiles;
    /** Tracer sent to the server: "fire", "flow" or "centerline". */
    public String tracer = "fire";
    /** Flow tracer: minimum spacing between parallel fibers, in the image's unit. */
    public double flowParallelUserUnit = 3.0;
    public int fiberMode;         // 1 = Segments, else 2 = Merged
    public double smoothingSigmaAnalysedPx;      // sigma_im
    public double distSmoothingSigmaAnalysedPx;  // sigma_d
    public double seedSpacingUserUnit;
    public double seedSensitivity;
    public double xlinkBoxUserUnit;
    public double linkDistanceUserUnit;
    public double linkAngleDeg;
    public double bendAngleDeg;
    public double angleExtendDeg;
    public double maxWidthUserUnit;
    public double dxlink;
    public double dirDecay;
    public double fiberDirVertices;    // s_fiberdir: how many vertices back the heading is taken from
    public double fireFlenAnalysedPx;  // thresh_flen
    public double maxSpaceAnalysedPx;  // s_maxspace
    public double angIntervalDeg;
    public double lambda;
    public double dangLenAnalysedPx;   // thresh_dang_L
    public double minLengthUserUnit;
    public double tacsZoneUserUnit;
    public String extraJson;      // free-form JSON object string (may be blank)
    public boolean createDetections;
    public boolean maskToObject;
    public boolean clearExisting;

    public FiberParams() {}

    /** Copy constructor (used by {@link #withOverrides}). */
    public FiberParams(FiberParams o) {
        this.channel = o.channel;
        this.downsample = o.downsample;
        this.thresholdNative = o.thresholdNative;
        this.whitePointNative = o.whitePointNative;
        this.fiberMode = o.fiberMode;
        this.tracer = o.tracer;
        this.adaptiveDenseTiles = o.adaptiveDenseTiles;
        this.flowParallelUserUnit = o.flowParallelUserUnit;
        this.smoothingSigmaAnalysedPx = o.smoothingSigmaAnalysedPx;
        this.distSmoothingSigmaAnalysedPx = o.distSmoothingSigmaAnalysedPx;
        this.seedSpacingUserUnit = o.seedSpacingUserUnit;
        this.seedSensitivity = o.seedSensitivity;
        this.xlinkBoxUserUnit = o.xlinkBoxUserUnit;
        this.linkDistanceUserUnit = o.linkDistanceUserUnit;
        this.linkAngleDeg = o.linkAngleDeg;
        this.bendAngleDeg = o.bendAngleDeg;
        this.angleExtendDeg = o.angleExtendDeg;
        this.maxWidthUserUnit = o.maxWidthUserUnit;
        this.dxlink = o.dxlink;
        this.dirDecay = o.dirDecay;
        this.fiberDirVertices = o.fiberDirVertices;
        this.fireFlenAnalysedPx = o.fireFlenAnalysedPx;
        this.maxSpaceAnalysedPx = o.maxSpaceAnalysedPx;
        this.angIntervalDeg = o.angIntervalDeg;
        this.lambda = o.lambda;
        this.dangLenAnalysedPx = o.dangLenAnalysedPx;
        this.minLengthUserUnit = o.minLengthUserUnit;
        this.tacsZoneUserUnit = o.tacsZoneUserUnit;
        this.extraJson = o.extraJson;
        this.createDetections = o.createDetections;
        this.maskToObject = o.maskToObject;
        this.clearExisting = o.clearExisting;
    }

    /**
     * Snapshot the persistent preferences the dialog writes as it is tuned, for an image with
     * ({@code calibrated}) or without a pixel size: distances are stored once per unit, and this
     * picks the set that matches. The threshold comes from {@code fibertracing.threshold}, which the
     * dialog persists on each commit, so a script default matches the last value tuned
     * interactively.
     */
    public static FiberParams fromPreferences(boolean calibrated) {
        FiberParams p = new FiberParams();
        p.channel = FiberSocketPreferences.getCollagenChannel();
        p.downsample = FiberSocketPreferences.downsampleProperty().get();
        p.thresholdNative = FiberSocketPreferences.getThreshold();
        p.whitePointNative = FiberSocketPreferences.whitePointProperty().get();
        p.fiberMode = FiberSocketPreferences.getFiberMode() == 1 ? 1 : 2;
        p.tracer = tracerKey(FiberSocketPreferences.tracerProperty().get());
        p.adaptiveDenseTiles = FiberSocketPreferences.adaptiveDenseTilesProperty().get();
        p.flowParallelUserUnit = FiberSocketPreferences.flowParallelProperty().forUnit(calibrated).get();
        p.smoothingSigmaAnalysedPx = FiberSocketPreferences.smoothingProperty().get();
        p.distSmoothingSigmaAnalysedPx = FiberSocketPreferences.distSmoothingProperty().get();
        p.seedSpacingUserUnit = FiberSocketPreferences.seedSpacingProperty().forUnit(calibrated).get();
        p.seedSensitivity = FiberSocketPreferences.seedSensitivityProperty().get();
        p.xlinkBoxUserUnit = FiberSocketPreferences.xlinkBoxProperty().forUnit(calibrated).get();
        p.linkDistanceUserUnit = FiberSocketPreferences.linkDistanceProperty().forUnit(calibrated).get();
        p.linkAngleDeg = FiberSocketPreferences.linkAngleProperty().get();
        p.bendAngleDeg = FiberSocketPreferences.bendAngleProperty().get();
        p.angleExtendDeg = FiberSocketPreferences.angleExtendProperty().get();
        p.maxWidthUserUnit = FiberSocketPreferences.maxWidthProperty().forUnit(calibrated).get();
        p.dxlink = FiberSocketPreferences.dxlinkProperty().get();
        p.dirDecay = FiberSocketPreferences.dirDecayProperty().get();
        p.fiberDirVertices = FiberSocketPreferences.fiberDirVerticesProperty().get();
        p.fireFlenAnalysedPx = FiberSocketPreferences.fireFlenAnalysedPxProperty().get();
        p.maxSpaceAnalysedPx = FiberSocketPreferences.maxSpaceAnalysedPxProperty().get();
        p.angIntervalDeg = FiberSocketPreferences.angIntervalProperty().get();
        p.lambda = FiberSocketPreferences.lambdaProperty().get();
        p.dangLenAnalysedPx = FiberSocketPreferences.dangLenAnalysedPxProperty().get();
        p.minLengthUserUnit = FiberSocketPreferences.minLengthProperty().forUnit(calibrated).get();
        p.tacsZoneUserUnit = FiberSocketPreferences.tacsZoneProperty().forUnit(calibrated).get();
        p.extraJson = FiberSocketPreferences.extraParamsProperty().get();
        p.createDetections = FiberSocketPreferences.getCreateDetections();
        p.maskToObject = FiberSocketPreferences.getMaskToObject();
        p.clearExisting = FiberSocketPreferences.getClearExisting();
        return p;
    }

    /**
     * A copy with a few common fields overridden from a script map (unknown keys are ignored):
     * {@code threshold}, {@code downsample}, {@code channel}, {@code minLength},
     * {@code createDetections}, {@code maskToObject}, {@code clearExisting}.
     */
    public FiberParams withOverrides(Map<String, Object> overrides) {
        FiberParams p = new FiberParams(this);
        if (overrides == null) {
            return p;
        }
        if (overrides.containsKey("threshold")) {
            p.thresholdNative = asDouble(overrides.get("threshold"), p.thresholdNative);
        }
        if (overrides.containsKey("tracer")) {
            p.tracer = tracerKey(String.valueOf(overrides.get("tracer")));
        }
        if (overrides.containsKey("whitePoint")) {
            p.whitePointNative = asDouble(overrides.get("whitePoint"), p.whitePointNative);
        }
        if (overrides.containsKey("downsample")) {
            p.downsample = asDouble(overrides.get("downsample"), p.downsample);
        }
        if (overrides.containsKey("channel")) {
            p.channel = (int) asDouble(overrides.get("channel"), p.channel);
        }
        if (overrides.containsKey("minLength")) {
            p.minLengthUserUnit = asDouble(overrides.get("minLength"), p.minLengthUserUnit);
        }
        if (overrides.containsKey("createDetections")) {
            p.createDetections = asBoolean(overrides.get("createDetections"), p.createDetections);
        }
        if (overrides.containsKey("maskToObject")) {
            p.maskToObject = asBoolean(overrides.get("maskToObject"), p.maskToObject);
        }
        if (overrides.containsKey("clearExisting")) {
            p.clearExisting = asBoolean(overrides.get("clearExisting"), p.clearExisting);
        }
        return p;
    }

    private static double asDouble(Object v, double dflt) {
        if (v instanceof Number n) {
            return n.doubleValue();
        }
        if (v != null) {
            try {
                return Double.parseDouble(v.toString().trim());
            } catch (NumberFormatException ignore) {
                // fall through
            }
        }
        return dflt;
    }

    private static boolean asBoolean(Object v, boolean dflt) {
        if (v instanceof Boolean b) {
            return b;
        }
        if (v != null) {
            return Boolean.parseBoolean(v.toString().trim());
        }
        return dflt;
    }

    // --- Parameter math (verbatim from FiberAnalysisDialog) ---------------------------------------

    private static int clamp(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    static double toAnalysedPx(double userUnitValue, double downsample, boolean calibrated,
            double pixelSizeMicrons) {
        double fullResPx = calibrated ? userUnitValue / pixelSizeMicrons : userUnitValue;
        return fullResPx / downsample;
    }

    /** s_fiberdir as FIRE takes it: a whole number of vertices, at least 2 (as the C++ clamps). */
    static int fiberDirVerticesForFire(double vertices) {
        return Math.max(2, (int) Math.round(vertices));
    }

    static double extToCos(double angleDeg) {
        return Math.cos(Math.toRadians(Math.max(0, Math.min(89.0, angleDeg))));
    }

    static double linkaToCos(double angleDeg) {
        return -Math.cos(Math.toRadians(Math.max(0, Math.min(89.0, angleDeg))));
    }

    /** White point used when none is set: this multiple of the background threshold. */
    public static final double DEFAULT_WHITE_POINT_X_THRESHOLD = 5.0;

    /**
     * White point (native units): the brightness the server scales to 255, the same for every image,
     * region and tile. Brighter pixels keep their value above 255. It depends only on the settings,
     * never on the image: brightness differences between images are data.
     *
     * @param thresholdNative background threshold (native units)
     * @param whitePointSetting the saved white point; 0 or below means 5 x threshold
     * @return the white point; when neither is usable (threshold &lt;= 0 and no setting), 255
     */
    public static double fixedWhitePoint(double thresholdNative, double whitePointSetting) {
        if (whitePointSetting > 0 && whitePointSetting > thresholdNative) {
            return whitePointSetting;
        }
        return thresholdNative > 0 ? DEFAULT_WHITE_POINT_X_THRESHOLD * thresholdNative : 255.0;
    }

    /**
     * The white point a run uses. The setting belongs to the Flow tracer and to ridge enhancement;
     * without them the automatic value applies, whatever is saved.
     *
     * @param tracerKey         "flow", "centerline" or "fire"
     * @param ridge             whether ridge enhancement is on
     * @param thresholdNative   background threshold (native units)
     * @param whitePointSetting the saved white point; 0 or below means automatic
     * @return the white point, see {@link #fixedWhitePoint}
     */
    static double whitePointFor(String tracerKey, boolean ridge, double thresholdNative, double whitePointSetting) {
        return fixedWhitePoint(thresholdNative, usesWhitePoint(tracerKey, ridge) ? whitePointSetting : 0);
    }

    /** Whether the White point setting has an effect with this tracer. */
    static boolean usesWhitePoint(String tracerKey, boolean ridge) {
        return ridge || "flow".equals(tracerKey);
    }

    /**
     * Adds the tile's own area and where it meets its neighbors, so the server returns only what lies in
     * that area and keeps short pieces that end at a border until the tiles are stitched. Unchanged when
     * the region is a single tile.
     *
     * @param metaJson request for any tile of the run
     * @param x0       first region x the tile owns (analysis pixels); x1, y0, y1 likewise
     * @param tileX    region x of the tile's first column
     * @param tileY    region y of the tile's first row
     * @param regionW  region width; 0 when the tiles are not stitched
     * @param regionH  region height
     * @return the request for this tile
     */
    static String withSeams(String metaJson, int x0, int x1, int y0, int y1, double tileX, double tileY,
            int regionW, int regionH) {
        JsonArray sx = new JsonArray();
        JsonArray sy = new JsonArray();
        if (regionW > 0 && regionH > 0) {
            if (x0 > 0) {
                sx.add(x0 - tileX);
            }
            if (x1 < regionW) {
                sx.add(x1 - tileX);
            }
            if (y0 > 0) {
                sy.add(y0 - tileY);
            }
            if (y1 < regionH) {
                sy.add(y1 - tileY);
            }
        }
        if (sx.isEmpty() && sy.isEmpty()) {
            return metaJson;
        }
        JsonObject meta = JsonParser.parseString(metaJson).getAsJsonObject();
        meta.add("seams_x", sx);
        meta.add("seams_y", sy);
        JsonArray core = new JsonArray();
        core.add(x0 - tileX);
        core.add(y0 - tileY);
        core.add(x1 - tileX);
        core.add(y1 - tileY);
        meta.add("core", core);
        return meta.toString();
    }

    /**
     * Tells the server how to read the pixels: unconverted, with the threshold and white point in the
     * same values.
     */
    static void addPixelScale(JsonObject meta, double thresholdNative, double whitePointNative) {
        meta.addProperty("pixels", "native");
        meta.addProperty("threshold", thresholdNative);
        meta.addProperty("white_point", whitePointNative);
    }

    /**
     * Server tracer key for a dialog label or key ("Flow (orientation field)", "flow", ...).
     *
     * @param labelOrKey tracer label as saved by the dialog, or a key
     * @return "flow", "centerline" or "fire" (the default, also for an empty setting)
     */
    static String tracerKey(String labelOrKey) {
        String t = labelOrKey == null ? "" : labelOrKey.trim().toLowerCase(java.util.Locale.ROOT);
        if (t.startsWith("flow")) {
            return "flow";
        }
        if (t.startsWith("centerline") || t.startsWith("centreline")) {
            return "centerline";
        }
        return "fire";
    }

    /** This parameter set's white point (see {@link #whitePointFor}). */
    public double whitePoint() {
        return whitePointFor(tracer, false, thresholdNative, whitePointNative);
    }

    /**
     * The FIRE detection meta JSON for a region, reproducing {@code FiberAnalysisDialog.buildMeta}
     * (has_mask is always false in the headless path — no TACS). {@code logDir}/{@code logFile} add
     * the server-transcript fields when non-null.
     */
    public String buildDetectMeta(int rx, int ry, int rw, int rh, double ds, boolean calibrated,
            double pixelSizeMicrons, String logDir, String logFile) {
        int ll1AnalysedPx = Math.max(1,
                (int) Math.round(toAnalysedPx(minLengthUserUnit, ds, calibrated, pixelSizeMicrons)));
        double tacsZoneAnalysedPx = toAnalysedPx(tacsZoneUserUnit, ds, calibrated, pixelSizeMicrons);

        JsonObject overrides = new JsonObject();
        overrides.addProperty("LL1", ll1AnalysedPx);
        overrides.addProperty("thresh_LMPdist",
                Math.max(2, (int) Math.round(toAnalysedPx(seedSpacingUserUnit, ds, calibrated, pixelSizeMicrons))));
        overrides.addProperty("sigma_im", smoothingSigmaAnalysedPx);
        overrides.addProperty("sigma_d", distSmoothingSigmaAnalysedPx);
        overrides.addProperty("thresh_LMP", seedSensitivity);
        overrides.addProperty("s_xlinkbox",
                Math.max(1, (int) Math.round(toAnalysedPx(xlinkBoxUserUnit, ds, calibrated, pixelSizeMicrons))));
        overrides.addProperty("thresh_linkd", toAnalysedPx(linkDistanceUserUnit, ds, calibrated, pixelSizeMicrons));
        overrides.addProperty("thresh_ext", extToCos(bendAngleDeg));
        overrides.addProperty("thresh_dang_aextend", extToCos(angleExtendDeg));
        overrides.addProperty("thresh_linka", linkaToCos(linkAngleDeg));
        overrides.addProperty("widMAX", toAnalysedPx(maxWidthUserUnit, ds, calibrated, pixelSizeMicrons));
        overrides.addProperty("thresh_Dxlink", dxlink);
        overrides.addProperty("lam_dirdecay", dirDecay);
        // FIRE's own units, sent as typed (see FiberSocketPreferences).
        overrides.addProperty("s_fiberdir", fiberDirVerticesForFire(fiberDirVertices));
        overrides.addProperty("thresh_flen", fireFlenAnalysedPx);
        overrides.addProperty("s_maxspace", Math.max(1.0, maxSpaceAnalysedPx));
        overrides.addProperty("ang_interval", angIntervalDeg);
        overrides.addProperty("lambda", lambda);
        overrides.addProperty("thresh_dang_L", dangLenAnalysedPx);
        // Free-form extras win over the controls above.
        JsonObject extra = parseExtra();
        for (Map.Entry<String, JsonElement> e : extra.entrySet()) {
            overrides.add(e.getKey(), e.getValue());
        }

        JsonObject region = new JsonObject();
        region.addProperty("x", rx);
        region.addProperty("y", ry);
        region.addProperty("width", rw);
        region.addProperty("height", rh);
        region.addProperty("downsample", ds);

        JsonObject meta = new JsonObject();
        meta.add("region", region);
        meta.addProperty("fiber_mode", fiberMode);
        meta.addProperty("use_ct_reconstruction", false);
        meta.addProperty("has_mask", false);
        meta.addProperty("distance_threshold", tacsZoneAnalysedPx);
        addPixelScale(meta, thresholdNative, whitePoint());
        meta.addProperty("adaptive_dense", adaptiveDenseTiles);
        if (!"fire".equals(tracer)) {
            meta.addProperty("tracer", tracer);
        }
        if ("flow".equals(tracer)) {
            meta.addProperty("flow_parallel_px", toAnalysedPx(flowParallelUserUnit, ds, calibrated, pixelSizeMicrons));
        }
        meta.add("overrides", overrides);
        if (logDir != null && logFile != null) {
            meta.addProperty("log_dir", logDir);
            meta.addProperty("log_file", logFile);
        }
        return GSON.toJson(meta);
    }

    /** The POSTPROC (stitch) meta, reproducing {@code FiberAnalysisDialog.buildPostMeta}. */
    public String buildPostMeta(List<FiberSocketClient.Fiber> fibers, double ds, boolean calibrated,
            double pixelSizeMicrons, boolean stitch, String logDir, String logFile) {
        return buildPostMeta(fibers, ds, calibrated, pixelSizeMicrons, stitch, logDir, logFile, TileBorders.NONE);
    }

    String buildPostMeta(List<FiberSocketClient.Fiber> fibers, double ds, boolean calibrated,
            double pixelSizeMicrons, boolean stitch, String logDir, String logFile, TileBorders borders) {
        JsonObject m = new JsonObject();
        borders.addTo(m);
        m.add("fibers", GSON.toJsonTree(fibers));
        m.addProperty("stitch", stitch);
        m.addProperty("has_mask", false);
        m.addProperty("distance_threshold", toAnalysedPx(tacsZoneUserUnit, ds, calibrated, pixelSizeMicrons));
        if (logDir != null && logFile != null) {
            m.addProperty("log_dir", logDir);
            m.addProperty("log_file", logFile);
        }
        return GSON.toJson(m);
    }

    private JsonObject parseExtra() {
        String text = extraJson == null ? "" : extraJson.trim();
        if (text.isEmpty()) {
            return new JsonObject();
        }
        try {
            return JsonParser.parseString(text).getAsJsonObject();
        } catch (RuntimeException ex) {
            return new JsonObject(); // ignore malformed free-form extras in the headless path
        }
    }
}
