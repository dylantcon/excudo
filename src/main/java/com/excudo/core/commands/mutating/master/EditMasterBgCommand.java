package com.excudo.core.commands.mutating.master;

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

/**
 * GoF Command for editing the slide master background.
 * Updates p:bg/p:bgRef in slideMaster1.xml.
 */
public class EditMasterBgCommand implements Command {

    static final Parameter<Integer> FILL_IDX = Parameter.ofInt("fill-idx")
        .description("Background fill index (default 1001)").defaultValue("1001").build();
    static final Parameter<String> COLOR = Parameter.ofString("color")
        .description("Scheme color name (e.g. bg1, accent1) or hex").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Edit the master-slide background fill")
        .llmEnabled(true)
        .llmDescription("Set the background of every slide that uses the master: a theme colour name "
            + "(bg1, bg2, dk1, accent1...) or six hex digits.")
        // The colour first: it's what every call gives, and the example is just "edit-master-bg accent1"
        .parameter(COLOR).parameter(FILL_IDX)
        .example("edit-master-bg accent1")
        .example("edit-master-bg 0D1117")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(EditMasterBgCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        // Hex or a theme colour, in the spelling the writer needs; anything else is refused here
        return new EditMasterBgCommand(p.get(FILL_IDX),
            com.excudo.core.commands.ShapeCommandFactory.normalizeColor(p.get(COLOR)), ctx.orchestrator());
    }


    private final int fillIndex;
    private final String schemeColor;
    private final PPTXOrchestrator orchestrator;
    private boolean executed = false;
    /** The style parts as they were, for undo. */
    private com.excudo.core.commands.StylePartsUndo undoState;

    public EditMasterBgCommand(int fillIndex, String schemeColor, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) {
            throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        }
        this.fillIndex = fillIndex;
        this.schemeColor = schemeColor != null ? schemeColor : "bg1";
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) {
            throw new CommandExecutionException(getDescription(), "execute", "Command has already been executed");
        }
        undoState = com.excudo.core.commands.StylePartsUndo.take(orchestrator);

        ExecutionResult<Void> result = orchestrator.setMasterBackground(fillIndex, schemeColor);
        if (!result.isSuccess()) {
            if (undoState != null) { undoState.restore(); undoState = null; }
            throw new CommandExecutionException(getDescription(), "execute", result.getMessage());
        }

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
    public boolean isExecuted() {
        return executed;
    }

    @Override
    public String getDescription() {
        return "Set master background idx=" + fillIndex + " color=" + schemeColor;
    }
}
