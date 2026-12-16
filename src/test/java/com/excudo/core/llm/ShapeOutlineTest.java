package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.geometry.UnitParser;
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
 * What a design spec asks of a shape's outline and corners: 1.5px borders,
 * dashed lines, 6px corners, tiles at an angle. None of it was reachable
 * from execute_commands, and set-style rewrote the whole outline.
 */
public class ShapeOutlineTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Tiles", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.CheckingInvoker(orchestrator));
    }

    @Test
    public void pixelsAreNinetySixToTheInch() {
        assertEquals(914400, UnitParser.parseToEmu("96px"));
        assertEquals(14288, UnitParser.parseToEmu("1.5px"));
        assertEquals(360000, UnitParser.parseToEmu("1cm"));
        assertEquals(36000, UnitParser.parseToEmu("1mm"));
    }

    @Test
    public void aTileWithAThinBorderRoundedCornersAndATilt() {
        int tile = add("\"shapeType\":\"ROUNDED_RECTANGLE\",\"x\":\"100px\",\"y\":\"100px\",\"width\":\"220px\","
            + "\"height\":\"64px\",\"lineColor\":\"F0883E\",\"lineWidth\":\"1.5px\",\"lineDash\":\"dash\","
            + "\"cornerRadius\":\"6px\",\"rotation\":-12");
        Element sp = shape(tile);
        Element ln = child(sp, "ln");
        assertEquals("14288", ln.getAttribute("w"));
        assertEquals("F0883E", ((Element) ln.getElementsByTagNameNS("*", "srgbClr").item(0)).getAttribute("val"));
        assertEquals("dash", child(ln, "prstDash").getAttribute("val"));
        Element gd = (Element) sp.getElementsByTagNameNS("*", "gd").item(0);
        assertEquals("adj", gd.getAttribute("name"));
        assertEquals("6px of a 64px side", "val 9375", gd.getAttribute("fmla"));
        assertEquals(String.valueOf(-12 * 60000), child(sp, "xfrm").getAttribute("rot"));
    }

    @Test
    public void shapesAreNamedAsPowerPointNamesThem() {
        for (String name : new String[] {"rect", "roundRect", "rounded-rectangle", "ROUNDED_RECTANGLE", "gear6", "can", "cube"}) {
            add("\"shapeType\":\"" + name + "\",\"x\":\"1in\",\"y\":\"1in\",\"width\":\"1in\",\"height\":\"1in\"");
        }
        Element gear = lastShapeOfPreset("gear6");
        assertNotNull("gear6 is a preset add-shape takes", gear);
        String out = ShapeUnitsTest.run(dispatcher, "[{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"gaer6\","
            + "\"x\":\"1in\",\"y\":\"1in\",\"width\":\"1in\",\"height\":\"1in\"}]");
        assertTrue(out, out.contains("'gaer6' isn't a shape; did you mean gear6"));
    }

    private Element lastShapeOfPreset(String preset) {
        NodeList geoms = orchestrator.getContext().get().getDocument().getSlideDocument(1)
            .getElementsByTagNameNS("*", "prstGeom");
        for (int i = geoms.getLength() - 1; i >= 0; i--) {
            if (preset.equals(((Element) geoms.item(i)).getAttribute("prst"))) return (Element) geoms.item(i);
        }
        return null;
    }

    @Test
    public void noFillAndNoOutline() {
        int bare = add("\"shapeType\":\"RECTANGLE\",\"x\":\"1in\",\"y\":\"1in\",\"width\":\"2in\",\"height\":\"1in\","
            + "\"text\":\"687\",\"fillColor\":\"none\",\"lineColor\":\"transparent\"");
        Element spPr = child(shape(bare), "spPr");
        String xml = serialize(spPr);
        assertTrue("no fill: " + xml, hasChild(spPr, "noFill"));
        assertTrue("no outline: " + xml, hasChild(child(spPr, "ln"), "noFill"));
        assertFalse("no colour called none: " + xml, xml.contains("val=\"none\""));

        int other = add("\"shapeType\":\"RECTANGLE\",\"x\":\"4in\",\"y\":\"1in\",\"width\":\"2in\",\"height\":\"1in\"");
        ok("{\"type\":\"set-style\",\"slideNumber\":1,\"targetSpid\":" + other + ",\"fillColor\":\"none\"}");
        assertTrue(hasChild(child(shape(other), "spPr"), "noFill"));
        String bad = ShapeUnitsTest.run(dispatcher, "[{\"type\":\"set-style\",\"slideNumber\":1,\"targetSpid\":"
            + other + ",\"fillColor\":\"red\"}]");
        assertTrue("set-style checks its colours like add-shape: " + bad, bad.contains("Unrecognised colour"));
    }

    @Test
    public void setStyleChangesOnlyWhatItIsGiven() {
        int tile = add("\"shapeType\":\"RECTANGLE\",\"x\":\"1in\",\"y\":\"1in\",\"width\":\"2in\",\"height\":\"1in\","
            + "\"fillColor\":\"161B22\",\"lineColor\":\"58A6FF\"");
        String fillBefore = serialize(child(child(shape(tile), "spPr"), "solidFill"));

        ok("{\"type\":\"set-style\",\"slideNumber\":1,\"targetSpid\":" + tile + ",\"lineWidth\":\"3pt\"}");
        Element ln = child(shape(tile), "ln");
        assertEquals("38100", ln.getAttribute("w"));
        assertEquals("the colour stays", "58A6FF",
            ((Element) ln.getElementsByTagNameNS("*", "srgbClr").item(0)).getAttribute("val"));
        assertEquals("the fill stays", fillBefore, serialize(child(child(shape(tile), "spPr"), "solidFill")));

        ok("{\"type\":\"set-style\",\"slideNumber\":1,\"targetSpid\":" + tile + ",\"lineWidth\":0}");
        assertNotNull("0 removes the outline", child(child(shape(tile), "ln"), "noFill"));
    }

    @Test
    public void anUndoneStyleKeepsTheShapesPlaceAndAnimations() {
        int back = add("\"shapeType\":\"RECTANGLE\",\"x\":\"1in\",\"y\":\"1in\",\"width\":\"2in\",\"height\":\"1in\"");
        add("\"shapeType\":\"RECTANGLE\",\"x\":\"4in\",\"y\":\"1in\",\"width\":\"2in\",\"height\":\"1in\"");
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + back + ",\"animationType\":\"fade\"}");

        // A batch that fails after restyling rolls the restyle back
        String out = ShapeUnitsTest.run(dispatcher, "[{\"type\":\"set-style\",\"slideNumber\":1,\"targetSpid\":" + back
            + ",\"fillColor\":\"FF0000\"},{\"type\":\"set-style\",\"slideNumber\":1,\"targetSpid\":9999,\"fillColor\":\"FF0000\"}]");
        assertFalse(out, out.startsWith("OK"));

        String shapes = dispatcher.dispatch("get_slide_shapes", "{\"slideNumber\":1}");
        assertTrue("still behind the second shape: " + shapes,
            shapes.indexOf(" " + back + " ") < shapes.indexOf(" " + (back + 1) + " "));
        String animations = dispatcher.dispatch("get_slide_animations", "{\"slideNumber\":1}");
        assertTrue("still animated: " + animations, animations.contains(String.valueOf(back)));
    }

    @Test
    public void rotateShapeSetsTheAngle() {
        int tile = add("\"shapeType\":\"RECTANGLE\",\"x\":\"1in\",\"y\":\"1in\",\"width\":\"2in\",\"height\":\"1in\"");
        ok("{\"type\":\"rotate-shape\",\"slideNumber\":1,\"targetSpid\":" + tile + ",\"degrees\":25}");
        assertEquals("1500000", child(shape(tile), "xfrm").getAttribute("rot"));
    }

    @Test
    public void aClonedSlideKeepsOutlinesCornersAndAngles() {
        add("\"shapeType\":\"ROUNDED_RECTANGLE\",\"x\":\"100px\",\"y\":\"100px\",\"width\":\"220px\","
            + "\"height\":\"64px\",\"lineColor\":\"F0883E\",\"lineWidth\":\"1.5px\",\"lineDash\":\"sysDot\","
            + "\"cornerRadius\":\"6px\",\"rotation\":20,\"fillColor\":\"F0883E\",\"fillAlpha\":20");
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":1}");
        String json = synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")),
            synth.lastIndexOf(']') + 1);
        orchestrator.createSlide(2, "Copy", "slideLayout7");
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 2);
        in.addProperty("script", JsonParser.parseString(json).toString());
        String ran = dispatcher.dispatch("run_slide_script", in.toString());
        assertTrue(ran, ran.startsWith("Ran"));

        Element copy = lastShape(2);
        Element ln = child(copy, "ln");
        assertEquals("14288", ln.getAttribute("w"));
        assertEquals("sysDot", child(ln, "prstDash").getAttribute("val"));
        assertEquals("val 9375", ((Element) copy.getElementsByTagNameNS("*", "gd").item(0)).getAttribute("fmla"));
        assertEquals("1200000", child(copy, "xfrm").getAttribute("rot"));
        assertEquals("20000", ((Element) child(child(copy, "spPr"), "solidFill")
            .getElementsByTagNameNS("*", "alpha").item(0)).getAttribute("val"));
    }

    // ========== Helpers ==========

    private int add(String fields) {
        String out = ShapeUnitsTest.run(dispatcher, "[{\"type\":\"add-shape\",\"slideNumber\":1," + fields + "}]");
        assertTrue(out, out.startsWith("OK"));
        return Integer.parseInt(out.replaceAll("(?s).*spid (\\d+).*", "$1"));
    }

    private void ok(String command) {
        String out = ShapeUnitsTest.run(dispatcher, "[" + command + "]");
        assertTrue(out, out.startsWith("OK"));
    }

    private Element shape(int spid) {
        NodeList ids = orchestrator.getContext().get().getDocument().getSlideDocument(1)
            .getElementsByTagNameNS("*", "cNvPr");
        for (int i = 0; i < ids.getLength(); i++) {
            Element id = (Element) ids.item(i);
            if (String.valueOf(spid).equals(id.getAttribute("id"))) return (Element) id.getParentNode().getParentNode();
        }
        fail("no shape " + spid);
        return null;
    }

    private Element lastShape(int slide) {
        NodeList sps = orchestrator.getContext().get().getDocument().getSlideDocument(slide)
            .getElementsByTagNameNS("*", "sp");
        return (Element) sps.item(sps.getLength() - 1);
    }

    private static boolean hasChild(Element parent, String localName) {
        for (org.w3c.dom.Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (localName.equals(n.getLocalName())) return true;
        }
        return false;
    }

    /** The first descendant with this local name. */
    private static Element child(Element parent, String localName) {
        NodeList list = parent.getElementsByTagNameNS("*", localName);
        assertTrue("no " + localName, list.getLength() > 0);
        return (Element) list.item(0);
    }

    private static String serialize(Element el) {
        try {
            var t = javax.xml.transform.TransformerFactory.newInstance().newTransformer();
            var w = new java.io.StringWriter();
            t.transform(new javax.xml.transform.dom.DOMSource(el), new javax.xml.transform.stream.StreamResult(w));
            return w.toString();
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }
}
