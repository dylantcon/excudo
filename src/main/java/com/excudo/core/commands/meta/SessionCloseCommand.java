package com.excudo.core.commands.meta;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandDisplay;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.CommandSessionContext;
import com.excudo.core.commands.CommandSessionManager;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;

/**
 * GoF Command for closing an active session.
 *
 * This command contains the actual session close logic extracted from AbstractConsoleEngine.
 * Handles session cleanup without circular dependencies.
 * Cannot be undone since it changes system state.
 *
 * <p>Self-registers via {@link CommandClassRegistry}: canonical name
 * {@code session-close} derives from the class.
 */
public class SessionCloseCommand extends AbstractCommand {

    static final Parameter<String> SESSION_ID = Parameter.ofString("sessionId")
        .description("Session ID to close").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Close an active session")
        .parameter(SESSION_ID)
        .example("session-close abc-123")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(SessionCloseCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new SessionCloseCommand(ctx.requireSessionManager(), ctx.requireSession(),
            ctx.requireDisplay(), p.get(SESSION_ID));
    }
    
    private final CommandSessionManager sessionManager;
    private final CommandSessionContext sessionContext;
    private final CommandDisplay display;
    private final String sessionId;

    /**
     * Create a SessionCloseCommand.
     * 
     * @param sessionManager the session manager for closing sessions
     * @param sessionContext the current session context
     * @param display the console display interface
     * @param sessionId the session ID to close
     */
    public SessionCloseCommand(CommandSessionManager sessionManager, CommandSessionContext sessionContext, 
                              CommandDisplay display, String sessionId) {
        if (sessionManager == null) {
            throw new IllegalArgumentException("CommandSessionManager cannot be null");
        }
        if (sessionContext == null) {
            throw new IllegalArgumentException("CommandSessionContext cannot be null");
        }
        if (display == null) {
            throw new IllegalArgumentException("CommandDisplay cannot be null");
        }
        if (sessionId == null || sessionId.trim().isEmpty()) {
            throw new IllegalArgumentException("Session ID cannot be null or empty");
        }
        this.sessionManager = sessionManager;
        this.sessionContext = sessionContext;
        this.display = display;
        this.sessionId = sessionId.trim();
    }
    
    @Override
    protected Undo apply() throws Exception {
        try {
            // Close the session 
            boolean success = sessionManager.closeSession(sessionId);
            
            if (success) {
                display.displaySuccess("Session closed: " + sessionId);
                
                // Clear current session if this was the current one
                if (sessionId.equals(sessionContext.getCurrentSessionId())) {
                    sessionContext.clearCurrentSession();
                    display.displayMessage("No active session. Use 'load' or 'session create' to begin.");
                }
            } else {
                display.displayError("Failed to close session: " + sessionId);
            }

        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "execute", 
                "Failed to close session: " + e.getMessage(), e);
        }
        return null;
    }

    @Override
    public String getDescription() {
        return "Close session: " + sessionId;
    }
}