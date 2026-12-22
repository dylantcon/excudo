package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.google.gson.JsonObject;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/**
 * A batch applies as a whole. It used to run every command it could, so one
 * failure left the slide half-done ("39 OK, 1 failed") with no word on which
 * commands had run.
 */
public class BatchRollbackTest {

    private static final String BAD_FONT = "{\"type\":\"set-font\",\"slideNumber\":1,\"targetSpid\":999,\"size\":20}";

    private PPTXOrchestratorImpl orchestrator;
    private CommandInvoker invoker;
    private ToolDispatcher dispatcher;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "One", "slideLayout7");
        invoker = new com.excudo.test.utils.CheckingInvoker(orchestrator);
        dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), invoker);
    }

    @Test
    public void aFailureUndoesTheCommandsBeforeItAndSkipsTheRest() {
        List<Integer> before = spids();
        String out = run("[" + shape("A") + "," + shape("B") + "," + BAD_FONT + "," + shape("C") + "]");

        assertEquals("slide as before the batch", before, spids());
        assertTrue(out, out.startsWith("FAILED at #3 of 4: set-font"));
        assertTrue(out, out.contains("Nothing was applied: the 2 commands before it were undone and the 1 after it wasn't run."));
        assertFalse("no ids for shapes that are gone: " + out, out.contains("created"));
        assertFalse("rolled-back commands can't be undone again", invoker.canUndo());
    }

    @Test
    public void aValidationFailureAlsoRollsBack() {
        List<Integer> before = spids();
        String out = run("[" + shape("A") + ",{\"type\":\"set-font\",\"slideNumber\":1,\"targetSpd\":3}]");
        assertEquals(before, spids());
        assertTrue(out, out.startsWith("FAILED at #2 of 2: set-font - Unknown parameter"));
        assertTrue(out, out.contains("the 1 command before it was undone."));
    }

    @Test
    public void aFailingFirstCommandRunsNothing() {
        String out = run("[" + BAD_FONT + "," + shape("A") + "," + shape("B") + "]");
        assertTrue(out, out.contains("Nothing was applied; the 2 after it weren't run."));
        assertEquals(1, spids().size()); // the slide's group root only
    }

    @Test
    public void earlierBatchesAreUntouchedAndStillUndoable() {
        assertTrue(run("[" + shape("kept") + "]").startsWith("OK"));
        List<Integer> withKept = spids();
        run("[" + shape("A") + "," + BAD_FONT + "]");
        assertEquals(withKept, spids());
        assertTrue(invoker.canUndo());
        assertTrue(invoker.undo());
        assertEquals(1, spids().size());
    }

    @Test
    public void aBatchWithACommandThatCantBeUndoneIsNotRolledBack() {
        // Only save, new-presentation and load can't be undone among the agent's
        // commands, and they need a REPL session, so this checks the invoker's
        // decision directly: such a batch is kept (and listed), not half-undone
        List<String> log = new ArrayList<>();
        Stub a = new Stub("a", true, log), b = new Stub("b", false, log), c = new Stub("c", true, log);
        CommandInvoker inv = new CommandInvoker();
        inv.executeCommand(a);
        inv.executeCommand(b);
        inv.executeCommand(c);
        assertFalse(inv.canRollBack(List.of(a, b, c)));

        CommandInvoker clean = new CommandInvoker();
        Stub d = new Stub("d", true, log), e = new Stub("e", true, log);
        clean.executeCommand(d);
        clean.executeCommand(e);
        assertTrue(clean.canRollBack(List.of(d, e)));
        clean.rollBack(List.of(d, e));
        assertEquals("newest first", List.of("undo e", "undo d"), log);
        assertFalse(clean.canUndo());
    }

    /** A command that records its undo, and may refuse one. */
    private static final class Stub implements com.excudo.core.commands.Command {
        private final String name;
        private final boolean undoable;
        private final List<String> log;
        private boolean executed;
        Stub(String name, boolean undoable, List<String> log) { this.name = name; this.undoable = undoable; this.log = log; }
        @Override public void execute() { executed = true; }
        @Override public void undo() { log.add("undo " + name); executed = false; }
        @Override public boolean canUndo() { return undoable && executed; }
        @Override public String getDescription() { return name; }
        @Override public boolean isExecuted() { return executed; }
    }

    private static String shape(String text) {
        return "{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"RECTANGLE\",\"text\":\"" + text
            + "\",\"x\":0,\"y\":0,\"width\":900000,\"height\":500000}";
    }

    private String run(String commands) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", commands);
        return dispatcher.dispatch("execute_commands", input.toString());
    }

    private List<Integer> spids() {
        List<Integer> out = new ArrayList<>();
        NodeList ids = orchestrator.getContext().get().getDocument().getSlideDocument(1)
            .getElementsByTagNameNS("*", "cNvPr");
        for (int i = 0; i < ids.getLength(); i++) out.add(Integer.parseInt(((Element) ids.item(i)).getAttribute("id")));
        return out;
    }

    @Test
    public void shapesOfABatchSentAgainGetTheSameIds() {
        String good = "[" + shape("A") + "," + shape("B") + "]";
        run("[" + shape("A") + "," + shape("B") + "," + BAD_FONT + "]");
        List<Integer> before = spids();
        run(good);
        int highest = java.util.Collections.max(before);
        assertTrue(spids().toString(), spids().containsAll(List.of(highest + 1, highest + 2)));
    }

    @Test
    public void aFailedBatchCarriesOnWithTheOneCommandCorrected() {
        run("[" + shape("A") + "," + BAD_FONT + "," + shape("C") + "]");
        String out = resume("[" + shape("B") + "]", null);
        assertTrue(out, out.startsWith("OK: 3 command(s) executed."));
        assertEquals(List.of("A", "B", "C"), texts());
        assertTrue("nothing left to resume", resume("[]", null).contains("no failed batch"));
    }

    @Test
    public void theCorrectionCanBeSeveralCommandsNoneOrAnotherCommandsPlace() {
        String batch = "[" + shape("A") + "," + BAD_FONT + "," + shape("C") + "]";
        run(batch);
        resume("[" + shape("x") + "," + shape("y") + "]", null);
        assertEquals(List.of("A", "x", "y", "C"), texts());

        run(batch);
        resume("[]", null);
        assertEquals(List.of("A", "x", "y", "C", "A", "C"), texts());

        run(batch);
        String out = resume("[" + shape("Z") + "]", 1);
        assertTrue("#2 is still wrong, and the batch is kept with #1 corrected: " + out, out.startsWith("FAILED at #2 of 3"));
        resume("[]", null);
        assertEquals(List.of("A", "x", "y", "C", "A", "C", "Z", "C"), texts());
    }

    @Test
    public void aBatchIsNotResumedOnADeckThatHasChanged() {
        run("[" + shape("A") + "," + BAD_FONT + "]");
        invoker.executeCommand(new com.excudo.core.commands.mutating.slide.AddShapeCommand(1,
            com.excudo.core.model.SlideShape.ShapeType.RECTANGLE,
            new com.excudo.core.model.ShapeGeometry(0, 0, 900000, 500000), "other", "other", orchestrator));
        String out = resume("[]", null);
        assertTrue(out, out.contains("slide 1 has changed since that batch failed"));
        assertEquals(List.of("other"), texts());
    }

    @Test
    public void aCorrectionThatCantBeReadRunsNothingAndKeepsTheBatch() {
        run("[" + shape("A") + "," + BAD_FONT + "]");
        assertTrue(resume("[{\"slideNumber\":1}]", null).startsWith("Error"));
        assertTrue(resume("[{", null).contains("rror"));
        assertTrue(resume("[]", 9).contains("replace must be 1 to 2"));
        assertEquals(List.of(), texts());
        assertTrue(resume("[]", null).startsWith("OK: 1 "));
    }

    private String resume(String commands, Integer replace) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", commands);
        input.addProperty("resume", true);
        if (replace != null) input.addProperty("replace", replace);
        return dispatcher.dispatch("execute_commands", input.toString());
    }

    private List<String> texts() {
        List<String> out = new ArrayList<>();
        NodeList ts = orchestrator.getContext().get().getDocument().getSlideDocument(1).getElementsByTagNameNS("*", "t");
        for (int i = 0; i < ts.getLength(); i++) out.add(ts.item(i).getTextContent());
        return out;
    }

    @Test
    public void aBatchThatChangesNothingLeavesTheFailedOneToResume() {
        run("[" + shape("A") + "," + BAD_FONT + "]");
        com.excudo.core.commands.UtilityCommandFactory.setSlideRenderFunction(
            (doc, slide, out, w, h, theme, map, background, styles, clicks) -> List.of());
        java.io.File png = new java.io.File(System.getProperty("java.io.tmpdir"), "excudo-resume.png");
        png.deleteOnExit();
        String between = run("[{\"type\":\"render-slide\",\"slideNumber\":1,\"output\":\"" + png.getPath().replace('\\', '/') + "\"}]");
        assertTrue(between, between.startsWith("OK"));
        String out = resume("[]", null);
        assertTrue(out, out.startsWith("OK: 1 "));
    }

    /** Batches sent side by side: one that failed was refused because another had since changed other slides. */
    @Test
    public void workOnOtherSlidesDoesntStopABatchBeingResumed() {
        orchestrator.createSlide(2, "Two", "slideLayout7");
        String failed = run("[" + shape("A") + "," + BAD_FONT + "]");
        assertTrue(failed, failed.contains("resume: true, batch: 1 and commands"));
        assertTrue(run("[" + shape("B").replace("\"slideNumber\":1", "\"slideNumber\":2") + "]").startsWith("OK"));
        assertTrue(resume("[]", null).startsWith("OK: 1 "));
        assertEquals(List.of("A"), texts());
    }

    @Test
    public void eachFailedBatchIsResumedByItsNumber() {
        orchestrator.createSlide(2, "Two", "slideLayout7");
        run("[" + shape("A") + "," + BAD_FONT + "]");
        run(("[" + shape("B") + "," + BAD_FONT + "]").replace("\"slideNumber\":1", "\"slideNumber\":2"));
        String which = resume("[]", null);
        assertTrue("a correction must not go into the wrong batch: " + which, which.contains("Say which with batch: 1 (failed at set-font, #2), 2"));
        assertEquals(List.of(), texts());

        assertTrue(resume(1).startsWith("OK: 1 "));
        assertEquals(List.of("A"), texts());
        assertTrue(resume(1), resume(1).contains("no failed batch 1"));
        assertTrue("only one is left, so no number is needed", resume("[]", null).startsWith("OK: 1 "));
    }

    /** The slide with that number is another one now, even if it looks the same. */
    @Test
    public void aBatchIsNotResumedOnASlideThatTookTheNumber() {
        run("[" + shape("A") + "," + BAD_FONT + "]");
        orchestrator.createSlide(1, "One", "slideLayout7");
        assertTrue(resume("[]", null).contains("slide 1 has changed"));
    }

    private String resume(int batch) {
        JsonObject input = new JsonObject();
        input.addProperty("commands", "[]");
        input.addProperty("resume", true);
        input.addProperty("batch", batch);
        return dispatcher.dispatch("execute_commands", input.toString());
    }
}
