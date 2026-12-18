package com.excudo.core.commands.readonly;

import com.excudo.core.commands.meta.UndoCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandDisplay;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.orchestration.SlideMetadata;
import com.excudo.core.model.SlideShape;
import com.excudo.core.inspection.SlideInspector;
import java.util.List;
import java.util.Optional;

/**
 * GoF Command for listing shape IDs (SPIDs) on a specific slide.
 * 
 * This is a read-only query command that displays shape information
 * using existing console utilities. Does not support undo since it
 * performs no mutations.
 */
public class ListSpidsCommand extends SlideReportCommand {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("List shape IDs on a slide")
        .parameter(SLIDE)
        .example("list-spids 1")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(ListSpidsCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new ListSpidsCommand(ctx.orchestrator(), ctx.requireDisplay(), p.get(SLIDE));
    }

    
    public ListSpidsCommand(PPTXOrchestrator orchestrator, CommandDisplay display, int slideNumber) {
        super(orchestrator, display, slideNumber);
    }

    @Override
    protected void report(SlideMetadata slide) throws Exception {
        
        // Display header
        display.displayMessage(String.format("Shape IDs on slide %d:", slideNumber));
        
        if (slide.getShapeCount() == 0) {
            display.displayMessage("  No shapes found on this slide.");
            return;
        }
        
        // Try to get detailed shape information using SlideInspector
        try {
            List<SlideShape> shapes = SlideInspector.getSlideShapes(
                orchestrator, slideNumber);
            
            if (shapes.isEmpty()) {
                // Fallback to basic SPID list from metadata
                display.displayMessage("  SPIDs: " + slide.getSpids());
            } else {
                // Display detailed shape information
                for (SlideShape shape : shapes) {
                    StringBuilder info = new StringBuilder();
                    info.append(String.format("  SPID %d: %s", shape.getSpid(), shape.getType()));
                    
                    // Add shape name if available
                    if (shape.getName() != null && !shape.getName().trim().isEmpty()) {
                        info.append(String.format(" (%s)", shape.getName()));
                    }
                    
                    // Add text preview if shape has text content
                    if (shape.getTextContent() != null && !shape.getTextContent().trim().isEmpty()) {
                        String preview = shape.getTextContent().length() > 30 
                            ? shape.getTextContent().substring(0, 27) + "..." 
                            : shape.getTextContent();
                        info.append(String.format(" - \"%s\"", preview));
                    }
                    
                    display.displayMessage(info.toString());
                }
            }
            
            // Display summary
            display.displayMessage("");
            display.displayMessage(String.format("Total shapes: %d", slide.getShapeCount()));
            
        } catch (Exception e) {
            // Fallback to basic SPID list if detailed inspection fails
            display.displayMessage("  SPIDs: " + slide.getSpids());
            display.displayMessage(String.format("  Total shapes: %d", slide.getShapeCount()));
            display.displayMessage("  (Use 'show " + slideNumber + "' for detailed shape information)");
        }
    }
    
    @Override
    public String getDescription() {
        return "List SPIDs for slide " + slideNumber;
    }
}