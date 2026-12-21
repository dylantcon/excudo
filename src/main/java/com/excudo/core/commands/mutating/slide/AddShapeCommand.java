package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandDisplay;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.ShapeCommandFactory;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.model.SlideShape;
import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.model.ShapeStyle;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.results.ExecutionResult;

/**
 * GoF Command for adding new shapes to slides.
 *
 * This command leverages the ShapeFactory system to create shapes with proper
 * shape types, geometry, and text content with full undo capability.
 *
 * <p>Self-registers via {@link com.excudo.core.parsing.CommandRegistry#registerCommandClass}:
 * the static {@link #SCHEMA} declares the parameter contract and
 * {@link #fromParameters} constructs an instance from validated parameters.
 * The command name is derived from the class name ({@code AddShapeCommand}
 * → {@code add-shape}) by {@link Command#getCommandName()}.
 */
public class AddShapeCommand extends AbstractCommand implements com.excudo.core.commands.CreatesShapes,
        com.excudo.core.commands.ReportsNotes {

    @Override
    public java.util.List<Integer> getCreatedSpids() {
        return createdSpid == null ? java.util.List.of() : java.util.List.of(createdSpid);
    }

    // Typed parameter keys: each is the single source of truth for one
    // parameter -- name, wire type, default, LLM alias, and how to parse the
    // raw value into a typed Java value. Both SCHEMA (below) and
    // fromParameters reference these same constants, so a key is declared
    // exactly once with no string-literal drift between the two.

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber()
        .description("Slide number")
        .llmName("slideNumber")
        .required()
        .build();

    static final Parameter<String> SHAPE_TYPE = Parameter.ofString("shape-type")
        .description("Shape type: TEXT_BOX for plain text with no fill/border, "
            + "or an autoshape preset like RECTANGLE, ELLIPSE, TRIANGLE, "
            + "ROUNDED_RECTANGLE, etc. See ShapeType enum for the full set.")
        .llmName("shapeType")
        .def("RECTANGLE")
        .build();

    static final Parameter<String> TEXT = Parameter.ofString("text")
        .description("Text content placed inside the shape. Markdown supported: "
            + "**bold**, *italic*, - bullets, 1. numbered, \\n for line breaks. "
            + "Leave empty for a shape with no text.")
        .llmName("text")
        .def("")
        .build();

    static final Parameter<Long> X = Parameter.ofUnit("x")
        .description("X position: EMU (914400 = 1in), or with a unit: 72pt, 1in, 914400emu; a bare number under 10000 is points").required().build();
    static final Parameter<Long> Y = Parameter.ofUnit("y")
        .description("Y position: EMU (914400 = 1in), or with a unit: 72pt, 1in, 914400emu; a bare number under 10000 is points").required().build();
    static final Parameter<Long> WIDTH = Parameter.ofUnit("width")
        .description("Width: EMU (914400 = 1in), or with a unit: 72pt, 1in, 914400emu; a bare number under 10000 is points").required().build();
    static final Parameter<Long> HEIGHT = Parameter.ofUnit("height")
        .description("Height: EMU (914400 = 1in), or with a unit: 72pt, 1in, 914400emu; a bare number under 10000 is points").required().build();

    static final Parameter<String> FILL_COLOR = Parameter.ofString("fill-color", ShapeCommandFactory::normalizeColorOrNone)
        .description("Fill color: hex (FF0000), scheme name (accent1), or none for no fill")
        .llmName("fillColor")
        .required(false)
        .build();

    static final Parameter<String> LINE_COLOR = Parameter.ofString("line-color", ShapeCommandFactory::normalizeColorOrNone)
        .description("Line color: hex (000000), scheme name (dk1), or none for no outline")
        .llmName("lineColor")
        .required(false)
        .build();

    static final Parameter<Integer> FILL_ALPHA = Parameter.ofInt("fill-alpha")
        .description("Fill opacity, 0-100 (percent). 100 = fully opaque, 0 = fully "
            + "transparent. Use to author muted fills without picking a paler hex.")
        .llmName("fillAlpha")
        .required(false)
        .build();

    static final Parameter<Integer> LINE_ALPHA = Parameter.ofInt("line-alpha")
        .description("Line opacity, 0-100 (percent). Same semantics as fill-alpha.")
        .llmName("lineAlpha")
        .required(false)
        .build();

    static final Parameter<Double> ROTATION = Parameter.ofDouble("rotation")
        .description("Rotation in degrees, clockwise (e.g. -12)").required(false).build();
    static final Parameter<String> ANCHOR =
        Parameter.ofString("anchor", SetBodyPropsCommand::normalizeAnchor)
            .description("Vertical alignment of the text: top, middle or bottom. "
                + "Shapes default to middle.").required(false).build();

    static final Parameter<String> ALIGN =
        Parameter.ofString("align", ShapeCommandFactory::normalizeAlignment)
            .description("Paragraph horizontal alignment for the shape's text. "
                + "Values: l/left, ctr/center, r/right, just/justify. "
                + "Defaults to OOXML's center default for shape text bodies. "
                + "Required to render code or indented text correctly inside shapes -- "
                + "leaving it default centers each line and destroys leading whitespace.")
            .llmName("align")
            .required(false)
            .build();

    // Text formatting, applied once the shape exists (as set-font would),
    // so a text shape doesn't need a second command
    static final Parameter<String> FONT_FAMILY = Parameter.ofString("font-family")
        .description("Font family for the shape's text (e.g. Arial, Calibri)")
        .llmName("fontFamily").required(false).build();
    static final Parameter<com.excudo.core.model.units.FontSize> FONT_SIZE = Parameter.of("font-size", com.excudo.core.model.units.FontSize::parsePoints)
        .type(Parameter.ParameterType.INTEGER)
        .description("Font size in points for the shape's text")
        .llmName("fontSize").required(false).build();
    static final Parameter<String> FONT_COLOR = Parameter.ofString("font-color", ShapeCommandFactory::normalizeColor)
        .description("Text colour as hex (e.g. FFFFFF) or scheme name (e.g. accent1)")
        .llmName("fontColor").required(false).build();
    static final Parameter<String> BOLD = Parameter.ofString("bold", ShapeCommandFactory::normalizeBoolean)
        .description("Bold text: true or false").required(false).build();
    static final Parameter<String> ITALIC = Parameter.ofString("italic", ShapeCommandFactory::normalizeBoolean)
        .description("Italic text: true or false").required(false).build();
    static final Parameter<String> UNDERLINE = Parameter.ofString("underline", ShapeCommandFactory::normalizeBoolean)
        .description("Underlined text: true or false").required(false).build();

    /** Declarative parameter schema. Picked up by
     *  {@link com.excudo.core.parsing.CommandRegistry#registerCommandClass} via reflection. */
    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Add a shape to a slide")
        .llmEnabled(true)
        .llmDescription("Add a new shape to a slide: any preset (list_shape_types), with fill, "
            + "outline (colour, width, dash), corner radius, rotation and text.")
        .parameter(SLIDE)
        .parameter(SHAPE_TYPE)
        .parameter(TEXT)
        .parameter(X)
        .parameter(Y)
        .parameter(WIDTH)
        .parameter(HEIGHT)
        .parameter(FILL_COLOR)
        .parameter(LINE_COLOR)
        .parameter(FILL_ALPHA)
        .parameter(LINE_ALPHA)
        .parameter(com.excudo.core.commands.OutlineOptions.LINE_WIDTH)
        .parameter(com.excudo.core.commands.OutlineOptions.LINE_DASH)
        .parameter(com.excudo.core.commands.OutlineOptions.CORNER_RADIUS)
        .parameter(ROTATION)
        .parameter(ALIGN)
        .parameter(ANCHOR)
        .parameter(FONT_FAMILY)
        .parameter(FONT_SIZE)
        .parameter(FONT_COLOR)
        .parameter(BOLD)
        .parameter(ITALIC)
        .parameter(UNDERLINE)
        .example("add-shape 1 RECTANGLE \"Hello\" 100 100 200 100")
        .example("add-shape 1 RECTANGLE \"Styled\" 100 100 200 100 --fill-color FF0000 --line-color 000000")
        .example("add-shape 1 RECTANGLE \"  indented code\" 100 100 400 100 --align l")
        .example("add-shape 1 TEXT_BOX \"513\" 100 100 400 200 --font-size 80 --bold true --font-color accent1")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(AddShapeCommand.class);

    /**
     * Construct an {@code AddShapeCommand} from validated parameters.
     *
     * <p>Recognised parameter aliases (canonical → llm):
     * <ul>
     *   <li>{@code slide} ← {@code slideNumber}</li>
     *   <li>{@code shape-type} ← {@code shapeType} (defaults to {@code RECTANGLE};
     *       {@code TEXT_BOX} / {@code TEXTBOX} resolve to a no-fill, no-line rectangle)</li>
     *   <li>{@code fill-color} ← {@code fillColor} (hex or scheme name)</li>
     *   <li>{@code line-color} ← {@code lineColor} (hex or scheme name)</li>
     *   <li>{@code align} (l/left, ctr/center, r/right, just/justify)</li>
     * </ul>
     *
     * @throws IllegalArgumentException when a required parameter is missing
     *         or an enum-style value (shape type, alignment) is unrecognised.
     */
    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        int slide = p.get(SLIDE);

        String shapeTypeRaw = p.get(SHAPE_TYPE);
        String normalizedTypeStr = shapeTypeRaw.toUpperCase();
        boolean isTextBoxAlias = "TEXT_BOX".equals(normalizedTypeStr)
            || "TEXTBOX".equals(normalizedTypeStr);
        SlideShape.ShapeType shapeType = isTextBoxAlias
            ? SlideShape.ShapeType.RECTANGLE
            : SlideShape.ShapeType.parse(shapeTypeRaw);
        if (shapeType == null) {
            java.util.List<String> names = new java.util.ArrayList<>();
            for (SlideShape.ShapeType t : SlideShape.ShapeType.values()) {
                if (t.hasOoxmlPreset()) names.add(t.getOoxmlPreset());
            }
            java.util.List<String> close = com.excudo.core.utils.FuzzyMatcher.findTopMatches(shapeTypeRaw.trim(), names, 4, 3);
            throw new IllegalArgumentException("'" + shapeTypeRaw + "' isn't a shape" + (close.isEmpty() ? ""
                : "; did you mean " + String.join(", ", close) + "?") + " Any of PowerPoint's preset names works "
                + "(rect, roundRect, ellipse, can, cube, gear6, chevron, ...).");
        }

        String text = p.get(TEXT);
        ShapeGeometry geometry = new ShapeGeometry(
            p.get(X), p.get(Y), p.get(WIDTH), p.get(HEIGHT));

        String fillColor = p.opt(FILL_COLOR).orElse(null);
        String lineColor = p.opt(LINE_COLOR).orElse(null);
        Integer fillAlpha = p.opt(FILL_ALPHA).orElse(null);
        Integer lineAlpha = p.opt(LINE_ALPHA).orElse(null);
        ShapeStyle style = isTextBoxAlias
            ? ShapeStyle.textBox()
            : ShapeCommandFactory.parseShapeStyle(fillColor, lineColor, fillAlpha, lineAlpha);

        String alignment = p.opt(ALIGN).orElse(null);

        AddShapeCommand command = new AddShapeCommand(slide, shapeType, geometry, text,
            isTextBoxAlias ? "TextBox" : "Shape",
            style, alignment, isTextBoxAlias,
            ctx.orchestrator(), ctx.displayAdapter());

        java.util.Map<String, Object> font = new java.util.HashMap<>();
        p.opt(FONT_FAMILY).ifPresent(v -> font.put("family", v));
        p.opt(FONT_SIZE).ifPresent(v -> font.put("size", v));
        p.opt(FONT_COLOR).ifPresent(v -> font.put("color", v));
        p.opt(BOLD).ifPresent(v -> font.put("bold", "true".equalsIgnoreCase(v) || "1".equals(v)));
        p.opt(ITALIC).ifPresent(v -> font.put("italic", "true".equalsIgnoreCase(v) || "1".equals(v)));
        p.opt(UNDERLINE).ifPresent(v -> font.put("underline", "true".equalsIgnoreCase(v) || "1".equals(v)));
        if (!font.isEmpty()) command.setFontProperties(font);
        p.opt(ANCHOR).ifPresent(command::setAnchor);
        com.excudo.core.commands.OutlineOptions outline = com.excudo.core.commands.OutlineOptions.from(p);
        if (outline.headEnd() != null || outline.tailEnd() != null) {
            throw new IllegalArgumentException("arrowheads belong to lines: use add-connector");
        }
        if (!outline.isEmpty()) command.outline = outline;
        command.rotationDegrees = p.opt(ROTATION).filter(d -> d != 0).orElse(null);
        return command;
    }

    /** Font settings for the shape's text, applied as set-font would; null for the defaults. */
    private java.util.Map<String, Object> fontProperties;

    public void setFontProperties(java.util.Map<String, Object> fontProperties) {
        this.fontProperties = fontProperties;
    }

    /** Rotation in degrees, applied once the shape exists; null for upright. */
    private Double rotationDegrees;

    /** Outline width/dash and corner radius, applied once the shape exists; null for none. */
    private com.excudo.core.commands.OutlineOptions outline;

    /** Vertical text alignment (t, ctr, b); null keeps the shape's default. */
    private String anchor;

    public void setAnchor(String anchor) {
        this.anchor = anchor;
    }

    private final int slideNumber;
    private final SlideShape.ShapeType shapeType;
    private final ShapeGeometry geometry;
    private final String text;
    private final String shapeName;
    private final ShapeStyle style;
    private final String alignment;
    private final boolean isTextBox;
    private final PPTXOrchestrator orchestrator;
    private final Object displayAdapter;
    private final java.util.List<String> notes = new java.util.ArrayList<>();
    private Integer createdSpid = null;

    public AddShapeCommand(int slideNumber, SlideShape.ShapeType shapeType, ShapeGeometry geometry,
                          String text, String shapeName, PPTXOrchestrator orchestrator) {
        this(slideNumber, shapeType, geometry, text, shapeName, null, null, false, orchestrator, null);
    }

    public AddShapeCommand(int slideNumber, SlideShape.ShapeType shapeType, ShapeGeometry geometry,
                          String text, String shapeName, ShapeStyle style, PPTXOrchestrator orchestrator) {
        this(slideNumber, shapeType, geometry, text, shapeName, style, null, false, orchestrator, null);
    }

    public AddShapeCommand(int slideNumber, SlideShape.ShapeType shapeType, ShapeGeometry geometry,
                          String text, String shapeName, ShapeStyle style, String alignment,
                          PPTXOrchestrator orchestrator) {
        this(slideNumber, shapeType, geometry, text, shapeName, style, alignment, false, orchestrator, null);
    }

    public AddShapeCommand(int slideNumber, SlideShape.ShapeType shapeType, ShapeGeometry geometry,
                          String text, String shapeName, ShapeStyle style, String alignment,
                          boolean isTextBox, PPTXOrchestrator orchestrator) {
        this(slideNumber, shapeType, geometry, text, shapeName, style, alignment, isTextBox, orchestrator, null);
    }

    public AddShapeCommand(int slideNumber, SlideShape.ShapeType shapeType, ShapeGeometry geometry,
                          String text, String shapeName, ShapeStyle style, String alignment,
                          boolean isTextBox, PPTXOrchestrator orchestrator, Object displayAdapter) {
        if (orchestrator == null) {
            throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        }
        if (shapeType == null) {
            throw new IllegalArgumentException("ShapeType cannot be null");
        }
        if (geometry == null) {
            throw new IllegalArgumentException("ShapeGeometry cannot be null");
        }

        this.slideNumber = slideNumber;
        this.shapeType = shapeType;
        this.geometry = geometry;
        this.text = text;
        this.shapeName = shapeName != null ? shapeName : "Shape_" + System.currentTimeMillis();
        this.style = style;
        this.alignment = alignment;
        this.isTextBox = isTextBox;
        this.orchestrator = orchestrator;
        this.displayAdapter = displayAdapter;
    }

    /**
     * Execute the add shape command.
     *
     * @throws CommandExecutionException if the operation fails
     */
    @Override
    protected Undo apply() throws Exception {
        // PICTURE shapes need a media payload (rId to a media part) that
        // AddShapeSpec / add-shape don't carry. Routing PICTURE through
        // the basic-shape injector below fails opaquely at SPID allocation
        // ("Failed to inject basic shape with Microsoft SPID allocation"),
        // which is the user-visible bug when the GUI's apply-to-new-slide
        // hands a synthesized picture spec to this command. Short-circuit
        // with a clear message until the picture-channel work lands a
        // proper AddPictureCommand + media-aware spec.
        if (shapeType == SlideShape.ShapeType.PICTURE) {
            throw new CommandExecutionException(getDescription(), "execute",
                "PICTURE shapes cannot be added via add-shape: the command "
                + "surface has no media channel yet. Use DuplicateShapeCommand "
                + "to clone an existing picture in place, or the template / "
                + "smart-content paths to insert from disk. Tracked as task "
                + "#42 (picture channel for synthesis).");
        }

        try {
            // Add shape using orchestrator - this will delegate to SlideXMLWriter which uses ShapeFactory
            ExecutionResult<Integer> result = orchestrator
                .addShape(slideNumber, shapeType, geometry, text, shapeName, style);

            if (result.isSuccess()) {
                createdSpid = result.getData().orElse(null);
                if (createdSpid == null) {
                    throw new CommandExecutionException(
                        getDescription(),
                        "execute",
                        "Shape creation succeeded but no SPID was returned"
                    );
                }

                // If the caller specified explicit paragraph alignment,
                // override the shape's default (typically "ctr") by
                // extracting its TextBody, rewriting each paragraph's
                // alignment, and writing back via setTextBody. Done as a
                // post-step so we don't have to thread the alignment
                // parameter through the entire shape-factory call chain.
                // No-op when alignment is null (default behavior).
                if (alignment != null) {
                    applyAlignmentOverride();
                }

                // Apply OOXML's cNvSpPr/@txBox="1" marker when the
                // caller signaled "this is a text box" (TEXT_BOX alias
                // on add-shape). Done as a post-creation step so we
                // don't have to thread a structural flag through the
                // ShapeFactory call chain. The orchestrator's
                // setBodyProperties path knows how to set this flag.
                if (isTextBox) {
                    applyTextBoxMarker();
                }

                if (anchor != null) {
                    ExecutionResult<Void> anchored = orchestrator.setBodyProperties(slideNumber, createdSpid,
                        com.excudo.core.model.BodyProperties.builder().verticalAlignment(anchor).build(), isTextBox);
                    if (!anchored.isSuccess()) {
                        orchestrator.removeShape(slideNumber, createdSpid);
                        createdSpid = null;
                        throw new CommandExecutionException(getDescription(), "execute",
                            "Failed to set the text's anchor: " + anchored.getMessage());
                    }
                }

                if (outline != null || rotationDegrees != null) {
                    try {
                        if (outline != null) outline.applyTo(orchestrator, slideNumber, createdSpid);
                        if (rotationDegrees != null) {
                            ExecutionResult<Void> rotated = orchestrator.updateShapeGeometry(slideNumber, createdSpid,
                                new ShapeGeometry(geometry.getX(), geometry.getY(), geometry.getWidth(),
                                    geometry.getHeight(), (int) com.excudo.core.model.units.Angle.degrees(rotationDegrees).sixtyThousandths()));
                            if (!rotated.isSuccess()) throw new IllegalStateException(rotated.getMessage());
                        }
                    } catch (RuntimeException e) {
                        orchestrator.removeShape(slideNumber, createdSpid);
                        createdSpid = null;
                        throw new CommandExecutionException(getDescription(), "execute",
                            "Failed to set the outline or rotation: " + e.getMessage());
                    }
                }

                if (fontProperties != null && !fontProperties.isEmpty()) {
                    ExecutionResult<Void> font =
                        orchestrator.updateShapeTextProperties(slideNumber, createdSpid, fontProperties);
                    if (!font.isSuccess()) {
                        // All or nothing: don't leave an unformatted shape behind
                        orchestrator.removeShape(slideNumber, createdSpid);
                        createdSpid = null;
                        throw new CommandExecutionException(getDescription(), "execute",
                            "Failed to set the text's font: " + font.getMessage());
                    }
                }

                // Tier 3: warn when the new shape overlaps an existing
                // one beyond the configured threshold. True polygon-
                // intersection area (not bbox) computed via
                // PolygonClipping; honors rotation; concave-aware via
                // ear-clipping. Skips placeholders (the user is meant
                // to fill them) so we don't fire on every shape that
                // lands inside the content placeholder by design.
                emitOverlapWarningsIfAny();

                // Slide-modified notification is fired centrally by
                // ShapeOrchestrationManager.performShapeXMLOperation so
                // every shape mutation (add/remove/edit/resize/group/etc)
                // consistently reaches the GUI listener chain. No
                // per-command fire needed here.
            } else {
                throw new CommandExecutionException(
                    getDescription(),
                    "execute",
                    "Failed to add shape: " + result.getMessage()
                );
            }

        } catch (CommandExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new CommandExecutionException(
                getDescription(),
                "execute",
                "Failed to add shape: " + e.getMessage(),
                e
            );
        }
        return createdSpid != null ? this::revert : null;
    }

    private void revert() {

        try {
            // Remove the shape using orchestrator
            ExecutionResult<Void> result = orchestrator
                .removeShape(slideNumber, createdSpid);

            if (result.isSuccess()) {
                createdSpid = null;
            } else {
                throw new CommandExecutionException(
                    getDescription(),
                    "undo",
                    "Failed to undo add shape: " + result.getMessage()
                );
            }

        } catch (Exception e) {
            throw new CommandExecutionException(
                getDescription(),
                "undo",
                "Failed to undo add shape: " + e.getMessage(),
                e
            );
        }
    }

    /**
     * Get the description of this command.
     *
     * @return description of the add shape operation
     */
    @Override
    public String getDescription() {
        return String.format("Add %s shape '%s' to slide %d at (%d,%d) size %dx%d",
                           shapeType.name(), shapeName, slideNumber,
                           geometry.getX(), geometry.getY(),
                           geometry.getWidth(), geometry.getHeight());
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
     * Get the shape type.
     *
     * @return the shape type
     */
    public SlideShape.ShapeType getShapeType() {
        return shapeType;
    }

    /**
     * Get the shape geometry.
     *
     * @return the shape geometry
     */
    public ShapeGeometry getGeometry() {
        return geometry;
    }

    /**
     * Get the text content.
     *
     * @return the text content
     */
    public String getText() {
        return text;
    }

    /**
     * Get the shape name.
     *
     * @return the shape name
     */
    public String getShapeName() {
        return shapeName;
    }

    /**
     * Get the created SPID (available after execution).
     *
     * @return the created SPID, or null if not executed
     */
    public Integer getCreatedSpid() {
        return createdSpid;
    }

    /**
     * Read the shape's TextBody, rewrite each paragraph's alignment to
     * the requested value, and write the modified body back via the
     * orchestrator's setTextBody path. Done as a post-creation step so
     * the alignment parameter doesn't have to be threaded through the
     * full shape-factory call chain (5 layers).
     *
     * Both empty-text and content-bearing shapes get the override --
     * an empty shape's lone end-paragraph still has a pPr that we
     * rewrite so subsequent text typed into the shape inherits the
     * right alignment.
     *
     * Failures here are logged but don't fail the overall add-shape
     * operation; the shape exists and is usable, just with the default
     * alignment instead of the requested one.
     */
    /**
     * Default overlap warning threshold: warn when intersection >= 25%
     * of the smaller shape's actual area. Configurable via the
     * EXCUDO_OVERLAP_THRESHOLD env var (e.g. "0.10" for stricter
     * warnings, "0.40" for looser).
     */
    private static final double DEFAULT_OVERLAP_THRESHOLD = 0.25;

    private static double overlapThreshold() {
        String env = System.getenv("EXCUDO_OVERLAP_THRESHOLD");
        if (env == null || env.isBlank()) return DEFAULT_OVERLAP_THRESHOLD;
        try {
            double v = Double.parseDouble(env.trim());
            if (v < 0 || v > 1) return DEFAULT_OVERLAP_THRESHOLD;
            return v;
        } catch (NumberFormatException e) {
            return DEFAULT_OVERLAP_THRESHOLD;
        }
    }

    /**
     * Compute true polygon-intersection ratios between the just-created
     * shape and every non-placeholder existing shape on the slide. Emit
     * a NOTE-style warning through the display adapter for any pair
     * whose intersection exceeds the threshold.
     *
     * <p>Placeholders (title/content/subtitle ph types) are skipped --
     * the user is expected to land shapes inside them, so warning on
     * every overlap with the content placeholder would be noise. A
     * shape inside a placeholder is intentional layout-fill, not an
     * overlap bug.
     *
     * <p>Deliberate layering says nothing: a new shape that is see-through
     * (no fill, or a translucent one), or that sits wholly on a larger shape.
     * A new shape that partly overlaps another, or covers a smaller one, does.
     *
     * <p>Failures here are non-fatal: the shape exists and is usable.
     * Geometry conversion can fail for unusual custom-geometry paths;
     * we log and move on rather than failing the add-shape.
     */
    private void emitOverlapWarningsIfAny() {
        try {
            var slideDataResult = orchestrator.getSlideData(slideNumber);
            if (!slideDataResult.isSuccess() || slideDataResult.getData().isEmpty()) return;
            var registry = slideDataResult.getData().get().getShapeRegistry();
            SlideShape created = registry.getShape(createdSpid);
            if (created == null) return;

            com.excudo.core.geometry.ShapeToPolygonConverter conv =
                new com.excudo.core.geometry.ShapeToPolygonConverter();
            com.excudo.core.geometry.SATCollisionDetector.Polygon createdPoly =
                conv.convertToPolygon(created);
            if (createdPoly == null || createdPoly.getVertexCount() < 3) return;

            // What's under a see-through shape still shows: a halo, a tint, a frame
            if (isSeeThrough()) return;

            double threshold = overlapThreshold();

            // One note for the shape, however many it overlaps: a note for each pair made
            // 28 of them for eight shapes waiting in one spot
            java.util.List<String> over = new java.util.ArrayList<>();
            java.util.List<String> spids = new java.util.ArrayList<>();
            int exactly = 0;
            for (SlideShape other : registry.getAllShapes()) {
                if (other.getSpid() == createdSpid) continue;
                if (isPlaceholder(other)) continue;
                if (other.getType() == SlideShape.ShapeType.GROUP) continue; // children covered separately

                com.excudo.core.geometry.SATCollisionDetector.Polygon otherPoly =
                    conv.convertToPolygon(other);
                if (otherPoly == null || otherPoly.getVertexCount() < 3) continue;

                double interArea = com.excudo.core.geometry.PolygonClipping
                    .intersectionArea(createdPoly, otherPoly);
                if (interArea <= 0) continue;
                // Wholly on a larger shape: a label on a card, tape on a parcel. Placed there on purpose.
                if (interArea >= 0.99 * createdPoly.area() && createdPoly.area() < otherPoly.area()) continue;

                double smallerArea = Math.min(createdPoly.area(), otherPoly.area());
                if (smallerArea <= 0) continue;
                double ratio = interArea / smallerArea;
                if (ratio < threshold) continue;

                String otherLabel = other.getName() != null && !other.getName().isBlank()
                    ? "\"" + other.getName() + "\""
                    : other.getType().toString();
                boolean same = interArea >= 0.99 * createdPoly.area() && interArea >= 0.99 * otherPoly.area();
                if (same) exactly++;
                spids.add(String.valueOf(other.getSpid()));
                over.add(String.format("SPID %d %s%s", other.getSpid(), otherLabel,
                    same ? "" : String.format(" by %.0f%% of the smaller shape's area", ratio * 100.0)));
            }
            if (!over.isEmpty()) {
                // A stack in one spot needs only its ids; otherwise each shape and how far it's overlapped
                String what = over.size() == 1 ? over.get(0)
                    : exactly == over.size() ? over.size() + " shapes (SPIDs " + String.join(", ", spids) + ")"
                    : over.size() + " shapes (" + String.join("; ", over) + ")";
                String how = exactly == over.size() ? "sits exactly on " : "overlaps ";
                String note = String.format(
                    "NOTE: %s SPID %d %s%s, and is drawn on top. To put it behind: "
                        + "{\"type\":\"reorder-shape\",\"slideNumber\":%d,\"targetSpid\":%d,"
                        + "\"direction\":\"backward\"} (one step; \"back\" sends it behind everything). "
                        + "If the overlap isn't wanted, move or resize it.",
                    shapeType.name(), createdSpid, how, what, slideNumber, createdSpid);
                notes.add(note);
                if (displayAdapter instanceof CommandDisplay display) display.displayMessage(note);
            }
        } catch (Exception e) {
            java.util.logging.Logger.getLogger(AddShapeCommand.class.getName())
                .warning("Overlap-warning computation failed for SPID " + createdSpid
                    + " (shape was created successfully): " + e.getMessage());
        }
    }

    /**
     * True iff the shape is an OOXML placeholder (title / content /
     * subtitle / etc). Placeholders are intentional landing pads; a
     * shape overlapping the content placeholder isn't a bug, it's the
     * design.
     */
    @Override
    public java.util.List<String> getNotes() { return java.util.List.copyOf(notes); }

    /** Whether the new shape was given no fill, or one that isn't fully opaque. */
    private boolean isSeeThrough() {
        com.excudo.core.model.ShapeFill fill = style == null ? null : style.getFill();
        if (fill == null) return false;
        return fill.getType() == com.excudo.core.model.FillType.NO_FILL
            || (fill.getAlphaPercent() != null && fill.getAlphaPercent() < 100);
    }

    private static boolean isPlaceholder(SlideShape shape) {
        return shape.getType() == SlideShape.ShapeType.PLACEHOLDER;
    }

    /**
     * Set the OOXML cNvSpPr/@txBox="1" attribute on the just-created
     * shape so it round-trips as a Text Box (matches PowerPoint's
     * Insert -> Text Box output). Goes through setBodyProperties which
     * already knows how to set the flag; we extract the shape's
     * existing BodyProperties first so the writer's clear-and-rebuild
     * of bodyPr preserves any attributes the shape factory set
     * (typically just anchor="ctr" for empty shapes).
     */
    private void applyTextBoxMarker() {
        try {
            var slideDataResult = orchestrator.getSlideData(slideNumber);
            if (!slideDataResult.isSuccess() || slideDataResult.getData().isEmpty()) return;
            SlideShape shape = slideDataResult.getData().get()
                .getShapeRegistry().getShape(createdSpid);
            if (shape == null || shape.getXmlElement() == null) return;

            com.excudo.core.model.TextBody existing =
                com.excudo.core.metrics.TextBodyExtractor.extractFromShape(shape.getXmlElement());
            com.excudo.core.model.BodyProperties bodyProps = existing != null
                ? existing.getBodyProperties()
                : com.excudo.core.model.BodyProperties.builder().build();
            orchestrator.setBodyProperties(slideNumber, createdSpid, bodyProps, true);
        } catch (Exception e) {
            java.util.logging.Logger.getLogger(AddShapeCommand.class.getName())
                .warning("Failed to apply txBox marker on SPID " + createdSpid
                    + " (shape was created successfully): " + e.getMessage());
        }
    }

    private void applyAlignmentOverride() {
        try {
            var slideDataResult = orchestrator.getSlideData(slideNumber);
            if (!slideDataResult.isSuccess() || slideDataResult.getData().isEmpty()) return;
            SlideShape shape = slideDataResult.getData().get()
                .getShapeRegistry().getShape(createdSpid);
            if (shape == null || shape.getXmlElement() == null) return;

            com.excudo.core.model.TextBody existing =
                com.excudo.core.metrics.TextBodyExtractor.extractFromShape(shape.getXmlElement());
            if (existing == null) return;

            // Rebuild each paragraph with the requested alignment.
            com.excudo.core.model.TextBody.Builder rebuilt =
                com.excudo.core.model.TextBody.builder()
                    .bodyProperties(existing.getBodyProperties())
                    .placeholder(existing.isPlaceholder());
            for (com.excudo.core.model.TextParagraph p : existing.getParagraphs()) {
                com.excudo.core.model.TextParagraph.Builder pb =
                    com.excudo.core.model.TextParagraph.builder()
                        .level(p.getLevel())
                        .alignment(alignment);
                if (p.getMarginLeft() != null) pb.marginLeft(p.getMarginLeft());
                if (p.getIndent() != null) pb.indent(p.getIndent());
                if (p.getLineSpacing() != null) pb.lineSpacing(p.getLineSpacing());
                if (p.getSpaceBefore() != null) pb.spaceBefore(p.getSpaceBefore());
                if (p.getSpaceAfter() != null) pb.spaceAfter(p.getSpaceAfter());
                if (p.getBulletType() == com.excudo.core.model.BulletType.AUTONUMBER
                        && p.getAutonumType() != null) {
                    pb.autonumber(p.getAutonumType());
                } else if (p.getBulletType() == com.excudo.core.model.BulletType.CHARACTER) {
                    pb.characterBullet(p.getBulletChar(), p.getBulletFont(),
                        p.getBulletFontPanose(), p.getBulletFontPitchFamily(), p.getBulletFontCharset());
                }
                for (com.excudo.core.model.TextRun r : p.getRuns()) {
                    pb.addRun(r);
                }
                rebuilt.addParagraph(pb.build());
            }
            orchestrator.setTextBody(slideNumber, createdSpid, rebuilt.build());
        } catch (Exception e) {
            // Non-fatal: shape was created successfully, only the
            // alignment override failed. Log so the user can investigate.
            java.util.logging.Logger.getLogger(AddShapeCommand.class.getName())
                .warning("Failed to apply alignment override on SPID " + createdSpid
                    + " (shape was created successfully): " + e.getMessage());
        }
    }
}
