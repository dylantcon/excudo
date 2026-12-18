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
public class UpdateRunFormatCommand extends com.excudo.core.commands.SlideElementEditCommand {

    private final int spid;
    private final int paragraphIdx;
    private final int runIdx;
    private final TextRun newRun;

    public UpdateRunFormatCommand(int slideNumber, int spid, int paragraphIdx, int runIdx,
                                  TextRun newRun, PPTXOrchestrator orchestrator) {
        super(slideNumber, orchestrator);
        if (spid <= 0) throw new IllegalArgumentException("SPID must be positive");
        if (paragraphIdx < 0 || runIdx < 0) throw new IllegalArgumentException("paragraph + run indices must be non-negative");
        if (newRun == null) throw new IllegalArgumentException("newRun must not be null");
        this.spid = spid;
        this.paragraphIdx = paragraphIdx;
        this.runIdx = runIdx;
        this.newRun = newRun;
    }

    @Override
    protected org.w3c.dom.Element target() {
        return orchestrator.getShapeRegistry(slideNumber).getData()
            .map(reg -> reg.getShape(spid)).map(com.excudo.core.model.SlideShape::getXmlElement).orElse(null);
    }

    @Override
    protected void edit() {
        check(orchestrator.updateRunFormat(slideNumber, spid, paragraphIdx, runIdx, newRun), "Failed to format the run");
    }

    @Override
    public String getDescription() {
        return "UpdateRunFormat(slide=" + slideNumber + ", spid=" + spid
            + ", pIdx=" + paragraphIdx + ", rIdx=" + runIdx + ")";
    }
}
