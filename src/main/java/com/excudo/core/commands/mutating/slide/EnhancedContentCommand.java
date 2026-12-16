package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.results.ExecutionResult;
import com.excudo.core.utils.ComponentLogger;
import com.excudo.core.utils.Logger;
import java.util.HashMap;
import java.util.Map;
import java.util.List;
import java.util.ArrayList;

/**
 * GoF Command for enhanced content operations (SmartContent injection).
 * 
 * This command allows injecting smart content like icons, images, or other
 * enhancements to slides with undo capability.
 */
public class EnhancedContentCommand implements Command, com.excudo.core.commands.CreatesShapes {

    @Override
    public java.util.List<Integer> getCreatedSpids() {
        return java.util.List.copyOf(addedSpids);
    }

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    static final Parameter<String> KEYWORD = Parameter.ofString("keyword")
        .description("Keyword for icon/graphic search")
        .llmName("iconKeyword").required().build();
    static final Parameter<String> STYLE = Parameter.ofString("style", EnhancedContentCommand::normalizeIconStyle)
        .description("Icon style: filled (default) or outline. Use one style for a deck's icons.")
        .required(false).build();

    /** "filled" or "outline", from the forms IconStyle accepts; anything else is refused. */
    static String normalizeIconStyle(String value) {
        return com.excudo.core.smartcontent.IconRepository.IconStyle.parse(value).name().toLowerCase();
    }
    static final Parameter<Double> X = Parameter.ofDouble("x")
        .description("X position in EMUs").required(false).build();
    static final Parameter<Double> Y = Parameter.ofDouble("y")
        .description("Y position in EMUs").required(false).build();
    static final Parameter<Double> WIDTH = Parameter.ofDouble("width")
        .description("Width in EMUs").required(false).build();
    static final Parameter<Double> HEIGHT = Parameter.ofDouble("height")
        .description("Height in EMUs").required(false).build();
    static final Parameter<String> COLOR = Parameter.ofString("color",
            com.excudo.core.commands.ShapeCommandFactory::normalizeColor)
        .description("Icon colour: hex (FFFFFF) or theme colour (accent1). Defaults to the theme's "
            + "text colour (tx1) so icons show on dark themes. Multi-colour logos keep their colours.")
        .required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Enhance slide content with smart features")
        .llmEnabled(true)
        .llmDescription("Add icon to a slide by keyword.")
        .parameter(SLIDE).parameter(KEYWORD).parameter(STYLE)
        .parameter(X).parameter(Y).parameter(WIDTH).parameter(HEIGHT).parameter(COLOR)
        .example("enhanced-content 1 rocket")
        .example("enhanced-content --slide 2 --keyword lock --color accent1")
        .example("enhanced-content --slide 2 --keyword cloud --style outline")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(EnhancedContentCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        Map<String, Object> geometry = new HashMap<>();
        p.opt(X).ifPresent(v -> geometry.put("x", v));
        p.opt(Y).ifPresent(v -> geometry.put("y", v));
        p.opt(WIDTH).ifPresent(v -> geometry.put("width", v));
        p.opt(HEIGHT).ifPresent(v -> geometry.put("height", v));
        geometry.put("colorSpec", p.opt(COLOR).orElse("tx1"));
        return new EnhancedContentCommand(p.get(SLIDE),
            p.opt(KEYWORD).orElse(""), p.opt(STYLE).orElse(null),
            geometry, ctx.orchestrator());
    }

    private static final ComponentLogger logger = Logger.llm();
    
    private final int slideNumber;
    private final String iconKeyword;
    private final String templateStyle;
    private final Map<String, Object> geometry;
    private final PPTXOrchestrator orchestrator;
    private boolean executed = false;
    private List<Integer> addedSpids = new ArrayList<>();
    private com.excudo.core.model.PartSnapshot partsBefore;
    
    /**
     * Create an EnhancedContentCommand.
     * 
     * @param slideNumber the slide number to enhance
     * @param iconKeyword the keyword for icon search
     * @param templateStyle the template style to apply
     * @param geometry the geometry parameters for placement
     * @param orchestrator the PPTX orchestrator for execution
     */
    public EnhancedContentCommand(int slideNumber, String iconKeyword, String templateStyle, 
                                 Map<String, Object> geometry, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) {
            throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        }
        if (iconKeyword == null || iconKeyword.trim().isEmpty()) {
            throw new IllegalArgumentException("Icon keyword cannot be null or empty");
        }
        
        this.slideNumber = slideNumber;
        this.iconKeyword = iconKeyword;
        this.templateStyle = templateStyle;
        this.geometry = geometry;
        this.orchestrator = orchestrator;
    }
    
    /**
     * Execute the enhanced content command.
     * 
     * @throws CommandExecutionException if the operation fails
     */
    @Override
    public void execute() {
        if (executed) {
            throw new CommandExecutionException(getDescription(), "execute", "Command has already been executed");
        }
        
        // What the icon brings besides its shape (its image, relationship and content
        // type), as it was, so undo leaves nothing behind
        partsBefore = orchestrator.getContext().map(c -> com.excudo.core.model.PartSnapshot.of(c.getDocument(),
            n -> n.equals("[Content_Types].xml") || n.equals("ppt/slides/_rels/slide" + slideNumber + ".xml.rels")
                || n.startsWith("ppt/media/"))).orElse(null);
        try {
            logger.debug("Starting enhanced content injection for slide " + slideNumber + ", keyword: " + iconKeyword);
            // Call the orchestrator's enhanced content injection method
            Map<String, Object> options = new HashMap<>(geometry);
            Object spec = options.remove("colorSpec");
            if (spec != null) {
                String hex = orchestrator.getContext()
                    .map(c -> com.excudo.core.introspection.TextRunInspector.resolveColor(
                        c.getDocument(), orchestrator.getClrMap(), String.valueOf(spec)))
                    .orElse(null);
                if (hex == null) {
                    throw new CommandExecutionException(getDescription(), "execute",
                        "Couldn't resolve icon colour '" + spec + "' against this deck's theme");
                }
                options.put("color", hex.substring(1));
            }
            ExecutionResult<List<Integer>> result = orchestrator.injectEnhancedContent(
                slideNumber, iconKeyword, templateStyle, options);
            
            logger.debug("injectEnhancedContent returned - success: " + result.isSuccess() + ", message: " + result.getMessage());
            
            if (result.isSuccess()) {
                // Store the added SPIDs for undo purposes
                addedSpids = result.getData().orElse(new ArrayList<>());
                executed = true;
                logger.debug("Successfully executed, added SPIDs: " + addedSpids);
            } else {
                logger.error("Enhanced content injection failed: " + result.getMessage());
                throw new CommandExecutionException(
                    getDescription(), 
                    "execute", 
                    "Failed to inject enhanced content: " + result.getMessage()
                );
            }
            
        } catch (CommandExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new CommandExecutionException(
                getDescription(), 
                "execute", 
                "Failed to inject enhanced content: " + e.getMessage(),
                e
            );
        }
    }
    
    /**
     * Undo the enhanced content injection by removing added content.
     * 
     * @throws CommandExecutionException if the undo operation fails
     */
    @Override
    public void undo() {
        if (!executed) {
            throw new CommandExecutionException(getDescription(), "undo", "Command has not been executed");
        }
        
        if (!canUndo()) {
            throw new CommandExecutionException(getDescription(), "undo", "Command cannot be undone");
        }
        
        try {
            // Remove all shapes that were added by this command
            for (Integer spid : addedSpids) {
                ExecutionResult<Void> removeResult = orchestrator.removeShape(slideNumber, spid);
                if (!removeResult.isSuccess()) {
                    // Log warning but continue with other shapes
                    logger.warn("Failed to remove shape {} during undo: {}", spid, removeResult.getMessage());
                }
            }
            if (partsBefore != null) {
                partsBefore.restore();
                partsBefore = null;
                orchestrator.getContext().ifPresent(c -> {
                    try {
                        c.getRelationshipManager().resyncReservedRIds();
                    } catch (Exception ignored) {
                        // the rels are back as they were; resync is housekeeping
                    }
                });
            }
            executed = false;
            addedSpids.clear();
            
        } catch (Exception e) {
            throw new CommandExecutionException(
                getDescription(), 
                "undo", 
                "Failed to undo enhanced content injection: " + e.getMessage(),
                e
            );
        }
    }
    
    /**
     * Check if this command can be undone.
     * Enhanced content injection can be undone by removing the added content.
     * 
     * @return true if the command can be undone
     */
    @Override
    public boolean canUndo() {
        // Enhanced content injection will be undoable once implemented
        return executed && !addedSpids.isEmpty();
    }
    
    /**
     * Get the description of this command.
     * 
     * @return description of the enhanced content operation
     */
    @Override
    public String getDescription() {
        StringBuilder desc = new StringBuilder();
        desc.append("Inject enhanced content on slide ").append(slideNumber);
        desc.append(" with keyword '").append(iconKeyword).append("'");
        
        if (templateStyle != null && !templateStyle.trim().isEmpty()) {
            desc.append(" using style '").append(templateStyle).append("'");
        }
        
        return desc.toString();
    }
    
    /**
     * Check if this command has been executed.
     * 
     * @return true if execute() has been called successfully
     */
    @Override
    public boolean isExecuted() {
        return executed;
    }
    
    /**
     * Get the slide number.
     * 
     * @return the slide number
     */
    public int getSlideNumber() {
        return slideNumber;
    }
    
    /**
     * Get the icon keyword.
     * 
     * @return the icon keyword
     */
    public String getIconKeyword() {
        return iconKeyword;
    }
    
    /**
     * Get the template style.
     * 
     * @return the template style
     */
    public String getTemplateStyle() {
        return templateStyle;
    }
    
    /**
     * Get the geometry parameters.
     * 
     * @return the geometry parameters
     */
    public Map<String, Object> getGeometry() {
        return geometry;
    }
    
    /**
     * Get the added SPIDs (available after execution).
     * 
     * @return list of added SPIDs, or empty list if not executed
     */
    public List<Integer> getAddedSpids() {
        return new ArrayList<>(addedSpids);
    }
}
