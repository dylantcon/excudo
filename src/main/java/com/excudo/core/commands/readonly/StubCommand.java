package com.excudo.core.commands.readonly;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandExecutionException;

/**
 * Stub Command for operations that are not yet implemented.
 * 
 * This command provides graceful failure messaging for operations
 * that have been identified but not yet implemented in the system.
 */
public class StubCommand extends AbstractCommand {
    
    private final String actionType;
    private final String description;
    
    /**
     * Create a StubCommand for an unimplemented operation.
     * 
     * @param actionType the type of operation being stubbed
     * @param description human-readable description of the operation
     */
    public StubCommand(String actionType, String description) {
        this.actionType = actionType;
        this.description = description;
    }
    
    /**
     * Execute the stub command (always fails with informative message).
     * 
     * @throws CommandExecutionException always, with informative message
     */
    @Override
    protected Undo apply() throws Exception {
        throw new CommandExecutionException(
            getDescription(),
            "execute",
            String.format("Operation '%s' is not yet implemented. This is a known limitation that will be addressed in future updates.", actionType)
        );
    }

    /**
     * Get the description of this stub command.
     * 
     * @return description of the stubbed operation
     */
    @Override
    public String getDescription() {
        return description;
    }

    /**
     * Get the operation type.
     * 
     * @return the operation type
     */
    public String getActionType() {
        return actionType;
    }
}