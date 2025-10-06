package de.schrebergartensolutions.bigfilewatcher.model;

import de.schrebergartensolutions.bigfilewatcher.util.FileSystemUtils;

import java.nio.file.Path;

public record FileListEntry(String name, Path path, long allocatedBytes, long logicalBytes, EntryState state, String message) {

    public enum EntryState {
        DATA,
        LOADING,
        EMPTY,
        ERROR
    }

    public static FileListEntry from(Path path, long allocated, long logical) {
        String displayName = path.getFileName() == null ? path.toString() : path.getFileName().toString();
        return new FileListEntry(displayName, path, allocated, logical, EntryState.DATA, null);
    }

    public static FileListEntry loading() {
        return new FileListEntry("Lade Dateien...", null, 0L, 0L, EntryState.LOADING, null);
    }

    public static FileListEntry empty() {
        return new FileListEntry("Keine Dateien", null, 0L, 0L, EntryState.EMPTY, null);
    }

    public static FileListEntry error(Exception ex) {
        String message = ex.getMessage();
        if (message == null || message.isBlank()) {
            message = ex.getClass().getSimpleName();
        }
        return new FileListEntry("Fehler: " + message, null, 0L, 0L, EntryState.ERROR, message);
    }

    public String asDisplayString() {
        return switch (state) {
            case DATA -> name + " (" + FileSystemUtils.formatSizePair(allocatedBytes, logicalBytes) + ")";
            case LOADING, EMPTY, ERROR -> name;
        };
    }

    public boolean isData() {
        return state == EntryState.DATA && path != null;
    }
}
