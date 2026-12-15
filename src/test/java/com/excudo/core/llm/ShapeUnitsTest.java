package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.geometry.UnitParser;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.google.gson.JsonObject;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import static org.junit.Assert.*;

/**
 * Bare numbers meant points to move-shape and resize-shape but EMU to
 * add-shape, so an EMU width given to resize-shape became 12,700 times too
 * big. A bare number is now EMU when it's 10,000 or more and points below.
 */
public class ShapeUnitsTest {

    @Test
    public void largeBareNumbersAreEmuAndSmallOnesPoints() {
        assertEquals(10515600L, UnitParser.parseToEmu("10515600"));
        assertEquals(-914400L, UnitParser.parseToEmu("-914400"));
        assertEquals(1270000L, UnitParser.parseToEmu("100"));
        assertEquals(1270000L, UnitParser.parseToEmu("100pt"));
        assertEquals(914400L, UnitParser.parseToEmu("1in"));
    }

    @Test
    public void resizeAndAddShapeReadTheSameNumbersTheSameWay() throws Exception {
        PPTXOrchestratorImpl orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Units", "slideLayout7");
        ToolDispatcher dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator));

        String out = run(dispatcher, "[{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"RECTANGLE\","
            + "\"x\":838200,\"y\":\"1in\",\"width\":4000000,\"height\":\"72pt\"}]");
        assertTrue(out, out.startsWith("OK"));
        int spid = Integer.parseInt(out.replaceAll("(?s).*spid (\\d+).*", "$1"));
        assertArrayEquals(new long[] {838200, 914400, 4000000, 914400}, geometry(orchestrator, spid));

        out = run(dispatcher, "[{\"type\":\"resize-shape\",\"slideNumber\":1,\"targetSpid\":" + spid
            + ",\"width\":10515600,\"height\":144}]");
        assertTrue(out, out.startsWith("OK"));
        long[] g = geometry(orchestrator, spid);
        assertEquals("EMU stays EMU", 10515600, g[2]);
        assertEquals("a small number is points", 144 * 12700, g[3]);
    }

    private static long[] geometry(PPTXOrchestratorImpl orchestrator, int spid) {
        NodeList ids = orchestrator.getContext().get().getDocument().getSlideDocument(1)
            .getElementsByTagNameNS("*", "cNvPr");
        for (int i = 0; i < ids.getLength(); i++) {
            Element id = (Element) ids.item(i);
            if (!String.valueOf(spid).equals(id.getAttribute("id"))) continue;
            Element sp = (Element) id.getParentNode().getParentNode();
            Element off = (Element) sp.getElementsByTagNameNS("*", "off").item(0);
            Element ext = (Element) sp.getElementsByTagNameNS("*", "ext").item(0);
            return new long[] {Long.parseLong(off.getAttribute("x")), Long.parseLong(off.getAttribute("y")),
                Long.parseLong(ext.getAttribute("cx")), Long.parseLong(ext.getAttribute("cy"))};
        }
        fail("no shape " + spid);
        return null;
    }

    static String run(ToolDispatcher dispatcher, String commands) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", commands);
        return dispatcher.dispatch("execute_commands", input.toString());
    }
}
