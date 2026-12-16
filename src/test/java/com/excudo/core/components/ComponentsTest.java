package com.excudo.core.components;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.mutating.slide.PlaceComponentCommand;
import com.excudo.core.llm.ToolDispatcher;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.test.utils.CheckingInvoker;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.*;

/**
 * A design built once, defined as a component, and placed again with
 * different values: the way a deck's tiles and badges stay consistent
 * without a command for each kind.
 */
public class ComponentsTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;
    private int bar, body, group;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Tiles", "slideLayout7");
        orchestrator.createSlide(2, "More tiles", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new CheckingInvoker(orchestrator));
        // A Project Tile: a hue-coloured tile with the body laid over all but its left 4px
        bar = spid(run("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"roundRect\",\"x\":\"100px\",\"y\":\"100px\","
            + "\"width\":\"220px\",\"height\":\"64px\",\"fillColor\":\"F0883E\",\"lineColor\":\"none\",\"cornerRadius\":\"6px\"}"));
        body = spid(run("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"roundRect\",\"x\":\"104px\",\"y\":\"100px\","
            + "\"width\":\"216px\",\"height\":\"64px\",\"fillColor\":\"161B22\",\"lineColor\":\"none\",\"cornerRadius\":\"6px\","
            + "\"text\":\"**Domain**\",\"fontFamily\":\"Consolas\",\"fontColor\":\"E6EDF3\",\"fontSize\":14}"));
        group = spid(run("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + bar + "," + body + "\"}"));
    }

    @Test
    public void defineOnceAndPlaceWithDifferentValues() {
        String defined = run(define("{\\\"title\\\":\\\"" + body + ".text\\\",\\\"hue\\\":\\\"" + bar + ".fill\\\"}"));
        assertTrue(defined, defined.startsWith("OK") && defined.contains("project-tile defined, parameters title, hue"));
        String overview = dispatcher.dispatch("get_presentation_overview", "{}");
        assertTrue(overview, overview.contains("project-tile - 2.292in x 0.667in, parameters: title, hue"));

        int api = spid(run(place(2, "1in", "3in", "{\\\"title\\\":\\\"Api\\\",\\\"hue\\\":\\\"3FB950\\\"}")));
        Element tile = shape(2, api);
        assertEquals("grpSp", tile.getLocalName());
        assertEquals("excudo:component:project-tile|hue=3FB950|title=Api", name(tile));
        long[] off = off(tile);
        assertEquals("placed where asked", 914400, off[0]);
        assertEquals(3 * 914400, off[1]);
        assertEquals("Api", tile.getTextContent().trim());
        assertTrue("the hue went to the bar", xml(tile).contains("3FB950"));
        assertTrue("the body keeps its fill", xml(tile).contains("161B22"));
        assertTrue("and its font", xml(tile).contains("Consolas"));

        int keep = spid(run(place(2, "4in", "3in", "{\\\"title\\\":\\\"Web\\\"}")));
        assertTrue("a value left out keeps the example's", xml(shape(2, keep)).contains("F0883E"));
        assertEquals("Web", shape(2, keep).getTextContent().trim());
    }

    @Test
    public void mistakesSayWhatIsWrong() {
        assertTrue(fail(place(2, "1in", "1in", "{}")).contains("No component named 'project-tile'"));
        run(define("{\\\"title\\\":\\\"" + body + ".text\\\"}"));
        assertTrue(fail(place(2, "1in", "1in", "{\\\"colour\\\":\\\"red\\\"}")).contains("has no parameter 'colour'; it has title"));
        assertTrue(fail("{\"type\":\"define-component\",\"slideNumber\":1,\"targetSpid\":" + bar + ",\"name\":\"x\"}")
            .contains("isn't a group"));
        assertTrue(fail(define("{\\\"title\\\":\\\"" + body + ".colour\\\"}")).contains("isn't a property"));
        assertTrue(fail(define("{\\\"title\\\":\\\"999.text\\\"}")).contains("isn't a shape in group"));
    }

    @Test
    public void definitionsTravelWithTheDeck() throws Exception {
        run(define("{\\\"title\\\":\\\"" + body + ".text\\\"}"));
        File out = Files.createTempDirectory("components").resolve("deck.pptx").toFile();
        assertTrue(orchestrator.savePresentation(out).isSuccess());
        PPTXDocument reopened = PPTXDocument.loadFromZip(out);
        ComponentDefinition d = ComponentStore.list(reopened).get("project-tile");
        assertNotNull("kept as a presentation tag", d);
        assertEquals(java.util.List.of("title"), java.util.List.copyOf(d.params().keySet()));
    }

    @Test
    public void instancesSayWhatTheyAre() {
        String tag = PlaceComponentCommand.tag("project-tile", java.util.Map.of("title", "A|B=C", "hue", "F0883E"));
        assertEquals("project-tile", PlaceComponentCommand.componentOf(tag));
        assertEquals("A|B=C", PlaceComponentCommand.valuesOf(tag).get("title"));
        assertNull(PlaceComponentCommand.componentOf("Group 6"));
    }

    // ========== Helpers ==========

    private String define(String paramsEscaped) {
        return "{\"type\":\"define-component\",\"slideNumber\":1,\"targetSpid\":" + group
            + ",\"name\":\"Project Tile\",\"params\":\"" + paramsEscaped + "\"}";
    }

    private static String place(int slide, String x, String y, String valuesEscaped) {
        return "{\"type\":\"place-component\",\"slideNumber\":" + slide + ",\"name\":\"project-tile\",\"x\":\"" + x
            + "\",\"y\":\"" + y + "\",\"values\":\"" + valuesEscaped + "\"}";
    }

    private String run(String command) {
        com.google.gson.JsonObject input = new com.google.gson.JsonObject();
        input.addProperty("commands", "[" + command + "]");
        return dispatcher.dispatch("execute_commands", input.toString());
    }

    private String fail(String command) {
        String out = run(command);
        assertFalse(out, out.startsWith("OK"));
        return out;
    }

    private static int spid(String out) {
        assertTrue(out, out.startsWith("OK"));
        return Integer.parseInt(out.replaceAll("(?s).*spids? (\\d+).*", "$1"));
    }

    private Element shape(int slide, int spid) {
        NodeList ids = orchestrator.getContext().get().getDocument().getSlideDocument(slide).getElementsByTagNameNS("*", "cNvPr");
        for (int i = 0; i < ids.getLength(); i++) {
            Element id = (Element) ids.item(i);
            if (String.valueOf(spid).equals(id.getAttribute("id"))) return (Element) id.getParentNode().getParentNode();
        }
        throw new AssertionError("no shape " + spid + " on slide " + slide);
    }

    private static String name(Element shape) {
        return ((Element) shape.getElementsByTagNameNS("*", "cNvPr").item(0)).getAttribute("name");
    }

    private static long[] off(Element group) {
        Element o = (Element) group.getElementsByTagNameNS("*", "off").item(0);
        return new long[] {Long.parseLong(o.getAttribute("x")), Long.parseLong(o.getAttribute("y"))};
    }

    private static String xml(Element el) {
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
