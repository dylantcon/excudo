package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * Entrances that bounce, shapes that shake, and dots that flow along a
 * line: motion a diagram talk asks for that PowerPoint has no single
 * effect for, built from keyframes and motion paths it plays everywhere.
 */
public class BounceShakeFlowTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Motion", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator),
            new com.excudo.test.utils.CheckingInvoker(orchestrator));
    }

    @Test
    public void aDropBouncesPastWhereItLandsAndSettles() {
        int a = shape("1in", "1in");
        ok(anim(a, "fly-in-top", ",\"bounce\":true"));
        List<String> y = keyframes(a, "ppt_y");
        assertEquals("start, past, short, rest: " + y, List.of("0-#ppt_h/2", "#ppt_y+0.025", "#ppt_y-0.008", "#ppt_y"), y);
        assertTrue(animations().contains("bounce"));

        int b = shape("4in", "1in");
        ok(anim(b, "fly-in-bottom", ",\"bounce\":true"));
        assertEquals("from below it overshoots upward", "#ppt_y-0.025", keyframes(b, "ppt_y").get(1));

        int c = shape("7in", "1in");
        ok(anim(c, "zoom", ",\"bounce\":true"));
        assertEquals("a stamp: past full size to 130%", "#ppt_w*1.3", keyframes(c, "ppt_w").get(1));
    }

    @Test
    public void bounceIsForEntrancesThatMove() {
        int a = shape("1in", "1in");
        assertTrue(fail(anim(a, "fade", ",\"bounce\":true")).contains("bounce is for fly-in and zoom"));
        assertTrue(fail(anim(a, "fly-in-left", ",\"direction\":\"out\",\"bounce\":true")).contains("bounce is for"));
    }

    @Test
    public void aShakeGoesSideToSideAndEndsWhereItBegan() {
        int a = shape("1in", "1in");
        ok(anim(a, "shake", ",\"amplitude\":\"6px\",\"cycles\":3"));
        String path = path(a);
        String[] nums = path.replaceAll("[MLC]", " ").trim().split("\\s+");
        assertEquals("start, 3 cycles of out and back, home: " + path, 2 * (1 + 3 * 2 + 1), nums.length);
        double sixPx = 6 * 9525.0 / 12192000;
        assertEquals(sixPx, Double.parseDouble(nums[2]), 1e-5);
        assertEquals(-sixPx, Double.parseDouble(nums[4]), 1e-5);
        assertEquals("0", nums[nums.length - 2]);
        assertEquals("0", nums[nums.length - 1]);
        assertFalse("a shake keeps an even speed", presetCTn(a).hasAttribute("accel"));
        assertTrue(fail(anim(a, "fade", ",\"cycles\":3")).contains("for shake"));
    }

    @Test
    public void dotsFlowAlongALine() {
        int line = connector("1in", "2in", "6in", "2in");
        String out = run("{\"type\":\"flow-along\",\"slideNumber\":1,\"targetSpid\":" + line
            + ",\"dots\":3,\"durationMs\":1500,\"bothWays\":true,\"trigger\":\"with-previous\"}");
        assertTrue(out, out.startsWith("OK") && out.contains("flow-along: 3 dots"));
        String listed = animations();
        assertEquals("each dot appears and travels: " + listed, 6, listed.split("MOTION_CUSTOM|APPEAR").length - 1);
        assertTrue(listed, listed.contains("repeat until-end"));
        assertTrue("a steady flow, not easing at each end: " + listed, listed.contains("easing linear"));
        assertTrue("staggered a third of the trip apart: " + listed, listed.contains("delay 500ms") && listed.contains("delay 1000ms"));

        List<Element> dots = new ArrayList<>();
        NodeList names = slide().getElementsByTagNameNS("*", "cNvPr");
        for (int i = 0; i < names.getLength(); i++) {
            Element n = (Element) names.item(i);
            if ("excudo:flow".equals(n.getAttribute("name"))) dots.add((Element) n.getParentNode().getParentNode());
        }
        assertEquals(3, dots.size());
        // The second runs the other way, so it waits at the line's end
        assertEquals(914400 - 38100, off(dots.get(0))[0]);
        assertEquals(6 * 914400 - 38100, off(dots.get(1))[0]);
        String report = dispatcher.dispatch("validate_layout", "{\"slideNumber\":1}");
        assertFalse(report, report.contains("SHAPE_OVERLAP"));
    }

    @Test
    public void aRouteRunsBackwards() {
        com.excudo.core.geometry.TravelPath.Route r = com.excudo.core.geometry.TravelPath
            .alongConnector("bentConnector3", 0, 0, 100, 50, false, false, 0, 0.5);
        com.excudo.core.geometry.TravelPath.Route back = r.reversed();
        assertArrayEquals(r.end(), back.start(), 1e-9);
        assertArrayEquals(r.start(), back.end(), 1e-9);
    }

    // ========== Helpers ==========

    private int shape(String x, String y) {
        return spid(run("{\"type\":\"add-shape\",\"slideNumber\":1,\"x\":\"" + x + "\",\"y\":\"" + y
            + "\",\"width\":\"1in\",\"height\":\"1in\"}"));
    }

    private int connector(String x1, String y1, String x2, String y2) {
        return spid(run("{\"type\":\"add-connector\",\"slideNumber\":1,\"x1\":\"" + x1 + "\",\"y1\":\"" + y1
            + "\",\"x2\":\"" + x2 + "\",\"y2\":\"" + y2 + "\"}"));
    }

    private static int spid(String out) {
        assertTrue(out, out.startsWith("OK"));
        return Integer.parseInt(out.replaceAll("(?s).*spid (\\d+).*", "$1"));
    }

    private static String anim(int spid, String type, String extra) {
        return "{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + spid
            + ",\"animationType\":\"" + type + "\"" + extra + "}";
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

    private String animations() {
        return dispatcher.dispatch("get_slide_animations", "{\"slideNumber\":1}");
    }

    private org.w3c.dom.Document slide() {
        return orchestrator.getContext().get().getDocument().getSlideDocument(1);
    }

    private Element presetCTn(int spid) {
        NodeList targets = slide().getElementsByTagNameNS("*", "spTgt");
        for (int i = 0; i < targets.getLength(); i++) {
            Element t = (Element) targets.item(i);
            if (!String.valueOf(spid).equals(t.getAttribute("spid"))) continue;
            for (org.w3c.dom.Node n = t.getParentNode(); n != null; n = n.getParentNode()) {
                if (n instanceof Element e && "cTn".equals(e.getLocalName()) && e.hasAttribute("presetID")) return e;
            }
        }
        throw new AssertionError("no effect on " + spid);
    }

    /** The keyframe values of the effect's p:anim on {@code attribute}. */
    private List<String> keyframes(int spid, String attribute) {
        NodeList anims = presetCTn(spid).getElementsByTagNameNS("*", "anim");
        for (int i = 0; i < anims.getLength(); i++) {
            Element anim = (Element) anims.item(i);
            if (!attribute.equals(anim.getElementsByTagNameNS("*", "attrName").item(0).getTextContent())) continue;
            List<String> values = new ArrayList<>();
            NodeList tavs = anim.getElementsByTagNameNS("*", "tav");
            for (int k = 0; k < tavs.getLength(); k++) {
                Element v = (Element) ((Element) tavs.item(k)).getElementsByTagNameNS("*", "val").item(0).getFirstChild();
                values.add(v.getAttribute("val"));
            }
            return values;
        }
        throw new AssertionError("no " + attribute + " animation");
    }

    private String path(int spid) {
        return ((Element) presetCTn(spid).getElementsByTagNameNS("*", "animMotion").item(0)).getAttribute("path").trim();
    }

    private static long[] off(Element shape) {
        Element o = (Element) shape.getElementsByTagNameNS("*", "off").item(0);
        return new long[] {Long.parseLong(o.getAttribute("x")), Long.parseLong(o.getAttribute("y"))};
    }
}
