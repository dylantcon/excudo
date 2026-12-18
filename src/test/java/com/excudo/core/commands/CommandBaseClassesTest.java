package com.excudo.core.commands;

import com.excudo.core.commands.mutating.slide.RotateShapeCommand;
import com.excudo.core.llm.ToolDispatcher;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.test.utils.CheckingInvoker;
import com.google.gson.JsonObject;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

/** The commands on AbstractCommand's subclasses, each checked by the harness for exact undo and redo. */
public class CommandBaseClassesTest {

    private PPTXOrchestratorImpl orchestrator;
    private ToolDispatcher dispatcher;
    private int shape;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "One", "slideLayout7");
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new CheckingInvoker(orchestrator));
        String out = ok("{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"RECTANGLE\",\"x\":\"1in\",\"y\":\"1in\","
            + "\"width\":\"2in\",\"height\":\"1in\",\"text\":\"tile\"}");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("spids? (\\d+)").matcher(out);
        assertTrue(out, m.find());
        shape = Integer.parseInt(m.group(1));
    }

    @Test
    public void geometryCommandsUndoAndRedo() {
        ok("{\"type\":\"move-shape\",\"slideNumber\":1,\"targetSpid\":" + shape + ",\"x\":\"3in\",\"y\":\"2in\"}");
        ok("{\"type\":\"resize-shape\",\"slideNumber\":1,\"targetSpid\":" + shape + ",\"width\":\"3in\",\"height\":\"2in\"}");
        ok("{\"type\":\"rotate-shape\",\"slideNumber\":1,\"targetSpid\":" + shape + ",\"degrees\":-12}");
    }

    @Test
    public void shapeEditsUndoAndRedo() {
        ok("{\"type\":\"set-text\",\"slideNumber\":1,\"targetSpid\":" + shape
            + ",\"paragraphs\":[{\"runs\":[{\"text\":\"new\",\"b\":true}]}]}");
        // Not open to the model, so straight to the harness
        new CheckingInvoker(orchestrator).executeCommand(
            new com.excudo.core.commands.mutating.slide.SetActionCommand(1, shape, "nextslide", null, orchestrator));
        ok("{\"type\":\"set-body-props\",\"slideNumber\":1,\"targetSpid\":" + shape + ",\"anchor\":\"ctr\"}");
    }

    @Test
    public void aCommandRunsOnceUntilUndoneAndUndoesOnlyAfterARun() {
        RotateShapeCommand rotate = new RotateShapeCommand(1, shape, 30, orchestrator);
        assertFalse(rotate.canUndo());
        assertThrows(CommandExecutionException.class, rotate::undo);
        rotate.execute();
        assertTrue(rotate.isExecuted() && rotate.canUndo());
        assertThrows(CommandExecutionException.class, rotate::execute);
        rotate.undo();
        assertFalse(rotate.isExecuted());
        rotate.execute();
        assertTrue("redo is running it again", rotate.isExecuted());
    }

    @Test
    public void aMissingShapeFailsWithoutBeingRecorded() {
        RotateShapeCommand rotate = new RotateShapeCommand(1, 999, 30, orchestrator);
        assertThrows(CommandExecutionException.class, rotate::execute);
        assertFalse(rotate.isExecuted());
    }

    private String ok(String command) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", "[" + command + "]");
        String out = dispatcher.dispatch("execute_commands", input.toString());
        assertTrue(out, out.startsWith("OK"));
        return out;
    }
}
