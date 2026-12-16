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
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;

/**
 * A deck's library (components and slide scripts), kept as a custom XML
 * part: the place Office documents keep data of their own (VBA's
 * CustomXMLParts), which PowerPoint keeps when it opens, edits and saves the
 * file. One part, customXml/itemN.xml, its root {@code <library>} in
 * {@link #NS}, with its itemPropsN.xml naming that namespace, related from
 * the presentation as PowerPoint writes it. A library file is the same XML.
 * Components and slide scripts share one set of names.
 */
public final class LibraryStore {

    /** The namespace of the library part (and of a library file). */
    public static final String NS = "urn:excudo:library:1";

    static final String CUSTOM_XML_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/customXml";
    static final String PROPS_REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships/customXmlProps";
    static final String PROPS_TYPE = "application/vnd.openxmlformats-officedocument.customXmlProperties+xml";
    static final String DS = "http://schemas.openxmlformats.org/officeDocument/2006/customXml";
    static final String PKG_RELS = "http://schemas.openxmlformats.org/package/2006/relationships";

    private LibraryStore() {}

    /** What a library holds, each kind by name. */
    public record Library(Map<String, ComponentDefinition> components, Map<String, StoredScript> scripts) {
        public boolean isEmpty() {
            return components.isEmpty() && scripts.isEmpty();
        }

        /** Every entry, components first, each kind by name. */
        public Map<String, LibraryEntry> all() {
            Map<String, LibraryEntry> out = new LinkedHashMap<>(components);
            out.putAll(scripts);
            return out;
        }

        public LibraryEntry entry(String name) {
            return all().get(LibraryEntry.normalizeName(name));
        }

        /**
         * {@code chosen} and, recursively, the components they use that this
         * library has. Names it doesn't have go in {@code missing}.
         */
        public List<LibraryEntry> withWhatTheyUse(Collection<? extends LibraryEntry> chosen, java.util.Set<String> missing) {
            Map<String, LibraryEntry> out = new LinkedHashMap<>();
            List<LibraryEntry> todo = new ArrayList<>(chosen);
            while (!todo.isEmpty()) {
                LibraryEntry e = todo.remove(0);
                if (out.putIfAbsent(e.name(), e) != null) continue;
                for (String c : e.uses()) {
                    ComponentDefinition d = components.get(c);
                    if (d != null) todo.add(d);
                    else missing.add(c);
                }
            }
            return new ArrayList<>(out.values());
        }
    }

    /** The deck's library. */
    public static Library read(PPTXDocument doc) {
        String part = partName(doc);
        return part == null ? new Library(new TreeMap<>(), new TreeMap<>()) : read(doc.getXmlPart(part));
    }

    public static Map<String, ComponentDefinition> components(PPTXDocument doc) {
        return read(doc).components();
    }

    /** The names of the open deck's components; empty with no deck open. */
    public static java.util.Set<String> componentNames(com.excudo.core.orchestration.PPTXOrchestrator orchestrator) {
        return orchestrator.getContext().map(c -> components(c.getDocument()).keySet())
            .map(java.util.Set::copyOf).orElse(java.util.Set.of());
    }

    public static ComponentDefinition component(PPTXDocument doc, String name) {
        Map<String, ComponentDefinition> all = components(doc);
        ComponentDefinition d = all.get(ComponentDefinition.normalizeName(name));
        if (d == null) {
            throw new IllegalArgumentException("No component named '" + name + "'" + (all.isEmpty()
                ? "; define one with define-component, or bring one in with import-library"
                : "; the deck has " + String.join(", ", all.keySet())));
        }
        return d;
    }

    public static StoredScript script(PPTXDocument doc, String name) {
        Map<String, StoredScript> all = read(doc).scripts();
        StoredScript s = all.get(LibraryEntry.normalizeName(name));
        if (s == null) {
            throw new IllegalArgumentException("No slide script named '" + name + "'" + (all.isEmpty()
                ? "; store one with save-slide-script, or bring one in with import-library"
                : "; the deck has " + String.join(", ", all.keySet())));
        }
        return s;
    }

    /**
     * Add or replace an entry. A name the other kind has is refused, as is
     * an entry using a component the deck doesn't have.
     */
    public static void put(PPTXDocument doc, RelationshipManager relationships, LibraryEntry entry) throws Exception {
        Library now = read(doc);
        LibraryEntry same = now.entry(entry.name());
        if (same != null && same.getClass() != entry.getClass()) {
            throw new IllegalArgumentException(entry.name() + " is already a " + same.kind().toLowerCase(java.util.Locale.ROOT)
                + " in this deck; components and slide scripts share names, so pick another");
        }
        TreeSet<String> missing = new TreeSet<>(entry.uses());
        missing.removeAll(now.components().keySet());
        missing.remove(entry.name());
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException(entry.kind() + " " + entry.name() + " uses " + String.join(", ", missing)
                + ", which the deck doesn't have");
        }
        String part = partName(doc);
        if (part == null) part = createPart(doc, relationships);
        Document xml = doc.getXmlPart(part);
        Element root = xml.getDocumentElement();
        Element replacement = entry.toXml(xml);
        Element existing = null;
        for (Node n = root.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && entry.name().equals(e.getAttribute("name"))) existing = e;
        }
        if (existing != null) root.replaceChild(replacement, existing);
        else root.appendChild(replacement);
        doc.markDirty(part);
    }

    /** Take entries out of the library. Names it doesn't have are refused. */
    public static void remove(PPTXDocument doc, java.util.Collection<String> names) {
        String part = partName(doc);
        Library now = read(doc);
        for (String n : names) {
            if (now.entry(n) == null) {
                throw new IllegalArgumentException("The deck has no component or slide script named '" + n + "'"
                    + (now.isEmpty() ? "" : "; it has " + String.join(", ", now.all().keySet())));
            }
        }
        java.util.Set<String> gone = new java.util.HashSet<>();
        for (String n : names) gone.add(LibraryEntry.normalizeName(n));
        Element root = doc.getXmlPart(part).getDocumentElement();
        for (Node n = root.getFirstChild(); n != null; ) {
            Node next = n.getNextSibling();
            if (n instanceof Element e && gone.contains(e.getAttribute("name"))) root.removeChild(e);
            n = next;
        }
        doc.markDirty(part);
    }

    /** Parts {@link #put} can create or change, for an undo snapshot. */
    public static boolean touches(String part) {
        return part.startsWith("customXml/") || part.equals("ppt/_rels/presentation.xml.rels")
            || part.equals("[Content_Types].xml");
    }

    // ========== Library files ==========

    /** These entries as a library file: the library part's XML, on its own. */
    public static Document library(Collection<? extends LibraryEntry> entries) throws Exception {
        Document xml = newDocument();
        Element root = xml.createElementNS(NS, "library");
        xml.appendChild(root);
        for (LibraryEntry e : entries) root.appendChild(e.toXml(xml));
        return xml;
    }

    /** The library in a library file (.xml) or a deck or template (.pptx, .potx). */
    public static Library readFile(File file) throws Exception {
        if (!file.isFile()) throw new IllegalArgumentException("No file " + file);
        String lower = file.getName().toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".pptx") || lower.endsWith(".potx")) {
            return read(PPTXDocument.loadFromZip(file));
        }
        if (!lower.endsWith(".xml")) {
            throw new IllegalArgumentException("A library is an .xml file (made by export-library) or a deck "
                + "(.pptx, .potx), not " + file.getName());
        }
        Document xml = parse(java.nio.file.Files.readAllBytes(file.toPath()));
        if (!NS.equals(xml.getDocumentElement().getNamespaceURI())) {
            throw new IllegalArgumentException(file.getName() + " isn't a library (its root isn't <library xmlns=\""
                + NS + "\">)");
        }
        return read(xml);
    }

    private static Library read(Document xml) {
        Map<String, ComponentDefinition> components = new TreeMap<>();
        Map<String, StoredScript> scripts = new TreeMap<>();
        if (xml != null) {
            for (Node n = xml.getDocumentElement().getFirstChild(); n != null; n = n.getNextSibling()) {
                if (!(n instanceof Element e) || !NS.equals(e.getNamespaceURI())) continue;
                if ("component".equals(e.getLocalName())) {
                    ComponentDefinition d = ComponentDefinition.fromXml(e);
                    components.put(d.name(), d);
                } else if ("slideScript".equals(e.getLocalName())) {
                    StoredScript s = StoredScript.fromXml(e);
                    scripts.put(s.name(), s);
                }
            }
        }
        return new Library(components, scripts);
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
        // Declared on the root: the serializer doesn't add a prefix's declaration by itself
        ds.setAttributeNS("http://www.w3.org/2000/xmlns/", "xmlns:ds", DS);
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
