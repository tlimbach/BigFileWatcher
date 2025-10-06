package de.schrebergartensolutions.bigfilewatcher.ui;

import de.schrebergartensolutions.bigfilewatcher.model.DirectoryNode;
import de.schrebergartensolutions.bigfilewatcher.model.FileListEntry;

import javax.swing.BorderFactory;
import javax.swing.DefaultListCellRenderer;
import javax.swing.DefaultListModel;
import javax.swing.JFrame;
import javax.swing.JList;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JPopupMenu;
import javax.swing.JScrollPane;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.event.TreeSelectionListener;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.function.Consumer;

public class MainFrame extends JFrame {

    private final DefaultTreeModel treeModel;
    private final javax.swing.tree.DefaultMutableTreeNode rootNode;
    private final JTree directoryTree;
    private final DefaultListModel<FileListEntry> fileListModel;
    private final JList<FileListEntry> fileList;
    private final javax.swing.JLabel statusLabel;
    private final JPopupMenu treePopupMenu;
    private final JMenuItem openInFinderItem;
    private Consumer<DirectoryNode> openInFinderHandler;

    public MainFrame() {
        super("Big File Watcher");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLayout(new BorderLayout());

        rootNode = new javax.swing.tree.DefaultMutableTreeNode("Dateisystem");
        treeModel = new DefaultTreeModel(rootNode);

        directoryTree = new JTree(treeModel);
        directoryTree.setRootVisible(true);
        directoryTree.setShowsRootHandles(true);
        directoryTree.setCellRenderer(new DirectoryTreeCellRenderer());

        fileListModel = new DefaultListModel<>();
        fileList = new JList<>(fileListModel);
        DefaultListCellRenderer renderer = new DefaultListCellRenderer();
        fileList.setCellRenderer((list, value, index, isSelected, cellHasFocus) ->
                renderer.getListCellRendererComponent(list, value.asDisplayString(), index, isSelected, cellHasFocus));

        JScrollPane treeScrollPane = new JScrollPane(directoryTree);
        treeScrollPane.setBorder(BorderFactory.createTitledBorder("Verzeichnisse"));

        JScrollPane fileScrollPane = new JScrollPane(fileList);
        fileScrollPane.setBorder(BorderFactory.createTitledBorder("Dateien"));
        fileScrollPane.setPreferredSize(new Dimension(400, 0));

        add(treeScrollPane, BorderLayout.CENTER);
        add(fileScrollPane, BorderLayout.EAST);

        JPanel statusPanel = new JPanel(new BorderLayout());
        statusPanel.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));
        statusLabel = new javax.swing.JLabel("Bereit.");
        statusPanel.add(statusLabel, BorderLayout.WEST);
        add(statusPanel, BorderLayout.SOUTH);

        treePopupMenu = new JPopupMenu();
        openInFinderItem = new JMenuItem("Im Finder öffnen");
        openInFinderItem.addActionListener(e -> {
            DirectoryNode selected = getSelectedDirectoryNode();
            if (selected != null && openInFinderHandler != null) {
                openInFinderHandler.accept(selected);
            }
        });
        treePopupMenu.add(openInFinderItem);

        directoryTree.addMouseListener(new MouseAdapter() {
            private void maybeShowPopup(MouseEvent event) {
                if (!event.isPopupTrigger()) {
                    return;
                }
                TreePath path = directoryTree.getPathForLocation(event.getX(), event.getY());
                if (path == null) {
                    return;
                }
                directoryTree.setSelectionPath(path);
                DirectoryNode node = getSelectedDirectoryNode();
                openInFinderItem.setEnabled(node != null && node.getDirectoryPath() != null);
                treePopupMenu.show(directoryTree, event.getX(), event.getY());
            }

            @Override
            public void mousePressed(MouseEvent event) {
                maybeShowPopup(event);
            }

            @Override
            public void mouseReleased(MouseEvent event) {
                maybeShowPopup(event);
            }
        });

        setSize(new Dimension(1200, 700));
        setLocationRelativeTo(null);
    }

    public javax.swing.tree.DefaultMutableTreeNode getRootNode() {
        return rootNode;
    }

    public DefaultTreeModel getTreeModel() {
        return treeModel;
    }

    public JTree getDirectoryTree() {
        return directoryTree;
    }

    public DefaultListModel<FileListEntry> getFileListModel() {
        return fileListModel;
    }

    public JList<FileListEntry> getFileList() {
        return fileList;
    }

    public void addTreeSelectionListener(TreeSelectionListener listener) {
        directoryTree.addTreeSelectionListener(listener);
    }

    public void addTreeMouseListener(MouseAdapter adapter) {
        directoryTree.addMouseListener(adapter);
    }

    public void addFileListMouseListener(MouseAdapter adapter) {
        fileList.addMouseListener(adapter);
    }

    public void setStatusMessage(String message) {
        if (message == null) {
            return;
        }
        SwingUtilities.invokeLater(() -> {
            statusLabel.setText(message);
            statusLabel.revalidate();
            statusLabel.repaint();
        });
    }

    public void setOpenInFinderHandler(Consumer<DirectoryNode> handler) {
        this.openInFinderHandler = handler;
    }

    public DirectoryNode getSelectedDirectoryNode() {
        TreePath selection = directoryTree.getSelectionPath();
        if (selection == null) {
            return null;
        }
        Object component = selection.getLastPathComponent();
        if (component instanceof DirectoryNode node) {
            return node;
        }
        return null;
    }
}
