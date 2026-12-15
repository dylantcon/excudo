package com.excudo.core.utils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * Ids a command was issued, so its redo is issued the same ones.
 *
 * <p>Redo runs a command again. Allocators never hand an id out twice, so a
 * shape or relationship made again would get a new id, and a later command
 * naming the old one (animate shape 19, the picture at rId2) would miss it
 * when redone in turn. The invoker records what each allocator issues while a
 * command runs; on redo it replays them, and each allocator takes the next
 * recorded id of its kind if it's still free (the undo freed it, and no one
 * else can have been issued it since).
 *
 * <p>A kind names an id space: "spid" for shape ids, "rId:" plus a part name
 * for a relationships file.
 */
public final class IssuedIds {

    private static final ThreadLocal<Map<String, List<String>>> RECORDING = new ThreadLocal<>();
    private static final ThreadLocal<Map<String, Deque<String>>> REPLAY = new ThreadLocal<>();

    private IssuedIds() {}

    /** Run {@code work}; the ids issued meanwhile, by kind, in order. */
    public static Map<String, List<String>> recording(Runnable work) {
        Map<String, List<String>> outer = RECORDING.get();
        Map<String, List<String>> mine = new HashMap<>();
        RECORDING.set(mine);
        try {
            work.run();
        } finally {
            RECORDING.set(outer);
            if (outer != null) {
                mine.forEach((k, v) -> outer.computeIfAbsent(k, x -> new ArrayList<>()).addAll(v));
            }
        }
        return mine;
    }

    /** Run {@code work} with {@code ids} to be issued again, kind by kind, in order. */
    public static void replaying(Map<String, List<String>> ids, Runnable work) {
        Map<String, Deque<String>> outer = REPLAY.get();
        Map<String, Deque<String>> queues = new HashMap<>();
        ids.forEach((k, v) -> queues.put(k, new ArrayDeque<>(v)));
        REPLAY.set(queues);
        try {
            work.run();
        } finally {
            REPLAY.set(outer);
        }
    }

    /** The recorded id of this kind to issue again, if one is due and {@code free}; else null. */
    public static String replayed(String kind, Predicate<String> free) {
        Map<String, Deque<String>> queues = REPLAY.get();
        if (queues == null) return null;
        Deque<String> queue = queues.get(kind);
        if (queue == null || queue.isEmpty()) return null;
        String id = queue.poll();
        return free.test(id) ? id : null;
    }

    /** Note an id as issued, for a command being recorded. */
    public static void issued(String kind, String id) {
        Map<String, List<String>> recording = RECORDING.get();
        if (recording != null) recording.computeIfAbsent(kind, k -> new ArrayList<>()).add(id);
    }
}
