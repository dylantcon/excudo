package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.llm.ToolDispatcher;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.test.utils.CheckingInvoker;
import com.google.gson.JsonObject;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static org.junit.Assert.*;

/** add-connector routed: right angles round the shapes in the way, written as PowerPoint can open it. */
public class RoutedConnectorTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;
    private int left, middle, right;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Map", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new CheckingInvoker(orchestrator));
        left = tile("1in");
        middle = tile("4in");
        right = tile("7in");
    }

    @Test
    public void itGoesRoundTheTileInTheWayAsAFreeformLine() {
        String out = run(routed(right, left));
        assertTrue(out, out.startsWith("OK"));
        Document slide = orchestrator.getContext().get().getDocument().getSlideDocument(1);
        assertEquals("PowerPoint won't open a connector with a custom path", 0,
            slide.getElementsByTagNameNS("*", "cxnSp").getLength());
        Element line = freeform(slide);
        Element path = (Element) line.getElementsByTagNameNS("*", "path").item(0);
        assertFalse("its path has its own size", path.getAttribute("w").isEmpty() || path.getAttribute("h").isEmpty());
        int bends = path.getElementsByTagNameNS("*", "cubicBezTo").getLength();
        assertTrue("it bends round the middle tile, every bend rounded: " + bends, bends >= 2 && bends % 2 == 0);
        assertEquals("triangle", ((Element) line.getElementsByTagNameNS("*", "tailEnd").item(0)).getAttribute("type"));
        String layout = dispatcher.dispatch("validate_layout", "{\"slideNumber\":1}");
        assertTrue("it crosses nothing: " + layout, layout.contains("No issues"));
    }

    @Test
    public void aClonedSlideKeepsTheRoute() {
        run(routed(right, left));
        Element original = freeform(orchestrator.getContext().get().getDocument().getSlideDocument(1));
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":1}");
        String json = synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")), synth.lastIndexOf(']') + 1);
        assertTrue("copied as a line with its path: " + json, json.contains("AddConnectorSpec") && json.contains("customPath"));
        orchestrator.createSlide(2, "Copy", "slideLayout7");
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 2);
        in.addProperty("script", json);
        String ran = dispatcher.dispatch("run_slide_script", in.toString());
        assertTrue(ran, ran.startsWith("Ran"));
        Element copy = freeform(orchestrator.getContext().get().getDocument().getSlideDocument(2));
        assertEquals("the same path", pathText(original), pathText(copy));
    }

    @Test
    public void dotsCanFlowAlongIt() {
        run(routed(right, left));
        Element line = freeform(orchestrator.getContext().get().getDocument().getSlideDocument(1));
        int spid = Integer.parseInt(((Element) line.getElementsByTagNameNS("*", "cNvPr").item(0)).getAttribute("id"));
        String out = run("{\"type\":\"flow-along\",\"slideNumber\":1,\"targetSpid\":" + spid + ",\"dots\":2}");
        assertTrue(out, out.startsWith("OK") && out.contains("flow-along: 2 dots"));
        // The first dot starts where the route does (on the right tile), not at its box's corner
        Element off = (Element) line.getElementsByTagNameNS("*", "off").item(0);
        Element first = (Element) line.getElementsByTagNameNS("*", "pt").item(0);
        long startX = Long.parseLong(off.getAttribute("x")) + Long.parseLong(first.getAttribute("x"));
        long startY = Long.parseLong(off.getAttribute("y")) + Long.parseLong(first.getAttribute("y"));
        int dot = Integer.parseInt(out.replaceAll("(?s).*dots \\(SPIDs (\\d+)-.*", "$1"));
        var g = orchestrator.getShapeRegistry(1).getData().get().getShape(dot).getGeometry();
        assertEquals(startX, g.getX() + g.getWidth() / 2, 1);
        assertEquals(startY, g.getY() + g.getHeight() / 2, 1);
        assertTrue("on the right tile", startX >= 7 * 914400 && startX <= 9 * 914400);
    }

    @Test
    public void mistakesSayWhatIsWrong() {
        assertTrue(run("{\"type\":\"add-connector\",\"slideNumber\":1,\"connectorType\":\"routed\",\"x1\":\"1in\","
            + "\"y1\":\"1in\",\"x2\":\"2in\",\"y2\":\"2in\"}").contains("a routed connector needs fromSpid and toSpid"));
    }

    // ========== Helpers ==========

    private static String pathText(Element shape) {
        StringBuilder sb = new StringBuilder();
        NodeList pts = shape.getElementsByTagNameNS("*", "pt");
        for (int i = 0; i < pts.getLength(); i++) {
            Element p = (Element) pts.item(i);
            sb.append(p.getAttribute("x")).append(',').append(p.getAttribute("y")).append(' ');
        }
        return sb.toString();
    }

    private static Element freeform(Document slide) {
        NodeList sps = slide.getElementsByTagNameNS("*", "sp");
        for (int i = 0; i < sps.getLength(); i++) {
            Element sp = (Element) sps.item(i);
            if (sp.getElementsByTagNameNS("*", "custGeom").getLength() > 0) return sp;
        }
        throw new AssertionError("no freeform line");
    }

    private int tile(String x) {
        return spid(run("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"roundRect\",\"x\":\"" + x + "\","
            + "\"y\":\"2in\",\"width\":\"2in\",\"height\":\"0.6in\",\"fillColor\":\"161B22\"}"));
    }

    private static String routed(int from, int to) {
        return "{\"type\":\"add-connector\",\"slideNumber\":1,\"connectorType\":\"routed\",\"fromSpid\":" + from
            + ",\"toSpid\":" + to + ",\"tailEnd\":\"triangle\",\"lineColor\":\"8B949E\"}";
    }

    private String run(String command) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", "[" + command + "]");
        return dispatcher.dispatch("execute_commands", input.toString());
    }

    private static int spid(String result) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("spids? (\\d+)").matcher(result);
        if (!m.find()) throw new AssertionError("no spid in: " + result);
        return Integer.parseInt(m.group(1));
    }

    // ========== A path of the caller's own ==========

    private static String along(String path, String more) {
        return "{\"type\":\"add-connector\",\"slideNumber\":1,\"path\":\"" + path + "\"" + more + "}";
    }

    private Element box(Element line, String of) {
        return (Element) line.getElementsByTagNameNS("*", of).item(0);
    }

    @Test
    public void aPathIsPositionsOnTheSlideAndNeedsNoBox() {
        String out = run(along("M 1in 5in L 4in 5in V 6.5in H 288pt", ",\"tailEnd\":\"triangle\""));
        assertTrue(out, out.startsWith("OK") && !out.contains("NOTE: the path"));
        Element line = freeform(orchestrator.getContext().get().getDocument().getSlideDocument(1));
        assertEquals("914400", box(line, "off").getAttribute("x"));
        assertEquals("4572000", box(line, "off").getAttribute("y"));
        assertEquals("2743200", box(line, "ext").getAttribute("cx"));
        assertEquals("1371600", box(line, "ext").getAttribute("cy"));
        assertEquals("M 0 0 L 2743200 0 L 2743200 1371600 L 2743200 1371600",
            com.excudo.core.model.OpenPaths.pathOf(line, 2743200, 1371600));
    }

    @Test
    public void aPathWithABoxStartsAtItsCornerAndSaysItIsntStretched() {
        String out = run(along("M 0,0 L 1in,1in", ",\"x\":\"2in\",\"y\":\"4in\",\"width\":\"5in\",\"height\":\"1in\""));
        assertTrue(out, out.contains("NOTE: the path is 1in by 1in"));
        Element line = freeform(orchestrator.getContext().get().getDocument().getSlideDocument(1));
        assertEquals("1828800", box(line, "off").getAttribute("x"));
        assertEquals("914400", box(line, "ext").getAttribute("cx"));
    }

    @Test
    public void aCurvesBoxIsWhereItRunsNotWhereItsHandlesAre() {
        assertTrue(run(along("M 1in 5in C 1in 7in 3in 7in 3in 5in", "")).startsWith("OK"));
        Element line = freeform(orchestrator.getContext().get().getDocument().getSlideDocument(1));
        assertEquals("1371600", box(line, "ext").getAttribute("cy"));
    }

    @Test
    public void aPathThatCantBeDrawnIsRefusedWithTheReason() {
        assertTrue(run(along("M 0 0 L 1 0.5", "")).contains("too small to see"));
        assertTrue(run(along("M 1in 1in l 2in 2in", "")).contains("'l' in the path isn't understood"));
        assertTrue(run(along("M 1in 1in L 2in", "")).contains("missing a number"));
        assertTrue(run(along("M 1in 1in L 2in 3qq", "")).contains("'3qq' in the path isn't a position"));
        assertTrue(run(along("L 1in 1in", "")).contains("must start with M"));
        assertTrue(run(along("M 1in 1in L 2in 2in", ",\"fromSpid\":" + left + ",\"toSpid\":" + right)).contains("isn't attached"));
    }
}
