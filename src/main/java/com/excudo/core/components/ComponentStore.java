package com.excudo.core.components;

import com.excudo.core.model.PPTXDocument;
import com.excudo.xml.writers.RelationshipManager;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Component definitions kept in the deck as a custom XML part: the place
 * Office documents keep data of their own (VBA's CustomXMLParts), which
 * PowerPoint keeps when it opens, edits and saves the file. One part,
 * customXml/itemN.xml, its root {@code <components>} in {@link #NS}, with
 * its itemPropsN.xml naming that namespace, related from the presentation
 * as PowerPoint writes it. A component library file is the same XML.
 */
public final class ComponentStore {

    /** The namespace of the components part (and of a library file). */
    public static final String NS = "urn:excudo:components:1";

    static final String CUSTOM_XML_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/customXml";
    static final String PROPS_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/customXmlProps";
    static final String PROPS_TYPE = "application/vnd.openxmlformats-officedocument.customXmlProperties+xml";
    static final String DS = "http://schemas.openxmlformats.org/officeDocument/2006/customXml";
    static final String PKG_RELS = "http://schemas.openxmlformats.org/package/2006/relationships";

    private ComponentStore() {}

    /** The deck's components, by name. */
    public static Map<String, ComponentDefinition> list(PPTXDocument doc) {
        String part = partName(doc);
        return part == null ? new TreeMap<>() : read(doc.getXmlPart(part));
    }

    public static ComponentDefinition get(PPTXDocument doc, String name) {
        Map<String, ComponentDefinition> all = list(doc);
        ComponentDefinition d = all.get(ComponentDefinition.normalizeName(name));
        if (d == null) {
            throw new IllegalArgumentException("No component named '" + name + "'" + (all.isEmpty()
                ? "; define one with define-component, or bring one in with import-components"
                : "; the deck has " + String.join(", ", all.keySet())));
        }
        return d;
    }

    /** Add or replace a definition. */
    public static void put(PPTXDocument doc, RelationshipManager relationships, ComponentDefinition def) throws Exception {
        String part = partName(doc);
        if (part == null) part = createPart(doc, relationships);
        Document xml = doc.getXmlPart(part);
        Element root = xml.getDocumentElement();
        Element replacement = def.toXml(xml);
        Element existing = null;
        for (Node n = root.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && "component".equals(e.getLocalName()) && def.name().equals(e.getAttribute("name"))) {
                existing = e;
            }
        }
        if (existing != null) root.replaceChild(replacement, existing);
        else root.appendChild(replacement);
        doc.markDirty(part);
    }

    /** Parts {@link #put} can create or change, for an undo snapshot. */
    public static boolean touches(String part) {
        return part.startsWith("customXml/") || part.equals("ppt/_rels/presentation.xml.rels")
            || part.equals("[Content_Types].xml");
    }

    // ========== Library files ==========

    /** These definitions as a library: the components part's XML, on its own. */
    public static Document library(Collection<ComponentDefinition> defs) throws Exception {
        Document xml = newDocument();
        Element root = xml.createElementNS(NS, "components");
        xml.appendChild(root);
        for (ComponentDefinition d : defs) root.appendChild(d.toXml(xml));
        return xml;
    }

    /** The definitions in a library file (.xml) or a deck or template (.pptx, .potx). */
    public static Map<String, ComponentDefinition> readFile(File file) throws Exception {
        if (!file.isFile()) throw new IllegalArgumentException("No file " + file);
        String lower = file.getName().toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".pptx") || lower.endsWith(".potx")) {
            return list(PPTXDocument.loadFromZip(file));
        }
        if (!lower.endsWith(".xml")) {
            throw new IllegalArgumentException("Components come from a library (.xml, made by export-components) "
                + "or a deck (.pptx, .potx), not " + file.getName());
        }
        Document xml = parse(java.nio.file.Files.readAllBytes(file.toPath()));
        if (!NS.equals(xml.getDocumentElement().getNamespaceURI())) {
            throw new IllegalArgumentException(file.getName() + " isn't a component library (its root isn't <components xmlns=\""
                + NS + "\">)");
        }
        return read(xml);
    }

    private static Map<String, ComponentDefinition> read(Document xml) {
        Map<String, ComponentDefinition> out = new TreeMap<>();
        if (xml == null) return out;
        NodeList all = xml.getElementsByTagNameNS(NS, "component");
        for (int i = 0; i < all.getLength(); i++) {
            ComponentDefinition d = ComponentDefinition.fromXml((Element) all.item(i));
            out.put(d.name(), d);
        }
        return out;
    }

    // ========== The custom XML part ==========

    /** The custom XML part whose root is in our namespace, or null. */
    private static String partName(PPTXDocument doc) {
        for (String name : doc.getPartNamesByPrefix("customXml/")) {
            if (!name.matches("customXml/item\\d+\\.xml")) continue;
            Document xml = doc.getXmlPart(name);
            if (xml != null && xml.getDocumentElement() != null && NS.equals(xml.getDocumentElement().getNamespaceURI())) {
                return name;
            }
        }
        return null;
    }

    /** customXml/itemN.xml, its itemPropsN.xml and rels, its content type, and the presentation's relationship to it. */
    private static String createPart(PPTXDocument doc, RelationshipManager relationships) throws Exception {
        int n = 1;
        while (doc.hasPart("customXml/item" + n + ".xml") || doc.hasPart("customXml/itemProps" + n + ".xml")) n++;
        String item = "customXml/item" + n + ".xml";
        String props = "customXml/itemProps" + n + ".xml";

        doc.putXmlPart(item, library(List.of()));

        Document p = newDocument();
        Element ds = p.createElementNS(DS, "ds:datastoreItem");
        // An id that's the same each time this part is made, so redo makes the same file
        ds.setAttributeNS(DS, "ds:itemID", "{" + UUID.nameUUIDFromBytes((NS + item).getBytes(StandardCharsets.UTF_8))
            .toString().toUpperCase(java.util.Locale.ROOT) + "}");
        Element refs = p.createElementNS(DS, "ds:schemaRefs");
        Element ref = p.createElementNS(DS, "ds:schemaRef");
        ref.setAttributeNS(DS, "ds:uri", NS);
        refs.appendChild(ref);
        ds.appendChild(refs);
        p.appendChild(ds);
        doc.putXmlPart(props, p);

        Document rels = newDocument();
        Element rs = rels.createElementNS(PKG_RELS, "Relationships");
        Element r = rels.createElementNS(PKG_RELS, "Relationship");
        r.setAttribute("Id", "rId1");
        r.setAttribute("Type", PROPS_REL);
        r.setAttribute("Target", "itemProps" + n + ".xml");
        rs.appendChild(r);
        rels.appendChild(rs);
        doc.putXmlPart("customXml/_rels/item" + n + ".xml.rels", rels);

        // The item is plain XML: PowerPoint leaves it to the xml default
        if (!doc.getContentTypes().hasDefault("xml")) doc.getContentTypes().addDefault("xml", "application/xml");
        doc.getContentTypes().addOverride("/" + props, PROPS_TYPE);
        doc.markContentTypesDirty();

        String rid = relationships.nextUnusedPresentationRId();
        relationships.addPresentationRelationship(rid, CUSTOM_XML_REL, "../" + item);
        relationships.resyncReservedRIds();
        return item;
    }

    private static Document newDocument() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newDocumentBuilder().newDocument();
    }

    private static Document parse(byte[] bytes) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return f.newDocumentBuilder().parse(new java.io.ByteArrayInputStream(bytes));
    }
}
