package qupath.ext.fibertracing;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.DoubleProperty;
import javafx.beans.property.StringProperty;
import qupath.ext.fibertracing.checks.RunChecks.Guard;
import qupath.ext.fibertracing.checks.RunChecks.Settings;
import qupath.fx.prefs.controlsfx.PropertyItemBuilder;
import qupath.lib.gui.QuPathGUI;
import qupath.lib.gui.prefs.PathPrefs;

/** Switches and limits of the run checks: one master switch, one per check, all on by default. */
final class RunCheckPreferences {

    private static final String PREFIX = "fibertracing.checks.";
    private static final String CATEGORY = "Fiber Tracing: Run checks";

    /** Per check: code, name, description. Same wording as Fiber Analysis where the check is the same. */
    private static final String[][] CHECKS = {
        {"G1", "Threshold-sensitive (G1)", "Warn when moving the threshold from -10 % to +10 % changes the fiber"
                + " area by more than the limit below, as a share of the area."},
        {"G2", "Debris (G2)", "Warn when the brightest 0.1 % of fiber pixels are more than the limit below times"
                + " the median fiber pixel."},
        {"G3", "Wrong kind of image (G3)", "Warn when an image's channel name, pixel type or image type differs"
                + " from the image the threshold was set on."},
        {"G4", "Clipped collagen (G4)", "Warn when more than the limits below of the fiber pixels are at the"
                + " image's largest value (saturated; every tracer), or at or above the White point (Flow tracer"
                + " only: FIRE and Centerline traces do not depend on it)."},
        {"G5", "Empty area (G5)", "Warn when more than the limit below of an analyzed region lies in 16 x 16"
                + " pixel blocks that are 0 in every channel (never imaged)."},
        {"G6", "Too few fibers for alignment (G6)", "Warn when a region's fibers share a direction no more than"
                + " random directions do 1 time in 20 at that fiber count (sqrt(ln 20 / n)). Pieces of one bundle count as"
                + " separate fibers, so it warns too rarely."},
        {"G7", "No fiber (G7)", "Warn when a region has no fiber at the threshold."},
        {"G8", "Mixed batch (G8)", "Warn when the images of a batch are analyzed at different pixel sizes."
                + " Comparing with earlier runs is not covered."},
    };

    private static final BooleanProperty ENABLED = PathPrefs.createPersistentPreference(PREFIX + "enabled", true);
    private static final Map<String, BooleanProperty> ON = new LinkedHashMap<>();

    static {
        for (String[] c : CHECKS) {
            ON.put(c[0], PathPrefs.createPersistentPreference(PREFIX + c[0] + ".on", true));
        }
    }

    private static final DoubleProperty G1 = PathPrefs.createPersistentPreference(PREFIX + "G1.limitPercent", 50.0);
    private static final DoubleProperty G2 = PathPrefs.createPersistentPreference(PREFIX + "G2.limitRatio", 15.0);
    private static final DoubleProperty G4 = PathPrefs.createPersistentPreference(PREFIX + "G4.limitPercent", 1.0);
    private static final DoubleProperty G4_WHITE =
            PathPrefs.createPersistentPreference(PREFIX + "G4.whitePointLimitPercent", 5.0);
    private static final DoubleProperty G5 = PathPrefs.createPersistentPreference(PREFIX + "G5.limitPercent", 5.0);
    /** The image the current threshold was set on, as JSON; "" when none. Bookkeeping, not a setting. */
    private static final StringProperty THRESHOLD_IMAGE =
            PathPrefs.createPersistentPreference(PREFIX + "thresholdImage", "");

    private RunCheckPreferences() {}

    /** @return the checks as the preferences set them */
    static Settings settings() {
        Set<Guard> on = EnumSet.noneOf(Guard.class);
        for (Guard g : Guard.values()) {
            BooleanProperty p = ON.get(g.code());
            // The background level has no switch of its own: it is recorded whenever the checks run.
            if (p == null || p.get()) {
                on.add(g);
            }
        }
        Settings d = Settings.defaults();
        return new Settings(ENABLED.get(), on, G1.get() / 100.0, G2.get(), G4.get() / 100.0, G5.get() / 100.0,
                d.randomAlignedShare(), d.pixelSizeTolerance());
    }

    /** @return G4: share of fiber pixels at or above the White point that a Flow run may have */
    static double whitePointShare() {
        return G4_WHITE.get() / 100.0;
    }

    static BooleanProperty enabledProperty() {
        return ENABLED;
    }

    /** @param code a check's code, such as G4 */
    static BooleanProperty onProperty(String code) {
        return ON.get(code);
    }

    static StringProperty thresholdImageProperty() {
        return THRESHOLD_IMAGE;
    }

    /** Adds the switches and limits to QuPath's Preferences pane. */
    static void register(QuPathGUI qupath) {
        var items = qupath.getPreferencePane().getPropertySheet().getItems();
        items.add(new PropertyItemBuilder<>(ENABLED, Boolean.class).name("Run checks").category(CATEGORY)
                .description("Check every run for problems that make its numbers unsafe to compare, warn once per"
                        + " run and record the outcome in the project's run log. The checks never change a result"
                        + " or stop a run. Off switches every check below off.").build());
        for (String[] c : CHECKS) {
            items.add(new PropertyItemBuilder<>(ON.get(c[0]), Boolean.class).name(c[1]).category(CATEGORY)
                    .description(c[2]).build());
        }
        limit(items, G1, "G1 limit: area change (%)", "Default 50 %.");
        limit(items, G2, "G2 limit: brightest 0.1 % over median", "Default 15.");
        limit(items, G4, "G4 limit: saturated fiber pixels (%)", "Every tracer. Default 1 %.");
        limit(items, G4_WHITE, "G4 limit: above the White point, Flow (%)", "Flow tracer only. Default 5 %, a judgment"
                + " between two measurements on SHG: with 5 % of the fiber pixels clipped Flow's traces changed little"
                + " more than by chance, with 20-24 % about a quarter of them changed.");
        limit(items, G5, "G5 limit: never-imaged area (%)", "Default 5 %.");
    }

    private static void limit(javafx.collections.ObservableList<org.controlsfx.control.PropertySheet.Item> items,
            DoubleProperty p, String name, String description) {
        items.add(new PropertyItemBuilder<>(p, Double.class).name(name).category(CATEGORY)
                .description(description).build());
    }
}
