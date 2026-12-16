package com.excudo.core.components;

import com.excudo.core.model.ContentTypesModel;
import com.excudo.core.model.PPTXDocument;
import com.excudo.xml.writers.RelationshipManager;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Component definitions kept in the deck, as presentation tags: the store
 * PowerPoint add-ins use (VBA's Presentation.Tags), which PowerPoint keeps
 * when it saves. One tag per component, EXCUDO.COMPONENT.NAME, its value
 * the definition's JSON, in a ppt/tags part that presentation.xml points at
 * through p:custDataLst, as PowerPoint writes it.
 */
public final class ComponentStore {

    static final String P = "http://schemas.openxmlformats.org/presentationml/2006/main";
    static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    static final String TAGS_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/tags";
    static final String TAGS_TYPE = "application/vnd.openxmlformats-officedocument.presentationml.tags+xml";
    static final String PREFIX = "EXCUDO.COMPONENT.";
    static final String PRESENTATION = "ppt/presentation.xml";
    static final String PRESENTATION_RELS = "ppt/_rels/presentation.xml.rels";

    private ComponentStore() {}

    /** The deck's components, by name. */
    public static Map<String, ComponentDefinition> list(PPTXDocument doc) {
        Map<String, ComponentDefinition> out = new TreeMap<>();
        Document tags = tagsPart(doc);
        if (tags == null) return out;
        NodeList all = tags.getElementsByTagNameNS(P, "tag");
        for (int i = 0; i < all.getLength(); i++) {
            Element t = (Element) all.item(i);
            if (!t.getAttribute("name").startsWith(PREFIX)) continue;
            ComponentDefinition d = ComponentDefinition.fromJson(t.getAttribute("val"));
            out.put(d.name(), d);
        }
        return out;
    }

    public static ComponentDefinition get(PPTXDocument doc, String name) {
        ComponentDefinition d = list(doc).get(ComponentDefinition.normalizeName(name));
        if (d == null) {
            throw new IllegalArgumentException("No component named '" + name + "'" + (list(doc).isEmpty()
                ? "; define one with define-component" : "; the deck has " + String.join(", ", list(doc).keySet())));
        }
        return d;
    }

    /** Add or replace a definition. */
    public static void put(PPTXDocument doc, RelationshipManager relationships, ComponentDefinition def) throws Exception {
        Document tags = tagsPart(doc);
        if (tags == null) tags = createTagsPart(doc, relationships);
        Element list = tags.getDocumentElement();
        String key = PREFIX + def.name().toUpperCase(Locale.ROOT);
        Element tag = null;
        for (Node n = list.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && key.equals(e.getAttribute("name"))) tag = e;
        }
        if (tag == null) {
            tag = tags.createElementNS(P, "p:tag");
            tag.setAttribute("name", key);
            list.appendChild(tag);
        }
        tag.setAttribute("val", def.toJson());
        doc.markDirty(tagsPartName(doc));
    }

    // ========== The tags part ==========

    /** The presentation's tags part, or null if it has none. */
    private static Document tagsPart(PPTXDocument doc) {
        String name = tagsPartName(doc);
        return name == null ? null : doc.getXmlPart(name);
    }

    private static String tagsPartName(PPTXDocument doc) {
        Document pres = doc.getXmlPart(PRESENTATION);
        Document rels = doc.getXmlPart(PRESENTATION_RELS);
        if (pres == null || rels == null) return null;
        NodeList refs = pres.getElementsByTagNameNS(P, "tags");
        if (refs.getLength() == 0) return null;
        String rid = ((Element) refs.item(0)).getAttributeNS(R, "id");
        NodeList rs = rels.getElementsByTagNameNS("*", "Relationship");
        for (int i = 0; i < rs.getLength(); i++) {
            Element r = (Element) rs.item(i);
            if (rid.equals(r.getAttribute("Id"))) return "ppt/" + r.getAttribute("Target").replaceFirst("^\\./", "");
        }
        return null;
    }

    /** A new ppt/tags/tagN.xml with its relationship, content type and custDataLst entry. */
    private static Document createTagsPart(PPTXDocument doc, RelationshipManager relationships) throws Exception {
        int n = 1;
        while (doc.hasPart("ppt/tags/tag" + n + ".xml")) n++;
        String partName = "ppt/tags/tag" + n + ".xml";
        javax.xml.parsers.DocumentBuilderFactory f = javax.xml.parsers.DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        Document tags = f.newDocumentBuilder().newDocument();
        Element list = tags.createElementNS(P, "p:tagLst");
        list.setAttributeNS("http://www.w3.org/2000/xmlns/", "xmlns:p", P);
        tags.appendChild(list);
        doc.putXmlPart(partName, tags);

        String rid = relationships.nextUnusedPresentationRId();
        relationships.addPresentationRelationship(rid, TAGS_REL, "tags/tag" + n + ".xml");
        relationships.resyncReservedRIds();
        ContentTypesModel types = doc.getContentTypes();
        types.addOverride("/" + partName, TAGS_TYPE);
        doc.markContentTypesDirty();

        // p:custDataLst sits after notesSz/smartTags/embeddedFontLst/custShowLst/photoAlbum
        Document pres = doc.getXmlPart(PRESENTATION);
        Element root = pres.getDocumentElement();
        Element cust = null;
        for (Node c = root.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (c instanceof Element e && "custDataLst".equals(e.getLocalName())) cust = e;
        }
        if (cust == null) {
            cust = pres.createElementNS(P, "p:custDataLst");
            Node before = null;
            for (Node c = root.getFirstChild(); c != null && before == null; c = c.getNextSibling()) {
                if (c instanceof Element e && List.of("kinsoku", "defaultTextStyle", "modifyVerifier", "extLst")
                        .contains(e.getLocalName())) before = e;
            }
            root.insertBefore(cust, before);
        }
        Element ref = pres.createElementNS(P, "p:tags");
        ref.setAttributeNS(R, "r:id", rid);
        cust.appendChild(ref);
        doc.markPresentationXmlDirty();
        return tags;
    }
}
