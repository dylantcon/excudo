package com.excudo.xml.writers;

import com.excudo.core.model.PPTXDocument;
import com.excudo.core.model.PartNames;
import com.excudo.core.utils.XMLConstants;
import com.excudo.exceptions.XMLParsingException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.NodeList;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * The images, video and audio a slide's shapes use, and clearing up those
 * nothing uses any more. An icon has two (its PNG and its SVG), and copies
 * of a picture share theirs.
 */
public final class SlideMedia {

    private SlideMedia() {}

    /** Every relationship id used in the element, at any depth. */
    public static Set<String> relationshipIds(Element element) {
        Set<String> ids = new LinkedHashSet<>();
        addIds(element, ids);
        NodeList all = element.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) addIds((Element) all.item(i), ids);
        return ids;
    }

    private static void addIds(Element e, Set<String> ids) {
        NamedNodeMap attrs = e.getAttributes();
        for (int a = 0; a < attrs.getLength(); a++) {
            if (XMLConstants.RELATIONSHIPS_NS.equals(attrs.item(a).getNamespaceURI())
                    && !attrs.item(a).getNodeValue().isEmpty()) ids.add(attrs.item(a).getNodeValue());
        }
    }

    /**
     * Of these relationships, remove the media ones the slide no longer uses,
     * and each one's file if nothing in the deck does.
     */
    public static void dropUnused(PPTXDocument doc, RelationshipManager rels, int slideNumber, Collection<String> ids)
            throws XMLParsingException {
        Set<String> used = relationshipIds(doc.getSlideDocument(slideNumber).getDocumentElement());
        for (String id : ids) {
            if (used.contains(id) || !rels.isMediaRelationship(slideNumber, id)) continue;
            String part = PartNames.relatedById(doc, "ppt/slides/slide" + slideNumber + ".xml", id);
            rels.removeMediaRelationship(slideNumber, id);
            if (part != null && !anyRelationshipTargets(doc, part)) doc.removeMediaPart(part);
        }
    }

    private static boolean anyRelationshipTargets(PPTXDocument doc, String part) {
        for (String name : doc.getPartNames()) {
            if (!name.endsWith(".rels")) continue;
            Document relsDoc = doc.getXmlPart(name);
            if (relsDoc == null) continue;
            String source = PartNames.sourceOf(name);
            NodeList list = relsDoc.getElementsByTagNameNS("*", "Relationship");
            for (int i = 0; i < list.getLength(); i++) {
                Element rel = (Element) list.item(i);
                if (part.equals(PartNames.resolve(source, rel.getAttribute("Target")))) return true;
            }
        }
        return false;
    }
}
