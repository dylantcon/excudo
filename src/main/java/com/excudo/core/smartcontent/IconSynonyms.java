package com.excudo.core.smartcontent;

import java.util.List;
import java.util.Map;

/**
 * Everyday words for things the icon sets name differently. The search
 * matches icon names, so "padlock" finds nothing where the icon is called
 * "lock". Used only when a word finds nothing as written. Each entry was
 * checked against the sets: the word has no match in any, the other name does.
 */
final class IconSynonyms {

    private IconSynonyms() {}

    private static final Map<String, List<String>> NAMES = Map.ofEntries(
        Map.entry("padlock", List.of("lock")),
        Map.entry("magnifier", List.of("search")),
        Map.entry("magnifying glass", List.of("search")),
        Map.entry("checkmark", List.of("check")),
        Map.entry("tickmark", List.of("check")),
        Map.entry("parcel", List.of("package")),
        Map.entry("crate", List.of("package")),
        Map.entry("doorway", List.of("door")),
        Map.entry("cogwheel", List.of("settings")),
        Map.entry("microchip", List.of("memory")));

    /** Other names to search for {@code word}; empty when it has none. */
    static List<String> of(String word) {
        return word == null ? List.of() : NAMES.getOrDefault(word.trim().toLowerCase(), List.of());
    }
}
