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
public class RenameLayoutCommand extends com.excudo.core.commands.StylePartsEditCommand {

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
    private CommandDisplay display;

    /** Optional sink for the success message (console / GUI). */
    public RenameLayoutCommand withDisplay(CommandDisplay display) {
        this.display = display;
        return this;
    }

    public RenameLayoutCommand(String layoutId, String newName, PPTXOrchestrator orchestrator) {
        super(orchestrator);
        if (layoutId == null || layoutId.trim().isEmpty()) {
            throw new IllegalArgumentException("Layout ID cannot be null or empty");
        }
        if (newName == null || newName.trim().isEmpty()) {
            throw new IllegalArgumentException("New name cannot be null or empty");
        }
        this.layoutId = layoutId;
        this.newName = newName;
    }

    @Override
    protected void edit() {
        ExecutionResult<Void> result = orchestrator.renameLayout(layoutId, newName);
        if (!result.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Failed to rename layout: " + result.getMessage());
        }

        if (display != null) display.displaySuccess("Renamed " + layoutId + " to \"" + newName + "\"");
    }

    @Override
    public String getDescription() {
        return "Rename layout " + layoutId + " to \"" + newName + "\"";
    }
}
