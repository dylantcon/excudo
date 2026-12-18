package com.excudo.core.commands.readonly;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandDisplay;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.orchestration.SlideMetadata;
import com.excudo.core.model.SlideShape;
import com.excudo.core.inspection.SlideInspector;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import java.util.List;
import java.util.Optional;

/**
 * GoF Command for displaying detailed information about a specific slide.
 *
 * This is a read-only query command that shows slide content, shapes,
 * and metadata using existing console utilities. Does not support undo
 * since it performs no mutations.
 *
 * <p>Self-registers via {@link CommandClassRegistry}: canonical name
 * {@code show-slide} derives from the class.
 */
public class ShowSlideCommand extends SlideReportCommand {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Show slide details")
        .parameter(SLIDE)
        .example("show-slide 1")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(ShowSlideCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new ShowSlideCommand(ctx.orchestrator(), ctx.requireDisplay(), p.get(SLIDE));
    }
    
    public ShowSlideCommand(PPTXOrchestrator orchestrator, CommandDisplay display, int slideNumber) {
        super(orchestrator, display, slideNumber);
    }

    @Override
    protected void report(SlideMetadata slide) throws Exception {
        
        // Display slide header
        display.displayMessage(String.format("=== Slide %d ===", slideNumber));
        display.displayMessage(String.format("Title: %s", 
            slide.getTitle() != null ? slide.getTitle() : "(No title)"));
        display.displayMessage(String.format("Layout: %s", slide.getLayoutName()));
        display.displayMessage(String.format("Type: %s", slide.getType()));
        display.displayMessage("");
        
        // Display shape information
        if (slide.getShapeCount() == 0) {
            display.displayMessage("No shapes on this slide.");
        } else {
            display.displayMessage(String.format("Shapes (%d):", slide.getShapeCount()));
            
            // Try to get detailed shape information using SlideInspector
            try {
                List<SlideShape> shapes = SlideInspector.getSlideShapes(
                    orchestrator, slideNumber);
                
                if (shapes.isEmpty()) {
                    display.displayMessage("  SPIDs: " + slide.getSpids());
                } else {
                    for (SlideShape shape : shapes) {
                        display.displayMessage(String.format("  SPID %d: %s",
                            shape.getSpid(), shape.getType()));
                        displayShapeText(shape);
                    }
                }
            } catch (Exception e) {
                // Fallback to basic SPID list
                display.displayMessage("  SPIDs: " + slide.getSpids());
            }
        }
        
        // Display animation information
        if (slide.getAnimationCount() > 0) {
            display.displayMessage("");
            display.displayMessage(String.format("Animations: %d", slide.getAnimationCount()));
            display.displayMessage("  Use 'list-animations " + slideNumber + "' for detailed animation info");
        }
    }
    
    @Override
    public String getDescription() {
        return "Show slide " + slideNumber;
    }

    private void displayShapeText(SlideShape shape) {
        String rendered = com.excudo.core.model.ShapeTextWriter.render(shape, "    ");
        for (String line : rendered.split("\\n", -1)) {
            if (!line.isEmpty()) display.displayMessage(line);
        }
    }
}