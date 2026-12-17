package com.excudo.integration;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.components.ShapeTags;
import com.excudo.core.geometry.OrthogonalRouter;
import com.excudo.core.geometry.TextArea;
import com.excudo.core.llm.ToolDispatcher;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.test.utils.CheckingInvoker;
import com.google.gson.JsonObject;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.util.List;

import static org.junit.Assert.*;

/** What building the first real slides found, each kept from coming back. */
public class RealDeckFindingsTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "One", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new CheckingInvoker(orchestrator));
    }

    /** PowerPoint won't open a file where two shapes share a tags part (the harness checks each step for it). */
    @Test
    public void copiesOfAComponentInstanceHaveTagsOfTheirOwn() {
        int instance = instance();
        int twin = spid(ok("{\"type\":\"duplicate-shape\",\"slideNumber\":1,\"targetSpid\":" + instance + "}"));
        assertEquals("a duplicate is an instance too", "tile", component(1, twin));
        ok("{\"type\":\"copy-slide\",\"sourceSlide\":1,\"targetPosition\":2}");
        assertEquals("tile", component(2, instance));
        assertEquals(4, doc().getPartNamesByPrefix("ppt/tags/").size());
        ok("{\"type\":\"delete-slide\",\"slideNumber\":2}");
        assertEquals("a deleted slide's tags go with it", 2, doc().getPartNamesByPrefix("ppt/tags/").size());
        assertEquals("tile", component(1, instance));
    }

    @Test
    public void drawStartsWhereARoutedArrowDoes() {
        int left = box("1in", "1in"), right = box("6in", "1in"), below = box("6in", "5in");
        assertEquals("right to left", "wipe(right)", drawn(right, left));
        assertEquals("left to right", "wipe(left)", drawn(left, right));
        assertEquals("bottom to top", "wipe(down)", drawn(below, right));
    }

    @Test
    public void plainTextHasTheThemesFont() {
        Element style = (Element) doc().getXmlPart("ppt/presentation.xml").getElementsByTagNameNS("*", "defaultTextStyle").item(0);
        NodeList latin = style.getElementsByTagNameNS("*", "latin");
        assertEquals("every level", 9, latin.getLength());
        assertEquals("+mn-lt", ((Element) latin.item(0)).getAttribute("typeface"));
    }

    /** "fixed" at 12 pt fits a 0.7in box but not what a pill leaves of it, and PowerPoint wraps it. */
    @Test
    public void aPillHasLessRoomForTextThanItsWidth() {
        int pill = spid(ok("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"roundRect\",\"x\":\"1in\",\"y\":\"1in\","
            + "\"width\":\"0.7in\",\"height\":\"0.32in\",\"cornerRadius\":\"0.16in\",\"text\":\"fixed\",\"fontSize\":12,"
            + "\"fontFamily\":\"Consolas\",\"fillColor\":\"1F6FEB\"}"));
        double[] in = TextArea.insets(orchestrator.getShapeRegistry(1).getData().get().getShape(pill).getGeometry());
        assertEquals("the corner's share of each side", 0.16 * 914400 * 0.29289, in[0], 60);
        assertEquals(in[0], in[2], 1);
        String layout = dispatcher.dispatch("validate_layout", "{\"slideNumber\":1}");
        assertTrue(layout, layout.contains("TEXT_OVERFLOW") && layout.contains("It wraps"));
    }

    @Test
    public void anArrowKeepsOffAnothersRun() {
        OrthogonalRouter.Box from = OrthogonalRouter.Box.of(0, 0, 100, 60), to = OrthogonalRouter.Box.of(600, 0, 100, 60);
        double[] run = {110, 30, 590, 30};
        List<double[]> route = OrthogonalRouter.route(from, to, List.of(), 10, 40, List.of(), List.of(run));
        for (int i = 0; i + 1 < route.size(); i++) {
            double[] a = route.get(i), b = route.get(i + 1);
            if (a[1] == b[1] && Math.abs(a[0] - b[0]) > 60) {
                assertTrue("a long run stays off the other's: y=" + a[1], Math.abs(a[1] - 30) >= 9);
            }
        }
    }

    @Test
    public void aCopiedGroupKeepsItsRotation() {
        int instance = instance();
        int a = box("1in", "4in"), b = box("3in", "4in");
        int group = spid(ok("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + a + "," + b + "\"}"));
        ok("{\"type\":\"rotate-shape\",\"slideNumber\":1,\"targetSpid\":" + group + ",\"degrees\":25}");
        ok("{\"type\":\"rotate-shape\",\"slideNumber\":1,\"targetSpid\":" + instance + ",\"degrees\":10}");
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":1}");
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 2);
        in.addProperty("script", synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")), synth.lastIndexOf(']') + 1));
        orchestrator.createSlide(2, "Two", "slideLayout7");
        String ran = dispatcher.dispatch("run_slide_script", in.toString());
        assertTrue(ran, ran.startsWith("Ran"));
        List<Double> turned = orchestrator.getShapeRegistry(2).getData().get().getAllShapes().stream()
            .filter(s -> s.getType() == com.excudo.core.model.SlideShape.ShapeType.GROUP)
            .map(s -> s.getGeometry().getRotationDegrees()).filter(d -> d != 0).sorted().toList();
        assertEquals("the component instance's and the group's", List.of(10.0, 25.0), turned);
    }

    @Test
    public void everyNameInACSharpListIsColoured() {
        List<String> names = com.excudo.core.llm.CompoundShapeTools.CodeTokenizer
            .tokenizeLine("    [Api] = [Application, Infrastructure, Contracts, Hosting],", "csharp").stream()
            .filter(t -> "class-name".equals(t.type())).map(t -> t.text()).toList();
        assertEquals(List.of("Api", "Application", "Infrastructure", "Contracts", "Hosting"), names);
    }

    // ========== Helpers ==========

    private int instance() {
        int a = box("1in", "1in"), b = box("1.1in", "1.1in");
        int g = spid(ok("{\"type\":\"group-shapes\",\"slideNumber\":1,\"spids\":\"" + a + "," + b + "\"}"));
        ok("{\"type\":\"define-component\",\"slideNumber\":1,\"targetSpid\":" + g + ",\"name\":\"tile\"}");
        return spid(ok("{\"type\":\"place-component\",\"slideNumber\":1,\"name\":\"tile\",\"x\":\"5in\",\"y\":\"1in\"}"));
    }

    private String component(int slide, int spid) {
        return ShapeTags.read(doc(), slide, orchestrator.getShapeRegistry(slide).getData().get().getShape(spid).getXmlElement())
            .get("EXCUDO.COMPONENT");
    }

    /** The filter draw gives a routed arrow from one box to the other. */
    private String drawn(int from, int to) {
        int arrow = spid(ok("{\"type\":\"add-connector\",\"slideNumber\":1,\"connectorType\":\"routed\",\"fromSpid\":" + from
            + ",\"toSpid\":" + to + ",\"tailEnd\":\"triangle\"}"));
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + arrow + ",\"animationType\":\"draw\"}");
        NodeList effects = doc().getSlideDocument(1).getElementsByTagNameNS("*", "animEffect");
        return ((Element) effects.item(effects.getLength() - 1)).getAttribute("filter");
    }

    private int box(String x, String y) {
        return spid(ok("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"rect\",\"x\":\"" + x + "\",\"y\":\"" + y
            + "\",\"width\":\"1.5in\",\"height\":\"0.6in\",\"fillColor\":\"1F6FEB\"}"));
    }

    private PPTXDocument doc() {
        return orchestrator.getContext().get().getDocument();
    }

    private String ok(String command) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", "[" + command + "]");
        String out = dispatcher.dispatch("execute_commands", input.toString());
        assertTrue(out, out.startsWith("OK"));
        return out;
    }

    private static int spid(String result) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("spids? (\\d+)").matcher(result);
        if (!m.find()) throw new AssertionError("no spid in: " + result);
        return Integer.parseInt(m.group(1));
    }
}
