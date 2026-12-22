package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Animation timing as PowerPoint's Effect Options set it (easing, repeat,
 * auto-reverse, by letter or word), effect amounts (spin angle, scale,
 * colour), and numbers that count up. The XML expected here is what
 * PowerPoint itself writes for the same options.
 */
public class AnimationTimingTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Timing", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.CheckingInvoker(orchestrator));
    }

    @Test
    public void timingGoesOnTheEffectAsPowerPointWritesIt() {
        int a = shape("A");
        ok(anim(a, "fade", "\"easing\":\"ease-out\",\"repeat\":3,\"autoReverse\":true"));
        Element effect = presetCTn(a);
        assertEquals("3000", effect.getAttribute("repeatCount"));
        assertEquals("100000", effect.getAttribute("decel"));
        assertFalse(effect.hasAttribute("accel"));
        assertEquals("1", effect.getAttribute("autoRev"));

        int b = shape("B");
        ok(anim(b, "spin", "\"direction\":\"emphasis\",\"degrees\":720,\"easing\":\"ease-in-out\",\"repeat\":\"until-end\""));
        Element spin = presetCTn(b);
        assertEquals("indefinite", spin.getAttribute("repeatCount"));
        assertEquals("50000", spin.getAttribute("accel"));
        assertEquals("50000", spin.getAttribute("decel"));
        assertEquals("43200000", first(spin, "animRot").getAttribute("by"));

        String listed = animations(1);
        assertTrue(listed, listed.contains("FADE | on-click | 500ms | easing ease-out | repeat 3 | autoReverse"));
        assertTrue("an animRot-only effect is listed: " + listed,
            listed.contains("SPIN") && listed.contains("degrees 720 | easing ease-in-out | repeat until-end"));
    }

    @Test
    public void anEffectsTimingChangesInPlace() {
        int a = shape("A");
        ok(anim(a, "wipe-left", "\"durationMs\":500"));
        String id = presetCTn(a).getAttribute("id");
        String update = "{\"type\":\"update-animation\",\"slideNumber\":1,\"timingNodeId\":" + id + ",";
        ok(update + "\"property\":\"easing\",\"value\":\"ease-in-out\"}");
        ok(update + "\"property\":\"repeat\",\"value\":\"until-end\"}");
        ok(update + "\"property\":\"autoReverse\",\"value\":\"true\"}");
        ok(update + "\"property\":\"presetSubtype\",\"value\":\"2\"}");
        Element effect = presetCTn(a);
        assertEquals(id, effect.getAttribute("id"));
        assertEquals("50000", effect.getAttribute("accel"));
        assertEquals("indefinite", effect.getAttribute("repeatCount"));
        assertEquals("1", effect.getAttribute("autoRev"));
        ok(update + "\"property\":\"easing\",\"value\":\"linear\"}");
        ok(update + "\"property\":\"repeat\",\"value\":\"1\"}");
        assertFalse(presetCTn(a).hasAttribute("accel"));
        assertFalse(presetCTn(a).hasAttribute("repeatCount"));
        assertTrue(fail(update + "\"property\":\"easing\",\"value\":\"bouncy\"}").contains("ease-in-out"));
    }

    @Test
    public void textPlaysByLetterOrWord() {
        int a = shape("Typed");
        ok(anim(a, "appear", "\"textBy\":\"letter\",\"textDelayMs\":40"));
        Element it = first(presetCTn(a), "iterate");
        assertEquals("lt", it.getAttribute("type"));
        assertEquals("40", first(it, "tmAbs").getAttribute("val"));
        assertEquals("iterate sits between stCondLst and childTnLst", "stCondLst",
            previousElement(it).getLocalName());

        int b = shape("Word by word");
        ok(anim(b, "fade", "\"textBy\":\"word\""));
        Element words = first(presetCTn(b), "iterate");
        assertEquals("wd", words.getAttribute("type"));
        assertEquals("PowerPoint's default gap, 10% of the effect", "10000", first(words, "tmPct").getAttribute("val"));
        assertTrue(animations(1).contains("textBy letter"));
    }

    @Test
    public void colourAndScaleChanges() {
        int a = shape("Bill");
        ok(anim(a, "fill-color-change", "\"direction\":\"emphasis\",\"color\":\"#e5484d\""));
        Element fill = presetCTn(a);
        assertEquals("1", fill.getAttribute("presetID"));
        assertEquals("2", fill.getAttribute("presetSubtype"));
        assertEquals("fillcolor", first(fill, "attrName").getTextContent());
        assertEquals("E5484D", first(fill, "srgbClr").getAttribute("val"));

        int b = shape("Edge");
        ok(anim(b, "line-color-change", "\"direction\":\"emphasis\",\"color\":\"58A6FF\""));
        Element line = presetCTn(b);
        assertEquals("7", line.getAttribute("presetID"));
        assertEquals("stroke.color", first(line, "attrName").getTextContent());

        int c = shape("Grow");
        ok(anim(c, "grow-shrink", "\"direction\":\"emphasis\",\"scalePercent\":125"));
        assertEquals("125% exactly, not rounded to 130%", "125000", first(presetCTn(c), "by").getAttribute("x"));

        int d = shape("Grow more");
        ok(anim(d, "grow-shrink", "\"direction\":\"emphasis\",\"scalePercent\":115"));
        assertEquals("115% exactly, not truncated to 114.999%", "115000", first(presetCTn(d), "by").getAttribute("x"));

        String listed = animations(1);
        assertTrue(listed, listed.contains("FILL_COLOR_CHANGE") && listed.contains("color E5484D"));
        assertTrue(listed, listed.contains("LINE_COLOR_CHANGE") && listed.contains("scalePercent 125"));
    }

    @Test
    public void optionsTheEffectDoesntUseAreRefused() {
        int a = shape("A");
        assertTrue(fail(anim(a, "fade", "\"degrees\":90")).contains("degrees is for spin"));
        assertTrue(fail(anim(a, "fade", "\"color\":\"FF0000\"")).contains("color is for"));
        assertTrue(fail(anim(a, "fade", "\"scalePercent\":120")).contains("scalePercent is for"));
        assertTrue(fail(anim(a, "fill-color-change", "\"direction\":\"emphasis\",\"color\":\"red\"")).contains("6-digit hex"));
        assertTrue(fail(anim(a, "fade", "\"repeat\":\"lots\"")).contains("until-end"));
        assertTrue(fail(anim(a, "fade", "\"textDelayMs\":30")).contains("needs textBy"));
    }

    @Test
    public void aClonedSlideKeepsTimingAndClicks() {
        int a = shape("A");
        int b = shape("B");
        // b's effect is the click; a's with-previous effect belongs to that click, though a has the lower SPID
        ok(anim(b, "fade", "\"easing\":\"ease-in\",\"repeat\":2"));
        ok(anim(a, "spin", "\"direction\":\"emphasis\",\"degrees\":90,\"animationGroup\":\"with-previous\",\"autoReverse\":true"));
        int c = shape("C");
        ok(anim(c, "motion-custom", "\"path\":\"M 0 0 L 0.5 -0.1 \",\"repeat\":\"until-end\",\"animationGroup\":\"with-previous\""));
        cloneSlide();
        assertEquals("the path itself, not the type's default", path(1), path(2));
        assertTrue(path(2), path(2).contains("0.5"));
        String before = animations(1).replaceAll("id \\d+ \\| Target SPID \\d+ \\| ", "");
        String after = animations(2).replaceAll("id \\d+ \\| Target SPID \\d+ \\| ", "");
        assertEquals(before.replace("slide 1", "slide 2"), after);
    }

    @Test
    public void aNumberCountsUpToItsValue() {
        int n = text("**3,387**");
        String out = run("{\"type\":\"count-up\",\"slideNumber\":1,\"targetSpid\":" + n + ",\"delayMs\":600}");
        assertTrue(out, out.startsWith("OK") && out.contains("15 frames from 0 to 3,387"));

        List<Element> shapes = topLevelShapes(1);
        List<String> texts = new ArrayList<>();
        for (Element s : shapes) texts.add(s.getTextContent());
        int shape = texts.indexOf("3,387");
        assertEquals("the frames lie under the number, so a still view shows its value",
            shapes.size() - 1, shape);
        assertEquals("0", texts.get(0));
        assertTrue("eased out: the first step is the biggest", Integer.parseInt(texts.get(1).replace(",", "")) > 500);
        assertEquals("the run keeps its bold", "1", attr(shapes.get(0), "rPr", "b"));
        for (int i = 1; i < shape; i++) {
            int prev = Integer.parseInt(texts.get(i - 1).replace(",", "")), cur = Integer.parseInt(texts.get(i).replace(",", ""));
            assertTrue("rising " + texts, cur > prev);
        }

        String listed = animations(1);
        String[] rows = listed.strip().split("\n");
        assertEquals("in, into place and out per frame, then the number: " + listed, 1 + 15 * 3 + 1, rows.length);
        assertTrue(rows[1], rows[1].contains("starts when the slide opens") && rows[1].contains("delay 600ms"));
        assertTrue(rows[2], rows[2].contains("(exit)") && rows[2].contains("delay 680ms"));
        // Moved as they appeared, they could be seen on the way. Listed after the entrances, or they'd not start hidden
        for (int i = 2 + 15 * 2; i < rows.length; i++) {
            assertTrue("in place before the first shows: " + rows[i],
                rows[i].contains("MOTION_CUSTOM") && rows[i].contains("| 1ms") && rows[i].contains("delay 500ms"));
        }
        NodeList sets = orchestrator.getContext().get().getDocument().getSlideDocument(1).getElementsByTagNameNS("*", "set");
        assertEquals("only the entrances and exits show or hide anything", 15 * 2 + 1, sets.getLength());

        // A still view draws every shape, so the frames wait below the slide: only the number is on it
        var registry = orchestrator.getShapeRegistry(1).getData().get();
        long slideHeight = com.excudo.core.model.SlideSize.of(orchestrator.getContext().get().getDocument()).height();
        int onSlide = 0;
        for (var s : registry.getAllShapes()) {
            if (s.getGeometry().getY() < slideHeight) onSlide++;
            else assertEquals("below the number", registry.getShape(n).getGeometry().getX(), s.getGeometry().getX());
        }
        assertEquals("only the number itself", 1, onSlide);
        assertTrue(rows[31], rows[31].contains("SPID " + n) && rows[31].contains("delay 1800ms"));

        String report = dispatcher.dispatch("validate_layout", "{\"slideNumber\":1}");
        assertFalse(report, report.contains("SHAPE_OVERLAP"));
    }

    @Test
    public void decimalsAndTextAroundTheNumberStay() {
        int n = text("tests, 99.5% passing");
        ok("{\"type\":\"count-up\",\"slideNumber\":1,\"targetSpid\":" + n + ",\"from\":90,\"frames\":4,\"easing\":\"linear\"}");
        List<String> texts = new ArrayList<>();
        for (Element s : topLevelShapes(1)) texts.add(s.getTextContent());
        assertEquals(List.of("tests, 90.0% passing", "tests, 92.4% passing", "tests, 94.8% passing",
            "tests, 97.1% passing", "tests, 99.5% passing"), texts);

        assertTrue(fail("{\"type\":\"count-up\",\"slideNumber\":1,\"targetSpid\":" + text("no digits") + "}")
            .contains("no number"));
    }

    @Test
    public void undoTakesTheFramesAway() {
        int n = text("687");
        com.excudo.core.commands.mutating.slide.CountUpCommand count =
            new com.excudo.core.commands.mutating.slide.CountUpCommand(1, n, 0, 1200, 0, 15, "ease-out",
                "with-previous", orchestrator);
        count.execute();
        assertTrue(topLevelShapes(1).size() > 2);
        count.undo();
        assertEquals(1, topLevelShapes(1).size());
        assertTrue(animations(1).contains("(none)"));
    }

    // ========== Helpers ==========

    private int shape(String label) {
        String out = run("{\"type\":\"add-shape\",\"slideNumber\":1,\"x\":\"1in\",\"y\":\"1in\",\"width\":\"2in\","
            + "\"height\":\"1in\",\"text\":\"" + label + "\"}");
        assertTrue(out, out.startsWith("OK"));
        return Integer.parseInt(out.replaceAll("(?s).*spid (\\d+).*", "$1"));
    }

    private int text(String value) {
        return shape(value);
    }

    private static String anim(int spid, String type, String extra) {
        return "{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + spid + ",\"animationType\":\""
            + type + "\"," + extra + "}";
    }

    private String run(String command) {
        return ShapeUnitsTest.run(dispatcher, "[" + command + "]");
    }

    private void ok(String command) {
        String out = run(command);
        assertTrue(out, out.startsWith("OK"));
    }

    private String fail(String command) {
        String out = run(command);
        assertFalse(out, out.startsWith("OK"));
        return out;
    }

    private String animations(int slide) {
        return dispatcher.dispatch("get_slide_animations", "{\"slideNumber\":" + slide + "}");
    }

    private void cloneSlide() {
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":1}");
        String json = synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")),
            synth.lastIndexOf(']') + 1);
        orchestrator.createSlide(2, "Copy", "slideLayout7");
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 2);
        in.addProperty("script", JsonParser.parseString(json).toString());
        String ran = dispatcher.dispatch("run_slide_script", in.toString());
        assertTrue(ran, ran.startsWith("Ran"));
    }

    private String path(int slide) {
        return ((Element) slide(slide).getElementsByTagNameNS("*", "animMotion").item(0)).getAttribute("path");
    }

    private org.w3c.dom.Document slide(int n) {
        return orchestrator.getContext().get().getDocument().getSlideDocument(n);
    }

    /** The effect's own cTn (the one with presetID) for the shape's first effect. */
    private Element presetCTn(int spid) {
        NodeList targets = slide(1).getElementsByTagNameNS("*", "spTgt");
        for (int i = 0; i < targets.getLength(); i++) {
            Element t = (Element) targets.item(i);
            if (!String.valueOf(spid).equals(t.getAttribute("spid"))) continue;
            for (org.w3c.dom.Node n = t.getParentNode(); n != null; n = n.getParentNode()) {
                if (n instanceof Element e && "cTn".equals(e.getLocalName()) && e.hasAttribute("presetID")) return e;
            }
        }
        throw new AssertionError("no effect on " + spid);
    }

    private List<Element> topLevelShapes(int slide) {
        Element tree = (Element) slide(slide).getElementsByTagNameNS("*", "spTree").item(0);
        List<Element> out = new ArrayList<>();
        for (org.w3c.dom.Node n = tree.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && "sp".equals(e.getLocalName())) out.add(e);
        }
        return out;
    }

    private static Element first(Element in, String local) {
        NodeList l = in.getElementsByTagNameNS("*", local);
        if (l.getLength() == 0) throw new AssertionError("no " + local);
        return (Element) l.item(0);
    }

    private static String attr(Element in, String local, String name) {
        return first(in, local).getAttribute(name);
    }

    private static Element previousElement(Element e) {
        org.w3c.dom.Node n = e.getPreviousSibling();
        while (n != null && !(n instanceof Element)) n = n.getPreviousSibling();
        return (Element) n;
    }
}
