package de.schrebergartensolutions.bigfilewatcher.service;

import de.schrebergartensolutions.bigfilewatcher.model.DirectoryNode;
import de.schrebergartensolutions.bigfilewatcher.model.ScanTask;
import de.schrebergartensolutions.bigfilewatcher.model.SizeTotals;
import de.schrebergartensolutions.bigfilewatcher.util.BoundedKeyRegistry;
import de.schrebergartensolutions.bigfilewatcher.util.FileSystemUtils;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public class DirectoryScanner {

    private final BoundedKeyRegistry visitedDirectoryKeys;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private Thread workerThread;

    public DirectoryScanner(int directoryVisitLimit) {
        this.visitedDirectoryKeys = new BoundedKeyRegistry(directoryVisitLimit);
    }

    public synchronized void start(List<ScanTask> tasks, DirectoryScanListener listener) {
        if (running.get()) {
            return;
        }
        running.set(true);
        workerThread = new Thread(() -> runScan(tasks, listener), "bfw-directory-scanner");
        workerThread.setDaemon(true);
        workerThread.start();
    }

    public synchronized void stop() {
        running.set(false);
        if (workerThread != null) {
            workerThread.interrupt();
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    public void resetVisitTracking() {
        visitedDirectoryKeys.clear();
    }

    private void runScan(List<ScanTask> tasks, DirectoryScanListener listener) {
        try {
            for (ScanTask task : tasks) {
                if (!running.get()) {
                    break;
                }
                scanDirectory(task.node(), task.path(), task.depth(), listener);
            }
        } finally {
            running.set(false);
            if (listener != null) {
                listener.onScanCompleted();
            }
        }
    }

    private boolean scanDirectory(DirectoryNode node, Path path, int depth, DirectoryScanListener listener) {
        if (!running.get()) {
            return false;
        }
        if (path == null) {
            return false;
        }
        if (!registerDirectory(path)) {
            listener.onDuplicateDirectory(node, path);
            return false;
        }
        if (FileSystemUtils.shouldSkip(path)) {
            listener.onDirectorySkipped(node, "Übersprungen: " + FileSystemUtils.formatDisplayName(path));
            return false;
        }

        long directLogicalBytes = 0L;
        long directAllocatedBytes = 0L;
        boolean directLargeFlag = false;
        List<Path> subdirectories = new ArrayList<>();

        try (var stream = Files.newDirectoryStream(path)) {
            for (Path entry : stream) {
                if (!running.get()) {
                    return directLargeFlag;
                }
                if (Files.isSymbolicLink(entry)) {
                    continue;
                }
                if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                    if (FileSystemUtils.shouldSkip(entry)) {
                        continue;
                    }
                    if (FileSystemUtils.isPackageDirectory(entry)) {
                        listener.onStatusUpdate(entry);
                        var sizeInfo = FileSystemUtils.aggregateDirectorySize(entry);
                        directLogicalBytes += sizeInfo.logicalContribution();
                        directAllocatedBytes += sizeInfo.allocatedContribution();
                        if (FileSystemUtils.isLargeWatchedFile(entry, sizeInfo.logicalContribution())) {
                            directLargeFlag = true;
                        }
                        continue;
                    }
                    subdirectories.add(entry);
                } else if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                    listener.onStatusUpdate(entry);
                    var sizeInfo = FileSystemUtils.sizeInfo(entry);
                    directLogicalBytes += sizeInfo.logicalContribution();
                    directAllocatedBytes += sizeInfo.allocatedContribution();
                    if (FileSystemUtils.isLargeWatchedFile(entry, sizeInfo.logicalContribution())) {
                        directLargeFlag = true;
                    }
                }
            }
        } catch (Exception ex) {
            listener.onDirectoryError(node, ex);
            return false;
        }

        Collections.sort(subdirectories, Comparator.comparing(FileSystemUtils::formatDisplayName, String.CASE_INSENSITIVE_ORDER));

        listener.onDirectorySize(node, new SizeTotals(directLogicalBytes, directAllocatedBytes), directLargeFlag);

        boolean hasLarge = directLargeFlag;

        for (Path subdir : subdirectories) {
            if (!running.get()) {
                break;
            }
            DirectoryNode childNode = listener.onChildDiscovered(node, subdir, depth);
            boolean childHasLarge = scanDirectory(childNode, subdir, depth + 1, listener);
            if (childHasLarge) {
                hasLarge = true;
            }
        }

        return hasLarge;
    }

    private boolean registerDirectory(Path path) {
        if (path == null) {
            return false;
        }
        Object keyCandidate = null;
        Path fallbackPath = null;
        try {
            var attributes = Files.readAttributes(path, java.nio.file.attribute.BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            keyCandidate = attributes.fileKey();
            if (keyCandidate == null) {
                fallbackPath = path;
            }
        } catch (Exception ignored) {
            fallbackPath = path;
        }
        if (fallbackPath == null) {
            try {
                fallbackPath = path.toRealPath(LinkOption.NOFOLLOW_LINKS);
            } catch (Exception ex) {
                fallbackPath = path.toAbsolutePath().normalize();
            }
        }
        return visitedDirectoryKeys.recordVisit(keyCandidate, fallbackPath);
    }
}
