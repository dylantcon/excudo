package com.excudo.core.model;

import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.*;

/** Excudo leaves no owner file (~$deck.pptx) beside a deck, and leaves PowerPoint's alone. */
public class OwnerFileTest {

    @Test
    public void openingAndSavingADeckLeavesNoOwnerFile() throws Exception {
        File dir = Files.createTempDirectory("owner").toFile();
        File a = deck(dir, "a.pptx"), b = deck(dir, "b.pptx");
        PPTXOrchestratorImpl orchestrator = new PPTXOrchestratorImpl();
        assertTrue(orchestrator.loadPresentation(a).isSuccess());
        orchestrator.getContext().get().getDocument().save(a);
        assertTrue(orchestrator.loadPresentation(b).isSuccess());
        assertEquals("nothing beside the decks", 2, dir.listFiles().length);
        orchestrator.close();
    }

    @Test
    public void powerPointsOwnerFileIsLeftAlone() throws Exception {
        File dir = Files.createTempDirectory("owner").toFile();
        File a = deck(dir, "a.pptx");
        File owner = new File(dir, "~$a.pptx");
        byte[] theirs = {15, 'C', 'o', 'n', 'n', 'o', 'l', 'l', 'y', ',', ' ', 'D', 'y', 'l', 'a', 'n'};
        Files.write(owner.toPath(), theirs);
        PPTXOrchestratorImpl orchestrator = new PPTXOrchestratorImpl();
        assertTrue(orchestrator.loadPresentation(a).isSuccess());
        orchestrator.close();
        assertArrayEquals(theirs, Files.readAllBytes(owner.toPath()));
    }

    private static File deck(File dir, String name) throws Exception {
        File f = new File(dir, name);
        PresentationScaffolder.scaffoldDocument("excudo").save(f);
        return f;
    }
}
