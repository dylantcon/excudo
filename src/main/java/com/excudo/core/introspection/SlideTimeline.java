package com.excudo.core.introspection;

import com.excudo.core.model.SlideSize;
import com.excudo.core.utils.Dom;
import com.excudo.core.utils.XMLConstants;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What a slide looks like as its clicks go by, read from its main animation
 * sequence: which shapes show, and where a motion path, a colour change, a
 * grow, a spin or a transparency effect has left them.
 *
 * <p>Click 0 is the slide as it opens: effects set to start with the slide
 * have played, and a shape whose first effect is an entrance is hidden, as
 * PowerPoint shows it. After click N, every effect of clicks 1 to N has
 * finished. What an effect is goes by its class (entrance, exit, path,
 * emphasis), as PowerPoint decides it: a motion path is written with a set
 * of visibility too, and isn't an entrance for that.
 *
 * <p>Left out: effects on one paragraph of a shape (the shape shows whole),
 * sequences started by clicking a shape, and effects that undo themselves
 * (auto-reverse, or not held at their end).
 */
public final class SlideTimeline {

    private enum Kind { SHOW, HIDE, MOVE, FILL, LINE, TEXT, OPACITY, SCALE, TURN }

    /** One effect on a whole shape: x and y are a move or scale, colour a hex, amount an opacity or an angle. */
    private record Step(int click, int order, int spid, Kind kind, double x, double y, String colour, double amount) {}

    /**
     * A point in the sequence, for asking how things stand just before it:
     * the end of it all, right after one effect, or the start of a new click
     * put before or after that effect's click.
     */
    public record Point(Integer effectId, int side) {
        public static Point end() { return new Point(null, 0); }
        /** Right after the effect with this id (the id get_slide_animations lists), in its click. */
        public static Point with(int effectId) { return new Point(effectId, 0); }
        /** A new click right after the click that effect is in. */
        public static Point afterClickOf(int effectId) { return new Point(effectId, 1); }
        /** A new click right before the click that effect is in. */
        public static Point beforeClickOf(int effectId) { return new Point(effectId, -1); }
    }

    /** Each effect's click and its place in the whole sequence, by its id. */
    private final Map<Integer, int[]> placed = new LinkedHashMap<>();
    private int order;

    private final List<Step> steps = new ArrayList<>();
    private int clicks;

    private SlideTimeline() {}

    public static SlideTimeline of(Document slide) {
        SlideTimeline timeline = new SlideTimeline();
        Element main = slide == null ? null : mainSequence(slide);
        if (main == null) return timeline;
        for (Element group : Dom.children(Dom.child(main, "childTnLst"), "par")) {
            if (!startsWithTheSlide(group)) timeline.clicks++;
            NodeList cTns = group.getElementsByTagNameNS("*", "cTn");
            for (int i = 0; i < cTns.getLength(); i++) {
                Element effect = (Element) cTns.item(i);
                if (!effect.hasAttribute("presetClass")) continue;
                timeline.order++;
                try {
                    timeline.placed.put(Integer.parseInt(effect.getAttribute("id")), new int[] {timeline.clicks, timeline.order});
                } catch (NumberFormatException ignored) {
                    // an effect with no usable id can't be pointed at
                }
                timeline.read(effect);
            }
        }
        return timeline;
    }

    /** How many clicks the slide takes to play through. */
    public int clicks() {
        return clicks;
    }

    /** The shapes not showing once {@code click} clicks have played (0: as the slide opens). */
    public Set<Integer> hiddenAfter(int click) {
        Map<Integer, Boolean> visible = new LinkedHashMap<>();
        // A shape whose first effect brings it in isn't there until then
        for (Step s : steps) {
            if (s.kind() == Kind.SHOW || s.kind() == Kind.HIDE) visible.putIfAbsent(s.spid(), s.kind() == Kind.HIDE);
        }
        for (Step s : steps) {
            if (s.click() > click) continue;
            if (s.kind() == Kind.SHOW) visible.put(s.spid(), true);
            if (s.kind() == Kind.HIDE) visible.put(s.spid(), false);
        }
        Set<Integer> hidden = new HashSet<>();
        visible.forEach((spid, shown) -> { if (!shown) hidden.add(spid); });
        return hidden;
    }

    /**
     * Where the shape's motion paths have left it once all have played, as
     * fractions of the slide's width and height from where it's laid out;
     * {0, 0} when it has none. PowerPoint measures every path from the
     * laid-out position, so this is where the last one ends.
     */
    public double[] restingOffset(int spid) {
        return restingOffset(spid, Point.end());
    }

    /**
     * Where the shape's motion paths have left it by {@code point} in the
     * sequence: what an effect put there would find. A point naming an effect
     * the slide doesn't have counts as the end.
     */
    public double[] restingOffset(int spid, Point point) {
        int[] at = point.effectId() == null ? null : placed.get(point.effectId());
        double[] offset = {0, 0};
        for (Step s : steps) {
            if (s.kind() != Kind.MOVE || s.spid() != spid) continue;
            boolean earlier = at == null
                || (point.side() == 0 ? s.order() <= at[1] : point.side() > 0 ? s.click() <= at[0] : s.click() < at[0]);
            if (earlier) offset = new double[] {s.x(), s.y()};
        }
        return offset;
    }

    /**
     * Change {@code copy}, a copy of the slide this timeline was read from,
     * into the slide as it stands after {@code click} clicks: hidden shapes
     * taken out, moved shapes where their paths end, recoloured and turned
     * shapes as their effects left them.
     *
     * @return how far grown or shrunk shapes are scaled, across and down, by id. That's for the drawing to do:
     *         PowerPoint scales the shape as drawn, text and all, where a smaller box would wrap its text afresh
     */
    public Map<Integer, double[]> applyTo(Document copy, int click, SlideSize slide) {
        Map<Integer, Element> shapes = shapesById(copy);
        for (int spid : hiddenAfter(click)) {
            Element shape = shapes.remove(spid);
            if (shape != null && shape.getParentNode() != null) shape.getParentNode().removeChild(shape);
        }
        // A motion path starts from where the shape is laid out, so of several the last one played decides
        Map<Integer, Step> moves = new LinkedHashMap<>();
        Map<Integer, double[]> scales = new LinkedHashMap<>();
        for (Step s : steps) {
            if (s.click() > click) continue;
            Element shape = shapes.get(s.spid());
            if (shape == null) continue;
            switch (s.kind()) {
                case MOVE -> moves.put(s.spid(), s);
                case FILL -> ShapePaint.fill(shape, s.colour());
                case LINE -> ShapePaint.line(shape, s.colour());
                case TEXT -> ShapePaint.text(shape, s.colour());
                case OPACITY -> ShapePaint.opacity(shape, s.amount());
                case SCALE -> scales.merge(s.spid(), new double[] {s.x(), s.y()},
                    (was, by) -> new double[] {was[0] * by[0], was[1] * by[1]});
                case TURN -> ShapePaint.turn(shape, s.amount());
                default -> { /* showing and hiding are done above */ }
            }
        }
        for (Step s : moves.values()) {
            ShapePaint.move(shapes.get(s.spid()), Math.round(s.x() * slide.width()), Math.round(s.y() * slide.height()));
        }
        return scales;
    }

    private void read(Element effect) {
        Integer spid = wholeShapeTarget(effect);
        if (spid == null) return;
        String kind = effect.getAttribute("presetClass");
        if (kind.equals("entr")) {
            steps.add(new Step(clicks, order, spid, Kind.SHOW, 0, 0, null, 0));
        } else if (kind.equals("exit")) {
            steps.add(new Step(clicks, order, spid, Kind.HIDE, 0, 0, null, 0));
        } else if (kind.equals("path")) {
            Element motion = Dom.descendant(effect, "animMotion");
            double[] end = motion == null || undoesItself(effect) ? null : endOf(motion.getAttribute("path"));
            if (end != null) steps.add(new Step(clicks, order, spid, Kind.MOVE, end[0], end[1], null, 0));
        } else if (kind.equals("emph") && !undoesItself(effect)) {
            readEmphasis(effect, spid);
        }
    }

    private void readEmphasis(Element effect, int spid) {
        Map<String, String> colours = new LinkedHashMap<>();
        NodeList changes = effect.getElementsByTagNameNS("*", "animClr");
        for (int i = 0; i < changes.getLength(); i++) {
            Element change = (Element) changes.item(i);
            Element attribute = Dom.descendant(change, "attrName");
            Element to = Dom.descendant(Dom.child(change, "to"), "srgbClr");
            if (attribute != null && to != null) colours.put(attribute.getTextContent().trim(), to.getAttribute("val"));
        }
        // A font colour change is written with a fill colour too, which isn't the shape's fill
        if (colours.containsKey("style.color")) {
            steps.add(new Step(clicks, order, spid, Kind.TEXT, 0, 0, colours.get("style.color"), 0));
        } else if (colours.containsKey("fillcolor")) {
            steps.add(new Step(clicks, order, spid, Kind.FILL, 0, 0, colours.get("fillcolor"), 0));
        }
        if (colours.containsKey("stroke.color")) {
            steps.add(new Step(clicks, order, spid, Kind.LINE, 0, 0, colours.get("stroke.color"), 0));
        }
        String opacity = com.excudo.xml.writers.animations.EmphasisEffectFactory.opacityOf(effect);
        if (opacity != null) {
            try {
                steps.add(new Step(clicks, order, spid, Kind.OPACITY, 0, 0, null, Double.parseDouble(opacity)));
            } catch (NumberFormatException ignored) {
                // not a number: no opacity to apply
            }
        }
        Element scale = Dom.descendant(effect, "animScale");
        Element by = scale == null ? null : Dom.child(scale, "by");
        if (by != null) {
            try {
                steps.add(new Step(clicks, order, spid, Kind.SCALE, Integer.parseInt(by.getAttribute("x")) / 100000.0,
                    Integer.parseInt(by.getAttribute("y")) / 100000.0, null, 0));
            } catch (NumberFormatException ignored) {
                // no factor: nothing to scale by
            }
        }
        Element turn = Dom.descendant(effect, "animRot");
        if (turn != null && !turn.getAttribute("by").isEmpty()) {
            try {
                steps.add(new Step(clicks, order, spid, Kind.TURN, 0, 0, null, Long.parseLong(turn.getAttribute("by"))));
            } catch (NumberFormatException ignored) {
                // no angle: nothing to turn by
            }
        }
    }

    /** The shape an effect is on, or null when it's on part of one (a paragraph, a text range). */
    private static Integer wholeShapeTarget(Element effect) {
        Element target = Dom.descendant(effect, "spTgt");
        if (target == null || !Dom.children(target).isEmpty()) return null;
        try {
            return Integer.parseInt(target.getAttribute("spid"));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Whether the effect plays back to where it started, or isn't held once it ends. */
    private static boolean undoesItself(Element effect) {
        if ("1".equals(effect.getAttribute("autoRev"))) return true;
        NodeList inner = effect.getElementsByTagNameNS("*", "cTn");
        for (int i = 0; i < inner.getLength(); i++) {
            if ("1".equals(((Element) inner.item(i)).getAttribute("autoRev"))) return true;
        }
        return !effect.getAttribute("fill").isEmpty() && !"hold".equals(effect.getAttribute("fill"));
    }

    /** Where a motion path starts, as fractions of the slide's width and height; null if it has no points. */
    public static double[] startOf(String path) {
        String[] tokens = path.trim().split("[\\s,]+");
        for (int i = 0; i + 1 < tokens.length; i++) {
            try {
                return new double[] {Double.parseDouble(tokens[i]), Double.parseDouble(tokens[i + 1])};
            } catch (NumberFormatException e) {
                // a command letter: its numbers come next
            }
        }
        return null;
    }

    /** Where a motion path ends, as fractions of the slide's width and height; null if it has no points. */
    public static double[] endOf(String path) {
        double[] end = null;
        String[] tokens = path.trim().split("[\\s,]+");
        for (int i = 0; i + 1 < tokens.length; i++) {
            try {
                double x = Double.parseDouble(tokens[i]), y = Double.parseDouble(tokens[i + 1]);
                end = new double[] {x, y};
                i++;
            } catch (NumberFormatException e) {
                // a command letter: the numbers after it are read on the next turns
            }
        }
        return end;
    }

    private static Map<Integer, Element> shapesById(Document slide) {
        Map<Integer, Element> shapes = new LinkedHashMap<>();
        NodeList ids = slide.getElementsByTagNameNS(XMLConstants.PRESENTATION_NS, "cNvPr");
        for (int i = 0; i < ids.getLength(); i++) {
            Element id = (Element) ids.item(i);
            try {
                shapes.put(Integer.parseInt(id.getAttribute("id")), (Element) id.getParentNode().getParentNode());
            } catch (NumberFormatException ignored) {
                // no usable id: nothing can target it
            }
        }
        return shapes;
    }

    private static Element mainSequence(Document slide) {
        NodeList cTns = slide.getElementsByTagNameNS("*", "cTn");
        for (int i = 0; i < cTns.getLength(); i++) {
            Element cTn = (Element) cTns.item(i);
            if ("mainSeq".equals(cTn.getAttribute("nodeType"))) return cTn;
        }
        return null;
    }

    /** Whether a group of the main sequence begins when the slide does, not on a click. */
    private static boolean startsWithTheSlide(Element group) {
        Element conditions = Dom.child(Dom.child(group, "cTn"), "stCondLst");
        for (Element cond : Dom.children(conditions, "cond")) {
            if ("onBegin".equals(cond.getAttribute("evt"))) return true;
        }
        return false;
    }
}
