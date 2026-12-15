package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.results.ExecutionResult;
import java.util.List;

/**
 * GoF Command for grouping multiple shapes into a single p:grpSp element.
 *
 * On execute, calls orchestrator.groupShapes and stores the returned group SPID
 * so that undo can dissolve the group by calling orchestrator.ungroupShape.
 *
 * <p>Self-registers via {@link com.excudo.core.commands.CommandClassRegistry}:
 * the canonical name {@code group-shapes} derives from the class name.
 */
public class GroupShapesCommand implements Command, com.excudo.core.commands.CreatesShapes {

    @Override
    public java.util.List<Integer> getCreatedSpids() {
        return groupSpid == null ? java.util.List.of() : java.util.List.of(groupSpid);
    }

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    static final Parameter<List<Integer>> SPIDS = Parameter.ofSpidList("spids")
        .description("Comma-separated list of SPIDs to group (minimum 2)").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Group multiple shapes into a single group shape. Returns group SPID.")
        .llmEnabled(true)
        .parameter(SLIDE)
        .parameter(SPIDS)
        .example("group-shapes 1 --spids 2,3,4")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(GroupShapesCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        List<Integer> spids = p.get(SPIDS);
        if (spids.isEmpty()) {
            throw new IllegalArgumentException(
                "group-shapes requires a non-empty 'spids' list (comma-separated SPIDs)");
        }
        return new GroupShapesCommand(p.get(SLIDE), spids, ctx.orchestrator());
    }

    private final int slideNumber;
    private final List<Integer> spids;
    private final PPTXOrchestrator orchestrator;
    private boolean executed = false;
    private Integer groupSpid = null;
    private String name;

    /** Name the group once it's made, as a cloned group had it. */
    public GroupShapesCommand withName(String name) {
        this.name = name;
        return this;
    }

    public GroupShapesCommand(int slideNumber, List<Integer> spids, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) {
            throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        }
        if (slideNumber <= 0) {
            throw new IllegalArgumentException("Slide number must be positive");
        }
        if (spids == null || spids.size() < 2) {
            throw new IllegalArgumentException("At least two SPIDs must be provided to group");
        }
        this.slideNumber = slideNumber;
        this.spids = spids;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) {
            throw new CommandExecutionException(getDescription(), "execute", "Command has already been executed");
        }

        // Where each shape sat, so undo can put them back in the stack, not on top
        originalIndex = new java.util.TreeMap<>();
        for (int spid : spids) originalIndex.put(StackPosition.indexOf(orchestrator, slideNumber, spid), spid);
        ExecutionResult<Integer> result = orchestrator.groupShapes(slideNumber, spids);
        if (!result.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Failed to group shapes: " + result.getMessage());
        }

        groupSpid = result.getData().orElse(null);
        if (groupSpid != null && name != null) {
            orchestrator.updateShapeName(slideNumber, groupSpid, name);
        }
        if (groupSpid == null) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Group operation succeeded but no group SPID was returned");
        }

        executed = true;
    }

    @Override
    public void undo() {
        if (!executed) {
            throw new CommandExecutionException(getDescription(), "undo", "Command has not been executed");
        }
        if (!canUndo()) {
            throw new CommandExecutionException(getDescription(), "undo", "No group SPID available for undo");
        }

        ExecutionResult<List<Integer>> result = orchestrator.ungroupShape(slideNumber, groupSpid);
        if (!result.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "undo",
                "Failed to ungroup shapes: " + result.getMessage());
        }
        // Lowest first, so putting one back doesn't move those already placed
        if (originalIndex != null && !originalIndex.containsKey(-1)) {
            for (var e : originalIndex.entrySet()) {
                ExecutionResult<Void> moved = StackPosition.moveTo(orchestrator, slideNumber, e.getValue(), e.getKey());
                if (!moved.isSuccess()) {
                    throw new CommandExecutionException(getDescription(), "undo",
                        "Ungrouped, but couldn't restore the stacking order: " + moved.getMessage());
                }
            }
        }

        executed = false;
        groupSpid = null;
    }

    /** Stack index before grouping, to SPID. */
    private java.util.TreeMap<Integer, Integer> originalIndex;

    @Override
    public boolean canUndo() {
        return executed && groupSpid != null;
    }

    @Override
    public String getDescription() {
        return "Group shapes " + spids + " on slide " + slideNumber;
    }

    @Override
    public boolean isExecuted() {
        return executed;
    }

    public int getSlideNumber() { return slideNumber; }
    public List<Integer> getSpids() { return spids; }
    public Integer getGroupSpid() { return groupSpid; }
}
