package org.example.bigfilewatcher.model;

import java.nio.file.Path;

public record ScanTask(DirectoryNode node, Path path, int depth) {
}
