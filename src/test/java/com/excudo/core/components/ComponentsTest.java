package com.excudo.core.components;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.llm.ToolDispatcher;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.test.utils.CheckingInvoker;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Document;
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
        ComponentDefinition d = LibraryStore.components(reopened).get("project-tile");
        assertNotNull("kept in the deck", d);
        assertEquals(java.util.List.of("title"), java.util.List.copyOf(d.params().keySet()));
        assertTrue("as a custom XML part", reopened.hasPart("customXml/item1.xml"));
        assertTrue(reopened.hasPart("customXml/itemProps1.xml"));
        Document props = reopened.getXmlPart("customXml/itemProps1.xml");
        assertNotNull("its itemProps is well-formed XML", props);
        assertEquals("http://schemas.openxmlformats.org/officeDocument/2006/customXml",
            props.getDocumentElement().getNamespaceURI());
    }

    @Test
    public void componentsMoveBetweenDecks() throws Exception {
        run(define("{\\\"title\\\":\\\"" + body + ".text\\\"}"));
        java.nio.file.Path dir = Files.createTempDirectory("components");
        String library = dir.resolve("tiles.xml").toString().replace('\\', '/');
        String exported = run("{\"type\":\"export-library\",\"filename\":\"" + library + "\"}");
        assertTrue(exported, exported.contains("wrote project-tile"));
        File deck = dir.resolve("source.pptx").toFile();
        assertTrue(orchestrator.savePresentation(deck).isSuccess());

        newDeck();
        assertTrue(run(place(1, "1in", "1in", "{}")).contains("No component named 'project-tile'"));
        String imported = run("{\"type\":\"import-library\",\"filename\":\"" + library + "\"}");
        assertTrue(imported, imported.contains("import-library: component project-tile (title)"));
        String placed = run(place(1, "1in", "1in", "{\\\"title\\\":\\\"Api\\\"}"));
        assertTrue(placed, placed.contains("project-tile is group SPID"));

        String deckPath = deck.toString().replace('\\', '/');
        String again = run("{\"type\":\"import-library\",\"filename\":\"" + deckPath + "\"}");
        assertTrue("the same definition is left alone: " + again, again.contains("the deck already had project-tile"));

        // Someone else edits the library, renaming the parameter
        java.nio.file.Path lib = java.nio.file.Path.of(library);
        Files.writeString(lib, Files.readString(lib).replace("name=\"title\"", "name=\"heading\""));
        String refused = run("{\"type\":\"export-library\",\"filename\":\"" + library + "\"}");
        assertTrue("exporting over it is refused: " + refused, refused.contains("changed on disk since this session read or wrote it"));
        String clash = run("{\"type\":\"import-library\",\"filename\":\"" + library + "\"}");
        assertTrue("a different definition is refused: " + clash,
            clash.contains("already has a different project-tile; pass replace true"));
        String replaced = run("{\"type\":\"import-library\",\"filename\":\"" + library + "\",\"replace\":true}");
        assertTrue(replaced, replaced.contains("replaced project-tile"));
        var components = LibraryStore.components(orchestrator.getContext().get().getDocument());
        assertEquals(1, components.size());
        assertEquals(java.util.Set.of("heading"), components.get("project-tile").params().keySet());
        String forced = run("{\"type\":\"export-library\",\"filename\":\"" + library + "\",\"overwrite\":true}");
        assertTrue(forced, forced.contains("wrote project-tile"));

        String missing = run("{\"type\":\"import-library\",\"filename\":\"" + library + "\",\"names\":\"badge\"}");
        assertTrue(missing, missing.contains("tiles.xml has no component or slide script named 'badge'; it has project-tile"));
    }

    @Test
    public void aStoredSlideScriptBuildsMoreSlidesLikeIt() throws Exception {
        run(define("{\\\"title\\\":\\\"" + body + ".text\\\",\\\"hue\\\":\\\"" + bar + ".fill\\\"}"));
        orchestrator.createSlide(3, "Layers", "slideLayout6");
        int title = Integer.parseInt(((Element) orchestrator.getContext().get().getDocument().getSlideDocument(3)
            .getElementsByTagNameNS("*", "cNvPr").item(1)).getAttribute("id"));
        int api = spid(run(place(3, "1in", "3in", "{\\\"title\\\":\\\"Api\\\",\\\"hue\\\":\\\"3FB950\\\"}")));
        spid(run(place(3, "4in", "3in", "{\\\"title\\\":\\\"Web\\\"}")));
        int box = spid(run("{\"type\":\"add-shape\",\"slideNumber\":3,\"shapeType\":\"rect\",\"x\":\"1in\",\"y\":\"5in\","
            + "\"width\":\"6in\",\"height\":\"0.2in\",\"fillColor\":\"30363D\",\"lineColor\":\"none\"}"));

        String bad = run(save(3, "bad", "{\\\"x\\\":\\\"" + api + ".nope\\\"}"));
        assertTrue(bad, bad.contains("is component project-tile, which has no parameter 'nope'; it has title, hue"));
        String taken = run(save(3, "project-tile", "{}"));
        assertTrue(taken, taken.contains("project-tile is already a component in this deck"));

        String saved = run(save(3, "Layer Map", "{\\\"heading\\\":\\\"" + title + ".text\\\",\\\"first\\\":\\\""
            + api + ".title\\\",\\\"accent\\\":\\\"" + box + ".fill\\\"}"));
        assertTrue(saved, saved.contains("save-slide-script: layer-map stored")
            && saved.contains("parameters heading, first, accent, uses project-tile"));
        String overview = dispatcher.dispatch("get_presentation_overview", "{}");
        assertTrue(overview, overview.contains("layer-map - ") && overview.contains("uses project-tile"));

        // Another slide like it, by name, with new values
        orchestrator.createSlide(4, "", "slideLayout6");
        String ran = runScript(4, "layer-map", "{\"heading\":\"Contracts\",\"first\":\"Domain\",\"accent\":\"FF0000\"}");
        assertTrue(ran, ran.startsWith("Ran"));
        assertLikeLayerMap(4, "Contracts", "Domain");

        // Exporting the script brings the component it uses
        java.nio.file.Path dir = Files.createTempDirectory("scripts");
        String library = dir.resolve("abar.xml").toString().replace('\\', '/');
        String exported = run("{\"type\":\"export-library\",\"filename\":\"" + library + "\",\"names\":\"layer-map\"}");
        assertTrue(exported, exported.contains("wrote layer-map, project-tile"));
        assertTrue(Files.readString(java.nio.file.Path.of(library)).contains("<uses component=\"project-tile\"/>"));

        newDeck();
        orchestrator.createSlide(2, "", "slideLayout6");
        String imported = run("{\"type\":\"import-library\",\"filename\":\"" + library + "\",\"names\":\"layer-map\"}");
        assertTrue(imported, imported.contains("slide script layer-map (heading, first, accent)")
            && imported.contains("component project-tile (title, hue)"));
        String ranThere = runScript(2, "layer-map", "{\"heading\":\"Elsewhere\",\"first\":\"Core\"}");
        assertTrue(ranThere, ranThere.startsWith("Ran"));
        assertLikeLayerMap(2, "Elsewhere", "Core");
    }

    @Test
    public void aClonedSlideKeepsItsStackingOrder() {
        run(define("{\\\"title\\\":\\\"" + body + ".text\\\"}"));
        int api = spid(run(place(2, "1in", "3in", "{\\\"title\\\":\\\"Api\\\"}")));
        // A pulse puts a glowing copy behind the instance: placed again, the instance must stay on top
        run("{\"type\":\"pulse-glow\",\"slideNumber\":2,\"targetSpid\":" + api + ",\"color\":\"3FB950\"}");
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":2}");
        String json = synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")), synth.lastIndexOf(']') + 1);
        orchestrator.createSlide(3, "Copy", "slideLayout7");
        com.google.gson.JsonObject in = new com.google.gson.JsonObject();
        in.addProperty("slideNumber", 3);
        in.addProperty("script", json);
        assertTrue(dispatcher.dispatch("run_slide_script", in.toString()).startsWith("Ran"));
        java.util.List<String> order = new java.util.ArrayList<>();
        org.w3c.dom.Node tree = orchestrator.getContext().get().getDocument().getSlideDocument(3)
            .getElementsByTagNameNS("*", "spTree").item(0);
        for (org.w3c.dom.Node n = tree.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && e.getElementsByTagNameNS("*", "cNvPr").getLength() > 0
                    && !"nvGrpSpPr".equals(e.getLocalName())) {
                order.add(name(e));
            }
        }
        assertTrue("the glow, then the tile on it: " + order,
            order.indexOf("project-tile") > order.indexOf("excudo:glow " + api) && order.indexOf("excudo:glow " + api) >= 0);
    }

    @Test
    public void removingFromTheLibraryLeavesWhatsPlaced() {
        run(define("{\\\"title\\\":\\\"" + body + ".text\\\"}"));
        run(place(2, "1in", "3in", "{\\\"title\\\":\\\"Api\\\"}"));
        run(place(2, "4in", "3in", "{\\\"title\\\":\\\"Web\\\"}"));
        run(save(2, "pair", "{}"));

        String needed = run(remove("project-tile"));
        assertTrue("what something uses stays: " + needed, needed.contains("pair uses project-tile. Remove it too, or first"));
        String unknown = run(remove("badge"));
        assertTrue(unknown, unknown.contains("The deck has no component or slide script named 'badge'; it has project-tile, pair"));

        String removed = run(remove("pair,project-tile"));
        assertTrue(removed, removed.contains("removed slide script pair, component project-tile. Already placed: 2 project-tile"));
        assertTrue(LibraryStore.read(orchestrator.getContext().get().getDocument()).isEmpty());
        assertFalse(dispatcher.dispatch("get_presentation_overview", "{}").contains("Components ("));
        assertEquals("the shapes stay", 2, instances(2).size());

        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":2}");
        assertFalse("a removed component can't be placed again: " + synth, synth.contains("PlaceComponentSpec"));
        assertTrue(synth, synth.contains("copied shape by shape: the deck's library doesn't have it any more"));
        assertTrue(run(place(2, "1in", "1in", "{}")).contains("No component named 'project-tile'"));
    }

    private static String remove(String names) {
        return "{\"type\":\"remove-from-library\",\"names\":\"" + names + "\"}";
    }

    private void assertLikeLayerMap(int slide, String heading, String first) {
        Document xml = orchestrator.getContext().get().getDocument().getSlideDocument(slide);
        assertTrue("the heading: " + heading, xml.getDocumentElement().getTextContent().contains(heading));
        java.util.List<Element> tiles = instances(slide);
        assertEquals(2, tiles.size());
        assertTrue("the component's parameter: " + first,
            tiles.stream().anyMatch(t -> t.getTextContent().contains(first)
                && tags(slide, t).get("EXCUDO.VALUES").contains("\"title\":\"" + first + "\"")));
        assertTrue("the other tile as it was", tiles.stream().anyMatch(t -> t.getTextContent().contains("Web")));
    }

    private void newDeck() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Elsewhere", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new CheckingInvoker(orchestrator));
    }

    private static String save(int slide, String name, String paramsEscaped) {
        return "{\"type\":\"save-slide-script\",\"slideNumber\":" + slide + ",\"name\":\"" + name
            + "\",\"params\":\"" + paramsEscaped + "\"}";
    }

    private String runScript(int slide, String name, String values) {
        com.google.gson.JsonObject in = new com.google.gson.JsonObject();
        in.addProperty("slideNumber", slide);
        in.addProperty("name", name);
        in.add("values", com.google.gson.JsonParser.parseString(values));
        return dispatcher.dispatch("run_slide_script", in.toString());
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

        // The copy is still that component's instance, still edited: its tags come along
        String json = synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")), synth.lastIndexOf(']') + 1);
        orchestrator.createSlide(3, "Copy", "slideLayout7");
        com.google.gson.JsonObject in = new com.google.gson.JsonObject();
        in.addProperty("slideNumber", 3);
        in.addProperty("script", json);
        assertTrue(dispatcher.dispatch("run_slide_script", in.toString()).startsWith("Ran"));
        java.util.List<Element> copies = instances(3);
        assertEquals(1, copies.size());
        assertEquals(tags(2, shape(2, api)), tags(3, copies.get(0)));
        String again = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":3}");
        assertTrue("and synthesis knows it was edited: " + again,
            again.contains("copied shape by shape: it was edited after it was placed"));
    }

    /** Changing a component left the ones already placed as they were, with no way to bring them along. */
    @Test
    public void placedInstancesCanBeBroughtUpToAChangedDefinition() {
        String params = "{\\\"title\\\":\\\"" + body + ".text\\\",\\\"hue\\\":\\\"" + bar + ".fill\\\"}";
        run(define(params));
        int api = spid(run(place(2, "1in", "3in", "{\\\"title\\\":\\\"Api\\\",\\\"hue\\\":\\\"3FB950\\\"}")));
        int web = spid(run(place(2, "4in", "3in", "{\\\"title\\\":\\\"Web\\\"}")));
        int above = spid(run("{\"type\":\"add-shape\",\"slideNumber\":2,\"shapeType\":\"RECTANGLE\",\"x\":\"8in\",\"y\":\"1in\","
            + "\"width\":\"1in\",\"height\":\"1in\"}"));
        assertTrue(run("{\"type\":\"add-animation\",\"slideNumber\":2,\"targetSpid\":" + api + ",\"animationType\":\"fade\"}").startsWith("OK"));
        // Web is edited by hand after it's placed
        int webChild = Integer.parseInt(((Element) shape(2, web).getElementsByTagNameNS("*", "cNvPr").item(2)).getAttribute("id"));
        run("{\"type\":\"set-style\",\"slideNumber\":2,\"targetSpid\":" + webChild + ",\"fillColor\":\"FF0000\"}");

        // The design changes: the body goes blue, and the component is defined again
        run("{\"type\":\"set-style\",\"slideNumber\":1,\"targetSpid\":" + body + ",\"fillColor\":\"0000FF\"}");
        String again = run(define(params));
        assertTrue(again, again.contains("project-tile replaced") && again.contains("update-instances"));
        assertFalse("placed ones don't change by themselves", xml(shape(2, api)).contains("0000FF"));

        String out = run("{\"type\":\"update-instances\",\"name\":\"Project Tile\"}");
        assertTrue(out, out.startsWith("OK") && out.contains("1 of project-tile updated: slide 2 SPID " + api + " -> "));
        assertTrue(out, out.contains("1 left as they were: slide 2 SPID " + web + " (changed since it was placed)"));
        int fresh = Integer.parseInt(out.replaceAll("(?s).*SPID " + api + " -> (\\d+).*", "$1"));
        Element tile = shape(2, fresh);
        assertTrue("it has the new design", xml(tile).contains("0000FF"));
        assertEquals("its own values", "Api", tile.getTextContent().trim());
        assertTrue(xml(tile).contains("3FB950"));
        assertEquals("where the old one was", 914400, off(tile)[0]);
        assertEquals(3 * 914400, off(tile)[1]);
        assertEquals("still an instance", "project-tile", tags(2, tile).get("EXCUDO.COMPONENT"));
        assertEquals("the old one is gone", 2, instances(2).size());

        String slide = xml(orchestrator.getContext().get().getDocument().getSlideDocument(2).getDocumentElement());
        assertTrue("its effect moved to the new group", slide.contains("spTgt spid=\"" + fresh + "\""));
        assertFalse(slide.contains("spTgt spid=\"" + api + "\""));
        java.util.List<String> order = new java.util.ArrayList<>();
        for (Element e : com.excudo.core.utils.Dom.children((Element) tile.getParentNode())) {
            if (e.getLocalName().equals("grpSp") || e.getLocalName().equals("sp")) order.add(((Element) e.getElementsByTagNameNS("*", "cNvPr").item(0)).getAttribute("id"));
        }
        assertTrue("under what was above it, as before: " + order,
            order.indexOf(String.valueOf(fresh)) < order.indexOf(String.valueOf(web))
                && order.indexOf(String.valueOf(web)) < order.indexOf(String.valueOf(above)));
        assertTrue("the edited one is untouched", xml(shape(2, web)).contains("FF0000"));

        String forced = run("{\"type\":\"update-instances\",\"name\":\"project-tile\",\"slideNumber\":2,\"force\":true}");
        assertTrue(forced, forced.contains("1 of project-tile updated: slide 2 SPID " + web + " -> ")
            && forced.contains("1 left as they were") == false);
        assertEquals("both are the new design now", 2, instances(2).stream().filter(g -> xml(g).contains("0000FF")).count());
        assertFalse(xml(orchestrator.getContext().get().getDocument().getSlideDocument(2).getDocumentElement()).contains("FF0000"));

        String nothing = run("{\"type\":\"update-instances\",\"name\":\"project-tile\",\"force\":true}");
        assertTrue("already as defined, so not replaced again: " + nothing,
            nothing.contains("all 2 of project-tile already as defined") && !nothing.contains("->"));
        assertTrue(fail("{\"type\":\"update-instances\",\"name\":\"no-such\"}").contains("No component named"));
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
