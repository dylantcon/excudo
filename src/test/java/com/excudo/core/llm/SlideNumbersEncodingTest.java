package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

/**
 * An MCP client sent slideNumbers JSON-encoded a second time ("\"1-3\""),
 * because the schema gave the parameter no type. Both are fixed: the schema
 * says array or string, and an encoded value is decoded.
 */
public class SlideNumbersEncodingTest {

    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        PPTXOrchestratorImpl orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "One", "slideLayout2");
        orchestrator.createSlide(2, "Two", "slideLayout2");
        orchestrator.createSlide(3, "Three", "slideLayout2");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator));
    }

    @Test
    public void aRangeSentAsAnEncodedStringIsRead() {
        assertSlides(dispatcher.dispatch("get_slide_shapes", "{\"slideNumbers\":\"\\\"1-2\\\"\"}"), 1, 2);
    }

    @Test
    public void anArraySentAsAStringIsRead() {
        assertSlides(dispatcher.dispatch("get_slide_shapes", "{\"slideNumbers\":\"[1,3]\"}"), 1, 3);
    }

    @Test
    public void plainFormsStillWork() {
        assertSlides(dispatcher.dispatch("get_slide_shapes", "{\"slideNumbers\":\"2-3\"}"), 2, 3);
        assertSlides(dispatcher.dispatch("get_slide_shapes", "{\"slideNumbers\":[1]}"), 1);
    }

    @Test
    public void theSchemaGivesSlideNumbersAType() {
        for (LLMToolDefinitions.ToolDefinition tool : LLMToolDefinitions.getCoreTools()) {
            if (tool.name().equals("get_slide_shapes")) {
                assertTrue(tool.inputSchema(), tool.inputSchema().contains(
                    "\"slideNumbers\":{\"anyOf\":[{\"type\":\"array\""));
                return;
            }
        }
        fail("get_slide_shapes not among the core tools");
    }

    private static void assertSlides(String out, int... expected) {
        assertFalse(out, out.startsWith("Error"));
        for (int n = 1; n <= 3; n++) {
            boolean listed = out.contains("Slide " + n + ":");
            boolean expectedHere = false;
            for (int e : expected) expectedHere |= e == n;
            assertEquals(out, expectedHere, listed);
        }
    }
}
