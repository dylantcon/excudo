package com.excudo.core.commands.readonly;

import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.InvokerCommand;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandDisplay;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.CommandSessionContext;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;

/**
 * GoF Command for displaying command history.
 *
 * This command shows the command execution history from the CommandInvoker,
 * providing visibility into undo/redo operations and executed commands.
 *
 * <p>Self-registers via {@link CommandClassRegistry}: canonical name
 * {@code history} derives from the class.
 */
public class HistoryCommand extends InvokerCommand {

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Show command history")
        .example("history")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(HistoryCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new HistoryCommand(ctx.requireSession(), ctx.requireDisplay());
    }
    
    public HistoryCommand(CommandSessionContext sessionContext, CommandDisplay display) {
        super(sessionContext, display);
    }

    @Override
    protected void run(CommandInvoker invoker) {
        java.util.List<String> undoHistory = invoker.getUndoHistory();
        if (undoHistory.isEmpty()) {
            display.displayMessage("Command History: (empty)");
        } else {
            display.displayMessage("Command History (most recent first):");
            for (int i = 0; i < undoHistory.size(); i++) display.displayMessage("  " + (i + 1) + ". " + undoHistory.get(i));
        }
        java.util.List<String> redoHistory = invoker.getRedoHistory();
        display.displayMessage("");
        if (redoHistory.isEmpty()) {
            display.displayMessage("Redo Stack: (empty)");
        } else {
            display.displayMessage("Redo Stack:");
            for (int i = 0; i < redoHistory.size(); i++) display.displayMessage("  " + (i + 1) + ". " + redoHistory.get(i));
        }
    }

    @Override
    public String getDescription() {
        return "Show command history";
    }
}
