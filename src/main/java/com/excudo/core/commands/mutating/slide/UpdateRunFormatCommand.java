package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.meta.UndoCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.model.TextRun;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.results.ExecutionResult;

/**
 * Update the formatting of a specific text run inside a shape in
 * place. Scoped by (paragraph index, run index). Synthesizer emits
 * this in place of a full {@code SetTextSpec} when the only difference
 * between two text bodies is per-run formatting -- so the script
 * touches exactly the runs that changed.
 *
 * <p>Snapshot-based undo is intentionally not implemented yet (same
 * rationale as {@link UpdateAnimationTimingCommand}): the synthesizer's
 * rollback path lives at the script-runner level and walks the
 * composite's executed list.
 */
public class UpdateRunFormatCommand implements Command {

    private final int slideNumber;
    private final int spid;
    private final int paragraphIdx;
    private final int runIdx;
    private final TextRun newRun;
    private final PPTXOrchestrator orchestrator;
    /** The shape's text body as it was, for undo. */
    private com.excudo.core.commands.ElementUndo before;
    private boolean executed = false;

    public UpdateRunFormatCommand(int slideNumber, int spid, int paragraphIdx, int runIdx,
                                  TextRun newRun, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) {
            throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        }
        if (slideNumber <= 0) {
            throw new IllegalArgumentException("Slide number must be positive");
        }
        if (spid <= 0) {
            throw new IllegalArgumentException("SPID must be positive");
        }
        if (paragraphIdx < 0 || runIdx < 0) {
            throw new IllegalArgumentException("paragraph + run indices must be non-negative");
        }
        if (newRun == null) {
            throw new IllegalArgumentException("newRun must not be null");
        }
        this.slideNumber = slideNumber;
        this.spid = spid;
        this.paragraphIdx = paragraphIdx;
        this.runIdx = runIdx;
        this.newRun = newRun;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Command has already been executed");
        }
        org.w3c.dom.Element shape = orchestrator.getShapeRegistry(slideNumber).getData()
            .map(reg -> reg.getShape(spid)).map(com.excudo.core.model.SlideShape::getXmlElement).orElse(null);
        org.w3c.dom.NodeList bodies = shape == null ? null : shape.getElementsByTagNameNS("*", "txBody");
        before = com.excudo.core.commands.ElementUndo.of(shape);
        ExecutionResult<Void> r = orchestrator.updateRunFormat(
            slideNumber, spid, paragraphIdx, runIdx, newRun);
        if (!r.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "execute", r.getMessage());
        }
        executed = true;
    }

    @Override public void undo() {
        if (!executed) throw new CommandExecutionException(getDescription(), UndoCommand.NAME, "Nothing to undo");
        if (before != null) {
            before.restore();
            orchestrator.getContext().ifPresent(c -> c.getDocument().markSlideDirty(slideNumber));
        }
        before = null;
        executed = false;
    }

    @Override public boolean canUndo() { return executed; }
    @Override public boolean isExecuted() { return executed; }

    @Override
    public String getDescription() {
        return "UpdateRunFormat(slide=" + slideNumber + ", spid=" + spid
            + ", pIdx=" + paragraphIdx + ", rIdx=" + runIdx + ")";
    }
}
