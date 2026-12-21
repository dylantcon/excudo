package com.excudo.core.model;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Package part names and the relationships between parts: where a part's
 * .rels file is, and which part a relationship points at.
 */
public final class PartNames {

    private PartNames() {}

    /** The master a deck has when it has only one, and the one to fall back on. */
    public static final String FIRST_MASTER = "ppt/slideMasters/slideMaster1.xml";

    /** The slide's layout part, from its relationships; null if it names none. */
    public static String layoutOfSlide(PPTXDocument doc, int slideNumber) {
        return related(doc, "ppt/slides/slide" + slideNumber + ".xml",
            com.excudo.core.utils.XMLConstants.RelTypes.SLIDE_LAYOUT);
    }

    /**
     * The master the slide's layout belongs to. A deck can have several, each
     * with its own theme; the first master when the slide doesn't lead to one.
     */
    public static String masterOfSlide(PPTXDocument doc, int slideNumber) {
        String layout = layoutOfSlide(doc, slideNumber);
        String master = layout == null ? null
            : related(doc, layout, com.excudo.core.utils.XMLConstants.RelTypes.SLIDE_MASTER);
        return master != null && doc.hasPart(master) ? master : FIRST_MASTER;
    }

    /** The .rels part of {@code part}: ppt/slides/slide1.xml -> ppt/slides/_rels/slide1.xml.rels. */
    public static String relsOf(String part) {
        int slash = part.lastIndexOf('/');
        return part.substring(0, slash + 1) + "_rels/" + part.substring(slash + 1) + ".rels";
    }

    /** The part a .rels part belongs to: ppt/slides/_rels/slide1.xml.rels -> ppt/slides/slide1.xml. */
    public static String sourceOf(String relsPart) {
        return relsPart.replaceFirst("_rels/([^/]*)\\.rels$", "$1");
    }

    /**
     * The part a relationship Target of {@code fromPart} names: relative to
     * fromPart's folder, or from the package root when it starts with "/".
     * Null for an empty target.
     */
    public static String resolve(String fromPart, String target) {
        if (target == null || target.isEmpty()) return null;
        if (target.startsWith("/")) return target.substring(1);
        Deque<String> stack = new ArrayDeque<>();
        String[] base = fromPart.split("/");
        for (int i = 0; i < base.length - 1; i++) if (!base[i].isEmpty()) stack.addLast(base[i]);
        for (String seg : target.split("/")) {
            if (seg.isEmpty() || ".".equals(seg)) continue;
            if ("..".equals(seg)) { if (!stack.isEmpty()) stack.removeLast(); }
            else stack.addLast(seg);
        }
        return String.join("/", stack);
    }

    /** The part {@code fromPart}'s first relationship of {@code type} points at, or null. */
    public static String related(PPTXDocument doc, String fromPart, String type) {
        java.util.List<String> all = relatedAll(doc, fromPart, type);
        return all.isEmpty() ? null : all.get(0);
    }

    /** Every part {@code fromPart}'s relationships of {@code type} point at, in the order listed. */
    public static java.util.List<String> relatedAll(PPTXDocument doc, String fromPart, String type) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (Element r : relationships(doc, fromPart)) {
            if (type.equals(r.getAttribute("Type"))) out.add(resolve(fromPart, r.getAttribute("Target")));
        }
        out.removeIf(java.util.Objects::isNull);
        return out;
    }

    /** The part {@code fromPart}'s relationship {@code rId} points at, or null. */
    public static String relatedById(PPTXDocument doc, String fromPart, String rId) {
        return rId == null ? null : resolve(fromPart, target(doc, fromPart, "Id", rId));
    }

    private static String target(PPTXDocument doc, String fromPart, String attribute, String value) {
        for (Element r : relationships(doc, fromPart)) {
            if (value.equals(r.getAttribute(attribute)) && !r.getAttribute("Target").isEmpty()) {
                return r.getAttribute("Target");
            }
        }
        return null;
    }

    private static java.util.List<Element> relationships(PPTXDocument doc, String fromPart) {
        java.util.List<Element> out = new java.util.ArrayList<>();
        Document rels = doc.getXmlPart(relsOf(fromPart));
        if (rels == null || rels.getDocumentElement() == null) return out;
        // Every element, not getElementsByTagNameNS: rels written in memory may have no namespace
        NodeList list = rels.getDocumentElement().getElementsByTagName("*");
        for (int i = 0; i < list.getLength(); i++) {
            Element r = (Element) list.item(i);
            String name = r.getLocalName() != null ? r.getLocalName() : r.getTagName();
            if ("Relationship".equals(name)) out.add(r);
        }
        return out;
    }
}
