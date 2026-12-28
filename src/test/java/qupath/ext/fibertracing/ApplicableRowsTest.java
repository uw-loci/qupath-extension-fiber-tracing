package qupath.ext.fibertracing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Region;
import org.junit.jupiter.api.Test;

class ApplicableRowsTest {

    @Test
    void aRowThatDoesNotApplyIsHiddenWithItsLabelAndLeavesNoGap() {
        GridPane g = new GridPane();
        Region[][] r = new Region[4][2];
        for (int i = 0; i < 4; i++) {
            r[i][0] = new Region();
            r[i][1] = new Region();
            g.addRow(i, r[i]);
        }
        AtomicBoolean on = new AtomicBoolean(false);
        ApplicableRows rows = new ApplicableRows(g);
        rows.showWhen(on::get, r[1][1], r[2][1]);
        rows.update();
        assertFalse(r[1][0].isManaged() || r[1][1].isVisible() || r[2][0].isVisible());
        assertTrue(r[3][1].isManaged());
        assertEquals(1, GridPane.getRowIndex(r[3][1]));

        on.set(true);
        rows.update();
        for (int i = 0; i < 4; i++) {
            assertTrue(r[i][0].isVisible() && r[i][1].isManaged());
            assertEquals(i, GridPane.getRowIndex(r[i][1]));
        }
    }

    @Test
    void eachTracerUsesItsOwnSettings() {
        SettingUse fire = new SettingUse("fire", false, false);
        SettingUse flow = new SettingUse("flow", false, false);
        SettingUse line = new SettingUse("centerline", false, false);
        assertTrue(fire.fire() && fire.fireGuards() && fire.jumpCutGap() && !fire.parallelTiles() && !fire.whitePoint());
        assertTrue(flow.flow() && flow.whitePoint() && flow.parallelTiles() && !flow.jumpCutGap() && !flow.fireGuards());
        assertTrue(line.jumpCutGap() && line.parallelTiles() && !line.whitePoint() && !line.flow() && !line.fire());
        assertEquals(2, fire.smoothing(2));
        assertEquals(0, flow.smoothing(2));
        assertEquals(0, line.smoothing(2));
    }

    @Test
    void rawModeTurnsOffTheRidgeFilterAndTheCleanup() {
        assertTrue(new SettingUse("fire", true, false).whitePoint());
        SettingUse raw = new SettingUse("fire", true, true);
        assertFalse(raw.whitePoint() || raw.ridge() || raw.fireGuards() || raw.cleanup());
        assertTrue(new SettingUse("flow", false, true).whitePoint());
    }
}
