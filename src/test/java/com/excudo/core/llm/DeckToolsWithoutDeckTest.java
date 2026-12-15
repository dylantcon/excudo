package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import org.junit.Test;

import static org.junit.Assert.*;

/**
 * Before a deck exists, the tools that read one say so. get_available_layouts
 * used to answer with a raw NullPointerException.
 */
public class DeckToolsWithoutDeckTest {

    @Test
    public void toolsThatReadTheDeckAskForOneFirst() throws Exception {
        PPTXOrchestratorImpl orchestrator = new PPTXOrchestratorImpl();
        ToolDispatcher dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator));
        for (String tool : new String[] {"get_available_layouts", "get_slide_shapes", "get_shape_detail",
                "get_slide_animations", "validate_layout", "get_shape_style", "get_transition"}) {
            String out = dispatcher.dispatch(tool, "{\"slideNumber\":1,\"targetSpid\":2}");
            assertTrue(tool + ": " + out, out.startsWith("No presentation loaded"));
            assertFalse(tool + ": " + out, out.contains("Exception") || out.contains("null"));
        }
    }
}
