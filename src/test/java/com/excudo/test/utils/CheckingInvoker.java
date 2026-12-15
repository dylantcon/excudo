package com.excudo.test.utils;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.orchestration.PPTXOrchestrator;

import java.io.StringWriter;
import java.util.Map;
import java.util.TreeMap;

/**
 * A CommandInvoker for tests that checks every undoable command it runs:
 * the deck is snapshotted (every XML part), the command runs, then it is
 * undone (the deck must match the snapshot from before) and redone (it must
 * match the one from after). The test then carries on from the redone state,
 * so it sees what it would have without the check.
 *
 * <p>Tests that build an invoker use this one, so every command any test
 * runs is held to undo and redo, not just the ones a test thought to try.
 */
public class UndoRedoCheckingInvoker extends CommandInvoker {

    private final PPTXOrchestrator orchestrator;

    public UndoRedoCheckingInvoker(PPTXOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @Override
    public void executeCommand(Command command) {
        Map<String, String> before = snapshot();
        super.executeCommand(command);
        if (before == null || !command.isExecuted() || !command.canUndo() || !canUndo()) return;
        Map<String, String> after = snapshot();
        if (after == null) return;

        assertTrue(undo(), command, "undo did nothing");
        same(command, "undo", before, snapshot());
        assertTrue(redo(), command, "redo did nothing");
        same(command, "redo", after, snapshot());
    }

    /** Every XML part, serialized; null when there's no document to look at. */
    private Map<String, String> snapshot() {
        PPTXDocument doc = orchestrator.getContext().map(c -> c.getDocument()).orElse(null);
        if (doc == null) return null;
        Map<String, String> parts = new TreeMap<>();
        for (String name : doc.getPartNames()) {
            org.w3c.dom.Document xml = doc.getXmlPart(name);
            if (xml == null) continue;
            String text = serialize(xml);
            // Entry order means nothing in content types and relationships (OPC)
            if (name.equals("[Content_Types].xml") || name.endsWith(".rels")) text = unordered(xml);
            parts.put(name, text);
        }
        return parts;
    }

    private static void same(Command command, String step, Map<String, String> expected, Map<String, String> actual) {
        if (expected.equals(actual)) return;
        StringBuilder why = new StringBuilder(step + " of '" + command.getDescription() + "' ("
            + command.getClass().getSimpleName() + ") didn't restore the deck:");
        for (String part : union(expected, actual)) {
            String e = expected.get(part), a = actual.get(part);
            if (e != null && e.equals(a)) continue;
            why.append("\n  ").append(part).append(": ").append(where(e, a));
        }
        throw new AssertionError(why.toString());
    }

    private static java.util.Set<String> union(Map<String, String> a, Map<String, String> b) {
        java.util.Set<String> all = new java.util.TreeSet<>(a.keySet());
        all.addAll(b.keySet());
        return all;
    }

    private static String where(String expected, String actual) {
        if (expected == null) return "appeared";
        if (actual == null) return "disappeared";
        int i = 0;
        while (i < Math.min(expected.length(), actual.length()) && expected.charAt(i) == actual.charAt(i)) i++;
        int from = Math.max(0, i - 60);
        return "\n    expected: ..." + expected.substring(from, Math.min(expected.length(), i + 240))
            + "\n    actual:   ..." + actual.substring(from, Math.min(actual.length(), i + 240));
    }

    private static void assertTrue(boolean ok, Command command, String message) {
        if (!ok) throw new AssertionError(message + ": " + command.getDescription());
    }

    private static String unordered(org.w3c.dom.Document xml) {
        java.util.List<String> entries = new java.util.ArrayList<>();
        for (org.w3c.dom.Node n = xml.getDocumentElement().getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof org.w3c.dom.Element) entries.add(serialize(n));
        }
        java.util.Collections.sort(entries);
        return String.join("\n", entries);
    }

    private static String serialize(org.w3c.dom.Node xml) {
        try {
            var t = javax.xml.transform.TransformerFactory.newInstance().newTransformer();
            StringWriter w = new StringWriter();
            t.transform(new javax.xml.transform.dom.DOMSource(xml), new javax.xml.transform.stream.StreamResult(w));
            return w.toString();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
