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

/**
 * GoF Command for duplicating a shape within the same slide.
 *
 * The duplicate is placed at an offset from the original. On undo, the newly
 * created shape is removed by its allocated SPID. The original is left untouched.
 *
 * Default offset is 457200 EMU (0.5 inch) in both axes, matching PowerPoint's
 * native Ctrl+D behaviour.
 *
 * <p>Self-registers via {@link com.excudo.core.commands.CommandClassRegistry}:
 * the canonical name {@code duplicate-shape} derives from the class name.
 */
public class DuplicateShapeCommand implements Command, com.excudo.core.commands.CreatesShapes {

    @Override
    public java.util.List<Integer> getCreatedSpids() {
        return newSpid == null ? java.util.List.of() : java.util.List.of(newSpid);
    }

    /** Default offset for duplicated shape: 0.5 inch in EMU. */
    public static final long DEFAULT_OFFSET_EMU = 457200L;

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    static final Parameter<Integer> SPID = Parameter.ofInt("spid")
        .spid().description("Shape ID to duplicate").llmName("targetSpid").required().build();
    static final Parameter<Long> OFFSET_X = Parameter.ofUnit("offset-x")
        .description("Horizontal offset for the clone (EMU, or with a unit: 100pt, 1.5in; a bare number under 10000 is points). Defaults to 0.5in.")
        .required(false).build();
    static final Parameter<Long> OFFSET_Y = Parameter.ofUnit("offset-y")
        .description("Vertical offset for the clone (EMU, or with a unit: 100pt, 1.5in; a bare number under 10000 is points). Defaults to 0.5in.")
        .required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Duplicate a shape on the same slide")
        .llmEnabled(true)
        .llmDescription("Duplicate a shape on the same slide.")
        .parameter(SLIDE)
        .parameter(SPID)
        .parameter(OFFSET_X)
        .parameter(OFFSET_Y)
        .example("duplicate-shape 1 3")
        .example("duplicate-shape 1 3 --offset-x 1in --offset-y 1in")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(DuplicateShapeCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        long offX = p.opt(OFFSET_X).orElse(DEFAULT_OFFSET_EMU);
        long offY = p.opt(OFFSET_Y).orElse(DEFAULT_OFFSET_EMU);
        return new DuplicateShapeCommand(p.get(SLIDE), p.get(SPID), offX, offY, ctx.orchestrator());
    }

    private final int slideNumber;
    private final int spid;
    private final long offsetX;
    private final long offsetY;
    private final PPTXOrchestrator orchestrator;
    private boolean executed = false;
    private Integer newSpid = null;

    /**
     * Duplicate with default 0.5-inch offset on both axes.
     *
     * @param slideNumber  Slide number (1-based)
     * @param spid         SPID of the shape to duplicate
     * @param orchestrator PPTXOrchestrator instance
     */
    public DuplicateShapeCommand(int slideNumber, int spid, PPTXOrchestrator orchestrator) {
        this(slideNumber, spid, DEFAULT_OFFSET_EMU, DEFAULT_OFFSET_EMU, orchestrator);
    }

    /**
     * Duplicate with explicit positional offset.
     *
     * @param slideNumber  Slide number (1-based)
     * @param spid         SPID of the shape to duplicate
     * @param offsetX      Horizontal offset in EMUs added to the original X
     * @param offsetY      Vertical offset in EMUs added to the original Y
     * @param orchestrator PPTXOrchestrator instance
     */
    public DuplicateShapeCommand(int slideNumber, int spid, long offsetX, long offsetY,
                                 PPTXOrchestrator orchestrator) {
        if (orchestrator == null) {
            throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        }
        if (slideNumber <= 0) {
            throw new IllegalArgumentException("Slide number must be positive");
        }
        if (spid <= 0) {
            throw new IllegalArgumentException("SPID must be positive");
        }
        this.slideNumber = slideNumber;
        this.spid = spid;
        this.offsetX = offsetX;
        this.offsetY = offsetY;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Command has already been executed");
        }

        ExecutionResult<Integer> result =
            orchestrator.duplicateShape(slideNumber, spid, offsetX, offsetY);
        if (!result.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Failed to duplicate shape: " + result.getMessage());
        }

        newSpid = result.getData().orElse(null);
        if (newSpid == null) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Duplicate succeeded but no SPID was returned");
        }
        // The copy points at the original's tags parts; PowerPoint won't open a file
        // where two shapes share one, so it gets its own
        var ctx = orchestrator.getContext();
        var registry = ctx == null || ctx.isEmpty() ? null : orchestrator.getShapeRegistry(slideNumber);
        if (registry != null && ctx.get().getDocument() != null) {
            final int made = newSpid;
            var doc = ctx.get().getDocument();
            org.w3c.dom.Element copy = registry.getData().map(r -> r.getShape(made))
                .map(com.excudo.core.model.SlideShape::getXmlElement).orElse(null);
            if (copy != null) {
                partsBefore = com.excudo.core.model.PartSnapshot.of(doc, n -> n.startsWith("ppt/tags/")
                    || n.equals("ppt/slides/_rels/slide" + slideNumber + ".xml.rels") || n.equals("[Content_Types].xml"));
                try {
                    com.excudo.core.components.ShapeTags.separate(doc, ctx.get().getRelationshipManager(), slideNumber,
                        copy, keepTags);
                } catch (Exception e) {
                    orchestrator.removeShape(slideNumber, made);
                    partsBefore.restore();
                    newSpid = null;
                    throw new CommandExecutionException(getDescription(), "execute",
                        "Couldn't give the copy its own tags: " + e.getMessage(), e);
                }
            }
        }

        executed = true;
    }

    @Override
    public void undo() {
        if (!executed) {
            throw new CommandExecutionException(getDescription(), "undo",
                "Command has not been executed");
        }
        if (!canUndo()) {
            throw new CommandExecutionException(getDescription(), "undo",
                "No duplicated SPID available for undo");
        }

        ExecutionResult<Void> removeResult = orchestrator.removeShape(slideNumber, newSpid);
        if (!removeResult.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "undo",
                "Failed to remove duplicated shape SPID " + newSpid + ": " + removeResult.getMessage());
        }

        if (partsBefore != null) {
            partsBefore.restore();
            partsBefore = null;
        }
        executed = false;
        newSpid = null;
    }

    /** Whether the copy keeps the original's tags (a component instance's copy is one too). Default yes. */
    private boolean keepTags = true;
    private com.excudo.core.model.PartSnapshot partsBefore;

    DuplicateShapeCommand withoutTags() {
        this.keepTags = false;
        return this;
    }

    @Override
    public boolean canUndo() {
        return executed && newSpid != null;
    }

    @Override
    public String getDescription() {
        return String.format("Duplicate shape SPID %d on slide %d (offset %d, %d EMU)",
            spid, slideNumber, offsetX, offsetY);
    }

    @Override
    public boolean isExecuted() {
        return executed;
    }

    public int getSlideNumber() { return slideNumber; }
    public int getSpid() { return spid; }
    public Integer getNewSpid() { return newSpid; }
    public long getOffsetX() { return offsetX; }
    public long getOffsetY() { return offsetY; }
}
