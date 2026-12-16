package com.excudo.core.smartcontent;

import com.excudo.core.model.ContentTypesModel;
import com.excudo.core.model.MediaElement;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.utils.XMLConstants;
import com.excudo.xml.writers.RelationshipManager;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NamedNodeMap;
import org.w3c.dom.NodeList;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Recolours an icon already on a slide, from the SVG it was placed with
 * (see {@link SvgBlip}). The SVG and its PNG are written as new media parts
 * and the picture is pointed at them, so a copy of the icon elsewhere keeps
 * its colour; the old parts go once nothing uses them.
 */
public final class IconRecolorer {

    private IconRecolorer() {}

    /**
     * Recolour picture {@code spid} on the slide to {@code hex} (RRGGBB).
     *
     * @return the colour it had ("#RRGGBB"), or null if it was never recoloured
     * @throws IllegalArgumentException when there's no such picture, or it has no SVG to recolour
     */
    public static String recolor(PPTXDocument doc, RelationshipManager rels, int slideNumber, int spid, String hex)
            throws Exception {
        Document slide = doc.getSlideDocument(slideNumber);
        Element pic = SvgBlip.picture(slide, spid);
        if (pic == null) throw new IllegalArgumentException("No picture with id " + spid + " on slide " + slideNumber);
        Element blip = SvgBlip.blip(pic);
        String oldSvgRel = blip == null ? null : SvgBlip.svgRelId(blip);
        if (oldSvgRel == null) {
            throw new IllegalArgumentException("Picture " + spid + " has no SVG to recolour: it isn't an icon, or "
                + "it was placed before icons kept their SVG. Remove it and add it again with "
                + "enhanced-content and a color.");
        }
        String oldPngRel = SvgBlip.pngRelId(blip);
        String relsPart = "ppt/slides/_rels/slide" + slideNumber + ".xml.rels";
        String svgPart = targetPart(doc.getXmlPart(relsPart), oldSvgRel);
        MediaElement svgMedia = svgPart == null ? null : doc.getMediaPart(svgPart);
        if (svgMedia == null) throw new IllegalArgumentException("Picture " + spid + "'s SVG is missing from the file");

        String svg = new String(svgMedia.getData(), StandardCharsets.UTF_8);
        String previous = IconColorizer.appliedColor(svg);
        String recoloured = IconColorizer.recolor(svg, hex);
        long[] size = extent(pic);
        byte[] png = IconColorizer.toPng(recoloured, IconColorizer.pixels(size[0]), IconColorizer.pixels(size[1]));

        // New parts, so other pictures sharing the old ones keep their colour
        // Unique within the package by numbering, not a clock, so redo writes the same parts
        String stem = "icon_slide" + slideNumber + "_" + spid + "_"
            + (hex.startsWith("#") ? hex.substring(1) : hex).toUpperCase(Locale.ROOT);
        String base = stem;
        for (int n = 2; doc.hasPart("ppt/media/" + base + ".png") || doc.hasPart("ppt/media/" + base + ".svg"); n++) {
            base = stem + "_" + n;
        }
        String newPng = addMedia(doc, rels, slideNumber, base + ".png", "image/png", png);
        String newSvg = addMedia(doc, rels, slideNumber, base + ".svg", "image/svg+xml",
            recoloured.getBytes(StandardCharsets.UTF_8));

        slide = doc.getSlideDocument(slideNumber);
        pic = SvgBlip.picture(slide, spid);
        blip = SvgBlip.blip(pic);
        SvgBlip.setPngRelId(blip, newPng);
        SvgBlip.setSvgRelId(blip, newSvg);
        doc.putSlideDocument(slideNumber, slide);

        dropIfUnused(doc, rels, slideNumber, oldPngRel);
        dropIfUnused(doc, rels, slideNumber, oldSvgRel);
        return previous;
    }

    private static String addMedia(PPTXDocument doc, RelationshipManager rels, int slideNumber,
            String fileName, String mime, byte[] data) throws Exception {
        MediaElement media = new MediaElement("ppt/media/" + fileName, mime, data);
        doc.putMediaPart(media);
        ContentTypesModel ct = doc.getContentTypes();
        if (ct != null) {
            ct.ensureMediaType(media);
            doc.markContentTypesDirty();
        }
        return rels.addMediaRelationship(slideNumber, XMLConstants.RELATIONSHIP_TYPE_IMAGE, "../media/" + fileName);
    }

    /** Remove the relationship if nothing on the slide uses it, and its media part if no relationship does. */
    private static void dropIfUnused(PPTXDocument doc, RelationshipManager rels, int slideNumber, String rId)
            throws Exception {
        if (rId == null || rId.isEmpty() || referenced(doc.getSlideDocument(slideNumber), rId)) return;
        String relsPart = "ppt/slides/_rels/slide" + slideNumber + ".xml.rels";
        String part = targetPart(doc.getXmlPart(relsPart), rId);
        rels.removeMediaRelationship(slideNumber, rId);
        if (part != null && !anyRelationshipTargets(doc, part)) doc.removeMediaPart(part);
    }

    private static boolean referenced(Document slide, String rId) {
        NodeList all = slide.getElementsByTagNameNS("*", "*");
        for (int i = 0; i < all.getLength(); i++) {
            NamedNodeMap attrs = all.item(i).getAttributes();
            for (int a = 0; a < attrs.getLength(); a++) {
                if (XMLConstants.RELATIONSHIPS_NS.equals(attrs.item(a).getNamespaceURI())
                        && rId.equals(attrs.item(a).getNodeValue())) return true;
            }
        }
        return false;
    }

    private static boolean anyRelationshipTargets(PPTXDocument doc, String part) {
        for (String name : doc.getPartNames()) {
            if (!name.endsWith(".rels")) continue;
            Document relsDoc = doc.getXmlPart(name);
            if (relsDoc == null) continue;
            String sourceFolder = name.replaceFirst("_rels/[^/]+$", "");
            NodeList list = relsDoc.getElementsByTagNameNS("*", "Relationship");
            for (int i = 0; i < list.getLength(); i++) {
                Element rel = (Element) list.item(i);
                if (part.equals(resolve(sourceFolder, rel.getAttribute("Target")))) return true;
            }
        }
        return false;
    }

    /** The part a slide relationship points at, or null. */
    private static String targetPart(Document relsDoc, String rId) {
        if (relsDoc == null) return null;
        NodeList list = relsDoc.getElementsByTagNameNS("*", "Relationship");
        for (int i = 0; i < list.getLength(); i++) {
            Element rel = (Element) list.item(i);
            if (rId.equals(rel.getAttribute("Id"))) return resolve("ppt/slides/", rel.getAttribute("Target"));
        }
        return null;
    }

    private static long[] extent(Element pic) {
        NodeList exts = pic.getElementsByTagNameNS(XMLConstants.DRAWING_NS, "ext");
        for (int i = 0; i < exts.getLength(); i++) {
            Element ext = (Element) exts.item(i);
            if (ext.hasAttribute("cx")) {
                try {
                    return new long[] {Long.parseLong(ext.getAttribute("cx")), Long.parseLong(ext.getAttribute("cy"))};
                } catch (NumberFormatException ignored) {}
            }
        }
        return new long[] {com.excudo.core.model.units.Emu.PER_INCH, com.excudo.core.model.units.Emu.PER_INCH}; // 1in square
    }

    private static String resolve(String folder, String target) {
        if (target.startsWith("/")) return target.substring(1);
        java.util.Deque<String> parts = new java.util.ArrayDeque<>();
        for (String seg : (folder + target).split("/")) {
            if (seg.equals("..")) { if (!parts.isEmpty()) parts.removeLast(); }
            else if (!seg.isEmpty() && !seg.equals(".")) parts.addLast(seg);
        }
        return String.join("/", parts);
    }
}
