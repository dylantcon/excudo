package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.commands.mutating.slide.CreateCodeBoxCommand;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * A code box walked through click by click, as a talk on code needs: the
 * lines being discussed stay bright, the rest dim, and a bar marks them.
 */
public class CodeHighlightTest {

    private static final String CODE = String.join("\n",
        "[Fact]", "public void Each_project_uses_only_what_it_may_reference()", "{",
        "    var forbidden = Projects.SelectMany(Check);", "", "    Assert.Empty(forbidden);", "}", "// end");
    private static final long PITCH_16PT = Math.round(16 * 1.2 * 12700);

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Code", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.CheckingInvoker(orchestrator));
    }

    @Test
    public void aFramedBoxWithATitle() {
        int box = box();
        Element group = shape(1, box);
        String name = cNvPr(group).getAttribute("name");
        assertEquals("csharp", CreateCodeBoxCommand.languageFromTag(name));
        assertEquals("github-dark", CreateCodeBoxCommand.optionsFromTag(name, null).style());
        assertEquals(Integer.valueOf(16), CreateCodeBoxCommand.optionsFromTag(name, null).fontSizePt());

        assertEquals("roundRect", attr(child(group, "Frame"), "prstGeom", "prst"));
        assertEquals("30363D", attr(child(group, "Frame"), "ln", "srgbClr", "val"));
        assertEquals("tests/Rules.cs", text(child(group, "Title")));
        assertEquals("1600", attr(child(group, "Code"), "rPr", "sz"));
        assertEquals("every line single-spaced", "100000", attr(child(group, "Code"), "lnSpc", "spcPct", "val"));
    }

    @Test
    public void aStepDimsTheOtherLinesAndMarksTheLitOnes() {
        int box = box();
        int step = highlight(box, "3-4");
        Element code = child(shape(1, box), "Code");
        long panelTop = off(code)[1];
        long firstLine = panelTop + 45720;
        long left = off(child(shape(1, box), "LineNumbers"))[0];

        List<long[]> dims = new ArrayList<>(), bars = new ArrayList<>();
        for (Element sp : children(shape(1, step))) {
            String n = cNvPr(sp).getAttribute("name");
            (n.equals("Bar") ? bars : dims).add(new long[] {off(sp)[0], off(sp)[1], ext(sp)[0], ext(sp)[1]});
        }
        assertEquals("lines 1-2 and 5-8", 2, dims.size());
        assertEquals(panelTop, dims.get(0)[1]);
        assertEquals(firstLine + 2 * PITCH_16PT, dims.get(0)[1] + dims.get(0)[3]);
        assertEquals(firstLine + 4 * PITCH_16PT, dims.get(1)[1]);
        assertEquals(firstLine + 8 * PITCH_16PT, dims.get(1)[1] + dims.get(1)[3]);
        assertEquals("the others stay 35% bright", "65000",
            attr(child(shape(1, step), "Dim"), "alpha", "val"));

        assertEquals(1, bars.size());
        assertEquals(left, bars.get(0)[0]);
        assertEquals(3 * 9525, bars.get(0)[2]);
        assertEquals(firstLine + 2 * PITCH_16PT, bars.get(0)[1]);
        assertEquals(2 * PITCH_16PT, bars.get(0)[3]);
    }

    @Test
    public void eachStepReplacesTheLastInOneClick() {
        int box = box();
        int first = highlight(box, "2");
        int second = highlight(box, "6");
        String animations = dispatcher.dispatch("get_slide_animations", "{\"slideNumber\":1}");
        String[] rows = animations.strip().split("\n");
        assertEquals(animations, 4, rows.length);
        assertTrue(rows[1], rows[1].contains("SPID " + first) && rows[1].contains("on-click"));
        assertTrue(rows[2], rows[2].contains("SPID " + second) && rows[2].contains("on-click"));
        assertTrue("the first goes out with the second: " + rows[3],
            rows[3].contains("SPID " + first) && rows[3].contains("with-previous"));

        ok("{\"type\":\"highlight-code\",\"slideNumber\":1,\"targetSpid\":" + box + ",\"lines\":\"none\"}");
        String after = dispatcher.dispatch("get_slide_animations", "{\"slideNumber\":1}");
        String last = after.strip().split("\n")[after.strip().split("\n").length - 1];
        assertTrue("none fades the last step out on a click: " + last,
            last.contains("SPID " + second) && last.contains("on-click"));
    }

    /**
     * A step is its own shape, and belongs to its box only by lying on it: a moved box left
     * its highlights where they were, over nothing.
     */
    @Test
    public void stepsGoWithTheirBoxWhenItMoves() {
        int box = box();
        int first = highlight(box, "2"), second = highlight(box, "3-4");
        long[] one = place(box, first), two = place(box, second);
        long[] boxWas = {geometry(box).getX(), geometry(box).getY()};

        ok("{\"type\":\"move-shape\",\"slideNumber\":1,\"targetSpid\":" + box + ",\"x\":\"2in\",\"y\":\"1.5in\"}");
        assertNotEquals("the box moved", boxWas[0], geometry(box).getX());
        assertArrayEquals("the first step is where it was on the lines", one, place(box, first));
        assertArrayEquals(two, place(box, second));

        // Still on its box, so the next step knows which one to fade out
        int third = highlight(box, "6");
        String[] rows = dispatcher.dispatch("get_slide_animations", "{\"slideNumber\":1}").strip().split("\n");
        String last = rows[rows.length - 1];
        assertTrue(last, last.contains("SPID " + second) && last.contains("FADE (exit)") && last.contains("with-previous"));

        // Aligning it to the slide moves it another way; the steps go along again
        ok("{\"type\":\"arrange\",\"slideNumber\":1,\"operation\":\"center-on-slide\",\"targets\":\"" + box + "\"}");
        assertArrayEquals(one, place(box, first));
        assertEquals("the newest too", 0, place(box, third)[0]);

        // A wider box has wider lines, each still as tall: the steps stretch sideways only
        com.excudo.core.model.ShapeGeometry g = geometry(box);
        ok("{\"type\":\"resize-shape\",\"slideNumber\":1,\"targetSpid\":" + box + ",\"width\":" + (g.getWidth() + 914400)
            + ",\"height\":" + g.getHeight() + "}");
        long[] wide = place(box, second);
        assertEquals("from the line numbers' left edge", 0, wide[0], 12700);
        assertEquals("as far down the lines as before", two[1], wide[1], 12700);
        assertEquals("across to the code's right edge", linesWidth(box), wide[2], 12700);
        assertEquals("and as tall", two[3], wide[3], 12700);
    }

    /** Where a step is on its box's lines: across from the line numbers, down from the code's top; and its size. */
    private long[] place(int box, int step) {
        com.excudo.core.model.ShapeGeometry g = geometry(step);
        return new long[] {g.getX() - geometry(panel(box, "LineNumbers")).getX(), g.getY() - geometry(panel(box, "Code")).getY(),
            g.getWidth(), g.getHeight()};
    }

    private long linesWidth(int box) {
        com.excudo.core.model.ShapeGeometry code = geometry(panel(box, "Code"));
        return code.getX() + code.getWidth() - geometry(panel(box, "LineNumbers")).getX();
    }

    private int panel(int box, String name) {
        com.excudo.core.model.ShapeRegistry registry = orchestrator.getShapeRegistry(1).getData().get();
        for (com.excudo.core.model.SlideShape s : registry.getAllShapes()) {
            if (registry.getParentSpid(s.getSpid()) == box && name.equals(s.getName())) return s.getSpid();
        }
        throw new AssertionError("no " + name + " in " + box);
    }

    private com.excudo.core.model.ShapeGeometry geometry(int spid) {
        return orchestrator.getShapeRegistry(1).getData().get().getShape(spid).getGeometry();
    }

    @Test
    public void mistakesSayWhatIsWrong() {
        int box = box();
        assertTrue(fail("{\"type\":\"highlight-code\",\"slideNumber\":1,\"targetSpid\":" + box + ",\"lines\":\"7-12\"}")
            .contains("within 1-8"));
        assertTrue(fail("{\"type\":\"highlight-code\",\"slideNumber\":1,\"targetSpid\":" + box + ",\"lines\":\"none\"}")
            .contains("no highlight"));
        int plain = Integer.parseInt(ShapeUnitsTest.run(dispatcher, "[{\"type\":\"add-shape\",\"slideNumber\":1,"
            + "\"x\":\"1in\",\"y\":\"5in\",\"width\":\"1in\",\"height\":\"1in\"}]").replaceAll("(?s).*spid (\\d+).*", "$1"));
        assertTrue(fail("{\"type\":\"highlight-code\",\"slideNumber\":1,\"targetSpid\":" + plain + ",\"lines\":\"1\"}")
            .contains("isn't a code box"));
    }

    @Test
    public void aBoxTooNarrowForItsLinesSaysSo() {
        JsonObject in = boxInput();
        in.addProperty("width", 914400);
        String out = dispatcher.dispatch("create_code_box", in.toString());
        assertTrue(out, out.contains("WARNING: The longest line needs"));
    }

    @Test
    public void aBoxThatRunsOffTheBottomSaysSo() {
        JsonObject in = boxInput();
        in.addProperty("y", "5in");
        String out = dispatcher.dispatch("create_code_box", in.toString());
        assertTrue(out, out.contains("off the bottom of the slide (8 lines)"));
        JsonObject squeezed = boxInput();
        squeezed.addProperty("height", "1in");
        assertTrue(dispatcher.dispatch("create_code_box", squeezed.toString()).contains("the last lines fall outside it"));
    }

    @Test
    public void validateLayoutLeavesTheBoxAndItsHighlightsAlone() {
        highlight(box(), "3");
        String report = dispatcher.dispatch("validate_layout", "{\"slideNumber\":1}");
        assertFalse(report, report.contains("SHAPE_OVERLAP"));
    }

    @Test
    public void aClonedSlideKeepsTheBoxsLookAndItsSteps() {
        int box = box();
        highlight(box, "3");
        String synth = dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":1}");
        String json = synth.substring(synth.indexOf('[', synth.indexOf("JSON for run_slide_script")),
            synth.lastIndexOf(']') + 1);
        orchestrator.createSlide(2, "Copy", "slideLayout7");
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 2);
        in.addProperty("script", JsonParser.parseString(json).toString());
        String ran = dispatcher.dispatch("run_slide_script", in.toString());
        assertTrue(ran, ran.startsWith("Ran"));

        Element copy = null;
        for (Element g : groups(2)) {
            if (CreateCodeBoxCommand.languageFromTag(cNvPr(g).getAttribute("name")) != null) copy = g;
        }
        assertNotNull("the box came across", copy);
        assertEquals("github-dark", CreateCodeBoxCommand.optionsFromTag(cNvPr(copy).getAttribute("name"), null).style());
        assertEquals("tests/Rules.cs", text(child(copy, "Title")));
        assertEquals("1600", attr(child(copy, "Code"), "rPr", "sz"));
        String animations = dispatcher.dispatch("get_slide_animations", "{\"slideNumber\":2}");
        assertTrue("its step is animated: " + animations, animations.contains("FADE"));
    }

    // ========== Helpers ==========

    private JsonObject boxInput() {
        JsonObject in = new JsonObject();
        in.addProperty("slideNumber", 1);
        in.addProperty("code", CODE);
        in.addProperty("language", "csharp");
        in.addProperty("style", "github-dark");
        in.addProperty("fontSize", 16);
        in.addProperty("title", "tests/Rules.cs");
        in.addProperty("x", 457200);
        in.addProperty("y", 457200);
        return in;
    }

    private int box() {
        String out = dispatcher.dispatch("create_code_box", boxInput().toString());
        assertTrue(out, out.startsWith("Created code box"));
        assertFalse(out, out.contains("WARNING"));
        return Integer.parseInt(out.replaceAll("(?s).*group SPID (\\d+).*", "$1"));
    }

    private int highlight(int box, String lines) {
        String out = ShapeUnitsTest.run(dispatcher, "[{\"type\":\"highlight-code\",\"slideNumber\":1,\"targetSpid\":"
            + box + ",\"lines\":\"" + lines + "\"}]");
        assertTrue(out, out.startsWith("OK"));
        return Integer.parseInt(out.replaceAll("(?s).*spid (\\d+).*", "$1"));
    }

    private void ok(String command) {
        String out = ShapeUnitsTest.run(dispatcher, "[" + command + "]");
        assertTrue(out, out.startsWith("OK"));
    }

    private String fail(String command) {
        String out = ShapeUnitsTest.run(dispatcher, "[" + command + "]");
        assertFalse(out, out.startsWith("OK"));
        return out;
    }

    private org.w3c.dom.Document slide(int n) {
        return orchestrator.getContext().get().getDocument().getSlideDocument(n);
    }

    private Element shape(int slide, int spid) {
        NodeList ids = slide(slide).getElementsByTagNameNS("*", "cNvPr");
        for (int i = 0; i < ids.getLength(); i++) {
            Element id = (Element) ids.item(i);
            if (String.valueOf(spid).equals(id.getAttribute("id"))) return (Element) id.getParentNode().getParentNode();
        }
        throw new AssertionError("no shape " + spid);
    }

    private List<Element> groups(int slide) {
        List<Element> out = new ArrayList<>();
        NodeList gs = slide(slide).getElementsByTagNameNS("*", "grpSp");
        for (int i = 0; i < gs.getLength(); i++) out.add((Element) gs.item(i));
        return out;
    }

    private static Element cNvPr(Element shape) {
        return (Element) shape.getElementsByTagNameNS("*", "cNvPr").item(0);
    }

    private static List<Element> children(Element group) {
        List<Element> out = new ArrayList<>();
        for (org.w3c.dom.Node n = group.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element el && "sp".equals(el.getLocalName())) out.add(el);
        }
        return out;
    }

    private static Element child(Element group, String name) {
        for (Element sp : children(group)) if (name.equals(cNvPr(sp).getAttribute("name"))) return sp;
        throw new AssertionError("no child " + name);
    }

    /** An attribute of the first element on a path of local names below this one. */
    private static String attr(Element from, String... pathThenAttr) {
        Element at = from;
        for (int i = 0; i < pathThenAttr.length - 1; i++) {
            NodeList list = at.getElementsByTagNameNS("*", pathThenAttr[i]);
            assertTrue("no " + pathThenAttr[i], list.getLength() > 0);
            at = (Element) list.item(0);
        }
        return at.getAttribute(pathThenAttr[pathThenAttr.length - 1]);
    }

    private static String text(Element sp) {
        StringBuilder sb = new StringBuilder();
        NodeList ts = sp.getElementsByTagNameNS("*", "t");
        for (int i = 0; i < ts.getLength(); i++) sb.append(ts.item(i).getTextContent());
        return sb.toString();
    }

    private static long[] off(Element sp) {
        Element off = (Element) sp.getElementsByTagNameNS("*", "off").item(0);
        return new long[] {Long.parseLong(off.getAttribute("x")), Long.parseLong(off.getAttribute("y"))};
    }

    private static long[] ext(Element sp) {
        Element ext = (Element) sp.getElementsByTagNameNS("*", "ext").item(0);
        return new long[] {Long.parseLong(ext.getAttribute("cx")), Long.parseLong(ext.getAttribute("cy"))};
    }
}
