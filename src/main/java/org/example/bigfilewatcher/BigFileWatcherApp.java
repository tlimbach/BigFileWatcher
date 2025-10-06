package org.example.bigfilewatcher;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JFrame;
import javax.swing.JList;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.event.TreeSelectionEvent;
import javax.swing.event.TreeSelectionListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.DefaultTreeCellRenderer;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Color;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.nio.file.attribute.BasicFileAttributes;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;

/**
 * Swing application that visualizes the directory hierarchy alongside file sizes.
 */
public class BigFileWatcherApp {

    private Thread loaderThread;
    private volatile boolean loaderRunning;

    private JFrame frame;
    private DefaultTreeModel treeModel;
    private DefaultMutableTreeNode rootNode;
    private JTree directoryTree;
    private DefaultListModel<FileListEntry> fileListModel;
    private JList<FileListEntry> fileList;
    private JLabel statusLabel;
    private final BoundedKeyRegistry visitedDirectoryKeys = new BoundedKeyRegistry(200_000);

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new BigFileWatcherApp().start());
    }

    private void start() {
        frame = new JFrame("Big File Watcher");
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        frame.setLayout(new BorderLayout());
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                shutdownLoader();
            }
        });

        buildDirectoryTree();
        buildFileList();
        buildLayout();

        frame.setSize(new Dimension(1200, 700));
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);

        loadRoots();
    }

    private void buildDirectoryTree() {
        rootNode = new DefaultMutableTreeNode("Dateisystem");
        treeModel = new DefaultTreeModel(rootNode);

        directoryTree = new JTree(treeModel);
        directoryTree.setRootVisible(true);
        directoryTree.setShowsRootHandles(true);
        directoryTree.setCellRenderer(new DirectoryTreeCellRenderer());

        directoryTree.addTreeSelectionListener(new TreeSelectionListener() {
            @Override
            public void valueChanged(TreeSelectionEvent e) {
                handleSelectionChange(e);
            }
        });
    }

    private void buildFileList() {
        fileListModel = new DefaultListModel<>();
        fileList = new JList<>(fileListModel);
        DefaultListCellRenderer renderer = new DefaultListCellRenderer();
        fileList.setCellRenderer((list, value, index, isSelected, cellHasFocus) ->
                renderer.getListCellRendererComponent(list, value.asDisplayString(), index, isSelected, cellHasFocus));
    }

    private void buildLayout() {
        JScrollPane treeScrollPane = new JScrollPane(directoryTree);
        treeScrollPane.setBorder(BorderFactory.createTitledBorder("Verzeichnisse"));

        JScrollPane fileScrollPane = new JScrollPane(fileList);
        fileScrollPane.setBorder(BorderFactory.createTitledBorder("Dateien"));
        fileScrollPane.setPreferredSize(new Dimension(400, 0));

        frame.add(treeScrollPane, BorderLayout.CENTER);
        frame.add(fileScrollPane, BorderLayout.EAST);

        JPanel statusPanel = new JPanel(new BorderLayout());
        statusPanel.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        statusLabel = new JLabel("Bereit.");
        statusPanel.add(statusLabel, BorderLayout.WEST);
        frame.add(statusPanel, BorderLayout.SOUTH);
    }

    private void startLoaderThread(List<ScanTask> tasks) {
        if (loaderRunning) {
            return;
        }
        loaderRunning = true;
        loaderThread = new Thread(() -> runScan(tasks), "bfw-loader");
        loaderThread.setDaemon(true);
        loaderThread.start();
    }

    private void runScan(List<ScanTask> tasks) {
        try {
            for (ScanTask task : tasks) {
                if (!loaderRunning) {
                    break;
                }
                scanDirectory(task.node(), task.path(), task.depth());
            }
        } finally {
            loaderRunning = false;
            SwingUtilities.invokeLater(() -> statusLabel.setText("Fertig."));
        }
    }

    private void loadRoots() {
        visitedDirectoryKeys.clear();
        FileSystemUtils.resetDuplicateTracking();

        Path[] roots = FileSystemUtils.listRoots();
        List<ScanTask> tasks = new ArrayList<>();
        for (Path root : roots) {
            DirectoryNode placeholder = DirectoryNode.loading(root);
            treeModel.insertNodeInto(placeholder, rootNode, rootNode.getChildCount());
            tasks.add(new ScanTask(placeholder, root, 0));
        }
        treeModel.reload();
        directoryTree.expandPath(new TreePath(rootNode.getPath()));
        statusLabel.setText("Scanne...");
        startLoaderThread(tasks);
    }

    private void scanDirectory(DirectoryNode node, Path path, int depth) {
        if (!loaderRunning) {
            return;
        }
        if (path == null) {
            return;
        }
        if (!registerDirectory(path)) {
            handleDuplicate(node, path);
            return;
        }
        if (FileSystemUtils.shouldSkip(path)) {
            handleDirectorySkip(node, path);
            return;
        }

        long directLogicalBytes = 0L;
        long directAllocatedBytes = 0L;
        List<Path> subdirectories = new ArrayList<>();

        try (var stream = Files.newDirectoryStream(path)) {
            for (Path entry : stream) {
                if (!loaderRunning) {
                    return;
                }
                if (Files.isSymbolicLink(entry)) {
                    continue;
                }
                if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                    if (FileSystemUtils.shouldSkip(entry)) {
                        continue;
                    }
                    if (FileSystemUtils.isPackageDirectory(entry)) {
                        updateStatus(entry);
                        FileSystemUtils.SizeInfo sizeInfo = FileSystemUtils.aggregateDirectorySize(entry);
                        directLogicalBytes += sizeInfo.logicalContribution();
                        directAllocatedBytes += sizeInfo.allocatedContribution();
                        continue;
                    }
                    subdirectories.add(entry);
                } else if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                    updateStatus(entry);
                    FileSystemUtils.SizeInfo sizeInfo = FileSystemUtils.sizeInfo(entry);
                    directLogicalBytes += sizeInfo.logicalContribution();
                    directAllocatedBytes += sizeInfo.allocatedContribution();
                }
            }
        } catch (Exception ex) {
            handleDirectoryError(node, ex);
            return;
        }

        Collections.sort(subdirectories, Comparator.comparing(FileSystemUtils::formatDisplayName, String.CASE_INSENSITIVE_ORDER));

        applySizeUpdate(node, new SizeTotals(directLogicalBytes, directAllocatedBytes));

        for (Path subdir : subdirectories) {
            if (!loaderRunning) {
                break;
            }
            DirectoryNode childPlaceholder = DirectoryNode.loading(subdir);
            insertChildNode(node, childPlaceholder, depth);
            scanDirectory(childPlaceholder, subdir, depth + 1);
        }
    }

    private void handleSelectionChange(TreeSelectionEvent event) {
        TreePath selection = event.getNewLeadSelectionPath();
        if (selection == null) {
            fileListModel.clear();
            return;
        }
        Object lastComponent = selection.getLastPathComponent();
        if (lastComponent instanceof DirectoryNode node && node.getDirectoryPath() != null) {
            loadFilesFor(node.getDirectoryPath());
        } else {
            fileListModel.clear();
        }
    }

    private void loadFilesFor(Path directory) {
        fileListModel.clear();
        fileListModel.addElement(FileListEntry.loading());

        Thread fileLoader = new Thread(() -> {
            try {
                List<FileListEntry> entries = FileSystemUtils.listFiles(directory);
                SwingUtilities.invokeLater(() -> {
                    fileListModel.clear();
                    if (entries.isEmpty()) {
                        fileListModel.addElement(FileListEntry.empty());
                    } else {
                        for (FileListEntry entry : entries) {
                            fileListModel.addElement(entry);
                        }
                    }
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    fileListModel.clear();
                    fileListModel.addElement(FileListEntry.error(ex));
                });
            }
        }, "bfw-file-loader");
        fileLoader.setDaemon(true);
        fileLoader.start();
    }

    private void shutdownLoader() {
        loaderRunning = false;
        if (loaderThread != null) {
            loaderThread.interrupt();
        }
    }

    private void insertChildNode(DirectoryNode parent, DirectoryNode child, int parentDepth) {
        SwingUtilities.invokeLater(() -> {
            treeModel.insertNodeInto(child, parent, parent.getChildCount());
            if (parentDepth == 0) {
                TreePath parentPath = new TreePath(parent.getPath());
                directoryTree.expandPath(parentPath);
                directoryTree.expandPath(parentPath.pathByAddingChild(child));
            }
        });
    }

    private void applySizeUpdate(DirectoryNode node, SizeTotals directTotals) {
        SwingUtilities.invokeLater(() -> {
            SizeTotals delta = node.applySizeUpdate(directTotals);
            treeModel.nodeChanged(node);
            propagateSizeChange(node, delta);
            directoryTree.repaint();
        });
    }

    private void propagateSizeChange(DirectoryNode node, SizeTotals delta) {
        if (delta.isZero()) {
            return;
        }
        DirectoryNode current = node.parentDirectory();
        while (current != null) {
            current.addChildContribution(delta);
            treeModel.nodeChanged(current);
            current = current.parentDirectory();
        }
    }

    private void handleDirectoryError(DirectoryNode node, Exception ex) {
        SwingUtilities.invokeLater(() -> {
            node.markAsError(ex.getMessage());
            treeModel.nodeChanged(node);
        });
    }

    private void handleDirectorySkip(DirectoryNode node, Path path) {
        SwingUtilities.invokeLater(() -> {
            node.markAsSkipped("Übersprungen: " + FileSystemUtils.formatDisplayName(path));
            treeModel.nodeChanged(node);
        });
    }

    private void handleDuplicate(DirectoryNode node, Path path) {
        SwingUtilities.invokeLater(() -> {
            node.markAsSkipped("Duplikat: " + FileSystemUtils.formatDisplayName(path));
            treeModel.nodeChanged(node);
        });
    }

    private void updateStatus(Path path) {
        if (path == null) {
            return;
        }
        String formatted = formatStatusPath(path);
        SwingUtilities.invokeLater(() -> statusLabel.setText("Letzte Datei: " + formatted));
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

    private String formatStatusPath(Path path) {
        String absolute = path.toAbsolutePath().toString();
        if (absolute.length() <= 200) {
            return absolute;
        }
        int keep = 95;
        String prefix = absolute.substring(0, keep);
        String suffix = absolute.substring(absolute.length() - keep);
        return prefix + "..." + suffix;
    }

    /**
     * Node that represents a directory along with measured sizes.
     */
    private record SizeTotals(long logical, long allocated) {
        boolean isZero() {
            return logical == 0L && allocated == 0L;
        }
    }

    private record ScanTask(DirectoryNode node, Path path, int depth) {
    }

    private static class DirectoryNode extends DefaultMutableTreeNode {
        private final Path directoryPath;
        private boolean loading;
        private long directLogicalBytes;
        private long totalLogicalBytes;
        private long directAllocatedBytes;
        private long totalAllocatedBytes;
        private boolean sizeComputed;
        private String errorMessage;
        private String noticeMessage;

        private DirectoryNode(Path directoryPath, boolean loading) {
            super(nameFor(directoryPath, loading));
            this.directoryPath = directoryPath;
            this.loading = loading;
        }

        static DirectoryNode loading(Path path) {
            return new DirectoryNode(path, true);
        }

        Path getDirectoryPath() {
            return directoryPath;
        }

        SizeTotals applySizeUpdate(SizeTotals directTotals) {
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

        void addChildContribution(SizeTotals delta) {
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

        DirectoryNode parentDirectory() {
            Object parent = getParent();
            if (parent instanceof DirectoryNode directoryNode) {
                return directoryNode;
            }
            return null;
        }

        void markAsError(String message) {
            if (message == null || message.isBlank()) {
                this.errorMessage = "Keine Berechtigung";
            } else {
                this.errorMessage = message;
            }
            this.sizeComputed = true;
            this.loading = false;
            this.noticeMessage = null;
        }

        long getTotalBytes() {
            return totalAllocatedBytes;
        }

        void markAsSkipped(String message) {
            this.noticeMessage = message;
            this.loading = false;
            this.sizeComputed = true;
            this.errorMessage = null;
            this.directLogicalBytes = 0L;
            this.directAllocatedBytes = 0L;
            this.totalLogicalBytes = 0L;
            this.totalAllocatedBytes = 0L;
        }

        @Override
        public String toString() {
            if (loading) {
                return (directoryPath == null ? "Verzeichnis" : FileSystemUtils.formatDisplayName(directoryPath)) + " (lädt...)";
            }
            if (noticeMessage != null) {
                return FileSystemUtils.formatDisplayName(directoryPath) + " (" + noticeMessage + ")";
            }
            if (errorMessage != null) {
                return FileSystemUtils.formatDisplayName(directoryPath) + " (Fehler: " + errorMessage + ")";
            }
            if (!sizeComputed) {
                return FileSystemUtils.formatDisplayName(directoryPath) + " (berechne...)";
            }
            return FileSystemUtils.formatDisplayName(directoryPath) +
                    " (Dateien: " + FileSystemUtils.formatSizePair(directAllocatedBytes, directLogicalBytes) +
                    ", inkl. Unterordner: " + FileSystemUtils.formatSizePair(totalAllocatedBytes, totalLogicalBytes) + ")";
        }

        private static String nameFor(Path path, boolean loading) {
            if (path == null) {
                return loading ? "Verzeichnis (lädt...)" : "Verzeichnis";
            }
            return FileSystemUtils.formatDisplayName(path) + (loading ? " (lädt...)" : "");
        }
    }

    private class DirectoryTreeCellRenderer extends DefaultTreeCellRenderer {
        private static final double HOT_RATIO = 1.2;
        private final Color hotColor = new Color(200, 48, 48);

        @Override
        public java.awt.Component getTreeCellRendererComponent(JTree tree, Object value, boolean sel,
                                                               boolean expanded, boolean leaf, int row, boolean hasFocus) {
            java.awt.Component component = super.getTreeCellRendererComponent(tree, value, sel, expanded, leaf, row, hasFocus);
            if (value instanceof DirectoryNode node) {
                if (!sel) {
                    if (isHot(node)) {
                        setForeground(hotColor);
                    } else {
                        setForeground(getTextNonSelectionColor());
                    }
                }
            }
            return component;
        }

        private boolean isHot(DirectoryNode node) {
            DirectoryNode parent = node.parentDirectory();
            if (parent == null) {
                return false;
            }
            double average = siblingAverage(parent);
            if (average <= 0) {
                return false;
            }
            return node.getTotalBytes() > average * HOT_RATIO;
        }

        private double siblingAverage(DirectoryNode parent) {
            int count = 0;
            long sum = 0L;
            for (int i = 0; i < parent.getChildCount(); i++) {
                Object child = parent.getChildAt(i);
                if (child instanceof DirectoryNode directoryNode) {
                    sum += Math.max(0L, directoryNode.getTotalBytes());
                    count++;
                }
            }
            if (count == 0) {
                return 0D;
            }
            return (double) sum / count;
        }
    }

    private record FileListEntry(String name, long allocatedBytes, long logicalBytes, EntryState state, String message) {

        enum EntryState {
            DATA,
            LOADING,
            EMPTY,
            ERROR
        }

        static FileListEntry from(Path path, long allocated, long logical) {
            return new FileListEntry(path.getFileName().toString(), allocated, logical, EntryState.DATA, null);
        }

        static FileListEntry loading() {
            return new FileListEntry("Lade Dateien...", 0L, 0L, EntryState.LOADING, null);
        }

        static FileListEntry empty() {
            return new FileListEntry("Keine Dateien", 0L, 0L, EntryState.EMPTY, null);
        }

        static FileListEntry error(Exception ex) {
            String message = ex.getMessage();
            if (message == null || message.isBlank()) {
                message = ex.getClass().getSimpleName();
            }
            return new FileListEntry("Fehler: " + message, 0L, 0L, EntryState.ERROR, message);
        }

        String asDisplayString() {
            return switch (state) {
                case DATA -> name + " (" + FileSystemUtils.formatSizePair(allocatedBytes, logicalBytes) + ")";
                case LOADING, EMPTY, ERROR -> name;
            };
        }
    }

    private static class FileSystemUtils {
        private static final DecimalFormat KB_FORMAT = new DecimalFormat("#,##0.00 KB");
        private static final DecimalFormat MB_FORMAT = new DecimalFormat("#,##0.00 MB");
        private static final DecimalFormat GB_FORMAT = new DecimalFormat("#,##0.00 GB");
        private static final List<Path> EXCLUDED_DIRECTORIES = createExcludedDirectories();
        private static final BoundedKeyRegistry VISITED_FILE_KEYS = new BoundedKeyRegistry(400_000);
        private static final Set<String> PACKAGE_EXTENSIONS = Set.of(
                "app",
                "bundle",
                "framework",
                "kext",
                "pkg",
                "mpkg",
                "rtfd",
                "rtfx",
                "appex",
                "xcodeproj",
                "xcworkspace",
                "playground",
                "qlgenerator",
                "workflow",
                "cps",
                "scptd"
        );

        static Path[] listRoots() {
            Path homeRoot = resolveHomeRoot();
            if (homeRoot != null) {
                return new Path[]{homeRoot};
            }

            java.io.File[] roots = java.io.File.listRoots();
            if (roots == null || roots.length == 0) {
                return new Path[]{Paths.get("/")};
            }
            Path[] paths = new Path[roots.length];
            for (int i = 0; i < roots.length; i++) {
                paths[i] = roots[i].toPath();
            }
            return paths;
        }

        private static Path resolveHomeRoot() {
            String homeProperty = System.getProperty("user.home");
            if (homeProperty == null || homeProperty.isBlank()) {
                return null;
            }
            try {
                Path homePath = Paths.get(homeProperty).toAbsolutePath();
                Path root = homePath.getRoot();
                if (root != null && Files.exists(root)) {
                    return root.normalize();
                }
            } catch (Exception ex) {
                return null;
            }
            return null;
        }

        static List<FileListEntry> listFiles(Path directory) {
            List<FileListEntry> entries = new ArrayList<>();
            try (var stream = Files.newDirectoryStream(directory)) {
                for (Path entry : stream) {
                    if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                        SizeInfo info = sizeInfo(entry);
                        entries.add(FileListEntry.from(entry, info.allocatedDisplay(), info.logicalDisplay()));
                    } else if (isPackageDirectory(entry)) {
                        SizeInfo info = aggregateDirectorySize(entry);
                        entries.add(FileListEntry.from(entry, info.allocatedDisplay(), info.logicalDisplay()));
                    }
                }
            } catch (Exception ex) {
                return List.of(FileListEntry.error(ex));
            }
            entries.sort(Comparator.comparingLong(FileListEntry::allocatedBytes).reversed());
            return entries;
        }

        static boolean shouldSkip(Path path) {
            if (path == null) {
                return false;
            }
            Path normalized = path.toAbsolutePath().normalize();
            for (Path excluded : EXCLUDED_DIRECTORIES) {
                if (excluded == null) {
                    continue;
                }
                if (normalized.equals(excluded) || normalized.startsWith(excluded)) {
                    return true;
                }
            }
            Path fileName = normalized.getFileName();
            if (fileName != null) {
                String lower = fileName.toString().toLowerCase();
                if (lower.contains("icloud")) {
                    return true;
                }
            }
            return false;
        }

        static boolean isPackageDirectory(Path path) {
            if (path == null) {
                return false;
            }
            if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                return false;
            }
            Path fileName = path.getFileName();
            if (fileName == null) {
                return false;
            }
            String name = fileName.toString();
            int dot = name.lastIndexOf('.');
            if (dot <= 0 || dot == name.length() - 1) {
                return false;
            }
            String extension = name.substring(dot + 1).toLowerCase();
            return PACKAGE_EXTENSIONS.contains(extension);
        }

        static SizeInfo aggregateDirectorySize(Path directory) {
            if (directory == null) {
                return SizeInfo.zero();
            }
            long logicalDisplay = 0L;
            long allocatedDisplay = 0L;
            long logicalContribution = 0L;
            long allocatedContribution = 0L;
            try (var stream = Files.newDirectoryStream(directory)) {
                for (Path entry : stream) {
                    if (Files.isSymbolicLink(entry)) {
                        continue;
                    }
                    if (Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) {
                        SizeInfo childInfo = aggregateDirectorySize(entry);
                        logicalDisplay += childInfo.logicalDisplay();
                        allocatedDisplay += childInfo.allocatedDisplay();
                        logicalContribution += childInfo.logicalContribution();
                        allocatedContribution += childInfo.allocatedContribution();
                    } else if (Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS)) {
                        SizeInfo info = sizeInfo(entry);
                        logicalDisplay += info.logicalDisplay();
                        allocatedDisplay += info.allocatedDisplay();
                        logicalContribution += info.logicalContribution();
                        allocatedContribution += info.allocatedContribution();
                    }
                }
            } catch (Exception ignored) {
                // ignore and return what we collected so far
            }
            return new SizeInfo(logicalDisplay, allocatedDisplay, logicalContribution, allocatedContribution);
        }

        static SizeInfo sizeInfo(Path path) {
            if (path == null) {
                return SizeInfo.zero();
            }
            try {
                BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                long logicalSize = attributes.size();
                long allocatedSize = logicalSize;
                try {
                    Object blocksAttr = Files.getAttribute(path, "unix:blocks", LinkOption.NOFOLLOW_LINKS);
                    if (blocksAttr instanceof Number blocks) {
                        long candidate = Math.max(0L, blocks.longValue()) * 512L;
                        if (candidate > 0L) {
                            allocatedSize = candidate;
                        }
                    }
                } catch (Exception ignored) {
                    // attribute may not be available; fall back to logical size
                }

                Object key = attributes.fileKey();
                Path fallbackForKey = null;
                if (key == null) {
                    try {
                        key = path.toRealPath(LinkOption.NOFOLLOW_LINKS);
                    } catch (Exception ex) {
                        fallbackForKey = path.toAbsolutePath().normalize();
                    }
                }

                boolean firstTime = VISITED_FILE_KEYS.recordVisit(key, fallbackForKey);
                long logicalContribution = firstTime ? logicalSize : 0L;
                long allocatedContribution = firstTime ? allocatedSize : 0L;

                return new SizeInfo(logicalSize, allocatedSize, logicalContribution, allocatedContribution);
            } catch (Exception ignored) {
                return SizeInfo.zero();
            }
        }

        static String formatDisplayName(Path path) {
            if (path == null) {
                return "";
            }
            Path fileName = path.getFileName();
            if (fileName != null) {
                return fileName.toString();
            }
            return path.toString();
        }

        static String formatSize(long bytes) {
            if (bytes >= 1024L * 1024L * 1024L) {
                double gb = bytes / (1024.0 * 1024.0 * 1024.0);
                return GB_FORMAT.format(gb);
            }
            if (bytes >= 1024L * 1024L) {
                double mb = bytes / (1024.0 * 1024.0);
                return MB_FORMAT.format(mb);
            }
            double kb = bytes / 1024.0;
            return KB_FORMAT.format(kb);
        }

        static String formatSizePair(long allocatedBytes, long logicalBytes) {
            if (allocatedBytes == logicalBytes) {
                return formatSize(allocatedBytes);
            }
            return formatSize(allocatedBytes) + " belegt / " + formatSize(logicalBytes) + " logisch";
        }

        private static List<Path> createExcludedDirectories() {
            List<Path> exclusions = new ArrayList<>();
            String homeProperty = System.getProperty("user.home");
            if (homeProperty == null || homeProperty.isBlank()) {
                return exclusions;
            }

            Path homePath;
            try {
                homePath = Paths.get(homeProperty).toAbsolutePath().normalize();
            } catch (Exception ex) {
                return exclusions;
            }

            exclusions.add(homePath.resolve("Library").resolve("Mobile Documents"));
            exclusions.add(homePath.resolve("Library").resolve("CloudStorage").resolve("iCloud Drive"));
            exclusions.add(homePath.resolve("Library").resolve("CloudStorage").resolve("iCloud~com~apple~CloudDocs"));

            Path macDataVolume = Paths.get("/System/Volumes/Data");
            if (Files.exists(macDataVolume)) {
                exclusions.add(macDataVolume);
            }

            return exclusions;
        }

        static void resetDuplicateTracking() {
            VISITED_FILE_KEYS.clear();
        }

        record SizeInfo(long logicalDisplay, long allocatedDisplay, long logicalContribution, long allocatedContribution) {
            static SizeInfo zero() {
                return new SizeInfo(0L, 0L, 0L, 0L);
            }
        }
    }

    /**
     * Bounded, thread-safe registry that keeps track of already processed paths while keeping memory under control.
     */
    private static final class BoundedKeyRegistry {
        private final ConcurrentHashMap<Object, Boolean> entries = new ConcurrentHashMap<>();
        private final java.util.concurrent.ConcurrentLinkedQueue<Object> order = new java.util.concurrent.ConcurrentLinkedQueue<>();
        private final int maxEntries;

        BoundedKeyRegistry(int maxEntries) {
            this.maxEntries = Math.max(1, maxEntries);
        }

        boolean recordVisit(Object keyCandidate, Path fallbackPath) {
            Object canonicalKey = canonicalize(keyCandidate, fallbackPath);
            if (canonicalKey == null) {
                return true;
            }
            boolean added = entries.putIfAbsent(canonicalKey, Boolean.TRUE) == null;
            if (added) {
                order.add(canonicalKey);
                trimToLimit();
            }
            return added;
        }

        void clear() {
            entries.clear();
            order.clear();
        }

        private void trimToLimit() {
            while (entries.size() > maxEntries) {
                Object oldest = order.poll();
                if (oldest == null) {
                    return;
                }
                entries.remove(oldest);
            }
        }

        private Object canonicalize(Object keyCandidate, Path fallbackPath) {
            Object key = keyCandidate;
            if (key instanceof Path pathKey) {
                return hashPath(pathKey);
            }
            if (key instanceof CharSequence seq) {
                return hashChars(seq);
            }
            if (key == null) {
                if (fallbackPath == null) {
                    return null;
                }
                return hashPath(fallbackPath);
            }
            return key;
        }

        private Long hashPath(Path path) {
            return hashChars(path.toString());
        }

        private Long hashChars(CharSequence seq) {
            long hash = 0xcbf29ce484222325L;
            for (int i = 0; i < seq.length(); i++) {
                hash ^= seq.charAt(i);
                hash *= 0x100000001b3L;
            }
            return hash;
        }
    }

}
