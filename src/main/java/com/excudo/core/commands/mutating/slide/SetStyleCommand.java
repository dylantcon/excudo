package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.meta.UndoCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.model.ShapeStyle;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.results.ExecutionResult;

/**
 * GoF Command for applying fill/line style overrides to an existing shape.
 *
 * Captures the full shape DOM element before modification so undo can
 * restore it exactly. Delegates to orchestrator.updateShapeStyle().
 */
public class SetStyleCommand implements Command {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    static final Parameter<Integer> SPID = Parameter.ofInt("spid")
        .spid().description("Shape ID").llmName("targetSpid").required().build();
    static final Parameter<String> FILL_COLOR = Parameter.ofString("fill-color",
            com.excudo.core.commands.ShapeCommandFactory::normalizeColorOrNone)
        .description("Fill color: hex (FF0000), scheme name (accent1), or none for no fill")
        .llmName("fillColor").required(false).build();
    static final Parameter<String> LINE_COLOR = Parameter.ofString("line-color",
            com.excudo.core.commands.ShapeCommandFactory::normalizeColorOrNone)
        .description("Line/border color: hex (FF0000), scheme name (accent1), or none for no outline")
        .llmName("lineColor").required(false).build();
    static final Parameter<Integer> FILL_ALPHA = Parameter.ofInt("fill-alpha")
        .description("Fill opacity 0-100 (percent)")
        .llmName("fillAlpha").required(false).build();
    static final Parameter<Integer> LINE_ALPHA = Parameter.ofInt("line-alpha")
        .description("Line opacity 0-100 (percent)")
        .llmName("lineAlpha").required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Set fill and line style on an existing shape")
        .llmEnabled(true)
        .llmDescription("Set a shape's fill and outline: colours, opacity, outline width and dash, "
            + "arrowheads (lines and connectors), and a rounded rectangle's corner radius. "
            + "Anything not given stays as it is.")
        .parameter(SLIDE).parameter(SPID)
        .parameter(FILL_COLOR).parameter(LINE_COLOR).parameter(FILL_ALPHA).parameter(LINE_ALPHA)
        .parameter(com.excudo.core.commands.OutlineOptions.LINE_WIDTH)
        .parameter(com.excudo.core.commands.OutlineOptions.LINE_DASH)
        .parameter(com.excudo.core.commands.OutlineOptions.HEAD_END)
        .parameter(com.excudo.core.commands.OutlineOptions.TAIL_END)
        .parameter(com.excudo.core.commands.OutlineOptions.CORNER_RADIUS)
        .example("set-style 1 3 --fill-color FF5733")
        .example("set-style 1 3 --fill-color accent2 --line-color dk1")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(SetStyleCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        com.excudo.core.model.StyleEdit edit = new com.excudo.core.model.StyleEdit(
            p.opt(FILL_COLOR).orElse(null), p.opt(FILL_ALPHA).orElse(null),
            p.opt(LINE_COLOR).orElse(null), p.opt(LINE_ALPHA).orElse(null), null, null, null, null);
        com.excudo.core.commands.OutlineOptions outline = com.excudo.core.commands.OutlineOptions.from(p);
        if (edit.isEmpty() && outline.isEmpty()) {
            throw new IllegalArgumentException("Nothing to set: give a fillColor, lineColor, lineWidth or another part of the style");
        }
        return new SetStyleCommand(p.get(SLIDE), p.get(SPID), null, edit, outline, ctx.orchestrator());
    }


    private final int slideNumber;
    private final int spid;
    private final ShapeStyle style; // the whole look, replacing what's there; null when editing
    private final com.excudo.core.model.StyleEdit edit; // only what's to change
    private final com.excudo.core.commands.OutlineOptions outline;
    private final PPTXOrchestrator orchestrator;
    private boolean executed = false;
    private org.w3c.dom.Element capturedElement = null;

    /**
     * @param slideNumber Slide number (1-based)
     * @param spid        Shape SPID to re-style
     * @param style       The whole style (fill, line, theme style ref), replacing the shape's
     * @param orchestrator PPTXOrchestrator instance
     */
    public SetStyleCommand(int slideNumber, int spid, ShapeStyle style,
                           PPTXOrchestrator orchestrator) {
        this(slideNumber, spid, style, null, null, orchestrator);
    }

    private SetStyleCommand(int slideNumber, int spid, ShapeStyle style, com.excudo.core.model.StyleEdit edit,
                           com.excudo.core.commands.OutlineOptions outline,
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
        if (style == null && edit == null) {
            throw new IllegalArgumentException("ShapeStyle cannot be null");
        }
        this.slideNumber = slideNumber;
        this.spid = spid;
        this.style = style;
        this.edit = edit;
        this.outline = outline;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Command has already been executed");
        }

        ExecutionResult<org.w3c.dom.Element> captureResult =
            orchestrator.captureShapeElement(slideNumber, spid);
        if (!captureResult.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Failed to capture shape for undo: " + captureResult.getMessage());
        }
        capturedElement = captureResult.getData().orElse(null);

        if (style != null) {
            ExecutionResult<Void> result =
                orchestrator.updateShapeStyle(slideNumber, spid, style);
            if (!result.isSuccess()) {
                capturedElement = null;
                throw new CommandExecutionException(getDescription(), "execute",
                    "Failed to update shape style: " + result.getMessage());
            }
        }
        if (edit != null) {
            try {
                if (!edit.isEmpty()) {
                    ExecutionResult<Void> result = orchestrator.editShapeStyle(slideNumber, spid, edit);
                    if (!result.isSuccess()) throw new IllegalStateException(result.getMessage());
                }
                if (outline != null && !outline.isEmpty()) outline.applyTo(orchestrator, slideNumber, spid);
            } catch (RuntimeException e) {
                restoreCaptured();
                capturedElement = null;
                throw new CommandExecutionException(getDescription(), "execute", e.getMessage());
            }
        }

        executed = true;
    }

    @Override
    public void undo() {
        if (!executed) {
            throw new CommandExecutionException(getDescription(), UndoCommand.NAME,
                "Command has not been executed");
        }
        if (!canUndo()) {
            throw new CommandExecutionException(getDescription(), UndoCommand.NAME,
                "No captured state available for undo");
        }

        restoreCaptured();
        executed = false;
        capturedElement = null;
    }

    /** Put the shape back as it was captured. */
    private void restoreCaptured() {
        ExecutionResult<Void> restoreResult =
            orchestrator.restoreShape(slideNumber, capturedElement);
        if (!restoreResult.isSuccess()) {
            throw new CommandExecutionException(getDescription(), UndoCommand.NAME,
                "Failed to restore shape: " + restoreResult.getMessage());
        }
    }

    @Override
    public boolean canUndo() {
        return executed && capturedElement != null;
    }

    @Override
    public String getDescription() {
        return String.format("Set style on shape SPID %d on slide %d", spid, slideNumber);
    }

    @Override
    public boolean isExecuted() {
        return executed;
    }

    public int getSlideNumber() { return slideNumber; }
    public int getSpid() { return spid; }
    public ShapeStyle getStyle() { return style; }
}
