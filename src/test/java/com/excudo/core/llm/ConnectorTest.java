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

import static org.junit.Assert.*;

/**
 * Arrows between shapes. add-connector existed but the agent couldn't reach
 * it, and took a box and flips rather than the shapes to join.
 */
public class ConnectorTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Map", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.CheckingInvoker(orchestrator));
    }

    @Test
    public void anArrowBetweenShapesSideBySide() {
        int a = rect("1in", "2in"), b = rect("5in", "3in");
        int arrow = connect("{\"connectorType\":\"elbow\",\"fromSpid\":" + a + ",\"toSpid\":" + b
            + ",\"tailEnd\":\"triangle\",\"lineWidth\":\"1.5px\",\"lineColor\":\"58A6FF\"}");
        Element cxn = shape(arrow);
        assertEquals(String.valueOf(a), attr(cxn, "stCxn", "id"));
        assertEquals("leaves A's right side", "3", attr(cxn, "stCxn", "idx"));
        assertEquals("enters B's left side", "1", attr(cxn, "endCxn", "idx"));
        assertEquals("triangle", attr(cxn, "tailEnd", "type"));
        assertEquals("14288", attr(cxn, "ln", "w"));
        // A's right middle to B's left middle
        assertEnds(cxn, 3 * 914400, 2 * 914400 + 457200, 5 * 914400, 3 * 914400 + 457200);
    }

    @Test
    public void anElbowBetweenStackedShapesLeavesDownward() {
        int top = rect("2in", "1in"), bottom = rect("4in", "4in");
        int arrow = connect("{\"connectorType\":\"elbow\",\"fromSpid\":" + top + ",\"toSpid\":" + bottom + "}");
        Element cxn = shape(arrow);
        assertEquals("bottom of the upper shape", "2", attr(cxn, "stCxn", "idx"));
        assertEquals("top of the lower shape", "0", attr(cxn, "endCxn", "idx"));
        assertEquals("turned to leave vertically", "5400000", attr(cxn, "xfrm", "rot"));
        assertEnds(cxn, 3 * 914400, 2 * 914400, 5 * 914400, 4 * 914400);
    }

    /**
     * Presets number their sites differently: a snipped rectangle's right is 0
     * where a rectangle's is 3, and an ellipse has eight. The index comes
     * from the preset's own definition; a hand-written list had these wrong,
     * so PowerPoint attached the arrow to another side.
     */
    @Test
    public void anArrowAttachesAtTheSiteThatShapeHasOnThatSide() {
        int snipped = shaped("SNIP_SINGLE_CORNER_RECTANGLE", "1in", "2in");
        int diamond = shaped("FLOWCHART_DECISION", "5in", "2in");
        int ellipse = shaped("ELLIPSE", "9in", "2in");
        Element first = shape(connect("{\"fromSpid\":" + snipped + ",\"toSpid\":" + diamond + "}"));
        assertEquals("a snipped rectangle's right side", "0", attr(first, "stCxn", "idx"));
        assertEquals("a diamond can be joined too: its left", "1", attr(first, "endCxn", "idx"));
        Element second = shape(connect("{\"fromSpid\":" + diamond + ",\"toSpid\":" + ellipse + "}"));
        assertEquals("3", attr(second, "stCxn", "idx"));
        assertEquals("an ellipse's left, the third of its eight", "2", attr(second, "endCxn", "idx"));

        assertEquals(Integer.valueOf(3), com.excudo.core.geometry.ConnectorRoute.siteIndex("snip1Rect", com.excudo.core.geometry.ConnectorRoute.TOP));
        assertEquals(Integer.valueOf(0), com.excudo.core.geometry.ConnectorRoute.siteIndex("rect", com.excudo.core.geometry.ConnectorRoute.TOP));
        assertNull("a triangle has no site in the middle of its left edge's box",
            com.excudo.core.geometry.ConnectorRoute.siteIndex("triangle", com.excudo.core.geometry.ConnectorRoute.LEFT));
        assertNull(com.excudo.core.geometry.ConnectorRoute.siteIndex(null, com.excudo.core.geometry.ConnectorRoute.TOP));
    }

    /** A routed arrow is a drawn path, so it stayed behind when its shape moved. */
    @Test
    public void aRoutedArrowFollowsAShapeThatMoves() {
        int a = rect("1in", "1in"), b = rect("8in", "1in");
        int arrow = connect("{\"connectorType\":\"routed\",\"fromSpid\":" + a + ",\"toSpid\":" + b
            + ",\"tailEnd\":\"triangle\",\"lineColor\":\"58A6FF\"}");
        assertTrue("it carries what it joins: " + name(arrow), name(arrow).startsWith("excudo:route:" + a + ":" + b + ":"));
        assertTrue(endsOn(arrow, a, b));

        String moved = ShapeUnitsTest.run(dispatcher, "[{\"type\":\"move-shape\",\"slideNumber\":1,\"targetSpid\":" + b
            + ",\"x\":\"8in\",\"y\":\"5in\"}]");
        assertTrue(moved, moved.startsWith("OK") && moved.contains("arrow SPID " + arrow + " was routed again"));
        assertTrue("its end is on the shape where it is now", endsOn(arrow, a, b));
        assertEquals("the same arrow, with its style", "triangle", attr(shape(arrow), "tailEnd", "type"));
        assertEquals("58A6FF", attr(shape(arrow), "srgbClr", "val"));

        ok("{\"type\":\"resize-shape\",\"slideNumber\":1,\"targetSpid\":" + a + ",\"width\":\"1in\",\"height\":\"3in\"}");
        assertTrue("a resize is followed too", endsOn(arrow, a, b));
    }

    /** A draw is a wipe from the edge the line starts at; after a re-route it revealed the arrow from the wrong edge. */
    @Test
    public void aDrawOnAReRoutedArrowStartsWhereTheNewRouteDoes() {
        int a = rect("1in", "1in"), b = rect("8in", "1in"), c = rect("8in", "5in");
        int drawn = connect("{\"connectorType\":\"routed\",\"fromSpid\":" + a + ",\"toSpid\":" + b + "}");
        int backwards = connect("{\"connectorType\":\"routed\",\"fromSpid\":" + a + ",\"toSpid\":" + c + "}");
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + drawn + ",\"animationType\":\"draw\"}");
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + backwards + ",\"animationType\":\"wipe-up\"}");
        assertEquals("left to right", "wipe(left)", wipeOn(drawn));
        String reversed = wipeOn(backwards);

        // b goes below a: the arrow now runs down
        ok("{\"type\":\"move-shape\",\"slideNumber\":1,\"targetSpid\":" + b + ",\"x\":\"1in\",\"y\":\"4in\"}");
        assertEquals("top to bottom", "wipe(up)", wipeOn(drawn));
        ok("{\"type\":\"move-shape\",\"slideNumber\":1,\"targetSpid\":" + c + ",\"x\":\"8in\",\"y\":\"1in\"}");
        assertEquals("a wipe that wasn't a draw is left as it was set", reversed, wipeOn(backwards));
    }

    private String wipeOn(int spid) {
        org.w3c.dom.NodeList effects = slide(1).getElementsByTagNameNS("*", "animEffect");
        for (int i = 0; i < effects.getLength(); i++) {
            Element e = (Element) effects.item(i);
            if (String.valueOf(spid).equals(((Element) e.getElementsByTagNameNS("*", "spTgt").item(0)).getAttribute("spid"))) {
                return e.getAttribute("filter");
            }
        }
        throw new AssertionError("no wipe on " + spid);
    }

    @Test
    public void aRoutedArrowFollowsAGroupItsShapeIsIn() {
        int a = rect("1in", "1in"), label = rect("1in", "2.2in"), b = rect("8in", "4in");
        String grouped = ShapeUnitsTest.run(dispatcher, "[{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + a + "," + label + "\"}]");
        int group = Integer.parseInt(grouped.replaceAll("(?s).*spids? (\\d+).*", "$1"));
        int arrow = connect("{\"connectorType\":\"routed\",\"fromSpid\":" + group + ",\"toSpid\":" + b + "}");
        ok("{\"type\":\"move-shape\",\"slideNumber\":1,\"targetSpid\":" + group + ",\"x\":\"3in\",\"y\":\"0.5in\"}");
        assertTrue(endsOn(arrow, group, b));

        // Lined up by arrange, which moves shapes too
        int c = rect("1in", "6in");
        int second = connect("{\"connectorType\":\"routed\",\"fromSpid\":" + c + ",\"toSpid\":" + b + "}");
        ok("{\"type\":\"arrange\",\"slideNumber\":1,\"operation\":\"align-top\",\"targets\":\"" + c + "," + b + "\"}");
        assertTrue(endsOn(second, c, b));
    }

    /** An arrow that's been moved off its shapes isn't theirs to drag about any more. */
    @Test
    public void anArrowTakenOffItsShapesIsLeftAlone() {
        int a = rect("1in", "1in"), b = rect("8in", "1in");
        int arrow = connect("{\"connectorType\":\"routed\",\"fromSpid\":" + a + ",\"toSpid\":" + b + "}");
        ok("{\"type\":\"move-shape\",\"slideNumber\":1,\"targetSpid\":" + arrow + ",\"x\":\"3in\",\"y\":\"6in\"}");
        String before = com.excudo.core.utils.Dom.toXml(shape(arrow));
        String moved = ShapeUnitsTest.run(dispatcher, "[{\"type\":\"move-shape\",\"slideNumber\":1,\"targetSpid\":" + b
            + ",\"x\":\"8in\",\"y\":\"3in\"}]");
        assertTrue(moved, moved.startsWith("OK") && !moved.contains("routed again"));
        assertEquals(before, com.excudo.core.utils.Dom.toXml(shape(arrow)));
    }

    private String name(int spid) {
        return orchestrator.getShapeRegistry(1).getData().get().getShape(spid).getName();
    }

    /** Whether the arrow starts on (or right by) one shape's box and ends on the other's. */
    private boolean endsOn(int arrow, int from, int to) {
        var registry = orchestrator.getShapeRegistry(1).getData().get();
        double[] start = com.excudo.core.commands.mutating.slide.MotionPaths.lineStart(orchestrator, 1, arrow, false);
        double[] end = com.excudo.core.commands.mutating.slide.MotionPaths.lineStart(orchestrator, 1, arrow, true);
        return by(start, registry.getShape(from).getGeometry()) && by(end, registry.getShape(to).getGeometry());
    }

    private static boolean by(double[] p, com.excudo.core.model.ShapeGeometry g) {
        long reach = 20 * 9525L;
        return p[0] >= g.getX() - reach && p[0] <= g.getX() + g.getWidth() + reach
            && p[1] >= g.getY() - reach && p[1] <= g.getY() + g.getHeight() + reach;
    }

    /** Every shape a Mermaid node becomes is one the registry has. */
    @Test
    public void mermaidNodesMapToRealPresets() {
        for (var hint : com.excudo.core.mermaid.ast.NodeShapeHint.values()) {
            String preset = com.excudo.core.mermaid.emitter.ShapeHintMapper.toOoxmlPreset(hint);
            assertTrue(hint + " -> " + preset, com.excudo.core.geometry.PresetGeometryRegistry.contains(preset));
        }
    }

    @Test
    public void anArrowUpAndLeft() {
        int low = rect("5in", "5in"), high = rect("1in", "1in");
        Element cxn = shape(connect("{\"connectorType\":\"elbow\",\"fromSpid\":" + low + ",\"toSpid\":" + high + "}"));
        // Top of the lower shape to the bottom of the upper one
        assertEnds(cxn, 6 * 914400, 5 * 914400, 2 * 914400, 2 * 914400);
    }

    @Test
    public void aFreeLineBetweenPoints() {
        Element cxn = shape(connect("{\"x1\":\"4in\",\"y1\":\"1in\",\"x2\":\"1in\",\"y2\":\"3in\",\"lineDash\":\"dash\"}"));
        assertEquals("dash", attr(cxn, "prstDash", "val"));
        assertEnds(cxn, 4 * 914400, 914400, 914400, 3 * 914400);
    }

    @Test
    public void aShapeInsideAGroupCanBeJoined() {
        // As PowerPoint does it: the connector stays at the top level and
        // attaches to the grouped shape's own id
        int a = rect("1in", "1in"), label = rect("1in", "2.2in"), b = rect("6in", "1in");
        ok("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + a + "," + label + "\"}");
        int c = connect(",\"fromSpid\":" + a + ",\"toSpid\":" + b + "}");
        Element cxn = shape(c);
        assertEquals("spTree", cxn.getParentNode().getLocalName());
        assertEquals(String.valueOf(a), attr(cxn, "stCxn", "id"));
        assertEquals(String.valueOf(b), attr(cxn, "endCxn", "id"));
        assertEnds(cxn, 3 * 914400, 1371600, 6 * 914400, 1371600);
    }

    @Test
    public void aClonedSlideKeepsItsArrows() {
        int a = rect("1in", "2in"), b = rect("5in", "2in");
        connect("{\"fromSpid\":" + a + ",\"toSpid\":" + b
            + ",\"tailEnd\":\"triangle\",\"lineWidth\":\"2px\",\"lineDash\":\"dash\",\"lineColor\":\"8B949E\"}");
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":1}");
        String json = synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")),
            synth.lastIndexOf(']') + 1);
        orchestrator.createSlide(2, "Copy", "slideLayout7");
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 2);
        in.addProperty("script", JsonParser.parseString(json).toString());
        String ran = dispatcher.dispatch("run_slide_script", in.toString());
        assertTrue(ran, ran.startsWith("Ran"));

        Element cxn = (Element) slide(2).getElementsByTagNameNS("*", "cxnSp").item(0);
        assertNotNull("the arrow came across", cxn);
        assertEquals("19050", attr(cxn, "ln", "w"));
        assertEquals("dash", attr(cxn, "prstDash", "val"));
        assertEquals("triangle", attr(cxn, "tailEnd", "type"));
        assertEquals("8B949E", attr(cxn, "srgbClr", "val"));
        // Bound to the copy of A on slide 2 (ids are per slide, so it may reuse A's)
        String start = attr(cxn, "stCxn", "id");
        NodeList ids = slide(2).getElementsByTagNameNS("*", "cNvPr");
        Element copyOfA = null;
        for (int i = 0; i < ids.getLength(); i++) {
            Element id = (Element) ids.item(i);
            if (start.equals(id.getAttribute("id"))) copyOfA = (Element) id.getParentNode().getParentNode();
        }
        assertNotNull("the start shape is on slide 2", copyOfA);
        assertEquals("it's the copy of A", "914400", attr(copyOfA, "off", "x"));
    }

    // ========== Helpers ==========

    /**
     * Where PowerPoint draws the connector's ends: from the box's top-left
     * to bottom-right, flipped, then turned about the centre.
     */
    private static void assertEnds(Element cxn, long sx, long sy, long ex, long ey) {
        Element xfrm = (Element) cxn.getElementsByTagNameNS("*", "xfrm").item(0);
        Element off = (Element) xfrm.getElementsByTagNameNS("*", "off").item(0);
        Element ext = (Element) xfrm.getElementsByTagNameNS("*", "ext").item(0);
        double x = Long.parseLong(off.getAttribute("x")), y = Long.parseLong(off.getAttribute("y"));
        double w = Long.parseLong(ext.getAttribute("cx")), h = Long.parseLong(ext.getAttribute("cy"));
        boolean flipH = "1".equals(xfrm.getAttribute("flipH")), flipV = "1".equals(xfrm.getAttribute("flipV"));
        double rot = xfrm.hasAttribute("rot") ? Math.toRadians(Long.parseLong(xfrm.getAttribute("rot")) / 60000.0) : 0;
        double cx = x + w / 2, cy = y + h / 2;
        double[] start = turn(flipH ? w / 2 : -w / 2, flipV ? h / 2 : -h / 2, rot, cx, cy);
        double[] end = turn(flipH ? -w / 2 : w / 2, flipV ? -h / 2 : h / 2, rot, cx, cy);
        assertEquals("start x", sx, start[0], 2);
        assertEquals("start y", sy, start[1], 2);
        assertEquals("end x", ex, end[0], 2);
        assertEquals("end y", ey, end[1], 2);
    }

    private static double[] turn(double dx, double dy, double rot, double cx, double cy) {
        return new double[] {cx + dx * Math.cos(rot) - dy * Math.sin(rot), cy + dx * Math.sin(rot) + dy * Math.cos(rot)};
    }

    /** A 2in x 1in rectangle at (x, y). */
    private int rect(String x, String y) {
        return shaped("RECTANGLE", x, y);
    }

    private int shaped(String type, String x, String y) {
        String out = ShapeUnitsTest.run(dispatcher, "[{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"" + type + "\","
            + "\"x\":\"" + x + "\",\"y\":\"" + y + "\",\"width\":\"2in\",\"height\":\"1in\"}]");
        assertTrue(out, out.startsWith("OK"));
        return Integer.parseInt(out.replaceAll("(?s).*spid (\\d+).*", "$1"));
    }

    private int connect(String fields) {
        String command = "{\"type\":\"add-connector\",\"slideNumber\":1," + fields.substring(1);
        String out = ShapeUnitsTest.run(dispatcher, "[" + command + "]");
        assertTrue(out, out.startsWith("OK"));
        return Integer.parseInt(out.replaceAll("(?s).*spid (\\d+).*", "$1"));
    }

    private void ok(String command) {
        String out = ShapeUnitsTest.run(dispatcher, "[" + command + "]");
        assertTrue(out, out.startsWith("OK"));
    }

    private org.w3c.dom.Document slide(int n) {
        return orchestrator.getContext().get().getDocument().getSlideDocument(n);
    }

    private Element shape(int spid) {
        NodeList ids = slide(1).getElementsByTagNameNS("*", "cNvPr");
        for (int i = 0; i < ids.getLength(); i++) {
            Element id = (Element) ids.item(i);
            if (String.valueOf(spid).equals(id.getAttribute("id"))) return (Element) id.getParentNode().getParentNode();
        }
        fail("no shape " + spid);
        return null;
    }

    private static String attr(Element parent, String localName, String attr) {
        NodeList list = parent.getElementsByTagNameNS("*", localName);
        assertTrue("no " + localName, list.getLength() > 0);
        return ((Element) list.item(0)).getAttribute(attr);
    }
}
