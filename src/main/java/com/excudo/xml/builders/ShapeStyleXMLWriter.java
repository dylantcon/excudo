package com.excudo.xml.builders;

import com.excudo.core.model.*;
import com.excudo.core.utils.XMLConstants;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * Writes shape styling (fill, line, theme style ref) into OOXML DOM elements.
 *
 * Handles two distinct concerns:
 * <ul>
 *   <li>Direct overrides: {@code <a:solidFill>}, {@code <a:ln>} inside {@code <p:spPr>}</li>
 *   <li>Theme style ref: {@code <p:style>} element as sibling of {@code <p:spPr>}</li>
 * </ul>
 */
public final class ShapeStyleXMLWriter {

    private ShapeStyleXMLWriter() {}

    /**
     * Apply styling to an existing shape element.
     * Injects fill/line into spPr and appends p:style after spPr.
     *
     * @param doc       the XML document
     * @param shapeElem the {@code <p:sp>} element
     * @param style     the style to apply (null = apply defaults)
     * @param hasText   whether the shape contains text (affects default fill color)
     */
    public static void applyStyle(Document doc, Element shapeElem, ShapeStyle style, boolean hasText) {
        if (style == null) {
            style = ShapeStyle.defaultStyle();
        }

        // Find spPr to inject fill/line. Per ECMA-376 §20.1.8.x, the EG_FillProperties
        // choice under spPr is single-valued -- one fill child max. Likewise EG_LineProperties
        // permits one a:ln. Before this clear, applyStyle simply appended new children, so
        // a set-style call layered the new color over whatever the shape was created with;
        // the OLDER fill (first child) won at every read, and set-style returned OK while
        // the visual stayed unchanged. The 2026-04-22 beta logs documented this as silent-accept
        // on color overrides.
        Element spPr = findChild(shapeElem, "p:spPr");
        if (spPr != null) {
            if (style.getFill() != null) {
                removeFillChildren(spPr);
            }
            if (style.getLine() != null) {
                removeChildrenByTagName(spPr, "a:ln");
            }
            writeFill(doc, spPr, style.getFill());
            writeLine(doc, spPr, style.getLine());
            if (!style.getAdjustments().isEmpty()) writeAdjustments(doc, spPr, style.getAdjustments());
            if (style.getGlow() != null) writeGlow(doc, spPr, style.getGlow());
        }

        // Replace any pre-existing p:style siblings (idempotent re-style). Without this,
        // every set-style call accumulated another <p:style> with a fillRef/lnRef,
        // bloating the part and producing inconsistent renders downstream when the
        // multiple-children resolver picks a stale ref.
        removeChildrenByTagName(shapeElem, "p:style");

        // Create and insert p:style after spPr, before txBody.
        // Skip entirely when:
        //   - ThemeStyleRef.NONE is set (text box pattern: no p:style)
        //   - an explicit fill or line is set and no theme ref was: the default one would
        //     be redundant at best. One the style does name is kept: the shape's text
        //     colour, and its outline if only the fill is explicit, come from it.
        ThemeStyleRef effectiveTheme = style.getThemeStyle();
        boolean explicitColorOverride = style.getFill() != null || style.getLine() != null;
        if (effectiveTheme != ThemeStyleRef.NONE && (effectiveTheme != null || !explicitColorOverride)) {
            Element styleElem = writeThemeStyleRef(doc, effectiveTheme, hasText);
            Element txBody = findChild(shapeElem, "p:txBody");
            if (txBody != null) {
                shapeElem.insertBefore(styleElem, txBody);
            } else {
                shapeElem.appendChild(styleElem);
            }
        }
    }

    /**
     * The glow into spPr's a:effectLst (made after the outline if it has
     * none), replacing any glow it had, ahead of shadows as the schema orders.
     */
    public static void writeGlow(Document doc, Element spPr, com.excudo.core.model.ShapeGlow glow) {
        String a = "http://schemas.openxmlformats.org/drawingml/2006/main";
        Element effectLst = findChild(spPr, "a:effectLst");
        if (effectLst == null) {
            effectLst = doc.createElementNS(a, "a:effectLst");
            org.w3c.dom.Node before = null;
            for (org.w3c.dom.Node n = spPr.getFirstChild(); n != null && before == null; n = n.getNextSibling()) {
                if (n instanceof Element e && java.util.Set.of("scene3d", "sp3d", "extLst").contains(e.getLocalName())) before = e;
            }
            spPr.insertBefore(effectLst, before);
        }
        removeChildrenByTagName(effectLst, "a:glow");
        Element g = doc.createElementNS(a, "a:glow");
        g.setAttribute("rad", Long.toString(glow.radiusEmu()));
        TextColor c = glow.color();
        Element clr = doc.createElementNS(a, c.isScheme() ? "a:schemeClr" : "a:srgbClr");
        clr.setAttribute("val", c.isScheme() ? c.getSchemeVal() : c.getHexVal());
        if (c.getAlpha() != null) {
            Element alpha = doc.createElementNS(a, "a:alpha");
            alpha.setAttribute("val", Integer.toString(c.getAlpha()));
            clr.appendChild(alpha);
        }
        g.appendChild(clr);
        org.w3c.dom.Node after = null;
        for (org.w3c.dom.Node n = effectLst.getFirstChild(); n != null && after == null; n = n.getNextSibling()) {
            if (n instanceof Element e && !java.util.Set.of("blur", "fillOverlay").contains(e.getLocalName())) after = e;
        }
        effectLst.insertBefore(g, after);
    }

    /** Remove any direct-child fill element ({@code a:solidFill / a:gradFill /
     *  a:noFill / a:blipFill / a:pattFill / a:grpFill}). */
    private static void removeFillChildren(Element parent) {
        for (String tag : new String[] {
                "a:solidFill", "a:gradFill", "a:noFill", "a:blipFill", "a:pattFill", "a:grpFill"}) {
            removeChildrenByTagName(parent, tag);
        }
    }

    /** Remove every direct-child element matching the given prefixed tag name. */
    private static void removeChildrenByTagName(Element parent, String tagName) {
        NodeList kids = parent.getChildNodes();
        java.util.List<Element> toRemove = new java.util.ArrayList<>();
        for (int i = 0; i < kids.getLength(); i++) {
            if (kids.item(i) instanceof Element el) {
                if (el.getTagName().equals(tagName)) {
                    toRemove.add(el);
                }
            }
        }
        for (Element el : toRemove) parent.removeChild(el);
    }

    /**
     * Write fill element into spPr.
     */
    static void writeFill(Document doc, Element spPr, ShapeFill fill) {
        if (fill == null) return;

        switch (fill.getType()) {
            case SOLID -> {
                Element solidFill = doc.createElementNS(XMLConstants.DRAWING_NS, "a:solidFill");
                appendColorElement(doc, solidFill, fill.getColor(), fill.getAlphaPercent());
                spPr.insertBefore(solidFill, firstOf(spPr, AFTER_FILL));
            }
            case NO_FILL -> {
                Element noFill = doc.createElementNS(XMLConstants.DRAWING_NS, "a:noFill");
                spPr.insertBefore(noFill, firstOf(spPr, AFTER_FILL));
            }
            case GRADIENT -> {
                // Future: gradient stop list + angle
            }
        }
    }

    /**
     * Write line element into spPr.
     */
    public static void writeLine(Document doc, Element spPr, ShapeLine line) {
        if (line == null) return;

        // Children in CT_LineProperties order: fill, dash, join, head, tail
        Element ln = doc.createElementNS(XMLConstants.DRAWING_NS, "a:ln");
        if (line.getWidthEMU() != null && line.getWidthEMU() > 0) {
            ln.setAttribute("w", String.valueOf(line.getWidthEMU()));
        }

        if (line.isNone()) {
            ln.appendChild(doc.createElementNS(XMLConstants.DRAWING_NS, "a:noFill"));
        } else if (line.getColor() != null) {
            Element solidFill = doc.createElementNS(XMLConstants.DRAWING_NS, "a:solidFill");
            appendColorElement(doc, solidFill, line.getColor(), line.getAlphaPercent());
            ln.appendChild(solidFill);
        }

        if (line.getDashStyle() != null && !"solid".equals(line.getDashStyle())) {
            Element prstDash = doc.createElementNS(XMLConstants.DRAWING_NS, "a:prstDash");
            prstDash.setAttribute("val", line.getDashStyle());
            ln.appendChild(prstDash);
        }

        for (String[] end : new String[][] {{"a:headEnd", line.getHeadEnd()}, {"a:tailEnd", line.getTailEnd()}}) {
            if (end[1] == null) continue;
            Element el = doc.createElementNS(XMLConstants.DRAWING_NS, end[0]);
            el.setAttribute("type", end[1]);
            ln.appendChild(el);
        }

        spPr.insertBefore(ln, firstOf(spPr, AFTER_LINE));
    }

    /** What follows the fill, and the line, in CT_ShapeProperties. */
    private static final java.util.Set<String> AFTER_LINE =
        java.util.Set.of("effectLst", "effectDag", "scene3d", "sp3d", "extLst");
    private static final java.util.Set<String> AFTER_FILL;
    static {
        java.util.Set<String> s = new java.util.HashSet<>(AFTER_LINE);
        s.add("ln");
        AFTER_FILL = java.util.Set.copyOf(s);
    }

    /** The first child with one of these local names, or null to append. */
    private static Node firstOf(Element parent, java.util.Set<String> names) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element el) {
                String local = el.getLocalName() != null ? el.getLocalName() : el.getTagName().replaceFirst(".*:", "");
                if (names.contains(local)) return n;
            }
        }
        return null;
    }

    /**
     * Set the preset geometry's adjust values (a:avLst), keeping any others
     * it has. Custom geometry has no presets to adjust, so it's refused.
     *
     * <p>The list is written whole, in the preset's own order, with the
     * preset's default for any value not given: PowerPoint refuses to open
     * a deck holding some partial lists, such as a round2SameRect with adj1
     * and no adj2.
     */
    public static void writeAdjustments(Document doc, Element spPr, java.util.Map<String, Long> adjustments) {
        Element prstGeom = findChild(spPr, "a:prstGeom");
        if (prstGeom == null) throw new IllegalStateException("only a preset shape has adjust values");
        Element avLst = findChild(prstGeom, "a:avLst");
        if (avLst == null) {
            avLst = doc.createElementNS(XMLConstants.DRAWING_NS, "a:avLst");
            prstGeom.insertBefore(avLst, prstGeom.getFirstChild());
        }
        java.util.Map<String, String> formulas = new java.util.LinkedHashMap<>();
        String preset = prstGeom.getAttribute("prst");
        if (com.excudo.core.geometry.PresetGeometryRegistry.contains(preset)) {
            for (var g : com.excudo.core.geometry.PresetGeometryRegistry.get(preset).getAdjustDefaults()) {
                formulas.put(g.name(), g.fmla());
            }
        }
        for (Node n = avLst.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element el) formulas.put(el.getAttribute("name"), el.getAttribute("fmla"));
        }
        adjustments.forEach((name, value) -> formulas.put(name, "val " + value));
        while (avLst.getFirstChild() != null) avLst.removeChild(avLst.getFirstChild());
        for (var f : formulas.entrySet()) {
            Element gd = doc.createElementNS(XMLConstants.DRAWING_NS, "a:gd");
            gd.setAttribute("name", f.getKey());
            gd.setAttribute("fmla", f.getValue());
            avLst.appendChild(gd);
        }
    }

    /**
     * Replace a shape's outline with {@code line}, leaving its fill and its
     * theme style reference alone.
     */
    public static void replaceLine(Document doc, Element shapeElem, ShapeLine line) {
        Element spPr = findChild(shapeElem, "p:spPr");
        if (spPr == null) throw new IllegalStateException("shape has no spPr");
        removeChildrenByTagName(spPr, "a:ln");
        writeLine(doc, spPr, line);
    }

    /**
     * Write the {@code <p:style>} element from a ThemeStyleRef.
     * If ref is null, generates the default PowerPoint insert-shape style.
     */
    static Element writeThemeStyleRef(Document doc, ThemeStyleRef ref, boolean hasText) {
        if (ref == null) {
            ref = ThemeStyleRef.defaultStyle(hasText);
        }

        Element style = doc.createElementNS(XMLConstants.PRESENTATION_NS, "p:style");

        // lnRef
        Element lnRef = doc.createElementNS(XMLConstants.DRAWING_NS, "a:lnRef");
        lnRef.setAttribute("idx", String.valueOf(ref.getLineRefIdx()));
        Element lnClr = doc.createElementNS(XMLConstants.DRAWING_NS, "a:schemeClr");
        lnClr.setAttribute("val", ref.getLineColor());
        if (ref.getLineShadeVal() != null) {
            Element shade = doc.createElementNS(XMLConstants.DRAWING_NS, "a:shade");
            shade.setAttribute("val", ref.getLineShadeVal());
            lnClr.appendChild(shade);
        }
        lnRef.appendChild(lnClr);
        style.appendChild(lnRef);

        // fillRef
        Element fillRef = doc.createElementNS(XMLConstants.DRAWING_NS, "a:fillRef");
        fillRef.setAttribute("idx", String.valueOf(ref.getFillRefIdx()));
        Element fillClr = doc.createElementNS(XMLConstants.DRAWING_NS, "a:schemeClr");
        fillClr.setAttribute("val", ref.getFillColor());
        fillRef.appendChild(fillClr);
        style.appendChild(fillRef);

        // effectRef
        Element effectRef = doc.createElementNS(XMLConstants.DRAWING_NS, "a:effectRef");
        effectRef.setAttribute("idx", String.valueOf(ref.getEffectRefIdx()));
        Element effectClr = doc.createElementNS(XMLConstants.DRAWING_NS, "a:schemeClr");
        effectClr.setAttribute("val", ref.getEffectColor());
        effectRef.appendChild(effectClr);
        style.appendChild(effectRef);

        // fontRef
        Element fontRef = doc.createElementNS(XMLConstants.DRAWING_NS, "a:fontRef");
        fontRef.setAttribute("idx", ref.getFontRefIdx());
        Element fontClr = doc.createElementNS(XMLConstants.DRAWING_NS, "a:schemeClr");
        fontClr.setAttribute("val", ref.getFontColor());
        fontRef.appendChild(fontClr);
        style.appendChild(fontRef);

        return style;
    }

    private static void appendColorElement(Document doc, Element parent, TextColor color) {
        appendColorElement(doc, parent, color, null);
    }

    /**
     * Append the color element ({@code a:srgbClr} or {@code a:schemeClr}),
     * optionally with an {@code a:alpha} child carrying the supplied opacity.
     *
     * <p>OOXML's {@code a:alpha/@val} uses positive-fixed-percent encoding:
     * an integer 0..100000 representing 0%..100%. Caller passes percent
     * 0..100; this multiplies by 1000 internally. Values outside the range
     * are clamped silently rather than failing -- alpha overflow on render
     * is not load-bearing.
     */
    private static void appendColorElement(Document doc, Element parent, TextColor color,
                                           Integer alphaPercent) {
        if (color == null) return;
        Element clr;
        if (color.isScheme()) {
            clr = doc.createElementNS(XMLConstants.DRAWING_NS, "a:schemeClr");
            clr.setAttribute("val", color.getSchemeVal());
        } else {
            clr = doc.createElementNS(XMLConstants.DRAWING_NS, "a:srgbClr");
            clr.setAttribute("val", color.getHexVal());
        }
        if (alphaPercent != null) {
            int clamped = Math.max(0, Math.min(100, alphaPercent));
            Element alpha = doc.createElementNS(XMLConstants.DRAWING_NS, "a:alpha");
            alpha.setAttribute("val", com.excudo.core.model.units.Percent.of(clamped).toOoxml());
            clr.appendChild(alpha);
        }
        parent.appendChild(clr);
    }

    private static Element findChild(Element parent, String tagName) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element elem) {
                if (elem.getTagName().equals(tagName) || elem.getLocalName().equals(tagName.substring(tagName.indexOf(':') + 1))) {
                    return elem;
                }
            }
        }
        return null;
    }
}
