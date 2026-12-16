package com.excudo.core.model;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Lines drawn as a path of their own: a freeform shape (custom geometry)
 * whose paths are all open and that has no fill, as PowerPoint writes a
 * freeform line and Excudo writes a routed connector. They behave as
 * connectors do: nothing to collide with, nothing to route round, and a path
 * a slide script can copy.
 */
public final class OpenPaths {

    private static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";

    private OpenPaths() {}

    /** Whether {@code shape} (a p:sp) is a line along a path of its own. */
    public static boolean isOpenPath(Element shape) {
        if (shape == null || !"sp".equals(shape.getLocalName())) return false;
        Element spPr = child(shape, "spPr");
        Element custGeom = spPr == null ? null : child(spPr, "custGeom");
        if (custGeom == null) return false;
        if (custGeom.getElementsByTagNameNS(A, "close").getLength() > 0) return false;
        for (Node n = spPr.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && java.util.Set.of("solidFill", "gradFill", "blipFill", "pattFill", "grpFill")
                    .contains(e.getLocalName())) return false;
        }
        // No fill in spPr: the style's fillRef decides, and idx 0 is none
        Element style = child(shape, "style");
        Element fillRef = style == null ? null : child(style, "fillRef");
        return child(spPr, "noFill") != null || fillRef == null || "0".equals(fillRef.getAttribute("idx"));
    }

    /**
     * The path as M, L and C (in the shape's own EMU, as add-connector's path
     * takes it), or null when it uses anything else (arcs, quadratic curves)
     * or more than one path.
     */
    public static String pathOf(Element shape, long width, long height) {
        Element spPr = child(shape, "spPr");
        Element custGeom = spPr == null ? null : child(spPr, "custGeom");
        Element pathLst = custGeom == null ? null : child(custGeom, "pathLst");
        if (pathLst == null) return null;
        Element path = null;
        for (Node n = pathLst.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && "path".equals(e.getLocalName())) {
                if (path != null) return null;
                path = e;
            }
        }
        if (path == null) return null;
        double w = parse(path.getAttribute("w"), width), h = parse(path.getAttribute("h"), height);
        double sx = w > 0 ? width / w : 1, sy = h > 0 ? height / h : 1;
        StringBuilder sb = new StringBuilder();
        for (Node n = path.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element e)) continue;
            String cmd = switch (e.getLocalName()) {
                case "moveTo" -> "M";
                case "lnTo" -> "L";
                case "cubicBezTo" -> "C";
                default -> null;
            };
            if (cmd == null) return null;
            if (sb.length() > 0) sb.append(' ');
            sb.append(cmd);
            for (Node p = e.getFirstChild(); p != null; p = p.getNextSibling()) {
                if (p instanceof Element pt && "pt".equals(pt.getLocalName())) {
                    sb.append(' ').append(Math.round(parse(pt.getAttribute("x"), 0) * sx))
                      .append(' ').append(Math.round(parse(pt.getAttribute("y"), 0) * sy));
                }
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    private static double parse(String s, double fallback) {
        try {
            return s == null || s.isEmpty() ? fallback : Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static Element child(Element parent, String name) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && name.equals(e.getLocalName())) return e;
        }
        return null;
    }
}
