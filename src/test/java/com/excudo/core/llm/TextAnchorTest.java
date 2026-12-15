package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static org.junit.Assert.*;

/**
 * Text could only be centred vertically: add-shape had no anchor, and
 * set-body-props wasn't offered to the agent (and wiped the rest of bodyPr).
 */
public class TextAnchorTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Anchors", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator));
    }

    @Test
    public void addShapeTakesAnAnchor() {
        int spid = add("\"anchor\":\"top\"");
        assertEquals("t", bodyPr(spid).getAttribute("anchor"));
    }

    @Test
    public void setBodyPropsChangesOnlyTheAnchor() {
        int spid = add(null);
        Element bodyPr = bodyPr(spid);
        bodyPr.setAttribute("lIns", "0");
        bodyPr.setAttribute("wrap", "square");
        String out = ShapeUnitsTest.run(dispatcher, "[{\"type\":\"set-body-props\",\"slideNumber\":1,\"targetSpid\":"
            + spid + ",\"anchor\":\"bottom\"}]");
        assertTrue(out, out.startsWith("OK"));
        bodyPr = bodyPr(spid);
        assertEquals("b", bodyPr.getAttribute("anchor"));
        assertEquals("the inset is kept", "0", bodyPr.getAttribute("lIns"));
        assertEquals("the wrap is kept", "square", bodyPr.getAttribute("wrap"));
    }

    @Test
    public void anUnknownAnchorIsRefused() {
        String out = ShapeUnitsTest.run(dispatcher, "[{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"TEXT_BOX\","
            + "\"text\":\"x\",\"x\":0,\"y\":0,\"width\":914400,\"height\":914400,\"anchor\":\"sideways\"}]");
        assertFalse(out, out.startsWith("OK"));
        assertTrue(out, out.contains("top, middle or bottom"));
    }

    private int add(String extra) {
        String out = ShapeUnitsTest.run(dispatcher, "[{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"TEXT_BOX\","
            + "\"text\":\"Heading\",\"x\":914400,\"y\":914400,\"width\":3000000,\"height\":2000000"
            + (extra == null ? "" : "," + extra) + "}]");
        assertTrue(out, out.startsWith("OK"));
        return Integer.parseInt(out.replaceAll("(?s).*spid (\\d+).*", "$1"));
    }

    private Element bodyPr(int spid) {
        NodeList ids = orchestrator.getContext().get().getDocument().getSlideDocument(1)
            .getElementsByTagNameNS("*", "cNvPr");
        for (int i = 0; i < ids.getLength(); i++) {
            Element id = (Element) ids.item(i);
            if (String.valueOf(spid).equals(id.getAttribute("id"))) {
                Element sp = (Element) id.getParentNode().getParentNode();
                return (Element) sp.getElementsByTagNameNS("*", "bodyPr").item(0);
            }
        }
        fail("no shape " + spid);
        return null;
    }
}
