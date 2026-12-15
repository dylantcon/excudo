package com.excudo.core.commands.meta;

import com.excudo.core.commands.meta.UndoCommand;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandDisplay;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.CommandSessionContext;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.results.ExecutionResult;
import java.io.File;

/**
 * GoF Command for saving a PowerPoint presentation file.
 *
 * This command contains the actual save logic extracted from AbstractConsoleEngine.
 * Handles file validation and saving without circular dependencies.
 * Does not support undo since it changes filesystem state.
 *
 * <p>Self-registers via {@link CommandClassRegistry}: canonical name
 * {@code save} derives from the class.
 */
public class SaveCommand implements Command {

    static final Parameter<String> FILENAME = Parameter.ofString("filename")
        .description("Output PPTX path. Always pass this explicitly.")
        .required(false).build();

    static final Parameter<Boolean> OVERWRITE = Parameter.ofBool("overwrite")
        .description("Save even though the file changed on disk since this session opened or "
            + "saved it, replacing those changes")
        .required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Save the current presentation to a PPTX file")
        .llmEnabled(true)
        .llmDescription("OVERWRITES: writes the current presentation to the given path, "
            + "replacing any existing file. Always pass an explicit filename -- the "
            + "console's Ctrl+S-style save-to-last-path convenience is not reliable "
            + "in an agent context. Refuses if the file changed on disk since this session "
            + "opened or saved it (someone else edited it), unless overwrite is true.")
        .parameter(FILENAME)
        .parameter(OVERWRITE)
        .example("save")
        .example("save output.pptx")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(SaveCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new SaveCommand(ctx.requireSession(), ctx.requireDisplay(),
            p.opt(FILENAME).orElse(null)).withOverwrite(p.opt(OVERWRITE).orElse(false));
    }
    
    private final CommandSessionContext sessionContext;
    private final CommandDisplay display;
    private final String filename; // null to use current filename
    private boolean executed = false;
    private boolean overwrite = false;

    /** Replace the file even if someone else changed it since we read or wrote it. */
    public SaveCommand withOverwrite(boolean overwrite) {
        this.overwrite = overwrite;
        return this;
    }
    
    /**
     * Create a SaveCommand.
     * 
     * @param sessionContext the current session context
     * @param display the console display interface
     * @param filename the file to save to (null to use current filename)
     */
    public SaveCommand(CommandSessionContext sessionContext, CommandDisplay display, String filename) {
        if (sessionContext == null) {
            throw new IllegalArgumentException("CommandSessionContext cannot be null");
        }
        if (display == null) {
            throw new IllegalArgumentException("CommandDisplay cannot be null");
        }
        this.sessionContext = sessionContext;
        this.display = display;
        this.filename = filename != null ? filename.trim() : null;
    }
    
    @Override
    public void execute() {
        if (executed) {
            throw new CommandExecutionException(getDescription(), "execute", "Command has already been executed");
        }
        
        try {
            PPTXOrchestrator orchestrator = sessionContext.getCurrentOrchestrator();
            if (orchestrator == null) {
                throw new CommandExecutionException(getDescription(), "execute",
                    "No presentation open. Create one ('new') or load one first.");
            }
            
            // Determine target file
            File targetFile;
            if (filename != null && !filename.isEmpty()) {
                targetFile = new File(filename);
                if (!filename.toLowerCase().endsWith(".pptx")) {
                    throw new CommandExecutionException(getDescription(), "execute",
                        "The file must be a PowerPoint file (.pptx): " + filename);
                }
            } else {
                targetFile = sessionContext.getCurrentFile();
                if (targetFile == null) {
                    throw new CommandExecutionException(getDescription(), "execute",
                        "No filename given and the presentation has no file yet. Pass a filename.");
                }
            }
            
            if (!overwrite && com.excudo.core.utils.FileStamps.changedSince(targetFile)) {
                throw new CommandExecutionException(getDescription(), "execute",
                    targetFile.getAbsolutePath() + " changed on disk since this session opened or saved "
                    + "it: someone else (PowerPoint, another agent) has written to it. Saving would "
                    + "replace their changes. Save under another name, or pass overwrite: true to replace them.");
            }
            ExecutionResult<File> result = orchestrator.savePresentation(targetFile);

            if (result.isSuccess()) {
                // Agents driving us over MCP are stateless w.r.t. the server's
                // filesystem and need three things to verify the write landed:
                // where the file is, how big it is, and whether the path they
                // passed matches where it actually resolved. Echo all three.
                long bytes = targetFile.length();
                String abs = targetFile.getAbsolutePath();
                String msg;
                if (filename != null && !filename.isEmpty() && !filename.equals(abs)) {
                    msg = "Saved to " + filename
                        + " (" + bytes + " bytes, resolved to " + abs + ")";
                } else {
                    msg = "Saved to " + abs + " (" + bytes + " bytes)";
                }
                display.displaySuccess(msg);
                com.excudo.core.utils.FileStamps.remember(targetFile);
                sessionContext.setCurrentFile(targetFile);
                CommandInvoker invoker = sessionContext.getCurrentCommandInvoker();
                if (invoker != null) {
                    invoker.markSavePoint();
                }
            } else {
                // Thrown, not just displayed: over MCP the display is the
                // server's stderr, so a failed save (a file open in
                // PowerPoint, say) came back to the agent as success
                throw new CommandExecutionException(getDescription(), "execute",
                    "Failed to save to " + targetFile.getAbsolutePath() + ": " + result.getMessage());
            }
            
            executed = true;
            
        } catch (CommandExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "execute", 
                "Failed to save presentation: " + e.getMessage(), e);
        }
    }
    
    @Override
    public void undo() {
        throw new CommandExecutionException(getDescription(), UndoCommand.NAME, 
            "SaveCommand cannot be undone - it changes filesystem state");
    }
    
    @Override
    public boolean canUndo() {
        return false; // Filesystem operation - cannot be undone
    }
    
    @Override
    public boolean isExecuted() {
        return executed;
    }
    
    @Override
    public String getDescription() {
        return filename != null ? "Save presentation to: " + filename : "Save presentation";
    }
}