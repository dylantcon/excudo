package com.excudo.core.introspection;

import com.excudo.core.utils.Dom;
import com.excudo.core.utils.XMLConstants;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.Set;

/**
 * Changes to one shape's XML that an animation leaves behind when it ends:
 * a new fill, line or text colour, an opacity, a move, a size, an angle.
 * Used on a copy of a slide to draw it as it stands part-way through.
 */
final class ShapePaint {

    private ShapePaint() {}

    private static final String A = XMLConstants.DRAWING_NS;
    private static final Set<String> FILLS = Set.of("noFill", "solidFill", "gradFill", "blipFill", "pattFill", "grpFill");
    /** What comes after the outline in a:spPr, in schema order. */
    private static final Set<String> AFTER_LINE = Set.of("effectLst", "effectDag", "scene3d", "sp3d", "extLst");

    static void fill(Element shape, String hex) {
        Element spPr = Dom.child(shape, "spPr");
        if (spPr == null) return;
        removeFills(spPr);
        Element after = null;
        for (Element e : Dom.children(spPr)) {
            String name = e.getLocalName();
            if (name.equals("xfrm") || name.equals("prstGeom") || name.equals("custGeom")) after = e;
        }
        spPr.insertBefore(solid(shape, hex), after == null ? spPr.getFirstChild() : after.getNextSibling());
    }

    static void line(Element shape, String hex) {
        Element spPr = Dom.child(shape, "spPr");
        if (spPr == null) return;
        Element ln = Dom.child(spPr, "ln");
        if (ln == null) {
            ln = shape.getOwnerDocument().createElementNS(A, "a:ln");
            Node before = null;
            for (Element e : Dom.children(spPr)) {
                if (AFTER_LINE.contains(e.getLocalName())) { before = e; break; }
            }
            spPr.insertBefore(ln, before);
        }
        removeFills(ln);
        ln.insertBefore(solid(shape, hex), ln.getFirstChild());
    }

    static void text(Element shape, String hex) {
        var runs = shape.getElementsByTagNameNS(A, "r");
        for (int i = 0; i < runs.getLength(); i++) {
            Element run = (Element) runs.item(i);
            Element rPr = Dom.child(run, "rPr");
            if (rPr == null) {
                rPr = shape.getOwnerDocument().createElementNS(A, "a:rPr");
                run.insertBefore(rPr, run.getFirstChild());
            }
            removeFills(rPr);
            // In a:rPr the fill follows the outline
            Element ln = Dom.child(rPr, "ln");
            rPr.insertBefore(solid(shape, hex), ln == null ? rPr.getFirstChild() : ln.getNextSibling());
        }
    }

    /** {@code opacity} 0 to 1, on a fill the shape gives itself (one it takes from the theme is left). */
    static void opacity(Element shape, double opacity) {
        Element colour = null;
        for (Element e : Dom.children(Dom.child(Dom.child(shape, "spPr"), "solidFill"))) colour = e;
        if (colour == null) return;
        for (Element old : Dom.children(colour, "alpha")) colour.removeChild(old);
        Element alpha = shape.getOwnerDocument().createElementNS(A, "a:alpha");
        alpha.setAttribute("val", String.valueOf(Math.round(Math.max(0, Math.min(1, opacity)) * 100000)));
        colour.appendChild(alpha);
    }

    /** Move by an amount in slide EMU; a shape in a group moves by that much in the group's own units. */
    static void move(Element shape, long dx, long dy) {
        Element off = Dom.child(xfrm(shape), "off");
        if (off == null) return;
        double[] scale = groupScale(shape);
        off.setAttribute("x", String.valueOf(number(off, "x") + Math.round(dx * scale[0])));
        off.setAttribute("y", String.valueOf(number(off, "y") + Math.round(dy * scale[1])));
    }

    /** Scale about the shape's centre. */
    static void scale(Element shape, double fx, double fy) {
        Element xfrm = xfrm(shape);
        Element off = Dom.child(xfrm, "off"), ext = Dom.child(xfrm, "ext");
        if (off == null || ext == null) return;
        long w = number(ext, "cx"), h = number(ext, "cy");
        long newW = Math.round(w * fx), newH = Math.round(h * fy);
        off.setAttribute("x", String.valueOf(number(off, "x") - (newW - w) / 2));
        off.setAttribute("y", String.valueOf(number(off, "y") - (newH - h) / 2));
        ext.setAttribute("cx", String.valueOf(newW));
        ext.setAttribute("cy", String.valueOf(newH));
    }

    /** Turn by an angle in 60000ths of a degree. */
    static void turn(Element shape, double by) {
        Element xfrm = xfrm(shape);
        if (xfrm == null) return;
        long full = 360L * 60000;
        long rot = xfrm.getAttribute("rot").isEmpty() ? 0 : Long.parseLong(xfrm.getAttribute("rot"));
        xfrm.setAttribute("rot", String.valueOf((((rot + Math.round(by)) % full) + full) % full));
    }

    private static Element xfrm(Element shape) {
        for (String holder : new String[] {"spPr", "grpSpPr"}) {
            Element xfrm = Dom.child(Dom.child(shape, holder), "xfrm");
            if (xfrm != null) return xfrm;
        }
        return Dom.child(shape, "xfrm"); // a graphic frame carries its own
    }

    /** How many of its group's units a slide EMU is, across and down; 1 outside a group. */
    private static double[] groupScale(Element shape) {
        if (shape.getParentNode() instanceof Element group && "grpSp".equals(group.getLocalName())) {
            Element xfrm = Dom.child(Dom.child(group, "grpSpPr"), "xfrm");
            Element ext = Dom.child(xfrm, "ext"), chExt = Dom.child(xfrm, "chExt");
            if (ext != null && chExt != null && number(ext, "cx") > 0 && number(ext, "cy") > 0) {
                return new double[] {(double) number(chExt, "cx") / number(ext, "cx"), (double) number(chExt, "cy") / number(ext, "cy")};
            }
        }
        return new double[] {1, 1};
    }

    private static long number(Element e, String attribute) {
        try {
            return Long.parseLong(e.getAttribute(attribute));
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static void removeFills(Element holder) {
        for (Element e : Dom.children(holder)) {
            if (FILLS.contains(e.getLocalName())) holder.removeChild(e);
        }
    }

    private static Element solid(Element shape, String hex) {
        Element fill = shape.getOwnerDocument().createElementNS(A, "a:solidFill");
        Element colour = shape.getOwnerDocument().createElementNS(A, "a:srgbClr");
        colour.setAttribute("val", hex);
        fill.appendChild(colour);
        return fill;
    }
}
