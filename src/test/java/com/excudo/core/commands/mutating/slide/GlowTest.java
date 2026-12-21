package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.llm.ToolDispatcher;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.test.utils.CheckingInvoker;
import com.google.gson.JsonObject;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** set-glow and pulse-glow: PowerPoint's Glow, still and on a click. */
public class GlowTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;
    private int box, wire, a, b, group;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Glow", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new CheckingInvoker(orchestrator));
        box = spid(run("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"roundRect\",\"x\":\"1in\",\"y\":\"1in\","
            + "\"width\":\"2in\",\"height\":\"1in\",\"fillColor\":\"161B22\",\"lineColor\":\"none\",\"text\":\"Bin\"}"));
        wire = spid(run("{\"type\":\"add-connector\",\"slideNumber\":1,\"connectorType\":\"straight\",\"x\":\"1in\","
            + "\"y\":\"3in\",\"width\":\"4in\",\"height\":\"0in\",\"lineColor\":\"58A6FF\",\"lineWidth\":\"3pt\"}"));
        a = spid(run("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"rect\",\"x\":\"6in\",\"y\":\"1in\","
            + "\"width\":\"1in\",\"height\":\"1in\",\"fillColor\":\"1F6FEB\"}"));
        b = spid(run("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"rect\",\"x\":\"7.5in\",\"y\":\"1in\","
            + "\"width\":\"1in\",\"height\":\"1in\",\"fillColor\":\"1F6FEB\"}"));
        group = spid(run("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + a + "," + b + "\"}"));
    }

    @Test
    public void setGlowWritesWhatPowerPointWrites() {
        assertTrue(run(glow(box, "58A6FF", "12pt", 60)).contains("glow on SPID " + box));
        Element g = glowOf(box);
        assertEquals("152400", g.getAttribute("rad"));
        Element clr = (Element) g.getFirstChild();
        assertEquals("srgbClr", clr.getLocalName());
        assertEquals("58A6FF", clr.getAttribute("val"));
        assertEquals("60000", ((Element) clr.getFirstChild()).getAttribute("val"));

        run(glow(wire, "accent1", "8pt", 100));
        assertEquals("schemeClr", glowOf(wire).getFirstChild().getLocalName());
        assertFalse("opaque: no alpha", glowOf(wire).getFirstChild().hasChildNodes());

        assertTrue(run(glow(group, "3FB950", "10pt", 100)).contains("(2 shapes)"));
        assertNotNull(glowOf(a));
        assertNotNull(glowOf(b));

        assertTrue(run("{\"type\":\"set-glow\",\"slideNumber\":1,\"targetSpid\":" + box + ",\"color\":\"none\"}")
            .contains("no glow on SPID " + box));
        assertNull(glowOf(box));
    }

    @Test
    public void glowGoesBeforeAShadow() {
        // A shadow already there: the glow goes ahead of it, as the schema orders
        Element spPr = child(shape(box), "spPr");
        Element effectLst = spPr.getOwnerDocument().createElementNS("http://schemas.openxmlformats.org/drawingml/2006/main", "a:effectLst");
        Element shdw = spPr.getOwnerDocument().createElementNS("http://schemas.openxmlformats.org/drawingml/2006/main", "a:outerShdw");
        effectLst.appendChild(shdw);
        spPr.appendChild(effectLst);
        run(glow(box, "58A6FF", "8pt", 60));
        List<String> order = new ArrayList<>();
        for (Node n = child(spPr, "effectLst").getFirstChild(); n != null; n = n.getNextSibling()) order.add(n.getLocalName());
        assertEquals(List.of("glow", "outerShdw"), order);
    }

    @Test
    public void mistakesSayWhatIsWrong() {
        assertTrue(run(glow(box, "notacolour", "8pt", 60)).contains("Unrecognised colour 'notacolour'"));
        assertTrue(run(glow(box, "58A6FF", "8pt", 0)).contains("opacity is a percent from 1 to 100"));
        assertTrue(run(glow(999, "58A6FF", "8pt", 60)).contains("No shape with SPID 999"));
    }

    @Test
    public void pulseGlowFadesACopyInAndOutBehindTheShape() throws Exception {
        // A tagged shape (as a component instance is): its glow mustn't pose as one
        var ctx = orchestrator.getContext().get();
        com.excudo.core.components.ShapeTags.write(ctx.getDocument(), ctx.getRelationshipManager(), 1, shape(box),
            java.util.Map.of("EXCUDO.COMPONENT", "bin"));
        String out = run("{\"type\":\"pulse-glow\",\"slideNumber\":1,\"targetSpid\":" + box + ",\"color\":\"58A6FF\"}");
        assertTrue(out, out.contains("pulse-glow: SPID " + box + " pulses"));
        int copy = Integer.parseInt(out.replaceAll("(?s).*the glow is SPID (\\d+).*", "$1"));

        Element copyEl = shape(copy);
        assertEquals("directly behind the shape", shape(box), next(copyEl));
        assertTrue(name(copyEl).startsWith("excudo:glow"));
        assertNotNull(glowOf(copy));
        assertTrue("no tags of the original's", com.excudo.core.components.ShapeTags.read(ctx.getDocument(), 1, copyEl).isEmpty());
        String anims = dispatcher.dispatch("get_slide_animations", "{\"slideNumber\":1}");
        assertTrue(anims, anims.contains("Target SPID " + copy + " | FADE"));
        assertEquals("in, then out: " + anims, 2, anims.split("Target SPID " + copy + " ").length - 1);
        String layout = dispatcher.dispatch("validate_layout", "{\"slideNumber\":1}");
        assertFalse("the glow overlaps by design: " + layout, layout.contains("SPID " + copy));

        String stays = run("{\"type\":\"pulse-glow\",\"slideNumber\":1,\"targetSpid\":" + wire
            + ",\"color\":\"58A6FF\",\"stay\":true}");
        assertTrue(stays, stays.contains("lights up"));
        int lit = Integer.parseInt(stays.replaceAll("(?s).*the glow is SPID (\\d+).*", "$1"));
        anims = dispatcher.dispatch("get_slide_animations", "{\"slideNumber\":1}");
        assertEquals("stays lit: in only", 1, anims.split("Target SPID " + lit + " ").length - 1);
    }

    /**
     * A see-through shape doesn't hide its glowing copy: the copy's fill showed through and the
     * two together made another colour (a green button turned olive). Such a copy is only an outline.
     */
    @Test
    public void theGlowOfASeeThroughShapeIsOnlyAnOutline() {
        int tinted = spid(run("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"ROUNDED_RECTANGLE\",\"x\":\"1in\","
            + "\"y\":\"4in\",\"width\":\"3in\",\"height\":\"1in\",\"fillColor\":\"3FB950\",\"fillAlpha\":35,"
            + "\"lineColor\":\"none\",\"text\":\"Save + Commit\"}"));
        String out = run("{\"type\":\"pulse-glow\",\"slideNumber\":1,\"targetSpid\":" + tinted + ",\"color\":\"3FB950\",\"stay\":true}");
        Element copy = shape(Integer.parseInt(out.replaceAll("(?s).*the glow is SPID (\\d+).*", "$1")));
        Element spPr = child(copy, "spPr");
        assertNotNull("no fill to show through", child(spPr, "noFill"));
        assertNull(child(spPr, "solidFill"));
        assertNull("nor text", child(copy, "txBody"));
        Element ln = child(spPr, "ln");
        assertNotNull("an outline for the glow to follow", ln);
        assertTrue(com.excudo.core.utils.Dom.toXml(ln).contains("3FB950"));
        assertNotNull("and the glow", copy.getElementsByTagNameNS("*", "glow").item(0));
        assertTrue("the shape itself is as it was", com.excudo.core.utils.Dom.toXml(shape(tinted)).contains("Save + Commit"));

        int solid = spid(run("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"ROUNDED_RECTANGLE\",\"x\":\"6in\","
            + "\"y\":\"4in\",\"width\":\"3in\",\"height\":\"1in\",\"fillColor\":\"3FB950\",\"text\":\"Solid\"}"));
        String lit = run("{\"type\":\"pulse-glow\",\"slideNumber\":1,\"targetSpid\":" + solid + ",\"color\":\"3FB950\"}");
        Element whole = shape(Integer.parseInt(lit.replaceAll("(?s).*the glow is SPID (\\d+).*", "$1")));
        assertNotNull("an opaque shape's copy keeps its fill: it's hidden", child(child(whole, "spPr"), "solidFill"));
    }

    @Test
    public void aClonedSlideKeepsItsGlows() {
        run(glow(wire, "58A6FF", "8pt", 40));
        run("{\"type\":\"pulse-glow\",\"slideNumber\":1,\"targetSpid\":" + box + ",\"color\":\"3FB950\"}");
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":1}");
        String json = synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")), synth.lastIndexOf(']') + 1);
        assertTrue(json, json.contains("\"glow\""));
        orchestrator.createSlide(2, "Copy", "slideLayout7");
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 2);
        in.addProperty("script", json);
        String ran = dispatcher.dispatch("run_slide_script", in.toString());
        assertTrue(ran, ran.startsWith("Ran"));
        NodeList glows = orchestrator.getContext().get().getDocument().getSlideDocument(2).getElementsByTagNameNS("*", "glow");
        assertEquals("the wire's glow and the pulse's", 2, glows.getLength());
        String anims = dispatcher.dispatch("get_slide_animations", "{\"slideNumber\":2}");
        assertEquals("and the pulse: " + anims, 2, anims.split("\\| FADE").length - 1);
    }

    @Test
    public void aGroupsGlowHasItsOwnShapesAndSurvivesCloning() {
        run("{\"type\":\"pulse-glow\",\"slideNumber\":1,\"targetSpid\":" + group + ",\"color\":\"3FB950\"}");
        PPTXDocument doc = orchestrator.getContext().get().getDocument();
        NodeList ids = doc.getSlideDocument(1).getElementsByTagNameNS("*", "cNvPr");
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (int i = 0; i < ids.getLength(); i++) {
            String id = ((Element) ids.item(i)).getAttribute("id");
            assertTrue("every shape has its own id; " + id + " twice", seen.add(id));
        }
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":1}");
        String json = synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")), synth.lastIndexOf(']') + 1);
        orchestrator.createSlide(2, "Copy", "slideLayout7");
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 2);
        in.addProperty("script", json);
        assertTrue(dispatcher.dispatch("run_slide_script", in.toString()).startsWith("Ran"));
        assertEquals("the glow's two shapes came along", 2,
            doc.getSlideDocument(2).getElementsByTagNameNS("*", "glow").getLength());
        String anims = dispatcher.dispatch("get_slide_animations", "{\"slideNumber\":2}");
        assertEquals("and its fades: " + anims, 2, anims.split("\\| FADE").length - 1);
    }

    // ========== Helpers ==========

    private Element glowOf(int spid) {
        Element spPr = child(shape(spid), "spPr");
        Element effectLst = spPr == null ? null : child(spPr, "effectLst");
        return effectLst == null ? null : child(effectLst, "glow");
    }

    private static Element child(Element parent, String name) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && name.equals(e.getLocalName())) return e;
        }
        return null;
    }

    private static Element next(Element e) {
        for (Node n = e.getNextSibling(); n != null; n = n.getNextSibling()) if (n instanceof Element x) return x;
        return null;
    }

    private static String name(Element shape) {
        return ((Element) shape.getElementsByTagNameNS("*", "cNvPr").item(0)).getAttribute("name");
    }

    private Element shape(int spid) {
        PPTXDocument doc = orchestrator.getContext().get().getDocument();
        NodeList ids = doc.getSlideDocument(1).getElementsByTagNameNS("*", "cNvPr");
        for (int i = 0; i < ids.getLength(); i++) {
            Element e = (Element) ids.item(i);
            if (e.getAttribute("id").equals(Integer.toString(spid))) return (Element) e.getParentNode().getParentNode();
        }
        throw new AssertionError("no SPID " + spid);
    }

    private static String glow(int spid, String color, String radius, int opacity) {
        return "{\"type\":\"set-glow\",\"slideNumber\":1,\"targetSpid\":" + spid + ",\"color\":\"" + color
            + "\",\"radius\":\"" + radius + "\",\"opacity\":" + opacity + "}";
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
}
