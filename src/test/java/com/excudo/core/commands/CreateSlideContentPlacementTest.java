package com.excudo.core.commands;

import com.excudo.core.llm.ToolDispatcher;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static org.junit.Assert.*;

/**
 * Where create-slide's content goes. The title slide's subtitle was skipped
 * because its name has "title" in it; a heading line among bullets got a
 * bullet; Comparison's headers were indistinguishable from its bodies.
 */
public class CreateSlideContentPlacementTest {

    private PPTXOrchestratorImpl orchestrator;
    private PPTXDocument doc;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        doc = orchestrator.getContext().get().getDocument();
    }

    @Test
    public void theTitleSlidesContentFillsItsSubtitle() {
        create("slideLayout1", "Deck title", "[\"The subtitle\"]");
        assertEquals("The subtitle", textOf(placeholder("subTitle")));
    }

    @Test
    public void aSubtitleHasNoBullet() {
        Element sub = layoutPlaceholder("ppt/slideLayouts/slideLayout1.xml", "subTitle");
        assertTrue("the layout switches the master's bullet off",
            sub.getElementsByTagNameNS("*", "lvl1pPr").getLength() == 1
                && sub.getElementsByTagNameNS("*", "buNone").getLength() == 1);
    }

    @Test
    public void aSubtitleHasNoBulletInADeckSavedBeforeTheLayoutSaidSo() {
        // Decks saved before the fix have a subtitle that inherits the body's bullets
        Element sub = layoutPlaceholder("ppt/slideLayouts/slideLayout1.xml", "subTitle");
        Element lstStyle = (Element) sub.getElementsByTagNameNS("*", "lstStyle").item(0);
        while (lstStyle.getFirstChild() != null) lstStyle.removeChild(lstStyle.getFirstChild());

        create("slideLayout1", "Deck title", "[\"First line\\nSecond line\"]");
        NodeList paras = placeholder("subTitle").getElementsByTagNameNS("*", "p");
        assertEquals(2, paras.getLength());
        for (int i = 0; i < paras.getLength(); i++) {
            assertEquals("line " + i + " has no bullet", 1, buNone((Element) paras.item(i)));
        }
    }

    @Test
    public void aPlainLineAmongBulletsHasNoBullet() {
        create("slideLayout4", "Two", "[\"**Left heading**\\n- a\\n- b\",\"Right\"]");
        NodeList paras = placeholderWithIdx("1").getElementsByTagNameNS("*", "p");
        assertEquals(3, paras.getLength());
        assertEquals("the heading has no bullet", 1, buNone((Element) paras.item(0)));
        assertEquals("the list items keep theirs", 0, buNone((Element) paras.item(1)));
        assertEquals(0, buNone((Element) paras.item(2)));
        assertEquals("text without list items keeps its bullets as before", 0,
            placeholderWithIdx("2").getElementsByTagNameNS("*", "buNone").getLength());
    }

    @Test
    public void comparisonHeadersAreBoldAndUnbulleted() {
        for (String idx : new String[] {"1", "3"}) {
            Element header = layoutPlaceholderWithIdx("ppt/slideLayouts/slideLayout5.xml", idx);
            Element ph = (Element) header.getElementsByTagNameNS("*", "ph").item(0);
            assertEquals("body", ph.getAttribute("type"));
            assertEquals(1, header.getElementsByTagNameNS("*", "buNone").getLength());
            Element defRPr = (Element) header.getElementsByTagNameNS("*", "defRPr").item(0);
            assertEquals("1", defRPr.getAttribute("b"));
        }
        for (String idx : new String[] {"2", "4"}) {
            Element body = layoutPlaceholderWithIdx("ppt/slideLayouts/slideLayout5.xml", idx);
            assertEquals("obj", ((Element) body.getElementsByTagNameNS("*", "ph").item(0)).getAttribute("type"));
        }
    }

    // ========== Helpers ==========

    private void create(String layout, String title, String content) {
        JsonObject cmd = new JsonObject();
        cmd.addProperty("type", "create-slide");
        cmd.addProperty("slideNumber", 1);
        cmd.addProperty("title", title);
        cmd.addProperty("layoutId", layout);
        cmd.addProperty("content", content);
        JsonArray batch = new JsonArray();
        batch.add(cmd);
        JsonObject in = new JsonObject();
        in.addProperty("commands", batch.toString());
        String out = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator))
            .dispatch("execute_commands", in.toString());
        assertTrue(out, out.startsWith("OK"));
    }

    private static int buNone(Element p) {
        return p.getElementsByTagNameNS("*", "buNone").getLength();
    }

    private Element placeholder(String type) {
        return find(doc.getSlideDocument(1).getDocumentElement(), "type", type);
    }

    private Element placeholderWithIdx(String idx) {
        return find(doc.getSlideDocument(1).getDocumentElement(), "idx", idx);
    }

    private Element layoutPlaceholder(String part, String type) {
        return find(doc.getXmlPart(part).getDocumentElement(), "type", type);
    }

    private Element layoutPlaceholderWithIdx(String part, String idx) {
        return find(doc.getXmlPart(part).getDocumentElement(), "idx", idx);
    }

    /** The p:sp whose p:ph has the attribute. */
    private static Element find(Element root, String attr, String value) {
        NodeList phs = root.getElementsByTagNameNS("*", "ph");
        for (int i = 0; i < phs.getLength(); i++) {
            Element ph = (Element) phs.item(i);
            if (value.equals(ph.getAttribute(attr))) {
                return (Element) ph.getParentNode().getParentNode().getParentNode();
            }
        }
        fail("no placeholder with " + attr + "=" + value);
        return null;
    }

    private static String textOf(Element sp) {
        StringBuilder sb = new StringBuilder();
        NodeList ts = sp.getElementsByTagNameNS("*", "t");
        for (int i = 0; i < ts.getLength(); i++) sb.append(ts.item(i).getTextContent());
        return sb.toString();
    }
}
