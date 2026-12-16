package com.excudo.core.commands.mutating.slide;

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
        ShapeRegistry registry = orchestrator.getShapeRegistry(slide).getData()
            .orElseThrow(() -> new IllegalArgumentException("Slide " + slide + " not found"));
        SlideShape mover = registry.getShape(spid);
        int otherSpid = toSpid != null ? toSpid : alongSpid;
        SlideShape other = registry.getShape(otherSpid);
        if (mover == null || mover.getGeometry() == null) throw new IllegalArgumentException("No shape with SPID " + spid + " on slide " + slide);
        if (other == null || other.getGeometry() == null) throw new IllegalArgumentException("No shape with SPID " + otherSpid + " on slide " + slide);
        if (otherSpid == spid) throw new IllegalArgumentException("A shape can't travel to or along itself");
        ShapeGeometry m = mover.getGeometry(), g = other.getGeometry();
        double cx = m.getX() + m.getWidth() / 2.0, cy = m.getY() + m.getHeight() / 2.0;
        SlideSize size = slideSize(orchestrator);

        TravelPath.Route route;
        if (toSpid != null) {
            route = TravelPath.straight(cx, cy, g.getX() + g.getWidth() / 2.0, g.getY() + g.getHeight() / 2.0);
        } else if (com.excudo.core.model.OpenPaths.isOpenPath(other.getXmlElement())) {
            route = alongPath(other);
        } else if (isLine(other)) {
            Element xml = other.getXmlElement();
            Element xfrm = firstElement(xml, "xfrm");
            Element geom = firstElement(xml, "prstGeom");
            double adj = 0.5;
            Element gd = firstElement(geom, "gd");
            if (gd != null && gd.getAttribute("fmla").startsWith("val ")) {
                Percent bend = Percent.ooxml(gd.getAttribute("fmla").substring(4));
                if (bend != null) adj = bend.fraction();
            }
            Angle rot = xfrm != null ? Angle.ooxml(xfrm.getAttribute("rot")) : null;
            route = TravelPath.alongConnector(geom != null ? geom.getAttribute("prst") : "", g.getX(), g.getY(),
                g.getWidth(), g.getHeight(), xfrm != null && "1".equals(xfrm.getAttribute("flipH")),
                xfrm != null && "1".equals(xfrm.getAttribute("flipV")), rot == null ? 0 : rot.degrees(), adj);
        } else if (isRound(other)) {
            route = TravelPath.aroundEllipse(g.getX(), g.getY(), g.getWidth(), g.getHeight(), cx, cy);
        } else {
            route = TravelPath.aroundBox(g.getX(), g.getY(), g.getWidth(), g.getHeight(), cx, cy);
        }
        if (reverse) route = route.reversed();
        return route.relativeTo(cx, cy, size.width(), size.height());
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
        Element xfrm = firstElement(xml, "xfrm");
        Element geom = firstElement(xml, "prstGeom");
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
        Element geom = firstElement(xml, "prstGeom");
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
        Element geom = firstElement(shape.getXmlElement(), "prstGeom");
        String prst = geom != null ? geom.getAttribute("prst") : "";
        return prst.equals("ellipse") || prst.equals("donut") || prst.equals("pie") || prst.equals("arc");
    }

    static SlideSize slideSize(PPTXOrchestrator orchestrator) {
        return SlideSize.of(orchestrator.getContext().map(c -> c.getDocument()).orElse(null));
    }

    private static Element firstElement(Element in, String local) {
        if (in == null) return null;
        NodeList l = in.getElementsByTagNameNS("*", local);
        return l.getLength() == 0 ? null : (Element) l.item(0);
    }
}
