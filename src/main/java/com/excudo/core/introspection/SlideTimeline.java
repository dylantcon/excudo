package com.excudo.core.introspection;

import com.excudo.core.utils.Dom;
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
 * Which shapes a slide shows as its clicks go by, read from its main
 * animation sequence. Every effect that shows or hides a shape does it
 * with a set of style.visibility; the timeline replays those sets.
 *
 * <p>Click 0 is the slide as it opens: effects set to start with the slide
 * have played, and a shape whose first effect is an entrance is hidden, as
 * PowerPoint shows it. After click N, every effect of clicks 1 to N has
 * finished. Effects on one paragraph of a shape are left out (the shape
 * shows whole), and so are sequences started by clicking a shape.
 */
public final class SlideTimeline {

    /** One set of a shape's visibility. */
    private record Step(int click, int spid, boolean visible) {}

    private final List<Step> steps = new ArrayList<>();
    private int clicks;

    private SlideTimeline() {}

    public static SlideTimeline of(Document slide) {
        SlideTimeline timeline = new SlideTimeline();
        Element main = slide == null ? null : mainSequence(slide);
        if (main == null) return timeline;
        for (Element group : Dom.children(Dom.child(main, "childTnLst"), "par")) {
            if (!startsWithTheSlide(group)) timeline.clicks++;
            NodeList sets = group.getElementsByTagNameNS("*", "set");
            for (int i = 0; i < sets.getLength(); i++) timeline.read((Element) sets.item(i));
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
        // A shape that's first shown by an effect isn't there until then
        for (Step s : steps) visible.putIfAbsent(s.spid(), !s.visible());
        for (Step s : steps) {
            if (s.click() <= click) visible.put(s.spid(), s.visible());
        }
        Set<Integer> hidden = new HashSet<>();
        visible.forEach((spid, shown) -> { if (!shown) hidden.add(spid); });
        return hidden;
    }

    private void read(Element set) {
        Element attrName = Dom.descendant(set, "attrName");
        if (attrName == null || !"style.visibility".equals(attrName.getTextContent().trim())) return;
        Element target = Dom.descendant(set, "spTgt");
        Element to = Dom.descendant(Dom.child(set, "to"), "strVal");
        if (target == null || to == null) return;
        if (!Dom.children(target).isEmpty()) return; // one paragraph or a text range, not the shape
        try {
            steps.add(new Step(clicks, Integer.parseInt(target.getAttribute("spid")), "visible".equals(to.getAttribute("val"))));
        } catch (NumberFormatException ignored) {
            // not a shape id: nothing to show or hide
        }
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
