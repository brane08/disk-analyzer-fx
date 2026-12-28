package dev.diskanalyzer.ui;

import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;

/** Modal prompts used by the cleanup panes; replaceable so tests need no real dialog. */
interface Dialogs {
    boolean confirm(String header, String text);

    void result(boolean warning, String header, String text);

    Dialogs FX = new Dialogs() {
        @Override
        public boolean confirm(String header, String text) {
            Alert alert = new Alert(Alert.AlertType.CONFIRMATION, text, ButtonType.OK, ButtonType.CANCEL);
            alert.setHeaderText(header);
            scaled(alert, "mdi2h-help-circle-outline");
            return alert.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
        }

        @Override
        public void result(boolean warning, String header, String text) {
            Alert alert = new Alert(warning ? Alert.AlertType.WARNING : Alert.AlertType.INFORMATION, text, ButtonType.OK);
            alert.setHeaderText(header);
            scaled(alert, warning ? "mdi2a-alert-outline" : "mdi2i-information-outline");
            alert.showAndWait();
        }

        /** Replaces the stock fixed-size dialog image with a font icon that scales with the UI. */
        private void scaled(Alert alert, String literal) {
            Node graphic = Icons.dialog(literal);
            if (graphic != null) alert.setGraphic(graphic);
        }
    };
}
