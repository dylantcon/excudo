package com.excudo.core.themes;

import com.excudo.core.model.PPTXDocument;
import com.excudo.xml.writers.themes.ThemeXMLGenerator;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The open deck's theme as a theme definition, for save-theme: its colours
 * and fonts (from the theme part), text styles (from the master), layouts
 * with their placeholders (from the master's layouts), background and
 * whether it's dark. From the first slide master.
 */
public final class DeckThemeReader {

    private static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String P = "http://schemas.openxmlformats.org/presentationml/2006/main";
    private static final String MASTER = "ppt/slideMasters/slideMaster1.xml";
    private static final String[] COLORS = {"dk1", "lt1", "dk2", "lt2", "accent1", "accent2", "accent3", "accent4",
        "accent5", "accent6", "hlink", "folHlink"};

    /** What couldn't be carried into the definition, worth telling whoever saves it. */
    public record Result(ThemeDefinition theme, List<String> notes) {}

    private DeckThemeReader() {}

    public static Result read(PPTXDocument doc, Map<String, TextLevelStyle[]> masterStyles, String id) {
        Document master = doc.getXmlPart(MASTER);
        if (master == null) throw new IllegalArgumentException("The deck has no slide master to take a theme from");
        List<String> notes = new ArrayList<>();
        Document theme = doc.getXmlPart(related(doc, MASTER, "/theme"));
        if (theme == null) throw new IllegalArgumentException("The slide master has no theme");

        Map<String, String> colors = new LinkedHashMap<>();
        Element clrScheme = first(theme.getDocumentElement(), A, "clrScheme");
        for (String name : COLORS) {
            Element slot = clrScheme == null ? null : first(clrScheme, A, name);
            String hex = slot == null ? null : hexOf(slot);
            if (hex == null) throw new IllegalArgumentException("The theme's " + name + " colour can't be read");
            colors.put(name, hex);
        }
        Element fontScheme = first(theme.getDocumentElement(), A, "fontScheme");
        String major = typeface(fontScheme, "majorFont"), minor = typeface(fontScheme, "minorFont");

        Element root = master.getDocumentElement();
        Element clrMap = first(root, P, "clrMap");
        boolean dark = clrMap != null && "dk1".equals(clrMap.getAttribute("bg1"));
        int bgIndex = 1;
        Element bg = first(root, P, "bg");
        Element bgRef = bg == null ? null : first(bg, P, "bgRef");
        if (bgRef != null) {
            try {
                bgIndex = Math.max(1, Integer.parseInt(bgRef.getAttribute("idx")) - 1000);
            } catch (NumberFormatException ignored) {
                // keep the default
            }
        } else if (bg != null && first(bg, P, "bgPr") != null) {
            notes.add("the master's own background colour (edit-master-bg with a hex colour) isn't part of a theme; "
                + "the theme keeps its background style instead");
        }

        List<LayoutDefinition> layouts = new ArrayList<>();
        Map<String, long[]> masterPlaceholders = placeholderBoxes(root);
        for (String layoutPart : relatedAll(doc, MASTER, "/slideLayout")) {
            Document layout = doc.getXmlPart(layoutPart);
            if (layout != null) layouts.add(layout(layout, layoutPart, masterPlaceholders));
        }

        String name = theme.getDocumentElement().getAttribute("name");
        ThemeDefinition def = ThemeDefinition.builder(id)
            .displayName(name == null || name.isBlank() ? id : name)
            .colorScheme(colors)
            .majorFont(major != null ? major : "Calibri")
            .minorFont(minor != null ? minor : "Calibri")
            .titleStyle(orEmpty(masterStyles.get("titleStyle")))
            .bodyStyle(orEmpty(masterStyles.get("bodyStyle")))
            .otherStyle(orEmpty(masterStyles.get("otherStyle")))
            .layouts(layouts)
            .backgroundFillIndex(bgIndex)
            .darkBackground(dark)
            .build();
        return new Result(def, notes);
    }

    private static LayoutDefinition layout(Document layout, String part, Map<String, long[]> masterBoxes) {
        Element root = layout.getDocumentElement();
        Element cSld = first(root, P, "cSld");
        String name = cSld != null ? cSld.getAttribute("name") : "";
        LayoutDefinition.LayoutType type = LayoutDefinition.LayoutType.BLANK;
        for (LayoutDefinition.LayoutType t : LayoutDefinition.LayoutType.values()) {
            if (root.getAttribute("type").equals(ThemeXMLGenerator.getLayoutTypeAttribute(t))) type = t;
        }
        List<PlaceholderDefinition> placeholders = new ArrayList<>();
        NodeList shapes = root.getElementsByTagNameNS(P, "sp");
        for (int i = 0; i < shapes.getLength(); i++) {
            Element sp = (Element) shapes.item(i);
            Element ph = first(sp, P, "ph");
            if (ph == null) continue;
            String phType = ph.getAttribute("type").isEmpty() ? "body" : ph.getAttribute("type");
            Integer idx = ph.getAttribute("idx").isEmpty() ? null : Integer.valueOf(ph.getAttribute("idx"));
            long[] box = boxOf(sp);
            if (box == null) box = masterBoxes.get(phType);
            if (box == null) continue; // nowhere to put it
            placeholders.add(new PlaceholderDefinition(phType, idx, box[0], box[1], box[2], box[3]));
        }
        String id = part.substring(part.lastIndexOf('/') + 1).replace(".xml", "");
        return new LayoutDefinition(id, name, type, placeholders, "1".equals(root.getAttribute("preserve")));
    }

    /** Each master placeholder's box, by type: where a layout placeholder without one of its own sits. */
    private static Map<String, long[]> placeholderBoxes(Element master) {
        Map<String, long[]> out = new LinkedHashMap<>();
        NodeList shapes = master.getElementsByTagNameNS(P, "sp");
        for (int i = 0; i < shapes.getLength(); i++) {
            Element sp = (Element) shapes.item(i);
            Element ph = first(sp, P, "ph");
            long[] box = boxOf(sp);
            if (ph != null && box != null) out.putIfAbsent(ph.getAttribute("type").isEmpty() ? "body" : ph.getAttribute("type"), box);
        }
        return out;
    }

    private static long[] boxOf(Element sp) {
        Element off = null, ext = null;
        NodeList xfrms = sp.getElementsByTagNameNS(A, "xfrm");
        if (xfrms.getLength() == 0) return null;
        Element xfrm = (Element) xfrms.item(0);
        off = first(xfrm, A, "off");
        ext = first(xfrm, A, "ext");
        if (off == null || ext == null) return null;
        return new long[] {Long.parseLong(off.getAttribute("x")), Long.parseLong(off.getAttribute("y")),
            Long.parseLong(ext.getAttribute("cx")), Long.parseLong(ext.getAttribute("cy"))};
    }

    private static String hexOf(Element slot) {
        for (Node n = slot.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element c)) continue;
            if ("srgbClr".equals(c.getLocalName())) return c.getAttribute("val").toUpperCase(java.util.Locale.ROOT);
            if ("sysClr".equals(c.getLocalName()) && c.hasAttribute("lastClr")) {
                return c.getAttribute("lastClr").toUpperCase(java.util.Locale.ROOT);
            }
        }
        return null;
    }

    private static String typeface(Element fontScheme, String which) {
        Element font = fontScheme == null ? null : first(fontScheme, A, which);
        Element latin = font == null ? null : first(font, A, "latin");
        return latin == null || latin.getAttribute("typeface").isBlank() ? null : latin.getAttribute("typeface");
    }

    private static TextLevelStyle[] orEmpty(TextLevelStyle[] styles) {
        return styles == null ? new TextLevelStyle[0] : styles;
    }

    /** The part {@code from} relates to whose type ends with {@code typeSuffix}. */
    private static String related(PPTXDocument doc, String from, String typeSuffix) {
        List<String> all = relatedAll(doc, from, typeSuffix);
        return all.isEmpty() ? null : all.get(0);
    }

    private static List<String> relatedAll(PPTXDocument doc, String from, String typeSuffix) {
        int slash = from.lastIndexOf('/');
        String dir = from.substring(0, slash);
        Document rels = doc.getXmlPart(dir + "/_rels/" + from.substring(slash + 1) + ".rels");
        List<String> out = new ArrayList<>();
        if (rels == null) return out;
        NodeList rs = rels.getElementsByTagNameNS("*", "Relationship");
        for (int i = 0; i < rs.getLength(); i++) {
            Element r = (Element) rs.item(i);
            if (!r.getAttribute("Type").endsWith(typeSuffix)) continue;
            java.nio.file.Path target = java.nio.file.Path.of(dir).resolve(r.getAttribute("Target")).normalize();
            out.add(target.toString().replace('\\', '/'));
        }
        out.sort(java.util.Comparator.comparingInt(DeckThemeReader::numberIn));
        return out;
    }

    private static int numberIn(String part) {
        String digits = part.replaceAll("\\D+", "");
        return digits.isEmpty() ? 0 : Integer.parseInt(digits.substring(Math.max(0, digits.length() - 6)));
    }

    private static Element first(Element parent, String ns, String local) {
        if (parent == null) return null;
        NodeList l = parent.getElementsByTagNameNS(ns, local);
        return l.getLength() == 0 ? null : (Element) l.item(0);
    }
}
