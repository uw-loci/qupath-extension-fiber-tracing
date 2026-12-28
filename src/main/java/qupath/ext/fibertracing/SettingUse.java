package qupath.ext.fibertracing;

/**
 * Which settings have an effect with a tracer. A setting that has none is not shown, and must not change
 * a preview or a run either.
 *
 * @param tracer       "fire", "flow" or "centerline", see {@link FiberParams#tracerKey}
 * @param ridgeChecked whether Ridge enhancement is ticked
 * @param raw          whether Raw mode is on: it skips ridge enhancement and all cleanup
 */
record SettingUse(String tracer, boolean ridgeChecked, boolean raw) {

    /** Seeding, linking, FIRE's own limits, its presets and its parameter tuning. */
    boolean fire() {
        return "fire".equals(tracer);
    }

    /** Spacing of parallel fibers. */
    boolean flow() {
        return "flow".equals(tracer);
    }

    /** FIRE traces one tile at a time. */
    boolean parallelTiles() {
        return !fire();
    }

    boolean ridge() {
        return ridgeChecked && !raw;
    }

    boolean whitePoint() {
        return flow() || ridge();
    }

    /** FIRE's limits on dense tiles, and its jump-cut length test. */
    boolean fireGuards() {
        return fire() && !raw;
    }

    /** Flow takes steps too short for the jump-cut to act on. */
    boolean jumpCutGap() {
        return !flow() && !raw;
    }

    /** Filters that clean up the traces of every tracer. */
    boolean cleanup() {
        return !raw;
    }

    /**
     * @param setting the Smoothing setting
     * @return the smoothing the tracer applies: only FIRE smooths the image
     */
    double smoothing(double setting) {
        return fire() ? setting : 0;
    }
}
