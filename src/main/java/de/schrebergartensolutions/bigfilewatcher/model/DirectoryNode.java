package de.schrebergartensolutions.bigfilewatcher.model;

import de.schrebergartensolutions.bigfilewatcher.util.FileSystemUtils;

import javax.swing.tree.DefaultMutableTreeNode;
import java.nio.file.Path;

public class DirectoryNode extends DefaultMutableTreeNode {
    private final Path directoryPath;
    private boolean loading;
    private long directLogicalBytes;
    private long totalLogicalBytes;
    private long directAllocatedBytes;
    private long totalAllocatedBytes;
    private boolean sizeComputed;
    private String errorMessage;
    private String noticeMessage;
    private boolean directLargeFile;
    private boolean subtreeLargeFile;

    private DirectoryNode(Path directoryPath, boolean loading) {
        super(nameFor(directoryPath, loading));
        this.directoryPath = directoryPath;
        this.loading = loading;
    }

    public static DirectoryNode loading(Path path) {
        return new DirectoryNode(path, true);
    }

    public static DirectoryNode of(Path path) {
        return new DirectoryNode(path, false);
    }

    public Path getDirectoryPath() {
        return directoryPath;
    }

    public SizeTotals applySizeUpdate(SizeTotals directTotals) {
        long previousTotalLogical = this.totalLogicalBytes;
        long previousTotalAllocated = this.totalAllocatedBytes;

        long childLogical = Math.max(0L, this.totalLogicalBytes - this.directLogicalBytes);
        long childAllocated = Math.max(0L, this.totalAllocatedBytes - this.directAllocatedBytes);

        this.directLogicalBytes = directTotals.logical();
        this.directAllocatedBytes = directTotals.allocated();

        this.totalLogicalBytes = this.directLogicalBytes + childLogical;
        this.totalAllocatedBytes = this.directAllocatedBytes + childAllocated;

        this.sizeComputed = true;
        this.loading = false;
        this.errorMessage = null;
        this.noticeMessage = null;

        long logicalDelta = this.totalLogicalBytes - previousTotalLogical;
        long allocatedDelta = this.totalAllocatedBytes - previousTotalAllocated;
        return new SizeTotals(logicalDelta, allocatedDelta);
    }

    public void addChildContribution(SizeTotals delta) {
        this.totalLogicalBytes += delta.logical();
        this.totalAllocatedBytes += delta.allocated();
        if (this.totalLogicalBytes < 0) {
            this.totalLogicalBytes = 0;
        }
        if (this.totalAllocatedBytes < 0) {
            this.totalAllocatedBytes = 0;
        }
        this.sizeComputed = true;
    }

    public boolean setDirectLargeFlag(boolean hasLarge) {
        this.directLargeFile = hasLarge;
        return refreshLargeFlag();
    }

    public boolean childLargeStateUpdated() {
        return refreshLargeFlag();
    }

    public boolean hasLargeInSubtree() {
        return subtreeLargeFile;
    }

    public DirectoryNode parentDirectory() {
        Object parent = getParent();
        if (parent instanceof DirectoryNode directoryNode) {
            return directoryNode;
        }
        return null;
    }

    public void markAsError(String message) {
        if (message == null || message.isBlank()) {
            this.errorMessage = "Keine Berechtigung";
        } else {
            this.errorMessage = message;
        }
        this.sizeComputed = true;
        this.loading = false;
        this.noticeMessage = null;
        clearLargeFlags();
    }

    public long getTotalBytes() {
        return totalAllocatedBytes;
    }

    public void markAsSkipped(String message) {
        this.noticeMessage = message;
        this.loading = false;
        this.sizeComputed = true;
        this.errorMessage = null;
        this.directLogicalBytes = 0L;
        this.directAllocatedBytes = 0L;
        this.totalLogicalBytes = 0L;
        this.totalAllocatedBytes = 0L;
        clearLargeFlags();
    }

    @Override
    public String toString() {
        String label;
        if (loading) {
            label = (directoryPath == null ? "Verzeichnis" : FileSystemUtils.formatDisplayName(directoryPath)) + " (lädt...)";
            return appendLargeMarker(label);
        }
        if (noticeMessage != null) {
            label = FileSystemUtils.formatDisplayName(directoryPath) + " (" + noticeMessage + ")";
            return appendLargeMarker(label);
        }
        if (errorMessage != null) {
            label = FileSystemUtils.formatDisplayName(directoryPath) + " (Fehler: " + errorMessage + ")";
            return appendLargeMarker(label);
        }
        if (!sizeComputed) {
            label = FileSystemUtils.formatDisplayName(directoryPath) + " (berechne...)";
            return appendLargeMarker(label);
        }
        label = FileSystemUtils.formatDisplayName(directoryPath) +
                " (Dateien: " + FileSystemUtils.formatSizePair(directAllocatedBytes, directLogicalBytes) +
                ", inkl. Unterordner: " + FileSystemUtils.formatSizePair(totalAllocatedBytes, totalLogicalBytes) + ")";
        return appendLargeMarker(label);
    }

    private void clearLargeFlags() {
        this.directLargeFile = false;
        this.subtreeLargeFile = false;
    }

    private boolean refreshLargeFlag() {
        boolean previous = this.subtreeLargeFile;
        boolean hasChildLarge = false;
        for (int i = 0; i < getChildCount(); i++) {
            Object child = getChildAt(i);
            if (child instanceof DirectoryNode directoryNode && directoryNode.hasLargeInSubtree()) {
                hasChildLarge = true;
                break;
            }
        }
        this.subtreeLargeFile = this.directLargeFile || hasChildLarge;
        return previous != this.subtreeLargeFile;
    }

    private String appendLargeMarker(String label) {
        if (hasLargeInSubtree()) {
            return label + " *";
        }
        return label;
    }

    private static String nameFor(Path path, boolean loading) {
        if (path == null) {
            return loading ? "Verzeichnis (lädt...)" : "Verzeichnis";
        }
        return FileSystemUtils.formatDisplayName(path) + (loading ? " (lädt...)" : "");
    }
}
