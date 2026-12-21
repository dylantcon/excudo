package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.commands.ElementUndo;
import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.model.ShapeRegistry;
import com.excudo.core.model.SlideShape;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.utils.Dom;
import org.w3c.dom.Element;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Keeps routed arrows on the shapes they join. A routed arrow is a path drawn
 * round the shapes in its way, so unlike a connector PowerPoint doesn't move
 * it with its shapes. It carries what it joins in its name; when one of those
 * shapes is moved, resized or turned, the arrow is routed again in place,
 * keeping its id, its style and its animations.
 */
final class RoutedArrows {

    private RoutedArrows() {}

    static final String TAG = com.excudo.core.metrics.LayoutValidator.ROUTE_TAG;

    /** What a routed arrow joins, and the corner radius and clearance it was routed with (EMU). */
    record Route(int from, int to, long radius, long clearance) {

        String name() {
            return TAG + ":" + from + ":" + to + ":" + radius + ":" + clearance;
        }

        /** The route a shape name records, or null when it isn't a routed arrow's. */
        static Route of(String name) {
            if (name == null || !name.startsWith(TAG + ":")) return null;
            String[] p = name.split(":");
            if (p.length != 6) return null;
            try {
                return new Route(Integer.parseInt(p[2]), Integer.parseInt(p[3]), Long.parseLong(p[4]), Long.parseLong(p[5]));
            } catch (NumberFormatException e) {
                return null;
            }
        }
    }

    /**
     * The routed arrows that join one of {@code shapes}, or a shape inside
     * one of them. Ask before the shapes change: an arrow counts only while
     * its ends are on the two shapes its name gives, so a name left over
     * from a copy onto another slide, or an arrow since dragged away, is
     * left alone.
     */
    static List<Integer> joinedTo(PPTXOrchestrator orchestrator, int slide, Collection<Integer> shapes) {
        List<Integer> arrows = new ArrayList<>();
        ShapeRegistry registry = orchestrator.getShapeRegistry(slide).getData().orElse(null);
        if (registry == null) return arrows;
        for (SlideShape s : registry.getAllShapes()) {
            Route route = s == null ? null : Route.of(s.getName());
            if (route == null) continue;
            if (!within(registry, route.from(), shapes) && !within(registry, route.to(), shapes)) continue;
            SlideShape from = registry.getShape(route.from()), to = registry.getShape(route.to());
            if (from == null || to == null || from.getGeometry() == null || to.getGeometry() == null) continue;
            try {
                double[] start = MotionPaths.lineStart(orchestrator, slide, s.getSpid(), false);
                double[] end = MotionPaths.lineStart(orchestrator, slide, s.getSpid(), true);
                long reach = Math.max(route.clearance(), 2 * com.excudo.core.model.units.Emu.PER_PIXEL);
                if (near(start, from.getGeometry(), reach) && near(end, to.getGeometry(), reach)) arrows.add(s.getSpid());
            } catch (RuntimeException ignored) {
                // An arrow whose ends can't be worked out isn't followed
            }
        }
        return arrows;
    }

    /**
     * Route each arrow again between its shapes as they are now. Returns how
     * to put the arrows back as they were; an arrow with no clear route stays
     * as it is, with a note.
     */
    static AbstractCommand.Undo reroute(PPTXOrchestrator orchestrator, int slide, List<Integer> arrows, List<String> notes) {
        ElementUndo.Many before = new ElementUndo.Many();
        // The slide's timing too, by copy: a draw on a re-routed arrow is turned to the new route
        com.excudo.core.commands.SlideTimingUndo timingBefore = com.excudo.core.commands.SlideTimingUndo.of(orchestrator, slide);
        boolean[] drawsTurned = {false};
        for (int arrow : arrows) {
            SlideShape shape = orchestrator.getShapeRegistry(slide).getData().map(r -> r.getShape(arrow)).orElse(null);
            Route route = shape == null ? null : Route.of(shape.getName());
            if (route == null || shape.getXmlElement() == null) continue;
            Object[] routed;
            try {
                routed = AddConnectorCommand.routed(orchestrator, slide, route.from(), route.to(),
                    route.radius(), route.clearance(), arrow);
            } catch (IllegalArgumentException e) {
                notes.add("NOTE: the arrow SPID " + arrow + " from SPID " + route.from() + " to SPID " + route.to()
                    + " wasn't routed again: " + e.getMessage() + ". It's where it was.");
                continue;
            }
            Element xml = shape.getXmlElement();
            before.keep(xml);
            com.excudo.core.model.AnimationType drewFrom = AddAnimationCommand.drawWipe(slide, arrow, orchestrator);
            redraw(xml, (ShapeGeometry) routed[0], (String) routed[1]);
            orchestrator.getContext().ifPresent(c -> c.getDocument().markSlideDirty(slide));
            drawsTurned[0] |= pointDraws(orchestrator, slide, arrow, drewFrom, AddAnimationCommand.drawWipe(slide, arrow, orchestrator));
            notes.add("NOTE: the arrow SPID " + arrow + " was routed again to follow.");
        }
        return () -> {
            before.restore();
            if (drawsTurned[0]) timingBefore.restore();
            orchestrator.getContext().ifPresent(c -> c.getDocument().markSlideDirty(slide));
        };
    }

    /**
     * A draw animation is a wipe from the edge the line starts at. When the
     * new route starts another way, wipes on the arrow that drew the old
     * route from its start are turned to draw the new one from its start. A
     * wipe set some other way (drawn backwards on purpose) is left.
     */
    private static boolean pointDraws(PPTXOrchestrator orchestrator, int slide, int arrow,
                                      com.excudo.core.model.AnimationType was, com.excudo.core.model.AnimationType now) {
        if (was == now) return false;
        org.w3c.dom.Document dom = orchestrator.getContext().map(c -> c.getDocument().getSlideDocument(slide)).orElse(null);
        Element timing = dom == null ? null : Dom.child(dom.getDocumentElement(), "timing");
        if (timing == null) return false;
        boolean turned = false;
        String oldFilter = com.excudo.xml.writers.animations.concrete.WipeAnimationFactory.wipeFilter(was);
        org.w3c.dom.NodeList effects = timing.getElementsByTagNameNS("*", "cTn");
        for (int i = 0; i < effects.getLength(); i++) {
            Element effect = (Element) effects.item(i);
            if (!"entr".equals(effect.getAttribute("presetClass"))) continue;
            Element target = Dom.descendant(effect, "spTgt");
            Element wipe = Dom.descendant(effect, "animEffect");
            if (target == null || wipe == null || !String.valueOf(arrow).equals(target.getAttribute("spid"))
                    || !oldFilter.equals(wipe.getAttribute("filter"))) continue;
            wipe.setAttribute("filter", com.excudo.xml.writers.animations.concrete.WipeAnimationFactory.wipeFilter(now));
            effect.setAttribute("presetSubtype", String.valueOf(now.getPresetSubtype()));
            turned = true;
        }
        return turned;
    }

    /** Give the arrow a new box and path, leaving everything else about it. */
    private static void redraw(Element arrow, ShapeGeometry box, String path) {
        Element spPr = Dom.child(arrow, "spPr");
        Element xfrm = Dom.child(spPr, "xfrm");
        Element geometry = Dom.child(spPr, "custGeom");
        if (xfrm == null || geometry == null) throw new IllegalStateException("a routed arrow has lost its path");
        long cx = Math.max(1, box.getWidth()), cy = Math.max(1, box.getHeight());
        for (String attribute : new String[] {"rot", "flipH", "flipV"}) xfrm.removeAttribute(attribute);
        Element off = Dom.child(xfrm, "off"), ext = Dom.child(xfrm, "ext");
        off.setAttribute("x", String.valueOf(box.getX()));
        off.setAttribute("y", String.valueOf(box.getY()));
        ext.setAttribute("cx", String.valueOf(cx));
        ext.setAttribute("cy", String.valueOf(cy));
        spPr.replaceChild(com.excudo.xml.writers.ShapeWriter.customGeometry(arrow.getOwnerDocument(), path, cx, cy), geometry);
    }

    /** Whether {@code spid} is one of {@code shapes} or inside one. */
    /** Whether a shape is one of {@code shapes} or inside one of them. */
    static boolean within(ShapeRegistry registry, int spid, Collection<Integer> shapes) {
        for (int s = spid, depth = 0; s > 0 && depth < 32; s = registry.getParentSpid(s), depth++) {
            if (shapes.contains(s)) return true;
        }
        return false;
    }

    /** Whether a point is on, in or within {@code reach} of a shape's box. */
    private static boolean near(double[] point, ShapeGeometry g, long reach) {
        double dx = Math.max(Math.max(g.getX() - point[0], point[0] - (g.getX() + g.getWidth())), 0);
        double dy = Math.max(Math.max(g.getY() - point[1], point[1] - (g.getY() + g.getHeight())), 0);
        return dx <= reach && dy <= reach;
    }
}
