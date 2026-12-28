package qupath.ext.fibertracing;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.TreeSet;
import java.util.function.ToIntFunction;

/**
 * Where the tiles of a run meet, in region coordinates (analysis pixels). Each tile returns only the
 * part of a fiber inside its own area, so the joining step needs these lines to find the cut ends.
 */
record TileBorders(List<Integer> x, List<Integer> y) {

    static final TileBorders NONE = new TileBorders(List.of(), List.of());

    /**
     * @param tiles all tiles of the run
     * @param x0    first column a tile owns
     * @param y0    first row a tile owns
     */
    static <T> TileBorders of(List<T> tiles, ToIntFunction<T> x0, ToIntFunction<T> y0) {
        return new TileBorders(inner(tiles, x0), inner(tiles, y0));
    }

    private static <T> List<Integer> inner(List<T> tiles, ToIntFunction<T> first) {
        TreeSet<Integer> at = new TreeSet<>();
        tiles.forEach(t -> at.add(first.applyAsInt(t)));
        at.remove(0);
        return List.copyOf(at);
    }

    /** Adds the borders to a joining request; nothing when there are none. */
    void addTo(JsonObject meta) {
        if (x.isEmpty() && y.isEmpty()) {
            return;
        }
        meta.add("seams_x", array(x));
        meta.add("seams_y", array(y));
    }

    private static JsonArray array(List<Integer> values) {
        JsonArray a = new JsonArray();
        values.forEach(a::add);
        return a;
    }
}
