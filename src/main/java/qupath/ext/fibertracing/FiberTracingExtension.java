package qupath.ext.fibertracing;

import javafx.application.Platform;
import javafx.scene.control.MenuItem;
import qupath.fx.dialogs.Dialogs;
import qupath.lib.gui.QuPathGUI;
import qupath.lib.gui.extensions.QuPathExtension;
import qupath.lib.gui.prefs.PathPrefs;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Entry point for the Fiber Tracing extension.
 *
 * <p>Adds an <b>Extensions &gt; Fiber Tracing</b> menu that opens an interactive
 * dialog: pick the collagen channel, tune the FIRE thresholding/segmentation
 * settings, preview the detected fibers over the region, then commit them as
 * line/polyline annotations or detections (optionally TACS-classified against a
 * selected boundary). Talks to the Python FIRE server over a socket, mirroring
 * the qpsc &lt;-&gt; microscope_command_server pattern.</p>
 */
public final class FiberTracingExtension implements QuPathExtension {

    private static final Logger logger = LoggerFactory.getLogger(FiberTracingExtension.class);
    private static final String EXTENSION_NAME = "Fiber Tracing";

    private boolean installed = false;

    @Override
    public String getName() {
        return EXTENSION_NAME;
    }

    @Override
    public String getDescription() {
        return "Traces collagen fibers in a region with a choice of tracers (FIRE from LOCI's "
                + "tme-quant, Flow or Centerline), run by a local Python server, with an interactive "
                + "preview, and adds the fibers as QuPath objects.";
    }

    @Override
    public void installExtension(QuPathGUI qupath) {
        if (installed) {
            return;
        }
        installed = true;
        copyOldPreferences();
        moveOldDefaults();
        addMenuItems(qupath);
        registerPreferences(qupath);
        try {
            RunCheckPreferences.register(qupath);
        } catch (Exception ex) {
            logger.warn("Could not add the run checks to the Preferences pane", ex);
        }
        // Cyclic colormaps for angle measurement maps, where 0 and 180 degrees are the SAME
        // orientation and must get the same colour.
        CyclicColorMaps.install();
    }

    private void addMenuItems(QuPathGUI qupath) {
        var menu = qupath.getMenu("Extensions>" + EXTENSION_NAME, true);

        MenuItem analyzeItem = new MenuItem("Trace Fibers...");
        analyzeItem.disableProperty().bind(qupath.imageDataProperty().isNull());
        analyzeItem.setOnAction(e -> FiberAnalysisDialog.show(qupath, false));

        MenuItem tacsItem = new MenuItem("Trace Fibers + TACS (boundary = selection)...");
        tacsItem.disableProperty().bind(qupath.imageDataProperty().isNull());
        tacsItem.setOnAction(e -> FiberAnalysisDialog.show(qupath, true));

        MenuItem pingItem = new MenuItem("Ping fiber server");
        pingItem.setOnAction(e -> pingServer());

        MenuItem selfTestItem = new MenuItem("Self-test fiber engine...");
        selfTestItem.setOnAction(e -> EngineSelfTest.run(qupath));

        MenuItem launcherItem = new MenuItem("Configure fiber server launcher...");
        launcherItem.setOnAction(e -> ServerLauncher.configureLauncher(qupath));

        menu.getItems().addAll(analyzeItem, tacsItem, pingItem, selfTestItem, launcherItem);
    }

    /**
     * Copies settings saved under the extension's former name ("tmequant." keys) to the
     * "fibertracing." keys, once, before any preference is created. Keys already set under the
     * new name are left alone; the old keys are not deleted.
     */
    private static void copyOldPreferences() {
        try {
            var prefs = PathPrefs.getUserPreferences();
            if (prefs.get("fibertracing.copiedOldSettings", null) != null) {
                return;
            }
            int n = 0;
            for (String key : prefs.keys()) {
                if (key.startsWith("tmequant.")) {
                    String newKey = "fibertracing." + key.substring("tmequant.".length());
                    String value = prefs.get(key, null);
                    if (value != null && prefs.get(newKey, null) == null) {
                        prefs.put(newKey, value);
                        n++;
                    }
                }
            }
            prefs.put("fibertracing.copiedOldSettings", "true");
            prefs.flush();
            if (n > 0) {
                logger.info("Copied {} settings saved under the extension's former name (TME Quant)", n);
            }
        } catch (Exception ex) {
            logger.warn("Could not copy settings saved under the extension's former name", ex);
        }
    }

    /**
     * Once: settings still at the former defaults (link distance 30 and cross-link box 6, in microns
     * or pixels; min fiber length 15 microns) are removed so the new defaults apply. Other values
     * are kept.
     */
    private static void moveOldDefaults() {
        try {
            var prefs = PathPrefs.getUserPreferences();
            if (prefs.get("fibertracing.defaults032", null) != null) {
                return;
            }
            String[][] old = {{"fibertracing.linkDistanceUm", "30.0"}, {"fibertracing.linkDistanceFullResPx", "30.0"},
                    {"fibertracing.xlinkBoxUm", "6.0"}, {"fibertracing.xlinkBoxFullResPx", "6.0"},
                    {"fibertracing.minLength", "15.0"}, {"fibertracing.minLengthUm", "15.0"}};
            int n = 0;
            for (String[] kv : old) {
                String v = prefs.get(kv[0], null);
                if (v != null && Math.abs(Double.parseDouble(v) - Double.parseDouble(kv[1])) < 1e-9) {
                    prefs.remove(kv[0]);
                    n++;
                }
            }
            prefs.put("fibertracing.defaults032", "true");
            prefs.flush();
            if (n > 0) {
                logger.info("Moved {} setting(s) from the former defaults to the new ones", n);
            }
        } catch (Exception ex) {
            logger.warn("Could not update the former defaults", ex);
        }
    }

    /** Surface the server launcher + auto-launch settings in QuPath's Preferences pane. */
    private void registerPreferences(QuPathGUI qupath) {
        try {
            var pane = qupath.getPreferencePane();
            pane.addPropertyPreference(
                    FiberSocketPreferences.serverLauncherProperty(), String.class,
                    "Fiber server launcher", EXTENSION_NAME,
                    "Path to the launcher (e.g. fiber_tracing_server.bat) QuPath runs to start the "
                            + "Python FIRE server when it isn't already running.");
            pane.addPropertyPreference(
                    FiberSocketPreferences.autoLaunchProperty(), Boolean.class,
                    "Auto-launch fiber server", EXTENSION_NAME,
                    "When the Fiber Tracing dialog opens and the server isn't reachable, automatically "
                            + "run the configured launcher above and wait for it to start.");
            pane.addPropertyPreference(
                    FiberSocketPreferences.adaptiveDenseTilesProperty(), Boolean.class,
                    "Allow adaptive thresholding in dense tiles", EXTENSION_NAME,
                    "Off (default): a tile that FIRE cannot trace at your threshold (too dense, one huge "
                            + "connected network, or FIRE crashed on it) fails, has no fibers, and is "
                            + "reported at the end of the run. On: the server raises the threshold for that "
                            + "tile until it traces, so it gets fibers, but traced at a different threshold "
                            + "from the rest of the image.");
            pane.addPropertyPreference(
                    FiberSocketPreferences.maxTileDimProperty(), Double.class,
                    "Max tile size (px)", EXTENSION_NAME,
                    "Largest tile (analyzed px per side) a region is split into for FIRE. Bigger = "
                            + "fewer tiles (faster, fewer round-trips) but heavier per tile; a huge "
                            + "region makes MORE tiles rather than giant ones. The Analyze dialog shows "
                            + "the resulting physical tile size next to Downsample. Default 2048.");
        } catch (Exception ex) {
            // Non-fatal: the prefs are still persisted and settable via the menu item.
            logger.warn("Could not register Fiber Tracing preferences in the Preferences pane", ex);
        }
    }

    private void pingServer() {
        String host = FiberSocketPreferences.getHost();
        int port = FiberSocketPreferences.getPort();
        new Thread(() -> {
            try {
                var resp = new FiberSocketClient(host, port).ping();
                String backend = resp == null ? "?" : resp.backend;
                StringBuilder msg = new StringBuilder(
                        String.format("Connected to %s:%d%nbackend = %s", host, port, backend));
                if (resp != null && Boolean.FALSE.equals(resp.fire)) {
                    msg.append("\nFIRE: not installed (the Flow and Centerline tracers work)");
                    if (resp.fireReason != null) {
                        msg.append("\nWhy: ").append(resp.fireReason);
                    }
                }
                if (resp != null && "synthetic".equals(resp.backend) && resp.reason != null) {
                    msg.append("\n\nWARNING: running the SYNTHETIC fallback (FIRE params have no "
                            + "effect). Reason:\n").append(resp.reason);
                }
                boolean warn = resp != null && "synthetic".equals(resp.backend);
                Platform.runLater(() -> {
                    if (warn) {
                        Dialogs.showWarningNotification(EXTENSION_NAME, msg.toString());
                    } else {
                        Dialogs.showInfoNotification(EXTENSION_NAME, msg.toString());
                    }
                });
            } catch (Exception ex) {
                logger.warn("Ping failed", ex);
                Platform.runLater(() -> Dialogs.showErrorMessage(
                        EXTENSION_NAME + " - Error",
                        String.format("Could not reach fiber server at %s:%d%n%s",
                                host, port, ex.getMessage())));
            }
        }, "fibertracing-ping").start();
    }
}
