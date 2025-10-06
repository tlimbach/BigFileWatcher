package de.schrebergartensolutions.bigfilewatcher.util;

import de.schrebergartensolutions.bigfilewatcher.model.FileListEntry;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.attribute.BasicFileAttributes;
import java.text.DecimalFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

public final class FileSystemUtils {
    private static final DecimalFormat KB_FORMAT = new DecimalFormat("#,##0.00 KB");
    private static final DecimalFormat MB_FORMAT = new DecimalFormat("#,##0.00 MB");
    private static final DecimalFormat GB_FORMAT = new DecimalFormat("#,##0.00 GB");
    private static final List<Path> EXCLUDED_DIRECTORIES = createExcludedDirectories();
    private static final BoundedKeyRegistry VISITED_FILE_KEYS = new BoundedKeyRegistry(400_000);
    private static final long LARGE_FILE_THRESHOLD = 300L * 1024L * 1024L;
    private static final Set<String> VIDEO_EXTENSIONS = Set.of(
            "mp4",
            "m4v",
            "mov",
            "mkv",
            "avi",
            "mpg",
            "mpeg",
            "wmv",
            "flv",
            "webm"
    );
    private static final Set<String> ARCHIVE_EXTENSIONS = Set.of(
            "zip",
            "zipx",
            "rar",
            "7z"
    );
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

    private FileSystemUtils() {
    }

    public static Path[] listRoots() {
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

    public static List<FileListEntry> listFiles(Path directory) {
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

    public static boolean shouldSkip(Path path) {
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

    public static boolean isPackageDirectory(Path path) {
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

    public static boolean isLargeWatchedFile(Path path, long logicalBytes) {
        if (logicalBytes < LARGE_FILE_THRESHOLD) {
            return false;
        }
        String extension = fileExtension(path);
        if (extension.isEmpty()) {
            return false;
        }
        if (VIDEO_EXTENSIONS.contains(extension)) {
            return true;
        }
        return ARCHIVE_EXTENSIONS.contains(extension);
    }

    public static SizeInfo aggregateDirectorySize(Path directory) {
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

    public static SizeInfo sizeInfo(Path path) {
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

    public static String formatDisplayName(Path path) {
        if (path == null) {
            return "";
        }
        Path fileName = path.getFileName();
        if (fileName != null) {
            return fileName.toString();
        }
        return path.toString();
    }

    public static String formatSize(long bytes) {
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

    public static String formatSizePair(long allocatedBytes, long logicalBytes) {
        if (allocatedBytes == logicalBytes) {
            return formatSize(allocatedBytes);
        }
        return formatSize(allocatedBytes) + " belegt / " + formatSize(logicalBytes) + " logisch";
    }

    public static void resetDuplicateTracking() {
        VISITED_FILE_KEYS.clear();
    }

    private static String fileExtension(Path path) {
        if (path == null) {
            return "";
        }
        Path fileName = path.getFileName();
        if (fileName == null) {
            return "";
        }
        String name = fileName.toString();
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase();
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

    public record SizeInfo(long logicalDisplay, long allocatedDisplay, long logicalContribution, long allocatedContribution) {
        public static SizeInfo zero() {
            return new SizeInfo(0L, 0L, 0L, 0L);
        }
    }
}
