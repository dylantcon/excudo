package com.excudo.core.commands.mutating.master;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.llm.ToolDispatcher;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.test.utils.CheckingInvoker;
import com.google.gson.JsonObject;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;

import static org.junit.Assert.*;

/** edit-master-bg: a hex colour is a solid background, a theme colour a style reference. */
public class EditMasterBgCommandTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Bg", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new CheckingInvoker(orchestrator));
    }

    @Test
    public void aHexColourIsASolidBackgroundNotAThemeColourName() {
        assertTrue(run("#0d1117").startsWith("OK"));
        Element bg = bg();
        assertEquals("no theme colour named 0D1117", 0, bg.getElementsByTagNameNS("*", "schemeClr").getLength());
        Element srgb = (Element) bg.getElementsByTagNameNS("*", "bgPr").item(0).getFirstChild().getFirstChild();
        assertEquals("srgbClr", srgb.getLocalName());
        assertEquals("0D1117", srgb.getAttribute("val"));
    }

    @Test
    public void aThemeColourIsAStyleReference() {
        run("0D1117");
        assertTrue(run("Accent1").startsWith("OK"));
        Element bg = bg();
        assertEquals("the solid fill is replaced", 0, bg.getElementsByTagNameNS("*", "bgPr").getLength());
        Element clr = (Element) bg.getElementsByTagNameNS("*", "schemeClr").item(0);
        assertEquals("accent1", clr.getAttribute("val"));
    }

    @Test
    public void anythingElseIsRefused() {
        String out = run("darkish");
        assertTrue(out, out.contains("Unrecognised colour 'darkish'"));
    }

    private Element bg() {
        return (Element) orchestrator.getContext().get().getDocument().getXmlPart("ppt/slideMasters/slideMaster1.xml")
            .getElementsByTagNameNS("*", "bg").item(0);
    }

    private String run(String color) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", "[{\"type\":\"edit-master-bg\",\"color\":\"" + color + "\"}]");
        return dispatcher.dispatch("execute_commands", input.toString());
    }
}
