package de.schrebergartensolutions.bigfilewatcher.service;

import de.schrebergartensolutions.bigfilewatcher.model.FileListEntry;
import de.schrebergartensolutions.bigfilewatcher.util.FileSystemUtils;

import java.nio.file.Path;
import java.util.List;

public class FileLoaderService {

    public List<FileListEntry> listFiles(Path directory) {
        return FileSystemUtils.listFiles(directory);
    }
}
