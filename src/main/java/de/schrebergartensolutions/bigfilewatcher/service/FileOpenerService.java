package de.schrebergartensolutions.bigfilewatcher.service;

import java.awt.Desktop;
import java.nio.file.Files;
import java.nio.file.Path;

public class FileOpenerService {

    public void openFile(Path file) throws Exception {
        if (!Files.exists(file)) {
            throw new IllegalArgumentException("Datei nicht gefunden: " + file.toAbsolutePath());
        }
        if (attemptDesktopOpen(file)) {
            return;
        }
        if (isMacOs()) {
            tryOpenWithPreview(file);
            return;
        }
        throw new IllegalStateException("Keine Anwendung zum Öffnen gefunden: " + file.toAbsolutePath());
    }

    public void openInFinder(Path directory) throws Exception {
        if (!Files.exists(directory)) {
            throw new IllegalArgumentException("Pfad nicht gefunden: " + directory.toAbsolutePath());
        }
        if (attemptDesktopOpen(directory)) {
            return;
        }
        if (isMacOs()) {
            tryOpenWithFinder(directory);
            return;
        }
        throw new IllegalStateException("Finder ist auf diesem System nicht verfügbar.");
    }

    private boolean attemptDesktopOpen(Path path) throws Exception {
        if (!Desktop.isDesktopSupported()) {
            return false;
        }
        Desktop desktop = Desktop.getDesktop();
        if (!desktop.isSupported(Desktop.Action.OPEN)) {
            return false;
        }
        desktop.open(path.toFile());
        return true;
    }

    private void tryOpenWithPreview(Path path) throws Exception {
        new ProcessBuilder("open", "-a", "Preview", path.toString()).start();
    }

    private void tryOpenWithFinder(Path path) throws Exception {
        new ProcessBuilder("open", path.toString()).start();
    }

    private boolean isMacOs() {
        String os = System.getProperty("os.name");
        if (os == null) {
            return false;
        }
        return os.toLowerCase().contains("mac");
    }
}
