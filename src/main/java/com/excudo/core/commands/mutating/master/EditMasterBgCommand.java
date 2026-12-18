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
public class EditMasterBgCommand extends com.excudo.core.commands.StylePartsEditCommand {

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

    public EditMasterBgCommand(int fillIndex, String schemeColor, PPTXOrchestrator orchestrator) {
        super(orchestrator);
        this.fillIndex = fillIndex;
        this.schemeColor = schemeColor != null ? schemeColor : "bg1";
    }

    @Override
    protected void edit() {
        ExecutionResult<Void> result = orchestrator.setMasterBackground(fillIndex, schemeColor);
        if (!result.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "execute", result.getMessage());
        }
    }

    @Override
    public String getDescription() {
        return "Set master background idx=" + fillIndex + " color=" + schemeColor;
    }
}
