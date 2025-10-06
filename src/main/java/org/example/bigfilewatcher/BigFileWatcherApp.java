package org.example.bigfilewatcher;

import org.example.bigfilewatcher.controller.AppController;

import javax.swing.SwingUtilities;

public class BigFileWatcherApp {

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            AppController controller = new AppController();
            controller.start();
        });
    }
}
