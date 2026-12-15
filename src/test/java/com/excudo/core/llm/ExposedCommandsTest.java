package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.core.themes.ThemeLoader;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static org.junit.Assert.*;

/**
 * Commands that existed but an agent couldn't reach: rich text, custom
 * themes, the master background, copy-style, move-slide, rotate-shape.
 */
public class ExposedCommandsTest {

    private static final String THEME = "exposed-commands-test";

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "One", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator));
    }

    @After
    public void tearDown() {
        ThemeLoader.deleteCustomTheme(THEME);
    }

    @Test
    public void theyAreListedForTheAgent() {
        String list = dispatcher.dispatch("list_commands", "{}");
        for (String command : new String[] {"add-connector", "rotate-shape", "set-text", "create-theme",
                "edit-theme", "edit-master-bg", "copy-style", "move-slide"}) {
            assertTrue(command + " is listed", list.contains(command + " "));
        }
    }

    @Test
    public void runsCanEachHaveTheirOwnColour() {
        int box = add();
        ok("{\"type\":\"set-text\",\"slideNumber\":1,\"targetSpid\":" + box + ",\"paragraphs\":"
            + "[{\"algn\":\"l\",\"runs\":[{\"text\":\"FAIL \",\"color\":\"F85149\",\"b\":true},"
            + "{\"text\":\"Each_project\",\"color\":\"E6EDF3\",\"font\":\"Consolas\",\"sz\":16}]}]}");
        NodeList runs = shape(box).getElementsByTagNameNS("*", "r");
        assertEquals(2, runs.getLength());
        assertEquals("F85149", attr((Element) runs.item(0), "srgbClr", "val"));
        assertEquals("E6EDF3", attr((Element) runs.item(1), "srgbClr", "val"));
        assertEquals("Consolas", attr((Element) runs.item(1), "latin", "typeface"));
    }

    @Test
    public void aCustomThemeCarriesTheDecksColours() {
        ok("{\"type\":\"create-theme\",\"id\":\"" + THEME + "\",\"baseTheme\":\"excudo\"}");
        ok("{\"type\":\"edit-theme\",\"themeId\":\"" + THEME + "\",\"property\":\"color.accent1\",\"value\":\"58A6FF\"}");
        ok("{\"type\":\"edit-theme\",\"themeId\":\"" + THEME + "\",\"property\":\"majorFont\",\"value\":\"Segoe UI\"}");
        ok("{\"type\":\"apply-theme\",\"themeId\":\"" + THEME + "\"}");
        String theme = serialize(orchestrator.getContext().get().getDocument().getXmlPart("ppt/theme/theme1.xml")
            .getDocumentElement());
        assertTrue(theme, theme.contains("58A6FF"));
        assertTrue(theme, theme.contains("Segoe UI"));
    }

    @Test
    public void aThemeMistakeFailsTheBatch() {
        String out = ShapeUnitsTest.run(dispatcher,
            "[{\"type\":\"edit-theme\",\"themeId\":\"excudo\",\"property\":\"color.accent1\",\"value\":\"58A6FF\"}]");
        assertFalse("a builtin theme can't be edited, and the agent hears so: " + out, out.startsWith("OK"));
        assertTrue(out, out.contains("builtin"));
    }

    @Test
    public void copyStyleAndMoveSlide() {
        int source = add(), target = add();
        ok("{\"type\":\"set-style\",\"slideNumber\":1,\"targetSpid\":" + source + ",\"fillColor\":\"3FB950\"}");
        ok("{\"type\":\"copy-style\",\"slideNumber\":1,\"sourceSpid\":" + source + ",\"targetSpids\":\"" + target + "\"}");
        assertEquals("3FB950", attr(shape(target), "srgbClr", "val"));

        orchestrator.createSlide(2, "Two", "slideLayout6");
        ok("{\"type\":\"move-slide\",\"from\":2,\"to\":1}");
        assertTrue("slide 2 is now first", serialize(orchestrator.getContext().get().getDocument()
            .getSlideDocument(1).getDocumentElement()).contains(">Two<"));
    }

    @Test
    public void aBadTransitionNamesTheGoodOnes() {
        String out = ShapeUnitsTest.run(dispatcher,
            "[{\"type\":\"set-transition\",\"slideNumber\":1,\"transitionType\":\"sparkle\"}]");
        assertFalse(out, out.startsWith("OK"));
        assertTrue(out, out.contains("push-left"));
    }

    // ========== Helpers ==========

    private int add() {
        String out = ShapeUnitsTest.run(dispatcher, "[{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"RECTANGLE\","
            + "\"x\":\"1in\",\"y\":\"1in\",\"width\":\"3in\",\"height\":\"1in\",\"text\":\"x\"}]");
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

    private static String attr(Element parent, String localName, String attr) {
        NodeList list = parent.getElementsByTagNameNS("*", localName);
        assertTrue("no " + localName, list.getLength() > 0);
        return ((Element) list.item(0)).getAttribute(attr);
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
