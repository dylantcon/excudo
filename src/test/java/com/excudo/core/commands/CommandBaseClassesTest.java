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
    public void everyCommandKeepsItsStateInTheBaseClass() {
        java.util.Set<String> names = CommandClassRegistry.getRegisteredCommandNames();
        assertTrue("the commands are registered: " + names.size(), names.size() > 80);
        for (String name : names) {
            assertTrue(name, AbstractCommand.class.isAssignableFrom(CommandClassRegistry.getCommandClass(name)));
        }
    }

    /** A command with a schema and a factory, but its own run/undo bookkeeping. */
    public static class LooseCommand implements Command {
        public static final com.excudo.core.parsing.CommandSchema SCHEMA =
            com.excudo.core.parsing.CommandSchema.builder().description("loose").build();
        public static Command fromParameters(com.excudo.core.parsing.CommandParameters p, CommandContext ctx) {
            return new LooseCommand();
        }
        public void execute() {}
        public void undo() {}
        public boolean canUndo() { return false; }
        public boolean isExecuted() { return false; }
        public String getDescription() { return "loose"; }
    }

    @Test
    public void aCommandOutsideTheBaseClassIsRefused() {
        IllegalStateException e = assertThrows(IllegalStateException.class,
            () -> CommandClassRegistry.registerCommandClass(LooseCommand.class));
        assertTrue(e.getMessage(), e.getMessage().contains("must extend AbstractCommand"));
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
        new CheckingInvoker(orchestrator).executeCommand(
            new com.excudo.core.commands.mutating.slide.RenameShapeCommand(1, shape, "Tile", orchestrator));
        new CheckingInvoker(orchestrator).executeCommand(
            new com.excudo.core.commands.mutating.slide.SetTextBoxFlagCommand(1, shape, true, orchestrator));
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
    public void elementEditsUndoAndRedo() {
        ok("{\"type\":\"add-animation\",\"slideNumber\":1,\"targetSpid\":" + shape + ",\"animationType\":\"fade\"}");
        org.w3c.dom.NodeList cTns = orchestrator.getContext().get().getDocument().getSlideDocument(1)
            .getElementsByTagNameNS("*", "cTn");
        int effect = 0;
        for (int i = 0; i < cTns.getLength() && effect == 0; i++) {
            org.w3c.dom.Element c = (org.w3c.dom.Element) cTns.item(i);
            if (c.hasAttribute("presetClass")) effect = Integer.parseInt(c.getAttribute("id"));
        }
        assertTrue(effect > 0);
        CheckingInvoker harness = new CheckingInvoker(orchestrator);
        harness.executeCommand(new com.excudo.core.commands.mutating.slide.UpdateAnimationTimingCommand(
            1, effect, "900", "250", orchestrator));
        harness.executeCommand(new com.excudo.core.commands.mutating.slide.UpdateRunFormatCommand(
            1, shape, 0, 0, com.excudo.core.model.TextRun.builder("tile").bold(true).build(), orchestrator));
        org.w3c.dom.Element rPr = (org.w3c.dom.Element) orchestrator.getContext().get().getDocument()
            .getSlideDocument(1).getElementsByTagNameNS("*", "rPr").item(0);
        assertEquals("1", rPr.getAttribute("b"));
    }

    @Test
    public void masterLayoutAndThemeEditsUndoAndRedo() {
        CheckingInvoker harness = new CheckingInvoker(orchestrator);
        harness.executeCommand(new com.excudo.core.commands.mutating.master.EditMasterBgCommand(1001, "accent1", orchestrator));
        harness.executeCommand(new com.excudo.core.commands.mutating.master.EditMasterStyleCommand(
            "title", 1, java.util.Map.of("fontSize", 36, "bold", true), orchestrator));
        harness.executeCommand(new com.excudo.core.commands.mutating.master.EditMasterClrMapCommand(
            java.util.Map.of("bg1", "dk1", "tx1", "lt1"), orchestrator));
        harness.executeCommand(new com.excudo.core.commands.mutating.theme.SetObjectDefaultsCommand(
            "tx1", 25400, null, orchestrator));
        harness.executeCommand(new com.excudo.core.commands.mutating.layout.RenameLayoutCommand(
            "slideLayout2", "Renamed", orchestrator));
        harness.executeCommand(new com.excudo.core.commands.mutating.layout.RemovePlaceholderCommand(
            "slideLayout2", 1, orchestrator));
        harness.executeCommand(new com.excudo.core.commands.mutating.layout.DeleteLayoutCommand("slideLayout10", orchestrator));
    }

    @Test
    public void aFailedStyleEditLeavesTheDeckAsItWas() {
        var rename = new com.excudo.core.commands.mutating.layout.RenameLayoutCommand("slideLayout99", "Nope", orchestrator);
        assertThrows(RuntimeException.class, rename::execute);
        assertFalse(rename.isExecuted());
    }

    @Test
    public void undoRedoAndHistoryWorkOnTheSessionsInvoker() {
        CommandInvoker invoker = new CommandInvoker();
        java.util.List<String> lines = new java.util.ArrayList<>(), errors = new java.util.ArrayList<>();
        CommandDisplay display = new CommandDisplay() {
            @Override public void displayMessage(String m) { lines.add(m); }
            @Override public void displayError(String m) { errors.add(m); }
            @Override public void displaySuccess(String m) { lines.add(m); }
        };
        String[] session = {"s1"};
        CommandSessionContext context = new CommandSessionContext() {
            @Override public String getCurrentSessionId() { return session[0]; }
            @Override public com.excudo.core.orchestration.PPTXOrchestrator getCurrentOrchestrator() { return orchestrator; }
            @Override public java.io.File getCurrentFile() { return null; }
            @Override public void setCurrentFile(java.io.File file) {}
            @Override public void setCurrentSession(String id, com.excudo.core.orchestration.PPTXOrchestrator o, Object llm, java.io.File f) {}
            @Override public void clearCurrentSession() {}
            @Override public CommandInvoker getCurrentCommandInvoker() { return invoker; }
        };
        invoker.executeCommand(new RotateShapeCommand(1, shape, 30, orchestrator));

        new com.excudo.core.commands.readonly.HistoryCommand(context, display).execute();
        assertTrue(lines.toString(), lines.stream().anyMatch(l -> l.startsWith("  1. Rotate shape")));
        var undo = new com.excudo.core.commands.meta.UndoCommand(context, display);
        undo.execute();
        assertFalse("undo itself can't be undone", undo.canUndo());
        new com.excudo.core.commands.meta.RedoCommand(context, display).execute();
        new com.excudo.core.commands.meta.RedoCommand(context, display).execute();
        assertEquals(java.util.List.of("Undo successful", "Redo successful", "Nothing to redo"),
            lines.subList(lines.size() - 3, lines.size()));

        session[0] = null;
        new com.excudo.core.commands.meta.UndoCommand(context, display).execute();
        assertEquals("No active session. Use 'load' or 'session create' first.", errors.get(0));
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
