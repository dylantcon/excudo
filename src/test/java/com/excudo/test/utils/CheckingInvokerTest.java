package com.excudo.test.utils;

import com.excudo.core.commands.Command;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import org.junit.Before;
import org.junit.Test;
import org.w3c.dom.Element;

import static org.junit.Assert.*;

/** The checks every test's commands go through catch what they're meant to. */
public class CheckingInvokerTest {

    private PPTXOrchestratorImpl orchestrator;

    @Before
    public void setUp() throws Exception {
        orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "One", "slideLayout7");
    }

    @Test
    public void aCommandThatBreaksTheSchemaFails() {
        Command bad = edit(sld -> sld.appendChild(sld.getOwnerDocument()
            .createElementNS("http://schemas.openxmlformats.org/presentationml/2006/main", "p:bogus")), true);
        try {
            new CheckingInvoker(orchestrator).executeCommand(bad);
            fail("expected the schema check to fail");
        } catch (AssertionError e) {
            assertTrue(e.getMessage(), e.getMessage().contains("left ppt/slides/slide1.xml invalid"));
        }
    }

    @Test
    public void anUndoThatDoesntRestoreFails() {
        Command sloppy = edit(sld -> sld.setAttribute("show", "0"), false);
        try {
            new CheckingInvoker(orchestrator).executeCommand(sloppy);
            fail("expected the undo check to fail");
        } catch (AssertionError e) {
            assertTrue(e.getMessage(), e.getMessage().contains("undo of"));
        }
    }

    /** A command that edits the slide root; its undo restores it only if {@code undoes}. */
    private Command edit(java.util.function.Consumer<Element> change, boolean undoes) {
        org.w3c.dom.Document slide = orchestrator.getContext().get().getDocument().getSlideDocument(1);
        return new Command() {
            org.w3c.dom.Node saved;
            boolean done;
            public void execute() {
                saved = slide.getDocumentElement().cloneNode(true);
                change.accept(slide.getDocumentElement());
                done = true;
            }
            public void undo() {
                if (undoes) slide.replaceChild(saved, slide.getDocumentElement());
                done = false;
            }
            public boolean canUndo() { return done; }
            public boolean isExecuted() { return done; }
            public String getDescription() { return "test edit"; }
        };
    }
}
