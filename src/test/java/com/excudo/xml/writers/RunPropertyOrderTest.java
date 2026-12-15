package com.excudo.xml.writers;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.llm.ToolDispatcher;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.google.gson.JsonObject;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * set-font appended each property to the run, so a font set before a colour
 * left a:latin ahead of a:solidFill. PowerPoint ignores a fill out of schema
 * order and drew the text in the default colour: black on a dark slide that
 * Excudo showed white.
 */
public class RunPropertyOrderTest {

    @Test
    public void aColourSetAfterAFontGoesBeforeIt() throws Exception {
        PPTXOrchestratorImpl orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Order", "slideLayout7");
        ToolDispatcher dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator));

        String out = run(dispatcher, "[{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"TEXT_BOX\","
            + "\"text\":\"Readable\",\"x\":914400,\"y\":914400,\"width\":3000000,\"height\":800000}]");
        String spid = out.replaceAll("(?s).*spid (\\d+).*", "$1");
        out = run(dispatcher, "[{\"type\":\"set-font\",\"slideNumber\":1,\"targetSpid\":" + spid + ",\"family\":\"Consolas\"},"
            + "{\"type\":\"set-font\",\"slideNumber\":1,\"targetSpid\":" + spid + ",\"color\":\"C9D1D9\"},"
            + "{\"type\":\"set-font\",\"slideNumber\":1,\"targetSpid\":" + spid + ",\"color\":\"accent1\"}]");
        assertTrue(out, out.startsWith("OK"));

        NodeList runs = orchestrator.getContext().get().getDocument().getSlideDocument(1)
            .getElementsByTagNameNS("*", "rPr");
        boolean checked = false;
        for (int i = 0; i < runs.getLength(); i++) {
            List<String> children = new ArrayList<>();
            for (Node n = runs.item(i).getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element e) children.add(e.getLocalName());
            }
            if (!children.contains("latin")) continue;
            checked = true;
            assertEquals("one fill, before the font: " + children, List.of("solidFill", "latin"),
                children.stream().filter(c -> c.equals("solidFill") || c.equals("latin")).toList());
        }
        assertTrue("found the run", checked);
    }

    private static String run(ToolDispatcher dispatcher, String commands) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", commands);
        return dispatcher.dispatch("execute_commands", input.toString());
    }
}
