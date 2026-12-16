package com.excudo.core.components;

import com.excudo.core.commands.CommandFactory;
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
        assertEquals("a plain name", "project-tile", name(tile));
        java.util.Map<String, String> tags = tags(2, tile);
        assertEquals("project-tile", tags.get("EXCUDO.COMPONENT"));
        assertEquals("{\"hue\":\"3FB950\",\"title\":\"Api\"}", tags.get("EXCUDO.VALUES"));
        assertEquals(24, tags.get("EXCUDO.FINGERPRINT").length());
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
        assertNotNull("kept in the deck", d);
        assertEquals(java.util.List.of("title"), java.util.List.copyOf(d.params().keySet()));
        assertTrue("as a custom XML part", reopened.hasPart("customXml/item1.xml"));
        assertTrue(reopened.hasPart("customXml/itemProps1.xml"));
    }

    @Test
    public void componentsMoveBetweenDecks() throws Exception {
        run(define("{\\\"title\\\":\\\"" + body + ".text\\\"}"));
        java.nio.file.Path dir = Files.createTempDirectory("components");
        String library = dir.resolve("tiles.xml").toString().replace('\\', '/');
        String exported = run("{\"type\":\"export-components\",\"filename\":\"" + library + "\"}");
        assertTrue(exported, exported.contains("wrote project-tile"));
        File deck = dir.resolve("source.pptx").toFile();
        assertTrue(orchestrator.savePresentation(deck).isSuccess());

        // A second deck: nothing in it yet
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Elsewhere", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new CheckingInvoker(orchestrator));
        assertTrue(run(place(1, "1in", "1in", "{}")).contains("No component named 'project-tile'"));

        String imported = run("{\"type\":\"import-components\",\"filename\":\"" + library + "\"}");
        assertTrue(imported, imported.contains("import-components: project-tile (title)"));
        String placed = run(place(1, "1in", "1in", "{\\\"title\\\":\\\"Api\\\"}"));
        assertTrue(placed, placed.contains("project-tile is group SPID"));

        String again = run("{\"type\":\"import-components\",\"filename\":\"" + deck.toString().replace('\\', '/') + "\"}");
        assertTrue("a name it has already is refused: " + again, again.contains("already has project-tile; pass replace true"));
        String replaced = run("{\"type\":\"import-components\",\"filename\":\""
            + deck.toString().replace('\\', '/') + "\",\"replace\":true}");
        assertTrue("straight from another deck: " + replaced, replaced.contains("replaced project-tile"));
        assertEquals(1, ComponentStore.list(orchestrator.getContext().get().getDocument()).size());

        // Someone else edits the library: exporting over it is refused, unless overwrite
        java.nio.file.Files.writeString(java.nio.file.Path.of(library),
            java.nio.file.Files.readString(java.nio.file.Path.of(library)) + "\n<!-- edited by hand -->\n");
        String refused = run("{\"type\":\"export-components\",\"filename\":\"" + library + "\"}");
        assertTrue(refused, refused.contains("changed on disk since this session read or wrote it"));
        String forced = run("{\"type\":\"export-components\",\"filename\":\"" + library + "\",\"overwrite\":true}");
        assertTrue(forced, forced.contains("wrote project-tile"));
        assertFalse(java.nio.file.Files.readString(java.nio.file.Path.of(library)).contains("edited by hand"));

        String missing = run("{\"type\":\"import-components\",\"filename\":\"" + library + "\",\"names\":\"badge\"}");
        assertTrue(missing, missing.contains("tiles.xml has no component named 'badge'; it has project-tile"));
    }

    @Test
    public void aClonedSlidePlacesItsComponentsAgain() {
        run(define("{\\\"title\\\":\\\"" + body + ".text\\\",\\\"hue\\\":\\\"" + bar + ".fill\\\"}"));
        int api = spid(run(place(2, "1in", "3in", "{\\\"title\\\":\\\"Api\\\",\\\"hue\\\":\\\"3FB950\\\"}")));
        int web = spid(run(place(2, "4in", "3in", "{\\\"title\\\":\\\"Web\\\"}")));
        run("{\"type\":\"add-animation\",\"slideNumber\":2,\"targetSpid\":" + api + ",\"animationType\":\"fade\"}");
        run("{\"type\":\"move-shape\",\"slideNumber\":2,\"targetSpid\":" + web + ",\"x\":\"5in\",\"y\":\"3in\"}");

        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":2}");
        String json = synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")), synth.lastIndexOf(']') + 1);
        assertEquals("each instance is one step: " + json, 2, json.split("PlaceComponentSpec").length - 1);
        assertFalse("its shapes aren't copied one by one: " + json, json.contains("AddShapeSpec"));

        orchestrator.createSlide(3, "Copy", "slideLayout7");
        com.google.gson.JsonObject in = new com.google.gson.JsonObject();
        in.addProperty("slideNumber", 3);
        in.addProperty("script", json);
        String ran = dispatcher.dispatch("run_slide_script", in.toString());
        assertTrue(ran, ran.startsWith("Ran"));
        java.util.List<Element> copies = instances(3);
        assertEquals(2, copies.size());
        Element apiCopy = copies.stream().filter(e -> e.getTextContent().contains("Api")).findFirst().orElseThrow();
        assertEquals(914400, off(apiCopy)[0]);
        assertTrue(xml(apiCopy).contains("3FB950"));
        Element webCopy = copies.stream().filter(e -> e.getTextContent().contains("Web")).findFirst().orElseThrow();
        assertEquals("a moved instance is still as placed, at its new place", 5 * 914400, off(webCopy)[0]);
        String anims = dispatcher.dispatch("get_slide_animations", "{\"slideNumber\":3}");
        String apiId = ((Element) apiCopy.getElementsByTagNameNS("*", "cNvPr").item(0)).getAttribute("id");
        assertTrue("the effect on the instance follows it: " + anims, anims.contains("Target SPID " + apiId + " | FADE"));
    }

    @Test
    public void anEditedInstanceIsCopiedShapeByShape() {
        run(define("{\\\"title\\\":\\\"" + body + ".text\\\"}"));
        int api = spid(run(place(2, "1in", "3in", "{\\\"title\\\":\\\"Api\\\"}")));
        int child = Integer.parseInt(((Element) shape(2, api).getElementsByTagNameNS("*", "cNvPr").item(2)).getAttribute("id"));
        run("{\"type\":\"set-style\",\"slideNumber\":2,\"targetSpid\":" + child + ",\"fillColor\":\"FF0000\"}");
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":2}");
        assertFalse(synth, synth.contains("PlaceComponentSpec"));
        assertTrue(synth, synth.contains("copied shape by shape: it was edited after it was placed"));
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

    private java.util.Map<String, String> tags(int slide, Element shape) {
        return ShapeTags.read(orchestrator.getContext().get().getDocument(), slide, shape);
    }

    private java.util.List<Element> instances(int slide) {
        java.util.List<Element> out = new java.util.ArrayList<>();
        NodeList groups = orchestrator.getContext().get().getDocument().getSlideDocument(slide).getElementsByTagNameNS("*", "grpSp");
        for (int i = 0; i < groups.getLength(); i++) {
            Element g = (Element) groups.item(i);
            if ("project-tile".equals(tags(slide, g).get("EXCUDO.COMPONENT"))) out.add(g);
        }
        return out;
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
