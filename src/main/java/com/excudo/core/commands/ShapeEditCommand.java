package com.excudo.core.commands;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.results.ExecutionResult;
import org.w3c.dom.Element;

/**
 * A command that edits one shape: the shape is copied before the edit, and
 * undo puts the copy back.
 */
public abstract class ShapeEditCommand extends AbstractCommand {

    protected final PPTXOrchestrator orchestrator;
    protected final int slideNumber;
    protected final int spid;

    protected ShapeEditCommand(int slideNumber, int spid, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        if (spid <= 0) throw new IllegalArgumentException("SPID must be positive");
        this.slideNumber = slideNumber;
        this.spid = spid;
        this.orchestrator = orchestrator;
    }

    /** Make the edit; a failed result fails the command. */
    protected abstract ExecutionResult<?> edit() throws Exception;

    @Override
    protected final Undo apply() throws Exception {
        Element original = check(orchestrator.captureShapeElement(slideNumber, spid), "Failed to copy the shape for undo");
        check(edit(), "Failed");
        return () -> check(orchestrator.restoreShape(slideNumber, original), "Failed to put the shape back");
    }

    public int getSlideNumber() { return slideNumber; }
    public int getSpid() { return spid; }
}
