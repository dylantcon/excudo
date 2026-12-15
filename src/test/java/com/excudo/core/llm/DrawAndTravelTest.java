package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.geometry.TravelPath;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static org.junit.Assert.*;

/**
 * Lines that draw themselves and shapes that travel: the two motions a
 * diagram talk uses most. Directions and positions here were checked
 * against PowerPoint's own playback and its reading of the paths.
 */
public class DrawAndTravelTest {

    private static final double IN = 914400;
    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Motion", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator));
    }

    @Test
    public void aLineDrawsFromItsStart() {
        // PowerPoint wipes in slide space whatever the connector's flips, so the
        // wipe follows which way the line runs; the filter names its starting edge
        assertEquals("wipe(left)", drawFilter("1in", "1in", "4in", "1in"));
        assertEquals("wipe(right)", drawFilter("8in", "2in", "5in", "2in"));
        assertEquals("wipe(up)", drawFilter("2in", "3in", "2in", "6in"));
        assertEquals("wipe(down)", drawFilter("3in", "6in", "3in", "3in"));
    }

    @Test
    public void wipesReadBackWithTheirDirection() {
        int a = shape("A", "1in", "1in", "1in", "1in");
        ok(anim(a, "wipe-down", ""));
        assertEquals("1", presetCTn(a).getAttribute("presetSubtype"));
        assertTrue(animations().contains("WIPE_DOWN"));
    }

    @Test
    public void anUnknownTypeIsRefusedNotPlayedAsAFade() {
        int a = shape("A", "1in", "1in", "1in", "1in");
        String out = fail(anim(a, "drwa", ""));
        assertTrue(out, out.contains("isn't an animation type") && out.contains("draw"));
        ok(anim(a, "FADE", ""));
        ok(anim(a, "fly-in-left", ""));
    }

    @Test
    public void travelToAnotherShapesCentre() {
        int token = shape("", "3in", "5.6in", "0.4in", "0.4in");
        int target = shape("Target", "8.5in", "5.5in", "1.5in", "0.8in");
        ok(anim(token, "travel", ",\"toSpid\":" + target));
        double[] end = end(path(token), 3.2 * IN, 5.8 * IN);
        assertEquals(9.25, end[0] / IN, 0.01);
        assertEquals(5.9, end[1] / IN, 0.01);
    }

    @Test
    public void travelAlongAnElbowConnector() {
        int api = shape("Api", "0.5in", "1in", "1.5in", "0.8in");
        int client = shape("Client", "4in", "3in", "1.5in", "0.8in");
        String c = run("{\"type\":\"add-connector\",\"slideNumber\":1,\"connectorType\":\"elbow\",\"fromSpid\":"
            + api + ",\"toSpid\":" + client + "}");
        int wire = Integer.parseInt(c.replaceAll("(?s).*spid (\\d+).*", "$1"));
        int token = shape("", "0.4in", "5.6in", "0.4in", "0.4in");
        ok(anim(token, "travel", ",\"alongSpid\":" + wire));

        String path = path(token);
        assertTrue("start, two bends, end: " + path, path.matches("M [^MLC]+L [^MLC]+L [^MLC]+L [^MLC]+"));
        double[] start = point(path, 0, 0.6 * IN, 5.8 * IN), end = end(path, 0.6 * IN, 5.8 * IN);
        assertEquals("Api's right side", 2.0, start[0] / IN, 0.01);
        assertEquals(1.4, start[1] / IN, 0.01);
        assertEquals("Client's left side", 4.0, end[0] / IN, 0.01);
        assertEquals(3.4, end[1] / IN, 0.01);
        assertEquals("bends halfway", 3.0, point(path, 1, 0.6 * IN, 5.8 * IN)[0] / IN, 0.01);
    }

    @Test
    public void travelAroundARingEndsWhereItStarts() {
        TravelPath.Route r = TravelPath.aroundEllipse(8 * IN, IN, 3 * IN, 3 * IN, 9.5 * IN, IN);
        String path = r.relativeTo(9.5 * IN, IN, 12192000, 6858000);
        assertTrue("starts on the shape at the top: " + path, path.startsWith("M 0 0 C "));
        assertEquals("four quarter arcs", 4, path.split("C").length - 1);
        double[] end = r.end();
        assertEquals(9.5, end[0] / IN, 0.001);
        assertEquals(1.0, end[1] / IN, 0.001);
        assertTrue("clockwise: the first arc heads right", point(path, 3, 9.5 * IN, IN)[0] / IN > 10.9);
    }

    @Test
    public void travelMistakes() {
        int a = shape("A", "1in", "1in", "1in", "1in");
        int b = shape("B", "4in", "1in", "1in", "1in");
        assertTrue(fail(anim(a, "fade", ",\"toSpid\":" + b)).contains("use animationType travel"));
        assertTrue(fail(anim(a, "travel", ",\"toSpid\":" + a)).contains("itself"));
        assertTrue(fail(anim(a, "travel", ",\"toSpid\":" + b + ",\"alongSpid\":" + b)).contains("not both"));
        assertTrue(fail(anim(a, "travel", ",\"toSpid\":999")).contains("No shape with SPID 999"));
    }

    // ========== Helpers ==========

    private String drawFilter(String x1, String y1, String x2, String y2) {
        String c = run("{\"type\":\"add-connector\",\"slideNumber\":1,\"x1\":\"" + x1 + "\",\"y1\":\"" + y1
            + "\",\"x2\":\"" + x2 + "\",\"y2\":\"" + y2 + "\"}");
        assertTrue(c, c.startsWith("OK"));
        int line = Integer.parseInt(c.replaceAll("(?s).*spid (\\d+).*", "$1"));
        ok(anim(line, "draw", ""));
        NodeList effects = presetCTn(line).getElementsByTagNameNS("*", "animEffect");
        return ((Element) effects.item(0)).getAttribute("filter");
    }

    private int shape(String label, String x, String y, String w, String h) {
        String out = run("{\"type\":\"add-shape\",\"slideNumber\":1,\"x\":\"" + x + "\",\"y\":\"" + y
            + "\",\"width\":\"" + w + "\",\"height\":\"" + h + "\",\"text\":\"" + label + "\"}");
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

    private Element presetCTn(int spid) {
        NodeList targets = orchestrator.getContext().get().getDocument().getSlideDocument(1)
            .getElementsByTagNameNS("*", "spTgt");
        for (int i = 0; i < targets.getLength(); i++) {
            Element t = (Element) targets.item(i);
            if (!String.valueOf(spid).equals(t.getAttribute("spid"))) continue;
            for (org.w3c.dom.Node n = t.getParentNode(); n != null; n = n.getParentNode()) {
                if (n instanceof Element e && "cTn".equals(e.getLocalName()) && e.hasAttribute("presetID")) return e;
            }
        }
        throw new AssertionError("no effect on " + spid);
    }

    private String path(int spid) {
        return ((Element) presetCTn(spid).getElementsByTagNameNS("*", "animMotion").item(0)).getAttribute("path").trim();
    }

    /** Point {@code i} of a path, back on the slide for a shape centred at (cx, cy). */
    private static double[] point(String path, int i, double cx, double cy) {
        String[] nums = path.replaceAll("[MLC]", " ").trim().split("\\s+");
        return new double[] {cx + Double.parseDouble(nums[i * 2]) * 12192000,
            cy + Double.parseDouble(nums[i * 2 + 1]) * 6858000};
    }

    private static double[] end(String path, double cx, double cy) {
        String[] nums = path.replaceAll("[MLC]", " ").trim().split("\\s+");
        return point(path, nums.length / 2 - 1, cx, cy);
    }
}
