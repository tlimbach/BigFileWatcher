package de.schrebergartensolutions.bigfilewatcher.controller;

import de.schrebergartensolutions.bigfilewatcher.model.DirectoryNode;
import de.schrebergartensolutions.bigfilewatcher.model.FileListEntry;
import de.schrebergartensolutions.bigfilewatcher.model.ScanTask;
import de.schrebergartensolutions.bigfilewatcher.model.SizeTotals;
import de.schrebergartensolutions.bigfilewatcher.service.DirectoryScanListener;
import de.schrebergartensolutions.bigfilewatcher.service.DirectoryScanner;
import de.schrebergartensolutions.bigfilewatcher.service.FileLoaderService;
import de.schrebergartensolutions.bigfilewatcher.service.FileOpenerService;
import de.schrebergartensolutions.bigfilewatcher.ui.MainFrame;
import de.schrebergartensolutions.bigfilewatcher.util.FileSystemUtils;

import javax.swing.DefaultListModel;
import javax.swing.SwingUtilities;
import javax.swing.event.TreeSelectionEvent;
import javax.swing.event.TreeSelectionListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.MutableTreeNode;
import javax.swing.tree.TreePath;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public class AppController {

    private final MainFrame frame;
    private final DirectoryScanner directoryScanner;
    private final FileLoaderService fileLoaderService;
    private final FileOpenerService fileOpenerService;
    private final AtomicBoolean scanInProgress = new AtomicBoolean(false);

    public AppController() {
        this.frame = new MainFrame();
        this.directoryScanner = new DirectoryScanner(200_000);
        this.fileLoaderService = new FileLoaderService();
        this.fileOpenerService = new FileOpenerService();
    }

    public void start() {
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                shutdown();
            }
        });

        frame.addTreeSelectionListener(new TreeSelectionListener() {
            @Override
            public void valueChanged(TreeSelectionEvent e) {
                handleSelectionChange(e);
            }
        });

        frame.addFileListMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() != 2) {
                    return;
                }
                if (!SwingUtilities.isLeftMouseButton(event)) {
                    return;
                }
                int index = frame.getFileList().locationToIndex(event.getPoint());
                if (index < 0) {
                    return;
                }
                frame.getFileList().setSelectedIndex(index);
                FileListEntry entry = frame.getFileListModel().getElementAt(index);
                if (entry != null && entry.isData()) {
                    openFileEntry(entry);
                }
            }
        });

        frame.setOpenInFinderHandler(this::openInFinder);

        frame.setVisible(true);
        loadRoots();
    }

    private void shutdown() {
        directoryScanner.stop();
    }

    private void loadRoots() {
        directoryScanner.stop();
        directoryScanner.resetVisitTracking();
        FileSystemUtils.resetDuplicateTracking();
        scanInProgress.set(true);

        DefaultTreeModel treeModel = frame.getTreeModel();
        DefaultMutableTreeNode rootNode = frame.getRootNode();

        SwingUtilities.invokeLater(() -> {
            while (rootNode.getChildCount() > 0) {
                MutableTreeNode child = (MutableTreeNode) rootNode.getChildAt(0);
                treeModel.removeNodeFromParent(child);
            }
            treeModel.reload();
        });

        Path[] roots = FileSystemUtils.listRoots();
        List<ScanTask> tasks = new ArrayList<>();
        for (Path root : roots) {
            DirectoryNode placeholder = DirectoryNode.loading(root);
            SwingUtilities.invokeLater(() -> treeModel.insertNodeInto(placeholder, rootNode, rootNode.getChildCount()));
            tasks.add(new ScanTask(placeholder, root, 0));
        }

        SwingUtilities.invokeLater(() -> {
            treeModel.reload();
            frame.getDirectoryTree().expandPath(new TreePath(rootNode.getPath()));
            frame.setStatusMessage("Scanne...");
        });

        directoryScanner.start(tasks, createScanListener());
    }

    private DirectoryScanListener createScanListener() {
        return new DirectoryScanListener() {
            @Override
            public void onStatusUpdate(Path path) {
                if (path == null) {
                    return;
                }
                SwingUtilities.invokeLater(() -> {
                    if (!scanInProgress.get()) {
                        return;
                    }
                    frame.setStatusMessage("Letzte Datei: " + formatStatusPath(path));
                });
            }

            @Override
            public void onDirectorySize(DirectoryNode node, SizeTotals directTotals, boolean hasLargeFiles) {
                applySizeAndLargeUpdates(node, directTotals, hasLargeFiles);
            }

            @Override
            public void onDirectoryError(DirectoryNode node, Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    node.markAsError(ex.getMessage());
                    frame.getTreeModel().nodeChanged(node);
                    propagateLargeFlagChange(node);
                });
            }

            @Override
            public void onDirectorySkipped(DirectoryNode node, String message) {
                SwingUtilities.invokeLater(() -> {
                    node.markAsSkipped(message);
                    frame.getTreeModel().nodeChanged(node);
                    propagateLargeFlagChange(node);
                });
            }

            @Override
            public void onDuplicateDirectory(DirectoryNode node, Path path) {
                String message = "Duplikat: " + FileSystemUtils.formatDisplayName(path);
                onDirectorySkipped(node, message);
            }

            @Override
            public DirectoryNode onChildDiscovered(DirectoryNode parent, Path childPath, int depth) {
                DirectoryNode child = DirectoryNode.loading(childPath);
                insertChildNode(parent, child, depth);
                return child;
            }

            @Override
            public void onScanCompleted() {
                scanInProgress.set(false);
                SwingUtilities.invokeLater(() -> frame.setStatusMessage("Fertig."));
            }
        };
    }

    private void insertChildNode(DirectoryNode parent, DirectoryNode child, int parentDepth) {
        SwingUtilities.invokeLater(() -> {
            frame.getTreeModel().insertNodeInto(child, parent, parent.getChildCount());
            if (parentDepth == 0) {
                TreePath parentPath = new TreePath(parent.getPath());
                frame.getDirectoryTree().expandPath(parentPath);
                frame.getDirectoryTree().expandPath(parentPath.pathByAddingChild(child));
            }
        });
    }

    private void applySizeAndLargeUpdates(DirectoryNode node, SizeTotals directTotals, boolean hasLargeFiles) {
        SwingUtilities.invokeLater(() -> {
            SizeTotals delta = node.applySizeUpdate(directTotals);
            frame.getTreeModel().nodeChanged(node);
            propagateSizeChange(node, delta);
            boolean changed = node.setDirectLargeFlag(hasLargeFiles);
            if (changed) {
                frame.getTreeModel().nodeChanged(node);
                propagateLargeFlagChange(node);
            }
            frame.getDirectoryTree().repaint();
        });
    }

    private void propagateSizeChange(DirectoryNode node, SizeTotals delta) {
        if (delta.isZero()) {
            return;
        }
        DirectoryNode current = node.parentDirectory();
        while (current != null) {
            current.addChildContribution(delta);
            frame.getTreeModel().nodeChanged(current);
            current = current.parentDirectory();
        }
    }

    private void propagateLargeFlagChange(DirectoryNode node) {
        DirectoryNode current = node.parentDirectory();
        boolean repaintNeeded = false;
        while (current != null) {
            boolean changed = current.childLargeStateUpdated();
            if (changed) {
                frame.getTreeModel().nodeChanged(current);
                repaintNeeded = true;
                current = current.parentDirectory();
            } else {
                break;
            }
        }
        if (repaintNeeded) {
            frame.getDirectoryTree().repaint();
        }
    }

    private void handleSelectionChange(TreeSelectionEvent event) {
        TreePath selection = event.getNewLeadSelectionPath();
        if (selection == null) {
            clearFileList();
            return;
        }
        Object lastComponent = selection.getLastPathComponent();
        if (lastComponent instanceof DirectoryNode node && node.getDirectoryPath() != null) {
            loadFilesFor(node.getDirectoryPath());
        } else {
            clearFileList();
        }
    }

    private void loadFilesFor(Path directory) {
        DefaultListModel<FileListEntry> model = frame.getFileListModel();
        model.clear();
        model.addElement(FileListEntry.loading());

        Thread fileLoader = new Thread(() -> {
            try {
                List<FileListEntry> entries = fileLoaderService.listFiles(directory);
                SwingUtilities.invokeLater(() -> {
                    model.clear();
                    if (entries.isEmpty()) {
                        model.addElement(FileListEntry.empty());
                    } else {
                        for (FileListEntry entry : entries) {
                            model.addElement(entry);
                        }
                    }
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    model.clear();
                    model.addElement(FileListEntry.error(ex));
                });
            }
        }, "bfw-file-loader");
        fileLoader.setDaemon(true);
        fileLoader.start();
    }

    private void clearFileList() {
        DefaultListModel<FileListEntry> model = frame.getFileListModel();
        model.clear();
    }

    private void openFileEntry(FileListEntry entry) {
        Path file = entry.path();
        if (file == null) {
            return;
        }

        Thread opener = new Thread(() -> {
            String formatted = formatStatusPath(file);
            try {
                frame.setStatusMessage("Öffne Datei: " + formatted);
                fileOpenerService.openFile(file);
            } catch (Exception ex) {
                frame.setStatusMessage("Fehler beim Öffnen: " + extractErrorMessage(ex));
            }
        }, "bfw-open-file");
        opener.setDaemon(true);
        opener.start();
    }

    private void openInFinder(DirectoryNode node) {
        Path directory = node.getDirectoryPath();
        if (directory == null) {
            return;
        }
        Thread opener = new Thread(() -> {
            String formatted = formatStatusPath(directory);
            try {
                frame.setStatusMessage("Öffne im Finder: " + formatted);
                fileOpenerService.openInFinder(directory);
            } catch (Exception ex) {
                frame.setStatusMessage("Fehler beim Öffnen: " + extractErrorMessage(ex));
            }
        }, "bfw-open-finder");
        opener.setDaemon(true);
        opener.start();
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

    private String extractErrorMessage(Exception ex) {
        if (ex == null) {
            return "Unbekannter Fehler";
        }
        String message = ex.getMessage();
        if (message == null || message.isBlank()) {
            return ex.getClass().getSimpleName();
        }
        return message;
    }
}
