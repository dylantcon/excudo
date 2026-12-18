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
 * GoF Command for deleting a slide layout.
 * Deletion fails if any slides reference the layout.
 */
public class DeleteLayoutCommand extends com.excudo.core.commands.StylePartsEditCommand {

    static final Parameter<String> LAYOUT_ID = Parameter.ofString("layoutId")
        .description("Layout ID to delete (e.g. slideLayout2)").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Delete a slide layout")
        .parameter(LAYOUT_ID)
        .example("delete-layout slideLayout2")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(DeleteLayoutCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new DeleteLayoutCommand(p.get(LAYOUT_ID), ctx.orchestrator()).withDisplay(ctx.display());
    }

    private final String layoutId;
    private CommandDisplay display;

    /** Optional sink for the success message (console / GUI). */
    public DeleteLayoutCommand withDisplay(CommandDisplay display) {
        this.display = display;
        return this;
    }

    public DeleteLayoutCommand(String layoutId, PPTXOrchestrator orchestrator) {
        super(orchestrator);
        if (layoutId == null || layoutId.trim().isEmpty()) {
            throw new IllegalArgumentException("Layout ID cannot be null or empty");
        }
        this.layoutId = layoutId;
    }

    @Override
    protected void edit() {
        ExecutionResult<Void> result = orchestrator.deleteLayout(layoutId);
        if (!result.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "execute",
                result.getMessage());
        }

        if (display != null) display.displaySuccess("Deleted " + layoutId + " (later layouts renumbered)");
    }

    @Override
    public String getDescription() {
        return "Delete layout " + layoutId;
    }
}
