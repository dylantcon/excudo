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
 * GoF Command for renaming a slide layout's display name.
 */
public class RenameLayoutCommand implements Command {

    static final Parameter<String> LAYOUT_ID = Parameter.ofString("layoutId")
        .description("Layout ID to rename").required().build();
    static final Parameter<String> NEW_NAME = Parameter.ofString("name")
        .description("New display name").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Rename a slide layout")
        .parameter(LAYOUT_ID).parameter(NEW_NAME)
        .example("rename-layout slideLayout2 \"My Layout\"")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(RenameLayoutCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new RenameLayoutCommand(p.get(LAYOUT_ID), p.get(NEW_NAME), ctx.orchestrator()).withDisplay(ctx.display());
    }


    private final String layoutId;
    private final String newName;
    private final PPTXOrchestrator orchestrator;
    private CommandDisplay display;

    /** Optional sink for the success message (console / GUI). */
    public RenameLayoutCommand withDisplay(CommandDisplay display) {
        this.display = display;
        return this;
    }
    private boolean executed = false;
    /** The style parts as they were, for undo. */
    private com.excudo.core.commands.StylePartsUndo undoState;

    public RenameLayoutCommand(String layoutId, String newName, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) {
            throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        }
        if (layoutId == null || layoutId.trim().isEmpty()) {
            throw new IllegalArgumentException("Layout ID cannot be null or empty");
        }
        if (newName == null || newName.trim().isEmpty()) {
            throw new IllegalArgumentException("New name cannot be null or empty");
        }
        this.layoutId = layoutId;
        this.newName = newName;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) {
            throw new CommandExecutionException(getDescription(), "execute", "Command has already been executed");
        }
        undoState = com.excudo.core.commands.StylePartsUndo.take(orchestrator);

        ExecutionResult<Void> result = orchestrator.renameLayout(layoutId, newName);
        if (!result.isSuccess()) {
            if (undoState != null) { undoState.restore(); undoState = null; }
            throw new CommandExecutionException(getDescription(), "execute",
                "Failed to rename layout: " + result.getMessage());
        }

        if (display != null) display.displaySuccess("Renamed " + layoutId + " to \"" + newName + "\"");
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
        return "Rename layout " + layoutId + " to \"" + newName + "\"";
    }

    @Override
    public boolean isExecuted() {
        return executed;
    }
}
