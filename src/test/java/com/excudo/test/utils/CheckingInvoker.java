package com.excudo.test.utils;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.orchestration.PPTXOrchestrator;

import java.io.StringWriter;
import java.util.Map;
import java.util.TreeMap;

/**
 * A CommandInvoker for tests that checks every command it runs.
 *
 * <p>Schema: each slide the command changed is validated against ECMA-376
 * (mc:AlternateContent read as its Fallback, as a reader without the
 * extension would), and errors the command introduced fail the test. Errors
 * the slide already had (decks PowerPoint saved aren't always strict) don't.
 *
 * <p>Undo and redo, for every undoable command:
 * the deck is snapshotted (every XML part), the command runs, then it is
 * undone (the deck must match the snapshot from before) and redone (it must
 * match the one from after). The test then carries on from the redone state,
 * so it sees what it would have without the check.
 *
 * <p>Tests that build an invoker use this one, so every command any test
 * runs is held to undo and redo, not just the ones a test thought to try.
 */
public class CheckingInvoker extends CommandInvoker {

    private final PPTXOrchestrator orchestrator;

    public CheckingInvoker(PPTXOrchestrator orchestrator) {
        this.orchestrator = orchestrator;
    }

    @Override
    public void executeCommand(Command command) {
        Map<String, String> before = snapshot();
        Map<String, java.util.Set<String>> errorsBefore = schemaErrors(before);
        java.util.Set<String> brokenBefore = packageErrors();
        super.executeCommand(command);
        Map<String, String> changed = snapshot();
        if (changed != null) {
            for (String part : slidesChanged(before, changed)) {
                java.util.Set<String> now = schemaErrors(part);
                now.removeAll(errorsBefore.getOrDefault(part, java.util.Set.of()));
                if (!now.isEmpty()) {
                    throw new AssertionError("'" + command.getDescription() + "' (" + command.getClass().getSimpleName()
                        + ") left " + part + " invalid:\n  " + String.join("\n  ", now));
                }
            }
        }
        java.util.Set<String> broken = packageErrors();
        broken.removeAll(brokenBefore);
        if (!broken.isEmpty()) {
            throw new AssertionError("'" + command.getDescription() + "' (" + command.getClass().getSimpleName()
                + ") left a file PowerPoint won't open, or plays wrong:\n  " + String.join("\n  ", broken));
        }
        if (before == null || !command.isExecuted() || !command.canUndo() || !canUndo()) return;
        Map<String, String> after = snapshot();
        if (after == null) return;

        assertTrue(undo(), command, "undo did nothing");
        same(command, "undo", before, snapshot());
        assertTrue(redo(), command, "redo did nothing");
        same(command, "redo", after, snapshot());
    }

    /**
     * What the schema can't see and PowerPoint refuses to open: a tags part two
     * shapes share, two relationships with one id, a relationship to a part that isn't there, a relationship id
     * a slide uses but doesn't have, a content type for a missing part, two
     * shapes on a slide with one id. And an effect that plays as nothing: an exit
     * that never hides its shape, or an entrance that never shows it.
     */
    private java.util.Set<String> packageErrors() {
        java.util.Set<String> errors = new java.util.TreeSet<>();
        PPTXDocument doc = orchestrator.getContext().map(c -> c.getDocument()).orElse(null);
        if (doc == null) return errors;
        Map<String, String> tagsUsedBy = new java.util.HashMap<>();
        for (String part : doc.getPartNames()) {
            org.w3c.dom.Document xml = doc.getXmlPart(part);
            if (xml == null) continue;
            if (part.endsWith(".rels") && !part.equals("_rels/.rels")) {
                String dir = part.substring(0, part.indexOf("_rels/"));
                org.w3c.dom.NodeList rs = xml.getElementsByTagNameNS("*", "Relationship");
                java.util.Set<String> relIds = new java.util.HashSet<>();
                for (int i = 0; i < rs.getLength(); i++) {
                    org.w3c.dom.Element r = (org.w3c.dom.Element) rs.item(i);
                    if (!relIds.add(r.getAttribute("Id"))) errors.add(part + " has two relationships with id " + r.getAttribute("Id"));
                    if ("External".equals(r.getAttribute("TargetMode"))) continue;
                    String t = r.getAttribute("Target");
                    String target = t.startsWith("/") ? t.substring(1)
                        : java.net.URI.create("/" + dir).resolve(t.replace(" ", "%20")).getPath().substring(1);
                    if (!doc.hasPart(target)) errors.add(part + " " + r.getAttribute("Id") + " points at missing " + target);
                    if (r.getAttribute("Type").endsWith("/tags")) {
                        String other = tagsUsedBy.put(target, part + " " + r.getAttribute("Id"));
                        if (other != null) errors.add(target + " is shared");
                    }
                }
            } else if (part.equals("[Content_Types].xml")) {
                org.w3c.dom.NodeList os = xml.getElementsByTagNameNS("*", "Override");
                for (int i = 0; i < os.getLength(); i++) {
                    String name = ((org.w3c.dom.Element) os.item(i)).getAttribute("PartName").substring(1);
                    if (!doc.hasPart(name)) errors.add("a content type for missing " + name);
                }
            } else if (isSlide(part)) {
                java.util.Set<String> ids = new java.util.HashSet<>(), refs = new java.util.HashSet<>();
                org.w3c.dom.NodeList all = xml.getElementsByTagNameNS("*", "*");
                org.w3c.dom.Document rels = doc.getXmlPart(part.replace("slides/", "slides/_rels/") + ".rels");
                java.util.Set<String> have = new java.util.HashSet<>();
                if (rels != null) {
                    org.w3c.dom.NodeList rs = rels.getElementsByTagNameNS("*", "Relationship");
                    for (int i = 0; i < rs.getLength(); i++) have.add(((org.w3c.dom.Element) rs.item(i)).getAttribute("Id"));
                }
                for (int i = 0; i < all.getLength(); i++) {
                    org.w3c.dom.Element e = (org.w3c.dom.Element) all.item(i);
                    if ("cNvPr".equals(e.getLocalName()) && !ids.add(e.getAttribute("id"))) {
                        errors.add(part + " has two shapes with id " + e.getAttribute("id"));
                    }
                    if ("prstGeom".equals(e.getLocalName())) {
                        // PowerPoint refuses a deck whose adjust list names some of a preset's values but not all
                        java.util.Set<String> named = new java.util.HashSet<>();
                        org.w3c.dom.NodeList gds = e.getElementsByTagNameNS("*", "gd");
                        for (int g = 0; g < gds.getLength(); g++) named.add(((org.w3c.dom.Element) gds.item(g)).getAttribute("name"));
                        String prst = e.getAttribute("prst");
                        if (!named.isEmpty() && com.excudo.core.geometry.PresetGeometryRegistry.contains(prst)) {
                            for (var g : com.excudo.core.geometry.PresetGeometryRegistry.get(prst).getAdjustDefaults()) {
                                if (!named.contains(g.name())) errors.add(part + " has a " + prst + " without " + g.name());
                            }
                        }
                    }
                    String effect = e.getAttribute("presetClass");
                    if (effect.equals("exit") || effect.equals("entr")) {
                        String ends = effect.equals("exit") ? "hidden" : "visible";
                        boolean sets = false;
                        org.w3c.dom.NodeList vals = e.getElementsByTagNameNS("*", "strVal");
                        for (int v = 0; v < vals.getLength(); v++) {
                            sets |= ends.equals(((org.w3c.dom.Element) vals.item(v)).getAttribute("val"));
                        }
                        if (!sets) errors.add(part + " has an " + effect + " effect (" + e.getAttribute("id") + ") that never makes its shape " + ends);
                    }
                    org.w3c.dom.NamedNodeMap as = e.getAttributes();
                    for (int a = 0; a < as.getLength(); a++) {
                        if (!"http://schemas.openxmlformats.org/officeDocument/2006/relationships"
                                .equals(as.item(a).getNamespaceURI())) continue;
                        String id = as.item(a).getNodeValue();
                        if (!id.isEmpty() && !have.contains(id)) errors.add(part + " uses missing relationship " + id);
                        if ("tags".equals(e.getLocalName()) && !refs.add(id)) errors.add(part + " has two shapes using tags " + id);
                    }
                }
            }
        }
        return errors;
    }

    private static boolean isSlide(String part) {
        return part.matches("ppt/slides/slide\\d+\\.xml");
    }

    private static java.util.List<String> slidesChanged(Map<String, String> before, Map<String, String> after) {
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (Map.Entry<String, String> e : after.entrySet()) {
            if (isSlide(e.getKey()) && (before == null || !e.getValue().equals(before.get(e.getKey())))) parts.add(e.getKey());
        }
        return parts;
    }

    /** Schema errors per slide part, for the slides in a snapshot. */
    private Map<String, java.util.Set<String>> schemaErrors(Map<String, String> snapshot) {
        Map<String, java.util.Set<String>> errors = new java.util.HashMap<>();
        if (snapshot == null) return errors;
        for (String part : snapshot.keySet()) {
            if (isSlide(part)) errors.put(part, schemaErrors(part));
        }
        return errors;
    }

    /** The slide's schema errors, without line numbers so the same error matches before and after. */
    private java.util.Set<String> schemaErrors(String part) {
        PPTXDocument doc = orchestrator.getContext().map(c -> c.getDocument()).orElse(null);
        org.w3c.dom.Document xml = doc == null ? null : doc.getXmlPart(part);
        java.util.Set<String> errors = new java.util.TreeSet<>();
        if (xml == null || !com.excudo.xml.validation.OOXMLSchemaValidator.isSchemaAvailable()) return errors;
        org.w3c.dom.Document copy = (org.w3c.dom.Document) xml.cloneNode(true);
        readAsFallback(copy.getDocumentElement());
        for (String e : com.excudo.xml.validation.OOXMLSchemaValidator.validate(copy).getErrors()) {
            errors.add(e.replaceAll("(?i)line -?\\d+,? ?(column -?\\d+)?:?", "").trim());
        }
        return errors;
    }

    private static final String MC = "http://schemas.openxmlformats.org/markup-compatibility/2006";

    /** Replace each mc:AlternateContent with its Fallback's children (or nothing). */
    private static void readAsFallback(org.w3c.dom.Element element) {
        java.util.List<org.w3c.dom.Element> kids = new java.util.ArrayList<>();
        for (org.w3c.dom.Node n = element.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof org.w3c.dom.Element e) kids.add(e);
        }
        for (org.w3c.dom.Element kid : kids) {
            if (MC.equals(kid.getNamespaceURI()) && "AlternateContent".equals(kid.getLocalName())) {
                for (org.w3c.dom.Node b = kid.getFirstChild(); b != null; b = b.getNextSibling()) {
                    if (b instanceof org.w3c.dom.Element branch && "Fallback".equals(branch.getLocalName())) {
                        while (branch.getFirstChild() != null) element.insertBefore(branch.getFirstChild(), kid);
                    }
                }
                element.removeChild(kid);
            } else {
                readAsFallback(kid);
            }
        }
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
