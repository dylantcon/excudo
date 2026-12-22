package com.excudo.core.smartcontent;

import java.util.Map;
import java.util.Optional;

/**
 * Everyday words for things Material Symbols, the icon set searched first,
 * names differently: its server rack is "dns", its person "person". The
 * search matches icon names, so "padlock" found nothing, and "server" found
 * "server-person", an ID badge. Used when the set has no icon named the word
 * itself. Each entry was checked against the set: it has no icon of the
 * word's name, it has one of the other name, and that one was looked at.
 */
final class IconSynonyms {

    private IconSynonyms() {}

    private static final Map<String, String> NAMES = Map.ofEntries(
        // People
        Map.entry("user", "person"), Map.entry("customer", "person"), Map.entry("employee", "badge"),
        Map.entry("worker", "engineering"), Map.entry("manager", "supervisor-account"), Map.entry("team", "groups"),
        Map.entry("people", "groups"), Map.entry("meeting", "groups"), Map.entry("student", "school"),
        Map.entry("teacher", "school"), Map.entry("training", "school"), Map.entry("presentation", "co-present"),
        Map.entry("doctor", "stethoscope"),
        // Computing
        Map.entry("server", "dns"), Map.entry("client", "computer"), Map.entry("network", "lan"),
        Map.entry("gateway", "router"),
        Map.entry("laptop", "laptop-mac"), Map.entry("desktop", "desktop-windows"), Map.entry("phone", "smartphone"),
        Map.entry("browser", "web"), Map.entry("website", "language"), Map.entry("internet", "language"),
        Map.entry("bug", "bug-report"), Map.entry("test", "science"), Map.entry("deploy", "rocket-launch"),
        Map.entry("launch", "rocket-launch"), Map.entry("console", "terminal"), Map.entry("cache", "cached"),
        Map.entry("disk", "hard-disk"), Map.entry("cpu", "memory"), Map.entry("processor", "memory"),
        Map.entry("microchip", "memory"), Map.entry("container", "deployed-code"),
        Map.entry("pipeline", "conversion-path"), Map.entry("module", "view-module"),
        Map.entry("plugin", "extension"), Map.entry("layer", "layers"), Map.entry("diagram", "schema"),
        Map.entry("trigger", "bolt"), Map.entry("adapter", "electrical-services"), Map.entry("ai", "smart-toy"),
        // Documents and messages
        Map.entry("document", "description"), Map.entry("file", "draft"), Map.entry("spreadsheet", "table"),
        Map.entry("chart", "bar-chart"), Map.entry("graph", "show-chart"), Map.entry("log", "receipt-long"),
        Map.entry("audit", "fact-check"), Map.entry("certificate", "license"), Map.entry("email", "mail"),
        Map.entry("envelope", "mail"), Map.entry("message", "chat"), Map.entry("notification", "notifications"),
        Map.entry("bell", "notifications"), Map.entry("translator", "translate"),
        Map.entry("library", "local-library"),
        // Time, money and results
        Map.entry("calendar", "calendar-month"), Map.entry("clock", "schedule"), Map.entry("time", "schedule"),
        Map.entry("deadline", "timer"), Map.entry("cost", "payments"), Map.entry("payment", "payments"),
        Map.entry("budget", "account-balance-wallet"), Map.entry("bank", "account-balance"),
        Map.entry("government", "account-balance"), Map.entry("invoice", "receipt-long"),
        Map.entry("danger", "warning"), Map.entry("success", "check-circle"), Map.entry("checkmark", "check"),
        Map.entry("tickmark", "check"), Map.entry("goal", "target"), Map.entry("award", "trophy"),
        Map.entry("performance", "speed"), Map.entry("growth", "trending-up"),
        // Things
        Map.entry("padlock", "lock"), Map.entry("magnifier", "search"), Map.entry("magnifying glass", "search"),
        Map.entry("gear", "settings"), Map.entry("cogwheel", "settings"), Map.entry("tool", "build"),
        Map.entry("wrench", "build"), Map.entry("hammer", "hardware"), Map.entry("pencil", "edit"),
        Map.entry("scissors", "content-cut"), Map.entry("trash", "delete"), Map.entry("parcel", "package"),
        Map.entry("crate", "package"), Map.entry("cube", "deployed-code"), Map.entry("puzzle", "extension"),
        Map.entry("idea", "lightbulb"), Map.entry("brain", "neurology"), Map.entry("heart", "favorite"),
        Map.entry("music", "music-note"), Map.entry("video", "videocam"), Map.entry("microphone", "mic"),
        Map.entry("compass", "explore"), Map.entry("door", "door-front"), Map.entry("doorway", "door-front"),
        // Places and travel
        Map.entry("location", "location-on"), Map.entry("building", "apartment"), Map.entry("office", "apartment"),
        Map.entry("hospital", "local-hospital"), Map.entry("health", "monitor-heart"), Map.entry("law", "gavel"),
        Map.entry("truck", "local-shipping"), Map.entry("delivery", "local-shipping"),
        Map.entry("car", "directions-car"), Map.entry("bus", "directions-bus"), Map.entry("tree", "park"),
        Map.entry("sun", "sunny"), Map.entry("fire", "local-fire-department"));

    /** The icon's name in the set, as words, for what people call {@code word}; empty when it has none. */
    static Optional<String> of(String word) {
        return word == null ? Optional.empty()
            : Optional.ofNullable(NAMES.get(word.trim().toLowerCase())).map(n -> n.replace('-', ' '));
    }
}
