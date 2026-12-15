package com.excudo.core.commands;

import com.excudo.core.commands.meta.SaveCommand;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.*;

/**
 * A save that failed (the file open in PowerPoint) was reported as success:
 * SaveCommand only printed the error, and over MCP the print went to the
 * server's stderr while execute_commands said OK. Failures now throw.
 */
public class SaveFailureTest {

    @Test
    public void aSaveThatCannotWriteFails() throws Exception {
        File blocked = Files.createTempDirectory("save").resolve("deck.pptx").toFile();
        assertTrue("a directory where the file should go", blocked.mkdir());
        try {
            command(blocked.getPath()).execute();
            fail("expected the save to fail");
        } catch (CommandExecutionException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("Failed to save to"));
        }
    }

    @Test
    public void aFileThatIsNotPptxIsRefused() throws Exception {
        try {
            command(Files.createTempDirectory("save").resolve("deck.txt").toString()).execute();
            fail("expected a refusal");
        } catch (CommandExecutionException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(".pptx"));
        }
    }

    @Test
    public void aGoodSaveStillSucceeds() throws Exception {
        File out = Files.createTempDirectory("save").resolve("deck.pptx").toFile();
        command(out.getPath()).execute();
        assertTrue(out.length() > 0);
    }

    @Test
    public void aFileSomeoneElseChangedIsNotSavedOver() throws Exception {
        File out = Files.createTempDirectory("save").resolve("deck.pptx").toFile();
        command(out.getPath()).execute();
        command(out.getPath()).execute(); // our own file, unchanged: fine
        assertTrue(out.setLastModified(out.lastModified() + 5000)); // someone else wrote it
        long theirs = out.lastModified();
        try {
            command(out.getPath()).execute();
            fail("expected a refusal");
        } catch (CommandExecutionException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("changed on disk"));
        }
        assertEquals("their file is left alone", theirs, out.lastModified());
        command(out.getPath()).withOverwrite(true).execute();
        command(out.getPath()).execute(); // ours again after the deliberate save
    }

    private static SaveCommand command(String filename) throws Exception {
        PPTXOrchestratorImpl orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        return new SaveCommand(new Session(orchestrator), new CommandDisplay() {
            public void displayMessage(String message) {}
            public void displayError(String message) {}
            public void displaySuccess(String message) {}
        }, filename);
    }

    private static final class Session implements CommandSessionContext {
        private final PPTXOrchestrator orchestrator;
        private File file;

        Session(PPTXOrchestrator orchestrator) { this.orchestrator = orchestrator; }

        public String getCurrentSessionId() { return "test"; }
        public PPTXOrchestrator getCurrentOrchestrator() { return orchestrator; }
        public File getCurrentFile() { return file; }
        public void setCurrentFile(File file) { this.file = file; }
        public void setCurrentSession(String id, PPTXOrchestrator o, Object llm, File f) {}
        public void clearCurrentSession() {}
        public CommandInvoker getCurrentCommandInvoker() { return null; }
    }
}
