package com.excudo.core.commands.mutating.layout;

import com.excudo.core.commands.meta.UndoCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandDisplay;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.results.ExecutionResult;

/**
 * GoF Command for removing a placeholder from a layout by idx.
 */
public class RemovePlaceholderCommand implements Command {

    static final Parameter<String> LAYOUT_ID = Parameter.ofString("layoutId")
        .description("Layout ID containing the placeholder").required().build();
    static final Parameter<Integer> IDX = Parameter.ofInt("idx")
        .description("Placeholder idx to remove").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Remove a placeholder from a slide layout")
        .parameter(LAYOUT_ID).parameter(IDX)
        .example("remove-placeholder slideLayout2 1")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(RemovePlaceholderCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new RemovePlaceholderCommand(p.get(LAYOUT_ID), p.get(IDX), ctx.orchestrator()).withDisplay(ctx.display());
    }


    private final String layoutId;
    private final int idx;
    private final PPTXOrchestrator orchestrator;
    private CommandDisplay display;

    /** Optional sink for the success message (console / GUI). */
    public RemovePlaceholderCommand withDisplay(CommandDisplay display) {
        this.display = display;
        return this;
    }
    private boolean executed = false;
    /** The style parts as they were, for undo. */
    private com.excudo.core.commands.StylePartsUndo undoState;

    public RemovePlaceholderCommand(String layoutId, int idx, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) {
            throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        }
        if (layoutId == null || layoutId.trim().isEmpty()) {
            throw new IllegalArgumentException("Layout ID cannot be null or empty");
        }
        this.layoutId = layoutId;
        this.idx = idx;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) {
            throw new CommandExecutionException(getDescription(), "execute", "Command has already been executed");
        }
        undoState = com.excudo.core.commands.StylePartsUndo.take(orchestrator);

        ExecutionResult<Void> result = orchestrator.removePlaceholder(layoutId, idx);
        if (!result.isSuccess()) {
            if (undoState != null) { undoState.restore(); undoState = null; }
            throw new CommandExecutionException(getDescription(), "execute",
                "Failed to remove placeholder: " + result.getMessage());
        }

        if (display != null) display.displaySuccess("Removed placeholder idx=" + idx + " from " + layoutId);
        executed = true;
    }

    @Override
    public void undo() {
        if (!executed || undoState == null) {
            throw new CommandExecutionException(getDescription(), UndoCommand.NAME, "Nothing to undo");
        }
        undoState.restore();
        undoState = null;
        executed = false;
    }

    @Override
    public boolean canUndo() {
        return executed && undoState != null;
    }

    @Override
    public String getDescription() {
        return "Remove placeholder idx=" + idx + " from " + layoutId;
    }

    @Override
    public boolean isExecuted() {
        return executed;
    }
}
