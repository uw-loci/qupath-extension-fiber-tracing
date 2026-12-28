package qupath.ext.fibertracing;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.BooleanSupplier;
import javafx.scene.Node;
import javafx.scene.layout.GridPane;

/**
 * Shows the rows of a settings form only while they apply, and closes the gaps the others leave.
 * Create it when all rows have been added. A row without a rule always shows.
 */
final class ApplicableRows {

    private final TreeMap<Integer, List<Node>> rows = new TreeMap<>();
    private final Map<Integer, BooleanSupplier> rules = new HashMap<>();

    /** @param grid the finished form */
    ApplicableRows(GridPane grid) {
        for (Node n : grid.getChildren()) {
            rows.computeIfAbsent(rowOf(n), r -> new ArrayList<>()).add(n);
        }
    }

    /**
     * Shows the whole row of each control only while {@code rule} is true.
     *
     * @param rule     whether the setting has an effect now
     * @param controls one node of each row
     */
    void showWhen(BooleanSupplier rule, Node... controls) {
        for (Node c : controls) {
            rules.put(rowOf(c), rule);
        }
    }

    /** Applies the rules. Call when anything a rule depends on has changed. */
    void update() {
        int next = 0;
        for (var row : rows.entrySet()) {
            BooleanSupplier rule = rules.get(row.getKey());
            boolean show = rule == null || rule.getAsBoolean();
            for (Node n : row.getValue()) {
                n.setVisible(show);
                n.setManaged(show);
                if (show) {
                    GridPane.setRowIndex(n, next);
                }
            }
            if (show) {
                next++;
            }
        }
    }

    private static int rowOf(Node n) {
        Integer r = GridPane.getRowIndex(n);
        return r == null ? 0 : r;
    }
}
