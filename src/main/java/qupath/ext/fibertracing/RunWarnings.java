package qupath.ext.fibertracing;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;
import javafx.stage.Stage;

/** The one non-blocking window at the end of a run: tiles that failed, and run checks that fired. */
final class RunWarnings {

    private static final double WIDTH = 620;
    private static final double MAX_TEXT_HEIGHT = 420;

    private RunWarnings() {}

    /**
     * Shows the window, or nothing when there is nothing to say. Call on the FX thread.
     *
     * @param owner       window it belongs to, or null
     * @param title       window title
     * @param failedTiles which tiles failed, e.g. "3 of 40 tile(s)", or null
     * @param checks      the run checks' message, or null
     */
    static void show(Stage owner, String title, String failedTiles, String checks) {
        if (failedTiles == null && checks == null) {
            return;
        }
        StringBuilder text = new StringBuilder();
        if (failedTiles != null) {
            text.append(failedTiles).append(" could not be traced at this threshold (too dense or too connected "
                    + "for FIRE, or FIRE crashed on them). Their area has no fibers.\n\nRaise the Background "
                    + "threshold, or turn on 'Allow adaptive thresholding in dense tiles' in Preferences > Fiber "
                    + "Tracing to let those tiles trace at a higher threshold instead (their results then differ "
                    + "from the other tiles).");
        }
        if (checks != null) {
            if (failedTiles != null) {
                text.append("\n\n");
            }
            text.append(checks).append("\n\nThe fibers were not changed. Switch checks on or off in Preferences > "
                    + "Fiber Tracing: Run checks.");
        }
        Label header = new Label("\u26A0  " + (failedTiles != null ? "Some tiles failed and have no fibers"
                : "Check these results before trusting them"));
        header.setStyle("-fx-font-size: 1.2em; -fx-font-weight: bold;");
        header.setWrapText(true);
        Label body = new Label(text.toString());
        body.setWrapText(true);
        body.setMaxWidth(Double.MAX_VALUE);
        body.setMinHeight(Region.USE_PREF_SIZE);
        ScrollPane scroll = new ScrollPane(body);
        scroll.setFitToWidth(true);
        scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER);
        scroll.setStyle("-fx-background-color: transparent;");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        Button ok = new Button("OK");
        ok.setDefaultButton(true);
        ok.setCancelButton(true);
        ok.setMinWidth(80);
        HBox buttons = new HBox(ok);
        buttons.setAlignment(Pos.CENTER_RIGHT);
        VBox root = new VBox(12, header, scroll, buttons);
        root.setPadding(new Insets(16));

        Stage stage = new Stage();
        ok.setOnAction(e -> stage.close());
        if (owner != null) {
            stage.initOwner(owner);
        }
        stage.initModality(Modality.NONE);
        stage.setTitle(title);
        Scene scene = new Scene(root);
        if (owner != null && owner.getScene() != null) {
            scene.getStylesheets().addAll(owner.getScene().getStylesheets());
        }
        root.applyCss();
        // As tall as the text needs (padding and scroll bar taken off the width), up to a limit.
        double textHeight = Math.min(MAX_TEXT_HEIGHT, body.prefHeight(WIDTH - 60) + 12);
        scroll.setPrefHeight(textHeight);
        scroll.setMinHeight(Math.min(textHeight, 100));
        root.setPrefWidth(WIDTH);
        stage.setScene(scene);
        stage.sizeToScene();
        stage.show();
    }
}
