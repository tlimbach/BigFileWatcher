package org.example.bigfilewatcher.service;

import org.example.bigfilewatcher.model.FileListEntry;
import org.example.bigfilewatcher.util.FileSystemUtils;

import java.nio.file.Path;
import java.util.List;

public class FileLoaderService {

    public List<FileListEntry> listFiles(Path directory) {
        return FileSystemUtils.listFiles(directory);
    }
}
