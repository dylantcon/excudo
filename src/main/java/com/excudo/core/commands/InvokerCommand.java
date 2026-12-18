package com.excudo.core.commands;

/**
 * A command that works on the session's command history (undo, redo,
 * history). It can't itself be undone. It says so, and stops, when there
 * is no session or the session has no invoker.
 */
public abstract class InvokerCommand extends AbstractCommand {

    protected final CommandSessionContext sessionContext;
    protected final CommandDisplay display;

    protected InvokerCommand(CommandSessionContext sessionContext, CommandDisplay display) {
        if (sessionContext == null) throw new IllegalArgumentException("CommandSessionContext cannot be null");
        if (display == null) throw new IllegalArgumentException("CommandDisplay cannot be null");
        this.sessionContext = sessionContext;
        this.display = display;
    }

    protected abstract void run(CommandInvoker invoker);

    @Override
    protected final Undo apply() {
        if (sessionContext.getCurrentSessionId() == null) {
            display.displayError("No active session. Use 'load' or 'session create' first.");
            return null;
        }
        CommandInvoker invoker = sessionContext.getCurrentCommandInvoker();
        if (invoker == null) {
            display.displayError("No command invoker available in current session.");
            return null;
        }
        run(invoker);
        return null;
    }
}
