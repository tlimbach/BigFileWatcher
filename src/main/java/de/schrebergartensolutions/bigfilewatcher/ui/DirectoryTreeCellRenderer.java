package de.schrebergartensolutions.bigfilewatcher.ui;

import de.schrebergartensolutions.bigfilewatcher.model.DirectoryNode;

import javax.swing.JTree;
import javax.swing.tree.DefaultTreeCellRenderer;
import java.awt.Color;

public class DirectoryTreeCellRenderer extends DefaultTreeCellRenderer {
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
