package com.excudo.core.utils;

import java.io.File;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What each deck file looked like when Excudo last read or wrote it, so a
 * save can tell that someone else (PowerPoint, another agent) has written
 * the file since, rather than silently replacing their work.
 */
public final class FileStamps {

    private record Stamp(long modified, long length) {}

    private static final Map<String, Stamp> STAMPS = new ConcurrentHashMap<>();

    private FileStamps() {}

    /** Note the file as it is now: just loaded or just saved. */
    public static void remember(File file) {
        if (file == null || !file.isFile()) return;
        STAMPS.put(key(file), new Stamp(file.lastModified(), file.length()));
    }

    /**
     * Whether the file was written by someone else since we last read or
     * wrote it. False for a file we've never seen or that no longer exists.
     */
    public static boolean changedSince(File file) {
        if (file == null || !file.isFile()) return false;
        Stamp s = STAMPS.get(key(file));
        return s != null && (s.modified() != file.lastModified() || s.length() != file.length());
    }

    private static String key(File file) {
        try {
            return file.getCanonicalPath();
        } catch (java.io.IOException e) {
            return file.getAbsolutePath();
        }
    }
}
