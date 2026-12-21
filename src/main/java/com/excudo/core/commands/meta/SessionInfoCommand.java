package com.excudo.core.commands.meta;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandDisplay;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.CommandSessionManager;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;

/**
 * GoF Command for displaying detailed session information.
 *
 * This command contains the actual session info logic extracted from AbstractConsoleEngine.
 * Provides comprehensive session details without circular dependencies.
 *
 * <p>Self-registers via {@link CommandClassRegistry}: canonical name
 * {@code session-info} derives from the class.
 */
public class SessionInfoCommand extends AbstractCommand {

    static final Parameter<String> SESSION_ID = Parameter.ofString("sessionId")
        .description("Session ID to inspect").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Display detailed information about a session")
        .parameter(SESSION_ID)
        .example("session-info abc-123")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(SessionInfoCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new SessionInfoCommand(ctx.requireSessionManager(), ctx.requireDisplay(),
            p.get(SESSION_ID));
    }
    
    private final CommandSessionManager sessionManager;
    private final CommandDisplay display;
    private final String sessionId;

    /**
     * Create a SessionInfoCommand.
     * 
     * @param sessionManager the session manager for retrieving session info
     * @param display the console display interface
     * @param sessionId the session ID to display info for
     */
    public SessionInfoCommand(CommandSessionManager sessionManager, CommandDisplay display, String sessionId) {
        if (sessionManager == null) {
            throw new IllegalArgumentException("CommandSessionManager cannot be null");
        }
        if (display == null) {
            throw new IllegalArgumentException("CommandDisplay cannot be null");
        }
        if (sessionId == null || sessionId.trim().isEmpty()) {
            throw new IllegalArgumentException("Session ID cannot be null or empty");
        }
        this.sessionManager = sessionManager;
        this.display = display;
        this.sessionId = sessionId.trim();
    }
    
    @Override
    protected Undo apply() throws Exception {
        try {
            // Get session info and display it
            CommandSessionManager.SessionInfo sessionInfo = sessionManager.getSessionInfo(sessionId);
            if (sessionInfo == null) {
                display.displayError("Session not found: " + sessionId);
            } else {
                display.displayMessage("Session Info: " + sessionId);
                display.displayMessage("  Session ID: " + sessionInfo.getSessionId());
                display.displayMessage("  Filename: " + (sessionInfo.getFilename() != null ? sessionInfo.getFilename() : "<empty>"));
                display.displayMessage("  Active: " + sessionInfo.isActive());
                display.displayMessage("  Slide Count: " + sessionInfo.getSlideCount());
                display.displayMessage("  Title: " + (sessionInfo.getTitle() != null ? sessionInfo.getTitle() : "<none>"));
                display.displayMessage("  Created: " + java.time.Instant.ofEpochMilli(sessionInfo.getCreationTime()));
            }
            
        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "execute", 
                "Failed to get session info: " + e.getMessage(), e);
        }
        return null;
    }

    @Override
    public String getDescription() {
        return "Get session info: " + sessionId;
    }
}