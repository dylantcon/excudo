package com.excudo.xml.builders;

import com.excudo.core.model.StyleEdit;
import com.excudo.core.model.TextColor;
import com.excudo.core.model.units.Emu;
import com.excudo.core.model.units.Percent;
import com.excudo.core.utils.XMLConstants;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.List;
import java.util.Set;

/**
 * Edits a shape's fill and outline where they are. Only the parts a
 * {@link StyleEdit} gives are touched, so what Excudo has no word for (an
 * arrowhead's size, a join, a custom dash) survives, as does the shape's
 * link to its theme style.
 */
public final class ShapeStyleEditor {

    private static final String A = XMLConstants.DRAWING_NS;
    private static final Set<String> FILLS = Set.of("noFill", "solidFill", "gradFill", "blipFill", "pattFill", "grpFill");
    private static final Set<String> DASHES = Set.of("prstDash", "custDash");
    /** What comes after each part, in CT_ShapeProperties and CT_LineProperties. */
    private static final Set<String> AFTER_LINE = Set.of("effectLst", "effectDag", "scene3d", "sp3d", "extLst");
    private static final Set<String> AFTER_FILL = Set.of("ln", "effectLst", "effectDag", "scene3d", "sp3d", "extLst");
    private static final Set<String> AFTER_LINE_FILL =
        Set.of("prstDash", "custDash", "round", "bevel", "miter", "headEnd", "tailEnd", "extLst");
    private static final Set<String> AFTER_DASH = Set.of("round", "bevel", "miter", "headEnd", "tailEnd", "extLst");

    private ShapeStyleEditor() {}

    public static void apply(Element shape, StyleEdit edit) {
        Element spPr = child(shape, Set.of("spPr"));
        if (spPr == null) {
            throw new IllegalArgumentException("grpSp".equals(shape.getLocalName())
                ? "It's a group, which has no fill or outline of its own: style the shapes in it"
                : "It has no fill or outline to set");
        }
        if (edit.touchesFill()) {
            fill(spPr, AFTER_FILL, edit.fillColor(), edit.fillAlpha(), themeColor(shape, "fillRef"), "fill");
        }
        if (edit.touchesLine()) line(shape, spPr, edit);
    }

    private static void line(Element shape, Element spPr, StyleEdit edit) {
        Element theme = themeColor(shape, "lnRef");
        Element ln = child(spPr, Set.of("ln"));
        if (ln == null) {
            ln = spPr.getOwnerDocument().createElementNS(A, "a:ln");
            spPr.insertBefore(ln, child(spPr, AFTER_LINE));
        }
        boolean off = Long.valueOf(0).equals(edit.lineWidthEmu()) || StyleEdit.NONE.equals(edit.lineColor());
        Element none = child(ln, Set.of("noFill"));
        // A width or dash for an outline that was off turns it on
        if (none != null && !off && (edit.lineWidthEmu() != null || edit.dash() != null)) ln.removeChild(none);

        if (edit.lineWidthEmu() != null && edit.lineWidthEmu() > 0) ln.setAttribute("w", Long.toString(edit.lineWidthEmu()));
        if (off) {
            fill(ln, AFTER_LINE_FILL, StyleEdit.NONE, null, theme, "outline");
        } else if (edit.lineColor() != null || edit.lineAlpha() != null) {
            fill(ln, AFTER_LINE_FILL, edit.lineColor(), edit.lineAlpha(), theme, "outline");
            // One that had no width from anywhere gets PowerPoint's usual 1 pt
            if (!ln.hasAttribute("w") && theme == null) ln.setAttribute("w", Long.toString(Emu.points(1).value()));
        }
        if (edit.dash() != null) {
            Element dash = child(ln, DASHES);
            if (dash != null) ln.removeChild(dash);
            if (!"solid".equals(edit.dash())) {
                dash = ln.getOwnerDocument().createElementNS(A, "a:prstDash");
                dash.setAttribute("val", edit.dash());
                ln.insertBefore(dash, child(ln, AFTER_DASH));
            }
        }
        end(ln, "headEnd", edit.headEnd(), Set.of("tailEnd", "extLst"));
        end(ln, "tailEnd", edit.tailEnd(), Set.of("extLst"));
    }

    private static void end(Element ln, String which, String type, Set<String> after) {
        if (type == null) return;
        Element end = child(ln, Set.of(which));
        if (StyleEdit.NONE.equals(type)) {
            if (end != null) ln.removeChild(end);
            return;
        }
        if (end == null) {
            end = ln.getOwnerDocument().createElementNS(A, "a:" + which);
            ln.insertBefore(end, child(ln, after));
        }
        end.setAttribute("type", type);
    }

    /** The fill in {@code parent}: a new colour keeps its opacity, and a new opacity its colour. */
    private static void fill(Element parent, Set<String> after, String color, Integer alpha, Element theme, String what) {
        Element old = child(parent, FILLS);
        if (StyleEdit.NONE.equals(color)) {
            if (old != null) parent.removeChild(old);
            parent.insertBefore(parent.getOwnerDocument().createElementNS(A, "a:noFill"), child(parent, after));
            return;
        }
        Element oldColor = old != null && "solidFill".equals(old.getLocalName()) ? child(old, null) : null;
        Element clr;
        if (color != null) {
            boolean scheme = TextColor.isSchemeName(color);
            clr = parent.getOwnerDocument().createElementNS(A, scheme ? "a:schemeClr" : "a:srgbClr");
            clr.setAttribute("val", scheme ? TextColor.schemeName(color) : color);
            Element oldAlpha = oldColor == null ? null : child(oldColor, Set.of("alpha"));
            if (oldAlpha != null && alpha == null) clr.appendChild(oldAlpha.cloneNode(true));
        } else {
            // Only an opacity: of the colour it has, or the one its theme style gives it
            Element from = old != null ? oldColor : theme;
            if (from == null) {
                throw new IllegalArgumentException("It has no " + what + " colour for an opacity to apply to: give the colour too");
            }
            clr = (Element) from.cloneNode(true);
        }
        if (alpha != null) {
            Element a = child(clr, Set.of("alpha"));
            if (a == null) {
                a = parent.getOwnerDocument().createElementNS(A, "a:alpha");
                clr.appendChild(a);
            }
            a.setAttribute("val", Percent.of(Math.max(0, Math.min(100, alpha))).toOoxml());
        }
        if (old != null) parent.removeChild(old);
        Element solid = parent.getOwnerDocument().createElementNS(A, "a:solidFill");
        solid.appendChild(clr);
        parent.insertBefore(solid, child(parent, after));
    }

    /** The colour the shape's theme style gives its fill or outline, or null when it gives none. */
    private static Element themeColor(Element shape, String ref) {
        Element style = child(shape, Set.of("style"));
        Element r = style == null ? null : child(style, Set.of(ref));
        return r == null || "0".equals(r.getAttribute("idx")) ? null : child(r, null);
    }

    /** The first child element with one of these names (any name for null), or null. */
    private static Element child(Element parent, Set<String> names) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && (names == null || names.contains(e.getLocalName()))) return e;
        }
        return null;
    }
}
