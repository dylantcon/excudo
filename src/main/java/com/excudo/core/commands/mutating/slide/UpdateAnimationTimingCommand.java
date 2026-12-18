package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.meta.UndoCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.results.ExecutionResult;

import java.util.HashMap;
import java.util.Map;

/**
 * Update the duration / delay attributes of an existing animation in
 * place, scoped by its {@code cTn} id. Uses
 * {@link PPTXOrchestrator#updateAnimation(int, int, Map)} under the
 * hood; no full remove+add, which would churn the timing tree and
 * renumber unrelated nodes.
 *
 * <p>Snapshot-based undo: the command doesn't currently snapshot the
 * previous duration/delay because the orchestrator's update path
 * doesn't expose a "read current value" primitive at this layer. If
 * round-trip undo becomes a hard requirement we'll add a lightweight
 * read here; the synthesizer itself never needs undo on this command
 * because the whole script rolls back through the runner's executed
 * list rather than per-command.
 */
public class UpdateAnimationTimingCommand extends com.excudo.core.commands.SlideElementEditCommand {

    private final int timingNodeId;
    private final String newDuration;
    private final String newDelay;

    public UpdateAnimationTimingCommand(int slideNumber, int timingNodeId,
                                        String newDuration, String newDelay,
                                        PPTXOrchestrator orchestrator) {
        super(slideNumber, orchestrator);
        if (timingNodeId < 1) throw new IllegalArgumentException("Timing node ID must be positive");
        this.timingNodeId = timingNodeId;
        this.newDuration = newDuration;
        this.newDelay = newDelay;
    }

    @Override
    protected org.w3c.dom.Element target() {
        org.w3c.dom.Document slide = slide();
        org.w3c.dom.NodeList timing = slide == null ? null : slide.getElementsByTagNameNS("*", "timing");
        return timing == null || timing.getLength() == 0 ? null : (org.w3c.dom.Element) timing.item(0);
    }

    @Override
    protected void edit() {
        Map<String, String> props = new HashMap<>();
        if (newDuration != null) props.put("duration", newDuration);
        if (newDelay != null)    props.put("delay", newDelay);
        if (props.isEmpty()) return; // nothing to change
        check(orchestrator.updateAnimation(slideNumber, timingNodeId, props), "Failed to update the animation");
    }

    @Override
    public String getDescription() {
        return "UpdateAnimationTiming(slide=" + slideNumber + ", timingNodeId="
            + timingNodeId + ", duration=" + newDuration + ", delay=" + newDelay + ")";
    }
}
