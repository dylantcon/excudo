package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.meta.UndoCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.results.ExecutionResult;
import java.util.List;

/**
 * GoF Command for dissolving a p:grpSp group shape back into its constituent children.
 *
 * Undo is implemented by re-grouping the returned child SPIDs. The new group will
 * receive a fresh SPID but is functionally equivalent to the original.
 */
public class UngroupCommand implements Command {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    static final Parameter<Integer> SPID = Parameter.ofInt("spid")
        .spid().description("Group SPID to dissolve").llmName("targetSpid").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Ungroup a previously grouped shape")
        .llmEnabled(true)
        .parameter(SLIDE).parameter(SPID)
        .example("ungroup 1 5")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(UngroupCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new UngroupCommand(p.get(SLIDE), p.get(SPID), ctx.orchestrator());
    }


    private final int slideNumber;
    private final int spid;
    private final PPTXOrchestrator orchestrator;
    private org.w3c.dom.Element groupEl;
    private org.w3c.dom.Node groupParent;
    private org.w3c.dom.Node groupNext;
    private java.util.List<org.w3c.dom.Element> members;
    private boolean executed = false;
    private List<Integer> childSpids = null;

    public UngroupCommand(int slideNumber, int spid, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) {
            throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        }
        if (slideNumber <= 0) {
            throw new IllegalArgumentException("Slide number must be positive");
        }
        if (spid <= 0) {
            throw new IllegalArgumentException("SPID must be positive");
        }
        this.slideNumber = slideNumber;
        this.spid = spid;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) {
            throw new CommandExecutionException(getDescription(), "execute", "Command has already been executed");
        }

        // The group element itself, where it stood, and its members in order: ungrouping
        // only moves them out, so undo can move the same elements back
        groupEl = orchestrator.getShapeRegistry(slideNumber) == null ? null : orchestrator.getShapeRegistry(slideNumber).getData()
            .map(reg -> reg.getShape(spid)).map(com.excudo.core.model.SlideShape::getXmlElement).orElse(null);
        groupParent = groupEl == null ? null : groupEl.getParentNode();
        groupNext = groupEl == null ? null : groupEl.getNextSibling();
        members = new java.util.ArrayList<>();
        if (groupEl != null) {
            for (org.w3c.dom.Node n = groupEl.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof org.w3c.dom.Element e && java.util.Set.of("sp", "pic", "cxnSp", "grpSp", "graphicFrame")
                        .contains(e.getLocalName())) members.add(e);
            }
        }
        ExecutionResult<List<Integer>> result = orchestrator.ungroupShape(slideNumber, spid);
        if (!result.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Failed to ungroup shape: " + result.getMessage());
        }

        childSpids = result.getData().orElse(null);
        executed = true;
    }

    @Override
    public void undo() {
        if (!executed) {
            throw new CommandExecutionException(getDescription(), UndoCommand.NAME, "Command has not been executed");
        }
        if (!canUndo()) {
            throw new CommandExecutionException(getDescription(), UndoCommand.NAME, "No child SPIDs available for undo");
        }

        // The same group back where it stood, with the same members in it: regrouping
        // made a new group with a new id in a new place
        if (groupEl != null && groupParent != null) {
            org.w3c.dom.Node after = groupNext != null && groupNext.getParentNode() == groupParent ? groupNext : null;
            groupParent.insertBefore(groupEl, after);
            for (org.w3c.dom.Element m : members) groupEl.appendChild(m);
            orchestrator.getContext().ifPresent(c -> c.getDocument().markSlideDirty(slideNumber));
        } else {
            ExecutionResult<Integer> result = orchestrator.groupShapes(slideNumber, childSpids);
            if (!result.isSuccess()) {
                throw new CommandExecutionException(getDescription(), UndoCommand.NAME,
                    "Failed to re-group shapes on undo: " + result.getMessage());
            }
        }

        executed = false;
        childSpids = null;
    }

    @Override
    public boolean canUndo() {
        return executed && childSpids != null && childSpids.size() >= 2;
    }

    @Override
    public String getDescription() {
        return "Ungroup shape SPID " + spid + " on slide " + slideNumber;
    }

    @Override
    public boolean isExecuted() {
        return executed;
    }

    public int getSlideNumber() { return slideNumber; }
    public int getSpid() { return spid; }
    public List<Integer> getChildSpids() { return childSpids; }
}
