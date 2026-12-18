package com.excudo.core.commands.meta;

import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.InvokerCommand;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandDisplay;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.CommandSessionContext;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.CommandParameters;

/**
 * GoF Command for undoing the last executed command.
 *
 * This is a system operation that delegates to CommandInvoker.undo().
 * Since undo is the negation of execute, it cannot itself be undone
 * (use RedoCommand instead). This prevents philosophical paradoxes
 * and infinite recursion.
 *
 * <p>Self-registers via {@link com.excudo.core.commands.CommandClassRegistry}:
 * the canonical name {@code undo} derives from the class name. Needs a REPL
 * session context + display, pulled from {@link CommandContext}.
 */
public class UndoCommand extends InvokerCommand {

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Undo the last command")
        .example("undo")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(UndoCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new UndoCommand(ctx.requireSession(), ctx.requireDisplay());
    }

    public UndoCommand(CommandSessionContext sessionContext, CommandDisplay display) {
        super(sessionContext, display);
    }

    @Override
    protected void run(CommandInvoker invoker) {
        try {
            display.displayMessage(invoker.undo() ? "Undo successful" : "Nothing to undo");
        } catch (CommandExecutionException e) {
            display.displayError("Undo failed: " + e.getMessage());
            throw e;
        }
    }

    @Override
    public String getDescription() {
        return "Undo last command";
    }
}
