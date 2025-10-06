package de.schrebergartensolutions.bigfilewatcher.util;

import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Bounded, thread-safe registry that keeps track of already processed paths while keeping memory under control.
 */
public final class BoundedKeyRegistry {
    private final ConcurrentHashMap<Object, Boolean> entries = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<Object> order = new ConcurrentLinkedQueue<>();
    private final int maxEntries;

    public BoundedKeyRegistry(int maxEntries) {
        this.maxEntries = Math.max(1, maxEntries);
    }

    public boolean recordVisit(Object keyCandidate, Path fallbackPath) {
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

    public void clear() {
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
