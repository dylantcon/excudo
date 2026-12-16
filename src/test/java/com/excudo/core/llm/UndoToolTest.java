package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.test.utils.CheckingInvoker;
import com.google.gson.JsonObject;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

/** Agents can take changes back, and bring them back. */
public class UndoToolTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Undo", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new CheckingInvoker(orchestrator));
    }

    @Test
    public void undoTakesBackChangesAndRedoBringsThemBack() {
        run("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"rect\",\"x\":\"1in\",\"y\":\"1in\",\"width\":\"1in\","
            + "\"height\":\"1in\",\"fillColor\":\"FF0000\"},"
            + "{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"rect\",\"x\":\"3in\",\"y\":\"1in\",\"width\":\"1in\","
            + "\"height\":\"1in\",\"fillColor\":\"00FF00\"}");
        dispatcher.dispatch("synthesize_slide_script", "{\"slideNumber\":1}");
        assertEquals(2, shapes());

        String undone = dispatcher.dispatch("undo", "{}");
        assertTrue("read-only steps don't count: " + undone, undone.startsWith("Undid 1 change: "));
        assertEquals(1, shapes());
        assertTrue("says what redo would bring back: " + undone, undone.contains("redo would bring back"));

        String more = dispatcher.dispatch("undo", "{\"commands\":5}");
        assertTrue(more, more.startsWith("Undid 1 change") && more.contains("That was all there was"));
        assertEquals(0, shapes());
        assertEquals("Nothing to undo.", dispatcher.dispatch("undo", "{}").split("\n")[0]);

        String redone = dispatcher.dispatch("redo", "{\"commands\":2}");
        assertTrue(redone, redone.startsWith("Redid 2 changes"));
        assertEquals(2, shapes());
    }

    @Test
    public void undoInABatchPointsAtTheTool() {
        String out = run("{\"type\":\"undo\"}");
        assertTrue(out, out.contains("'undo' is its own tool, not a command: call the undo tool"));
    }

    private int shapes() {
        return orchestrator.getContext().get().getDocument().getSlideDocument(1).getElementsByTagNameNS("*", "sp").getLength();
    }

    private String run(String commands) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", "[" + commands + "]");
        return dispatcher.dispatch("execute_commands", input.toString());
    }
}
