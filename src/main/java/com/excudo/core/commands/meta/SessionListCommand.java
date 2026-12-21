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

import java.io.File;
import java.util.Map;

/**
 * GoF Command for listing all active sessions.
 *
 * This command contains the actual session listing logic extracted from AbstractConsoleEngine.
 * Provides formatted display of session information without circular dependencies.
 * All external dependencies are provided via interfaces to avoid build order issues.
 *
 * <p>Self-registers via {@link CommandClassRegistry}: canonical name
 * {@code session-list} derives from the class.
 */
public class SessionListCommand extends AbstractCommand {

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("List all active REPL sessions")
        .example("session-list")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(SessionListCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new SessionListCommand(ctx.requireSessionManager(), ctx.requireDisplay());
    }
    
    private final CommandSessionManager sessionManager;
    private final CommandDisplay display;

    /**
     * Create a SessionListCommand.
     * 
     * @param sessionManager the session manager for listing sessions
     * @param display the console display interface
     */
    public SessionListCommand(CommandSessionManager sessionManager, CommandDisplay display) {
        if (sessionManager == null) {
            throw new IllegalArgumentException("CommandSessionManager cannot be null");
        }
        if (display == null) {
            throw new IllegalArgumentException("CommandDisplay cannot be null");
        }
        this.sessionManager = sessionManager;
        this.display = display;
    }
    
    @Override
    protected Undo apply() throws Exception {
        try {
            Map<String, CommandSessionManager.SessionInfo> sessions = sessionManager.getAllSessions();
            
            if (sessions.isEmpty()) {
                display.displayMessage("No active sessions.");
            } else {
                display.displayMessage("Active sessions:");
                for (Map.Entry<String, CommandSessionManager.SessionInfo> entry : sessions.entrySet()) {
                    String sessionId = entry.getKey();
                    CommandSessionManager.SessionInfo info = entry.getValue();
                    
                    String filename = info.getFilename() != null ? info.getFilename() : "<empty>";
                    display.displayMessage("  " + sessionId + " - " + filename);
                }
            }

        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "execute", 
                "Failed to list sessions: " + e.getMessage(), e);
        }
        return null;
    }

    @Override
    public String getDescription() {
        return "List active sessions";
    }
}