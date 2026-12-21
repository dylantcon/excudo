package com.excudo.core.commands.mutating.slide;

import com.excudo.core.utils.Dom;
import com.excudo.core.geometry.TravelPath;
import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.model.ShapeRegistry;
import com.excudo.core.model.SlideShape;
import com.excudo.core.model.SlideSize;
import com.excudo.core.model.units.Angle;
import com.excudo.core.model.units.Percent;
import com.excudo.core.orchestration.PPTXOrchestrator;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Motion paths worked out from the slide: travelling to a shape, along a
 * connector or around an outline, and shaking. add-animation and flow-along
 * share them. Paths are PowerPoint's: offsets of the moving shape's centre
 * from where it starts, in fractions of the slide.
 */
public final class MotionPaths {

    private MotionPaths() {}

    /**
     * The path that takes {@code spid} to {@code toSpid}'s centre, or along /
     * around {@code alongSpid}; {@code reverse} runs a connector from its end
     * to its start (or an outline anticlockwise).
     */
    public static String travel(PPTXOrchestrator orchestrator, int slide, int spid, Integer toSpid,
                                Integer alongSpid, boolean reverse) {
        return travel(orchestrator, slide, spid, toSpid, alongSpid, reverse, com.excudo.core.introspection.SlideTimeline.Point.end());
    }

    /** As above, for an effect put at {@code at} in the sequence: it sets off from where the shape is then. */
    static String travel(PPTXOrchestrator orchestrator, int slide, int spid, Integer toSpid,
                         Integer alongSpid, boolean reverse, com.excudo.core.introspection.SlideTimeline.Point at) {
        ShapeRegistry registry = orchestrator.getShapeRegistry(slide).getData()
            .orElseThrow(() -> new IllegalArgumentException("Slide " + slide + " not found"));
        SlideShape mover = registry.getShape(spid);
        int otherSpid = toSpid != null ? toSpid : alongSpid;
        SlideShape other = registry.getShape(otherSpid);
        if (mover == null || mover.getGeometry() == null) throw new IllegalArgumentException("No shape with SPID " + spid + " on slide " + slide);
        if (other == null || other.getGeometry() == null) throw new IllegalArgumentException("No shape with SPID " + otherSpid + " on slide " + slide);
        if (otherSpid == spid) throw new IllegalArgumentException("A shape can't travel to or along itself");
        ShapeGeometry m = mover.getGeometry(), g = other.getGeometry();
        // cx, cy: where the shape is laid out, which every path is measured from.
        // px, py: where its earlier paths have left it, which this one sets off from.
        double cx = m.getX() + m.getWidth() / 2.0, cy = m.getY() + m.getHeight() / 2.0;
        SlideSize size = slideSize(orchestrator);
        double[] moved = movedSoFar(orchestrator, slide, spid, at);
        double px = cx + moved[0] * size.width(), py = cy + moved[1] * size.height();

        TravelPath.Route route;
        if (toSpid != null) {
            route = TravelPath.straight(px, py, g.getX() + g.getWidth() / 2.0, g.getY() + g.getHeight() / 2.0);
        } else if (com.excudo.core.model.OpenPaths.isOpenPath(other.getXmlElement())) {
            route = alongPath(other);
        } else if (isLine(other)) {
            Element xml = other.getXmlElement();
            Element xfrm = Dom.descendant(xml, "xfrm");
            Element geom = Dom.descendant(xml, "prstGeom");
            double adj = 0.5;
            Element gd = Dom.descendant(geom, "gd");
            if (gd != null && gd.getAttribute("fmla").startsWith("val ")) {
                Percent bend = Percent.ooxml(gd.getAttribute("fmla").substring(4));
                if (bend != null) adj = bend.fraction();
            }
            Angle rot = xfrm != null ? Angle.ooxml(xfrm.getAttribute("rot")) : null;
            route = TravelPath.alongConnector(geom != null ? geom.getAttribute("prst") : "", g.getX(), g.getY(),
                g.getWidth(), g.getHeight(), xfrm != null && "1".equals(xfrm.getAttribute("flipH")),
                xfrm != null && "1".equals(xfrm.getAttribute("flipV")), rot == null ? 0 : rot.degrees(), adj);
        } else if (isRound(other)) {
            route = TravelPath.aroundEllipse(g.getX(), g.getY(), g.getWidth(), g.getHeight(), px, py);
        } else {
            route = TravelPath.aroundBox(g.getX(), g.getY(), g.getWidth(), g.getHeight(), px, py);
        }
        if (reverse) route = route.reversed();
        return route.relativeTo(cx, cy, size.width(), size.height());
    }

    /**
     * Where the shape's motion paths leave it by {@code at} in the sequence, as
     * fractions of the slide from where it's laid out ({0, 0} with none). PowerPoint measures
     * each path from the laid-out position, not from where the last one
     * ended, so the next path has to start here or the shape jumps back first.
     */
    static double[] movedSoFar(PPTXOrchestrator orchestrator, int slide, int spid,
                               com.excudo.core.introspection.SlideTimeline.Point at) {
        org.w3c.dom.Document dom = orchestrator.getContext().map(c -> c.getDocument().getSlideDocument(slide)).orElse(null);
        return com.excudo.core.introspection.SlideTimeline.of(dom).restingOffset(spid, at);
    }

    /**
     * After a motion path is put into the middle of a shape's moves: the
     * shape's next path was written to start where the one before left it,
     * and would now snap it back there. That path is made to start where the
     * new one ends. Returns how to put it back as it was, or null when
     * nothing needed changing (no later path, or one that starts somewhere
     * of its own choosing).
     */
    static Runnable rejoinNext(PPTXOrchestrator orchestrator, int slide, int spid, int newEffectId) {
        org.w3c.dom.Document dom = orchestrator.getContext().map(c -> c.getDocument().getSlideDocument(slide)).orElse(null);
        if (dom == null) return null;
        java.util.List<Element> paths = new java.util.ArrayList<>();
        java.util.List<String> ids = new java.util.ArrayList<>();
        org.w3c.dom.NodeList cTns = dom.getElementsByTagNameNS("*", "cTn");
        int added = -1;
        for (int i = 0; i < cTns.getLength(); i++) {
            Element effect = (Element) cTns.item(i);
            if (!"path".equals(effect.getAttribute("presetClass"))) continue;
            Element target = Dom.descendant(effect, "spTgt");
            Element motion = Dom.descendant(effect, "animMotion");
            if (target == null || motion == null || !String.valueOf(spid).equals(target.getAttribute("spid"))) continue;
            if (String.valueOf(newEffectId).equals(effect.getAttribute("id"))) added = paths.size();
            paths.add(motion);
            ids.add(effect.getAttribute("id"));
        }
        if (added < 0 || added + 1 >= paths.size()) return null;
        Element next = paths.get(added + 1);
        double[] was = added == 0 ? new double[] {0, 0}
            : com.excudo.core.introspection.SlideTimeline.endOf(paths.get(added - 1).getAttribute("path"));
        double[] now = com.excudo.core.introspection.SlideTimeline.endOf(paths.get(added).getAttribute("path"));
        String before = next.getAttribute("path");
        double[] start = com.excudo.core.introspection.SlideTimeline.startOf(before);
        if (was == null || now == null || start == null
                || Math.abs(start[0] - was[0]) > 1e-4 || Math.abs(start[1] - was[1]) > 1e-4) return null;
        // The first point is the two numbers after the leading M
        String[] tokens = before.trim().split("\\s+");
        tokens[1] = TravelPath.num(now[0]);
        tokens[2] = TravelPath.num(now[1]);
        next.setAttribute("path", String.join(" ", tokens) + " ");
        orchestrator.getContext().ifPresent(c -> c.getDocument().markSlideDirty(slide));
        // Found again by its id when the time comes: an undo in between may have rebuilt the timing
        String nextId = ids.get(added + 1);
        return () -> {
            org.w3c.dom.Document then = orchestrator.getContext().map(c -> c.getDocument().getSlideDocument(slide)).orElse(null);
            org.w3c.dom.NodeList all = then == null ? null : then.getElementsByTagNameNS("*", "cTn");
            for (int i = 0; all != null && i < all.getLength(); i++) {
                Element effect = (Element) all.item(i);
                Element motion = nextId.equals(effect.getAttribute("id")) && effect.hasAttribute("presetClass")
                    ? Dom.descendant(effect, "animMotion") : null;
                if (motion != null) motion.setAttribute("path", before);
            }
            orchestrator.getContext().ifPresent(c -> c.getDocument().markSlideDirty(slide));
        };
    }

    /**
     * A path written from "M 0 0" (a move from where the shape is), set off
     * from where the shape's earlier paths left it. A path that starts
     * anywhere else already says where it starts, and is left.
     */
    static String continuing(String path, double[] moved) {
        if (path == null || (moved[0] == 0 && moved[1] == 0)) return path;
        String[] tokens = path.trim().split("\\s+");
        if (tokens.length < 3 || !tokens[0].equalsIgnoreCase("M")) return path;
        try {
            if (Double.parseDouble(tokens[1]) != 0 || Double.parseDouble(tokens[2]) != 0) return path;
        } catch (NumberFormatException e) {
            return path;
        }
        StringBuilder out = new StringBuilder();
        boolean x = true;
        for (String token : tokens) {
            try {
                double v = Double.parseDouble(token) + (x ? moved[0] : moved[1]);
                out.append(TravelPath.num(v));
                x = !x;
            } catch (NumberFormatException e) {
                out.append(token);
                x = true;
            }
            out.append(' ');
        }
        return out.toString();
    }

    /**
     * Side to side {@code cycles} times, {@code amplitudeEmu} each way, ending
     * where it began: a shake. Vertical if {@code vertical}.
     */
    public static String shake(PPTXOrchestrator orchestrator, long amplitudeEmu, int cycles, boolean vertical) {
        if (amplitudeEmu <= 0) throw new IllegalArgumentException("amplitude must be above 0");
        if (cycles < 1 || cycles > 20) throw new IllegalArgumentException("cycles must be 1 to 20");
        SlideSize size = slideSize(orchestrator);
        double a = (double) amplitudeEmu / (vertical ? size.height() : size.width());
        TravelPath.Route route = new TravelPath.Route().start(0, 0);
        for (int i = 0; i < cycles; i++) {
            route.line(vertical ? 0 : a, vertical ? a : 0);
            route.line(vertical ? 0 : -a, vertical ? -a : 0);
        }
        route.line(0, 0);
        return route.relativeTo(0, 0, 1, 1);
    }

    /** Where a line or connector starts on the slide, in EMU ({@code reverse}: where it ends). */
    public static double[] lineStart(PPTXOrchestrator orchestrator, int slide, int lineSpid, boolean reverse) {
        SlideShape line = orchestrator.getShapeRegistry(slide).getData().map(r -> r.getShape(lineSpid)).orElse(null);
        if (line == null || line.getGeometry() == null) throw new IllegalArgumentException("No shape with SPID " + lineSpid + " on slide " + slide);
        if (!isLine(line)) throw new IllegalArgumentException("SPID " + lineSpid + " isn't a line or connector");
        if (com.excudo.core.model.OpenPaths.isOpenPath(line.getXmlElement())) {
            TravelPath.Route along = alongPath(line);
            return reverse ? along.end() : along.start();
        }
        Element xml = line.getXmlElement();
        Element xfrm = Dom.descendant(xml, "xfrm");
        Element geom = Dom.descendant(xml, "prstGeom");
        Angle rot = xfrm != null ? Angle.ooxml(xfrm.getAttribute("rot")) : null;
        ShapeGeometry g = line.getGeometry();
        TravelPath.Route route = TravelPath.alongConnector(geom != null ? geom.getAttribute("prst") : "", g.getX(), g.getY(),
            g.getWidth(), g.getHeight(), xfrm != null && "1".equals(xfrm.getAttribute("flipH")),
            xfrm != null && "1".equals(xfrm.getAttribute("flipV")), rot == null ? 0 : rot.degrees(), 0.5);
        return reverse ? route.end() : route.start();
    }

    /** Whether the shape is a line or connector (a route), rather than an outline to go round. */
    public static boolean isLine(SlideShape shape) {
        Element xml = shape.getXmlElement();
        Element geom = Dom.descendant(xml, "prstGeom");
        String prst = geom != null ? geom.getAttribute("prst") : "";
        return (xml != null && "cxnSp".equals(xml.getLocalName())) || prst.equals("line")
            || com.excudo.core.model.OpenPaths.isOpenPath(xml)
            || prst.startsWith("straightConnector") || prst.startsWith("bentConnector") || prst.startsWith("curvedConnector");
    }

    /** Along a line drawn as a path (a routed arrow): its runs and curves, on the slide. */
    private static TravelPath.Route alongPath(SlideShape shape) {
        ShapeGeometry g = shape.getGeometry();
        String path = com.excudo.core.model.OpenPaths.pathOf(shape.getXmlElement(), g.getWidth(), g.getHeight());
        if (path == null) throw new IllegalArgumentException("SPID " + shape.getSpid() + "'s path can't be followed");
        String[] t = path.trim().split("\\s+");
        TravelPath.Route route = new TravelPath.Route();
        double ox = g.getX(), oy = g.getY();
        for (int i = 0; i < t.length; ) {
            switch (t[i]) {
                case "M" -> { route.start(ox + Double.parseDouble(t[i + 1]), oy + Double.parseDouble(t[i + 2])); i += 3; }
                case "L" -> { route.line(ox + Double.parseDouble(t[i + 1]), oy + Double.parseDouble(t[i + 2])); i += 3; }
                case "C" -> {
                    route.cubic(ox + Double.parseDouble(t[i + 1]), oy + Double.parseDouble(t[i + 2]),
                        ox + Double.parseDouble(t[i + 3]), oy + Double.parseDouble(t[i + 4]),
                        ox + Double.parseDouble(t[i + 5]), oy + Double.parseDouble(t[i + 6]));
                    i += 7;
                }
                default -> i++;
            }
        }
        return route;
    }

    private static boolean isRound(SlideShape shape) {
        Element geom = Dom.descendant(shape.getXmlElement(), "prstGeom");
        String prst = geom != null ? geom.getAttribute("prst") : "";
        return prst.equals("ellipse") || prst.equals("donut") || prst.equals("pie") || prst.equals("arc");
    }

    static SlideSize slideSize(PPTXOrchestrator orchestrator) {
        return SlideSize.of(orchestrator.getContext().map(c -> c.getDocument()).orElse(null));
    }

}
