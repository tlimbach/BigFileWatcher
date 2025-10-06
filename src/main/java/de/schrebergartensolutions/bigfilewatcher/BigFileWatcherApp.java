package de.schrebergartensolutions.bigfilewatcher;

import de.schrebergartensolutions.bigfilewatcher.controller.AppController;

import javax.swing.SwingUtilities;

public class BigFileWatcherApp {

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            AppController controller = new AppController();
            controller.start();
        });
    }
}
