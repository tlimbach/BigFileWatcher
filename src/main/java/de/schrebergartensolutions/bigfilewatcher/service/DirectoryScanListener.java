package de.schrebergartensolutions.bigfilewatcher.service;

import de.schrebergartensolutions.bigfilewatcher.model.DirectoryNode;
import de.schrebergartensolutions.bigfilewatcher.model.SizeTotals;

import java.nio.file.Path;

public interface DirectoryScanListener {
    void onStatusUpdate(Path path);

    void onDirectorySize(DirectoryNode node, SizeTotals directTotals, boolean hasLargeFiles);

    void onDirectoryError(DirectoryNode node, Exception ex);

    void onDirectorySkipped(DirectoryNode node, String message);

    void onDuplicateDirectory(DirectoryNode node, Path path);

    DirectoryNode onChildDiscovered(DirectoryNode parent, Path childPath, int depth);

    void onScanCompleted();
}
