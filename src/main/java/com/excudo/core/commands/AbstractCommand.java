package com.excudo.core.commands;

/**
 * A command whose bookkeeping is done for it: it can't run twice without an
 * undo in between, undo only follows a run, and redo is running it again.
 * A subclass makes its change in {@link #apply()} and returns how to take it
 * back, or null when there is nothing to take back (a read-only command).
 */
public abstract class AbstractCommand implements Command {

    /** Takes one run of a command back. */
    @FunctionalInterface
    public interface Undo {
        void run() throws Exception;
    }

    private Undo undo;
    private boolean executed;

    /** Make the change; return how to undo it, or null if it can't be undone. */
    protected abstract Undo apply() throws Exception;

    @Override
    public final void execute() {
        if (executed) {
            throw new CommandExecutionException(getDescription(), "execute", "Command has already been executed");
        }
        undo = call("execute", this::apply);
        executed = true;
    }

    @Override
    public final void undo() {
        if (!executed) throw new CommandExecutionException(getDescription(), "undo", "Command has not been executed");
        if (undo == null) throw new CommandExecutionException(getDescription(), "undo", "This command can't be undone");
        call("undo", () -> { undo.run(); return null; });
        executed = false;
        undo = null;
    }

    @Override
    public final boolean canUndo() {
        return executed && undo != null;
    }

    @Override
    public final boolean isExecuted() {
        return executed;
    }

    private interface Step<T> { T run() throws Exception; }

    /** Runs a step, passing runtime exceptions through and wrapping checked ones. */
    private <T> T call(String operation, Step<T> step) {
        try {
            return step.run();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), operation, e.getMessage(), e);
        }
    }

    /** Throws the failure of an orchestrator call, with what was being done. */
    protected final <T> T check(com.excudo.core.results.ExecutionResult<T> result, String doing) {
        if (result == null || !result.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "execute",
                doing + ": " + (result == null ? "no result" : result.getMessage()));
        }
        return result.getData().orElse(null);
    }
}
