package com.excudo.core.model;

import org.w3c.dom.Document;
import org.w3c.dom.Node;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * The deck's XML parts as they were, for an undo that puts them back
 * exactly: parts that changed get their content back (in the same Document,
 * so nothing holding it goes stale) and parts that appeared are removed.
 *
 * <p>For commands that reach across many parts, such as notes, which can
 * add a notes master with its theme, relationships and content types. Only
 * the parts {@code covers} accepts are kept and restored.
 */
public final class PartSnapshot {

    private final PPTXDocument document;
    private final Predicate<String> covers;
    private final Set<String> names = new TreeSet<>();
    private final Map<String, Node> roots = new HashMap<>();
    /** Media parts as they were (the bytes don't change in place; one removed since comes back). */
    private final Map<String, MediaElement> media = new HashMap<>();

    private PartSnapshot(PPTXDocument document, Predicate<String> covers) {
        this.document = document;
        this.covers = covers;
        for (String name : document.getPartNames()) {
            if (!covers.test(name)) continue;
            names.add(name);
            Document xml = document.getXmlPart(name);
            if (xml != null && xml.getDocumentElement() != null) {
                roots.put(name, xml.getDocumentElement().cloneNode(true));
            } else if (document.getMediaPart(name) != null) {
                media.put(name, document.getMediaPart(name));
            }
        }
    }

    /** The parts {@code covers} accepts, as they are now. */
    public static PartSnapshot of(PPTXDocument document, Predicate<String> covers) {
        return new PartSnapshot(document, covers);
    }

    /** What a slide's pictures bring besides their shapes: media, the slide's relationships, content types. */
    public static PartSnapshot ofPictures(PPTXDocument document, int slideNumber) {
        return new PartSnapshot(document, n -> n.equals("[Content_Types].xml")
            || n.equals("ppt/slides/_rels/slide" + slideNumber + ".xml.rels") || n.startsWith("ppt/media/"));
    }

    /** Put those parts back as they were and remove the ones added since. */
    public void restore() {
        for (Map.Entry<String, MediaElement> m : media.entrySet()) {
            if (document.getMediaPart(m.getKey()) == null) document.putMediaPart(m.getValue());
        }
        for (String name : document.getPartNames()) {
            if (!covers.test(name) || names.contains(name)) continue;
            if (document.getXmlPart(name) != null) document.removeXmlPart(name);
            else document.removeMediaPart(name);
        }
        for (Map.Entry<String, Node> e : roots.entrySet()) {
            Document xml = document.getXmlPart(e.getKey());
            if (xml == null) {
                // Removed since: put it back as a part of its own
                try {
                    javax.xml.parsers.DocumentBuilderFactory f = javax.xml.parsers.DocumentBuilderFactory.newInstance();
                    f.setNamespaceAware(true);
                    Document fresh = f.newDocumentBuilder().newDocument();
                    fresh.appendChild(fresh.importNode(e.getValue(), true));
                    document.putXmlPart(e.getKey(), fresh);
                } catch (javax.xml.parsers.ParserConfigurationException ex) {
                    throw new IllegalStateException(ex);
                }
                continue;
            }
            Node saved = xml.importNode(e.getValue(), true);
            if (xml.getDocumentElement() != null) xml.replaceChild(saved, xml.getDocumentElement());
            else xml.appendChild(saved);
            document.markDirty(e.getKey());
        }
    }
}
