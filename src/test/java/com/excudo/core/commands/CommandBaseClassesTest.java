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

    @Test
    public void slideReportsPrintAndCantBeUndone() {
        java.util.List<String> lines = new java.util.ArrayList<>(), errors = new java.util.ArrayList<>();
        CommandDisplay display = new CommandDisplay() {
            @Override public void displayMessage(String m) { lines.add(m); }
            @Override public void displayError(String m) { errors.add(m); }
            @Override public void displaySuccess(String m) { lines.add(m); }
        };
        var spids = new com.excudo.core.commands.readonly.ListSpidsCommand(orchestrator, display, 1);
        spids.execute();
        assertTrue(lines.toString(), lines.stream().anyMatch(l -> l.contains("SPID " + shape)));
        assertFalse("read-only", spids.canUndo());
        new com.excudo.core.commands.readonly.ShowSlideCommand(orchestrator, display, 1).execute();
        assertTrue(lines.toString(), lines.contains("=== Slide 1 ==="));
        new com.excudo.core.commands.readonly.ListAnimationsCommand(orchestrator, display, 1).execute();
        assertTrue(lines.toString(), lines.stream().anyMatch(l -> l.contains("No animations")));
        assertTrue(errors.toString(), errors.isEmpty());

        new com.excudo.core.commands.readonly.ShowSlideCommand(orchestrator, display, 9).execute();
        assertEquals("Slide 9 does not exist. Presentation has 1 slides.", errors.get(0));
    }

    private String ok(String command) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", "[" + command + "]");
        String out = dispatcher.dispatch("execute_commands", input.toString());
        assertTrue(out, out.startsWith("OK"));
        return out;
    }
}
