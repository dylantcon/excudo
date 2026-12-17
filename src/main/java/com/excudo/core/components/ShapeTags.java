package com.excudo.core.components;

import com.excudo.core.model.ContentTypesModel;
import com.excudo.core.model.PPTXDocument;
import com.excudo.xml.writers.RelationshipManager;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * A shape's tags, as PowerPoint keeps them (VBA's Shape.Tags): a ppt/tags
 * part per tagged shape, referenced from the shape's p:nvPr/p:custDataLst
 * through a slide relationship. Names are upper-cased, as PowerPoint does.
 * Used for what Excudo needs to remember about a shape (which component an
 * instance is) without putting it in the name people see.
 */
public final class ShapeTags {

    static final String P = "http://schemas.openxmlformats.org/presentationml/2006/main";
    static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    static final String TAGS_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/tags";
    static final String TAGS_TYPE = "application/vnd.openxmlformats-officedocument.presentationml.tags+xml";

    private ShapeTags() {}

    /** What {@link #write} added, so it can be taken away again. */
    public record Written(int slide, String partName, String relationshipId) {}

    /** The shape's tags (names upper case), empty if it has none. */
    public static Map<String, String> read(PPTXDocument doc, int slide, Element shape) {
        Map<String, String> out = new LinkedHashMap<>();
        if (doc == null || shape == null) return out;
        Element ref = tagsRef(shape);
        if (ref == null) return out;
        String part = partFor(doc, slide, ref.getAttributeNS(R, "id"));
        Document tags = part == null ? null : doc.getXmlPart(part);
        if (tags == null) return out;
        NodeList all = tags.getElementsByTagNameNS(P, "tag");
        for (int i = 0; i < all.getLength(); i++) {
            Element t = (Element) all.item(i);
            out.put(t.getAttribute("name"), t.getAttribute("val"));
        }
        return out;
    }

    /**
     * Set one tag, keeping the shape's others: into its tags part, or a new
     * one if it has none. A null value removes the tag, and the part with it
     * when it was the last.
     */
    public static void set(PPTXDocument doc, RelationshipManager relationships, int slide, Element shape,
                           String name, String value) throws Exception {
        String key = name.toUpperCase(Locale.ROOT);
        Element ref = tagsRef(shape);
        if (ref == null) {
            if (value != null) write(doc, relationships, slide, shape, Map.of(key, value));
            return;
        }
        String rid = ref.getAttributeNS(R, "id");
        String part = partFor(doc, slide, rid);
        Document tags = part == null ? null : doc.getXmlPart(part);
        if (tags == null) throw new IllegalStateException("the shape's tags part is missing");
        Element list = tags.getDocumentElement();
        Element existing = null;
        int count = 0;
        NodeList all = tags.getElementsByTagNameNS(P, "tag");
        for (int i = 0; i < all.getLength(); i++) {
            count++;
            if (key.equals(((Element) all.item(i)).getAttribute("name"))) existing = (Element) all.item(i);
        }
        if (value == null) {
            if (existing == null) return;
            if (count == 1) {
                remove(doc, relationships, new Written(slide, part, rid), shape);
                return;
            }
            list.removeChild(existing);
        } else {
            if (existing == null) {
                existing = tags.createElementNS(P, "p:tag");
                existing.setAttribute("name", key);
                list.appendChild(existing);
            }
            existing.setAttribute("val", value);
        }
        doc.markDirty(part);
    }

    /** Give a shape that has no tags these ones: a new part, its relationship and content type, and the reference. */
    public static Written write(PPTXDocument doc, RelationshipManager relationships, int slide, Element shape,
                                Map<String, String> tags) throws Exception {
        if (tagsRef(shape) != null) throw new IllegalStateException("the shape already has tags");
        int n = 1;
        while (doc.hasPart("ppt/tags/tag" + n + ".xml")) n++;
        String partName = "ppt/tags/tag" + n + ".xml";
        javax.xml.parsers.DocumentBuilderFactory f = javax.xml.parsers.DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        Document part = f.newDocumentBuilder().newDocument();
        Element list = part.createElementNS(P, "p:tagLst");
        list.setAttributeNS("http://www.w3.org/2000/xmlns/", "xmlns:p", P);
        part.appendChild(list);
        for (Map.Entry<String, String> e : tags.entrySet()) {
            Element tag = part.createElementNS(P, "p:tag");
            tag.setAttribute("name", e.getKey().toUpperCase(Locale.ROOT));
            tag.setAttribute("val", e.getValue());
            list.appendChild(tag);
        }
        doc.putXmlPart(partName, part);
        ContentTypesModel types = doc.getContentTypes();
        types.addOverride("/" + partName, TAGS_TYPE);
        doc.markContentTypesDirty();
        String rid = relationships.addMediaRelationship(slide, TAGS_REL, "../tags/tag" + n + ".xml");

        // p:custDataLst goes after the placeholder and media elements, before extLst
        Element nvPr = nvPr(shape);
        Element cust = shape.getOwnerDocument().createElementNS(P, "p:custDataLst");
        Element ref = shape.getOwnerDocument().createElementNS(P, "p:tags");
        ref.setAttributeNS(R, "r:id", rid);
        cust.appendChild(ref);
        Node extLst = null;
        for (Node c = nvPr.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element e && "extLst".equals(e.getLocalName())) extLst = e;
        }
        nvPr.insertBefore(cust, extLst);
        doc.markSlideDirty(slide);
        return new Written(slide, partName, rid);
    }

    /** Undo {@link #write}: the part, its content type and relationship, and the shape's reference if it's still there. */
    public static void remove(PPTXDocument doc, RelationshipManager relationships, Written w, Element shape) throws Exception {
        if (shape != null) {
            Element ref = tagsRef(shape);
            if (ref != null) {
                Node cust = ref.getParentNode();
                cust.getParentNode().removeChild(cust);
            }
        }
        relationships.removeRelationship(w.slide(), w.relationshipId());
        Document ct = doc.getContentTypesDoc();
        NodeList overrides = ct.getElementsByTagNameNS("*", "Override");
        for (int i = overrides.getLength() - 1; i >= 0; i--) {
            Element o = (Element) overrides.item(i);
            if (("/" + w.partName()).equals(o.getAttribute("PartName"))) o.getParentNode().removeChild(o);
        }
        doc.markContentTypesDirty();
        doc.removeXmlPart(w.partName());
        doc.markSlideDirty(w.slide());
    }

    /**
     * Give copied slide relationships tags parts of their own. PowerPoint
     * won't open a file where two shapes use one tags part, so a copied slide
     * can't share the original's.
     */
    public static void ownCopies(PPTXDocument doc, Document slideRels) {
        if (slideRels == null) return;
        NodeList rs = slideRels.getElementsByTagNameNS("*", "Relationship");
        for (int i = 0; i < rs.getLength(); i++) {
            Element r = (Element) rs.item(i);
            if (!TAGS_REL.equals(r.getAttribute("Type"))) continue;
            Document original = doc.getXmlPart("ppt/" + r.getAttribute("Target").replaceFirst("^\\.\\./", ""));
            if (original == null) continue;
            int n = 1;
            while (doc.hasPart("ppt/tags/tag" + n + ".xml")) n++;
            doc.putXmlPart("ppt/tags/tag" + n + ".xml", (Document) original.cloneNode(true));
            doc.getContentTypes().addOverride("/ppt/tags/tag" + n + ".xml", TAGS_TYPE);
            doc.markContentTypesDirty();
            r.setAttribute("Target", "../tags/tag" + n + ".xml");
        }
    }

    /**
     * Take a slide's tags parts out of the file, for deleting the slide, and
     * return them for {@link #putBack}.
     */
    public static Map<String, Document> takeOut(PPTXDocument doc, int slide) {
        Map<String, Document> out = partsOf(doc, slide);
        // One another slide uses too (a file made before copies got their own) stays
        for (int other : doc.getSlideNumbers()) {
            if (other != slide) out.keySet().removeAll(partsOf(doc, other).keySet());
        }
        for (String part : out.keySet()) {
            doc.getContentTypes().removeOverride("/" + part);
            doc.removeXmlPart(part);
        }
        if (!out.isEmpty()) doc.markContentTypesDirty();
        return out;
    }

    /** The tags parts a slide's shapes use. */
    public static Map<String, Document> partsOf(PPTXDocument doc, int slide) {
        Map<String, Document> out = new LinkedHashMap<>();
        Document rels = doc.getXmlPart("ppt/slides/_rels/slide" + slide + ".xml.rels");
        if (rels == null) return out;
        NodeList rs = rels.getElementsByTagNameNS("*", "Relationship");
        for (int i = 0; i < rs.getLength(); i++) {
            Element r = (Element) rs.item(i);
            if (!TAGS_REL.equals(r.getAttribute("Type"))) continue;
            String part = "ppt/" + r.getAttribute("Target").replaceFirst("^\\.\\./", "");
            if (doc.getXmlPart(part) != null) out.put(part, doc.getXmlPart(part));
        }
        return out;
    }

    /** The parts {@link #takeOut} (or a delete) removed, back in the file. */
    public static void putBack(PPTXDocument doc, Map<String, Document> parts) {
        for (Map.Entry<String, Document> e : parts.entrySet()) {
            if (doc.hasPart(e.getKey())) continue;
            doc.putXmlPart(e.getKey(), e.getValue());
            doc.getContentTypes().addOverride("/" + e.getKey(), TAGS_TYPE);
            doc.markContentTypesDirty();
        }
    }

    /**
     * After a shape was duplicated on its slide: each tagged shape in the copy
     * (itself or inside it) gets a tags part of its own with the same tags, or
     * none when {@code keep} is false.
     */
    public static void separate(PPTXDocument doc, RelationshipManager relationships, int slide, Element copy,
                                boolean keep) throws Exception {
        java.util.List<Element> shapes = new java.util.ArrayList<>();
        shapes.add(copy);
        for (String kind : new String[] {"sp", "grpSp", "cxnSp", "pic", "graphicFrame"}) {
            NodeList inside = copy.getElementsByTagNameNS(P, kind);
            for (int i = 0; i < inside.getLength(); i++) shapes.add((Element) inside.item(i));
        }
        for (Element shape : shapes) {
            Element ref = tagsRef(shape);
            if (ref == null) continue;
            Map<String, String> tags = read(doc, slide, shape);
            Node cust = ref.getParentNode();
            cust.getParentNode().removeChild(cust);
            if (keep && !tags.isEmpty()) write(doc, relationships, slide, shape, tags);
        }
        doc.markSlideDirty(slide);
    }

    private static Element nvPr(Element shape) {
        for (Node c = shape.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element nv && nv.getLocalName() != null && nv.getLocalName().startsWith("nv")) {
                for (Node d = nv.getFirstChild(); d != null; d = d.getNextSibling()) {
                    if (d instanceof Element e && "nvPr".equals(e.getLocalName())) return e;
                }
            }
        }
        throw new IllegalStateException("the shape has no p:nvPr");
    }

    private static Element tagsRef(Element shape) {
        Element nvPr;
        try {
            nvPr = nvPr(shape);
        } catch (IllegalStateException e) {
            return null;
        }
        for (Node c = nvPr.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element cust && "custDataLst".equals(cust.getLocalName())) {
                for (Node d = cust.getFirstChild(); d != null; d = d.getNextSibling()) {
                    if (d instanceof Element e && "tags".equals(e.getLocalName())) return e;
                }
            }
        }
        return null;
    }

    private static String partFor(PPTXDocument doc, int slide, String rid) {
        Document rels = doc.getXmlPart("ppt/slides/_rels/slide" + slide + ".xml.rels");
        if (rels == null) return null;
        NodeList rs = rels.getElementsByTagNameNS("*", "Relationship");
        for (int i = 0; i < rs.getLength(); i++) {
            Element r = (Element) rs.item(i);
            if (rid.equals(r.getAttribute("Id"))) {
                return "ppt/" + r.getAttribute("Target").replaceFirst("^\\.\\./", "");
            }
        }
        return null;
    }
}
