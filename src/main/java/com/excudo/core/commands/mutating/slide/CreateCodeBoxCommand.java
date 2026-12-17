package com.excudo.core.commands.mutating.slide;

import com.excudo.core.model.units.FontSize;
import com.excudo.core.commands.meta.UndoCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.llm.CompoundShapeTools;
import com.excudo.core.metrics.FontData;
import com.excudo.core.metrics.FontResolver;
import com.excudo.core.metrics.TrueTypeFontParser;
import com.excudo.core.model.AutofitType;
import com.excudo.core.model.BodyProperties;
import com.excudo.core.model.ShapeFill;
import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.model.ShapeStyle;
import com.excudo.core.model.SlideShape;
import com.excudo.core.model.TextBody;
import com.excudo.core.model.ThemeStyleRef;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.results.ExecutionResult;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * GoF Command for creating a syntax-highlighted code box on a slide.
 *
 * <p>A code box is a compound primitive: a left line-number panel + a
 * right code panel grouped together so the LLM can move/resize the box
 * as one unit. Previously this lived in {@link CompoundShapeTools} as
 * an instance method that bypassed the Command pattern entirely and
 * hand-rolled rollback via tracked SPID lists. Recasting it as a
 * Command:
 *
 * <ul>
 *   <li>Gets atomic rollback on partial-failure for free via the
 *       captured SPID list + {@link #undo()} -- no hand-rolled cleanup
 *       in the orchestration body.</li>
 *   <li>Gets user-initiated undo/redo for free -- {@code undo} after a
 *       successful create_code_box now removes the entire compound, the
 *       same way {@code undo} reverses any other Command.</li>
 *   <li>Lives in the same registry as every other Command, so the MCP
 *       {@code create_code_box} tool and the REPL share one dispatch
 *       path instead of CompoundShapeTools' separate one.</li>
 * </ul>
 *
 * <p>Pure rendering helpers (Prism4j tokenization, font measurement,
 * line/code text-body builders) stay where they were on
 * {@link CompoundShapeTools} as static utilities; this Command only
 * orchestrates the orchestrator calls and tracks state for undo.
 */
public class CreateCodeBoxCommand implements Command {

    private static final String FONT_MONO       = "Consolas";
    private static final FontSize FONT_SIZE_CODE = FontSize.points(12);
    private static final int    INSET_EMU       = 45720;         // ~0.05" padding
    private static final long   FALLBACK_CHAR_W = 76200L;        // ~0.6" / char at 12pt

    /**
     * Sentinel prefix for the group's {@code cNvPr/@name}. Lets the
     * {@link com.excudo.core.synthesis.ScriptSynthesizer} detect a
     * compound primitive on parse-back and emit a single
     * {@code CreateCodeBoxSpec} instead of decomposing into AddShape +
     * SetText × N. The language follows the prefix as part of the name
     * so re-emission can re-tokenize at run time without consulting a
     * side table.
     */
    public static final String GROUP_TAG_PREFIX = "excudo:code_box_v1:";

    /** Build the group-tag name for a given language. */
    public static String tagFor(String language) {
        return GROUP_TAG_PREFIX + (language != null ? language : "text");
    }

    /** The tag with the box's style and size after the language: {@code csharp|style=github-dark|size=16}. */
    public static String tagFor(String language, Options options) {
        StringBuilder tag = new StringBuilder(tagFor(language));
        if (options.style() != null) tag.append("|style=").append(options.style());
        if (options.fontSizePt() != null) tag.append("|size=").append(options.fontSizePt());
        return tag.toString();
    }

    /** Extract the language back out of a tag-shaped name, or null if
     *  the name doesn't carry the prefix. */
    public static String languageFromTag(String name) {
        if (name == null || !name.startsWith(GROUP_TAG_PREFIX)) return null;
        String rest = name.substring(GROUP_TAG_PREFIX.length());
        int bar = rest.indexOf('|');
        return bar < 0 ? rest : rest.substring(0, bar);
    }

    /** The style and size a tag records; the title is the Title child's text. */
    public static Options optionsFromTag(String name, String title) {
        String style = null;
        Integer size = null;
        if (name != null) {
            for (String part : name.split("\\|")) {
                if (part.startsWith("style=")) style = part.substring(6);
                if (part.startsWith("size=")) size = Integer.valueOf(part.substring(5));
            }
        }
        return new Options(style, size, title);
    }

    /**
     * How a box looks: a palette (zenburn, the default, or github-dark), a
     * font size in points (12 by default), and a title strip naming the file.
     * A title or the github-dark style puts the box in a rounded frame.
     * Null means the default throughout.
     */
    public record Options(String style, Integer fontSizePt, String title) {
        public static final Options DEFAULT = new Options(null, null, null);

        public Options {
            if (style != null) style = CompoundShapeTools.Palette.named(style).name();
            if (fontSizePt != null && (fontSizePt < 6 || fontSizePt > 48)) {
                throw new IllegalArgumentException("fontSize must be 6 to 48 points");
            }
            if (title != null && title.isBlank()) title = null;
        }

        boolean framed() {
            return title != null || "github-dark".equals(style);
        }
    }

    /** Height of the title strip, 28px. */
    public static final long STRIP_EMU = 266700;
    /** Text inset inside the gutter and code panels. */
    public static final long PANEL_INSET_EMU = INSET_EMU;

    /** Where PowerPoint puts each code line: single-spaced lines pitch at 1.2 times the size. */
    public static long linePitchEmu(FontSize size) {
        return com.excudo.core.model.units.Emu.points(size.points() * 1.2).value();
    }

    private final int slideNumber;
    private final String code;
    private final String language;
    private final long requestedX;
    private final long requestedY;
    private final Long requestedWidthOrNull;
    private final Long requestedHeightOrNull;
    /** Hex color (no leading #) for the line-number gutter. Null = default dim gray. */
    private final String lineNumberColor;
    private Options options = Options.DEFAULT;
    private final List<String> warnings = new ArrayList<>();

    /** Problems with the box as made, for the agent; empty when there are none. */
    public List<String> getWarnings() {
        return List.copyOf(warnings);
    }

    private static String inches(long emu) {
        return String.format("%.1f", new com.excudo.core.model.units.Emu(emu).inches());
    }

    private long slideWidth() {
        try {
            org.w3c.dom.Document pres = orchestrator.getContext()
                .map(c -> c.getDocument().getXmlPart("ppt/presentation.xml")).orElse(null);
            if (pres == null) return 0;
            org.w3c.dom.NodeList sz = pres.getElementsByTagNameNS("*", "sldSz");
            return sz.getLength() == 0 ? 0 : Long.parseLong(((org.w3c.dom.Element) sz.item(0)).getAttribute("cx"));
        } catch (RuntimeException e) {
            return 0;
        }
    }
    private final PPTXOrchestrator orchestrator;

    /** Style, size and title; call before execute. */
    public CreateCodeBoxCommand withOptions(Options options) {
        this.options = options != null ? options : Options.DEFAULT;
        return this;
    }

    public Options getOptions() {
        return options;
    }

    // State captured during execute() for both result-shape reporting
    // and undo. Children are tracked in allocation order; undo()
    // removes them in reverse so the spTree stays well-formed at
    // every intermediate step.
    private boolean executed = false;
    private final List<Integer> allocatedSpids = new ArrayList<>();
    private Integer groupSpid = null;
    private int lineCount = 0;

    public CreateCodeBoxCommand(int slideNumber, String code, String language,
                                long x, long y,
                                Long widthOrNull, Long heightOrNull,
                                PPTXOrchestrator orchestrator) {
        this(slideNumber, code, language, x, y, widthOrNull, heightOrNull, null, orchestrator);
    }

    public CreateCodeBoxCommand(int slideNumber, String code, String language,
                                long x, long y,
                                Long widthOrNull, Long heightOrNull,
                                String lineNumberColor,
                                PPTXOrchestrator orchestrator) {
        if (orchestrator == null) throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        if (slideNumber <= 0) throw new IllegalArgumentException("Slide number must be positive");
        if (code == null || code.isEmpty()) throw new IllegalArgumentException("code cannot be empty");
        this.slideNumber = slideNumber;
        this.code = code;
        this.language = language != null ? language : "text";
        this.requestedX = x;
        this.requestedY = y;
        this.requestedWidthOrNull = widthOrNull;
        this.requestedHeightOrNull = heightOrNull;
        this.lineNumberColor = lineNumberColor;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Command has already been executed");
        }

        try {
            String[] lines = code.split("\n");
            this.lineCount = lines.length;

            CompoundShapeTools.Palette palette = CompoundShapeTools.Palette.named(options.style());
            FontSize fontSize = options.fontSizePt() != null ? FontSize.points(options.fontSizePt()) : FONT_SIZE_CODE;
            boolean framed = options.framed();
            FontData monoFont = resolveMonoFont();

            // Line-number gutter: width sized to the longest line label.
            String widestLineNum = String.valueOf(lines.length);
            long charW = FALLBACK_CHAR_W * fontSize.hundredths() / FONT_SIZE_CODE.hundredths();
            long lineNumTextWidth = monoFont != null
                ? monoFont.measureStringWidthEmu(widestLineNum, fontSize)
                : widestLineNum.length() * charW;
            // An inset to spare, as the code panel has: at exactly the text's width,
            // PowerPoint wrapped two-digit numbers
            long lineNumWidth = lineNumTextWidth + 3L * INSET_EMU;

            // Code panel: width sized to the longest source line.
            long longestCodeLine = 0;
            for (String line : lines) {
                long w = monoFont != null
                    ? monoFont.measureStringWidthEmu(line, fontSize)
                    : line.length() * charW;
                longestCodeLine = Math.max(longestCodeLine, w);
            }
            // PowerPoint sets Consolas up to 1.5% wider than its own metrics say (its
            // glyphs snap to pixels), so an auto-sized box leaves 2% for it
            long autoCodeWidth   = longestCodeLine + longestCodeLine / 50 + 3L * INSET_EMU;
            long neededWidth     = lineNumWidth + longestCodeLine + 3L * INSET_EMU;
            long autoTotalWidth  = lineNumWidth + autoCodeWidth;

            // Honor explicit width when caller supplies one. Fall back
            // to auto if the request is too narrow to even fit the
            // line-number gutter -- keeps children from rendering with
            // negative-width interiors.
            long requestedTotalWidth = requestedWidthOrNull != null
                ? requestedWidthOrNull : autoTotalWidth;
            long minTotalWidth = lineNumWidth + 2L * INSET_EMU;
            long totalWidth = requestedTotalWidth >= minTotalWidth
                ? requestedTotalWidth
                : autoTotalWidth;
            long codeWidth = totalWidth - lineNumWidth;
            if (totalWidth < neededWidth) {
                warnings.add("The longest line needs " + inches(neededWidth) + " in but the box is "
                    + inches(totalWidth) + " in wide, so long lines wrap and push the lines after them down; "
                    + "highlight-code would then miss its lines. Shorten the lines or use a smaller fontSize.");
            }
            long slideWidth = slideWidth();
            if (slideWidth > 0 && requestedX + totalWidth > slideWidth) {
                warnings.add("The box runs " + inches(requestedX + totalWidth - slideWidth) + " in off the right of "
                    + "the slide. Shorten the lines, use a smaller fontSize, or move it left.");
            }

            // PowerPoint's pitch, not the font's own line height, so the box
            // fits the lines and highlight-code can find each one
            long lineHeightEmu = linePitchEmu(fontSize);
            long strip = framed ? STRIP_EMU : 0;
            long autoHeight = strip + (long) lines.length * lineHeightEmu + 2L * INSET_EMU;
            long height = requestedHeightOrNull != null ? requestedHeightOrNull : autoHeight;
            if (height < autoHeight) {
                warnings.add(lines.length + " lines need " + inches(autoHeight) + " in but the box is "
                    + inches(height) + " in tall: the last lines fall outside it. Leave height out, or use fewer lines.");
            }
            long slideHeight = com.excudo.core.model.SlideSize.of(
                orchestrator.getContext().map(c -> c.getDocument()).orElse(null)).height();
            if (requestedY + height > slideHeight) {
                warnings.add("The box runs " + inches(requestedY + height - slideHeight) + " in off the bottom of "
                    + "the slide (" + lines.length + " lines). Show fewer lines, eliding a stretch as a single "
                    + "// ... line, use a smaller fontSize, or move it up.");
            }
            long contentTop = requestedY + strip;
            long contentHeight = height - strip;

            ShapeStyle panelStyle = framed
                ? ShapeStyle.of(ShapeFill.noFill(), com.excudo.core.model.ShapeLine.noLine(), ThemeStyleRef.NONE)
                : ShapeStyle.of(ShapeFill.solid(palette.background()), null, ThemeStyleRef.NONE);
            if (!language.isBlank() && !language.equalsIgnoreCase("text")
                    && !com.excudo.core.llm.prism.ExcudoGrammarLocator.knows(language)) {
                warnings.add("There's no colouring for '" + language + "', so the code is all one colour. Languages: "
                    + String.join(", ", com.excudo.core.llm.prism.ExcudoGrammarLocator.names()) + ".");
            }
            // Lines that fit are never broken; only a box asked for narrower wraps
            BodyProperties bodyProps = BodyProperties.builder()
                .wrap(totalWidth < neededWidth ? "square" : "none")
                .autofit(AutofitType.NONE)
                .leftInset(INSET_EMU)
                .topInset(INSET_EMU)
                .rightInset(INSET_EMU)
                .bottomInset(INSET_EMU)
                .build();

            List<Integer> members = new ArrayList<>();
            if (framed) members.addAll(addFrame(totalWidth, height, palette, fontSize));

            // ---- line-number panel
            TextBody lineNumBody = CompoundShapeTools.buildLineNumberBody(
                lines.length, bodyProps, lineNumberColor, palette, fontSize);
            ShapeGeometry lineNumGeom = new ShapeGeometry(
                requestedX, contentTop, lineNumWidth, contentHeight);
            int lineNumSpid = addShapeOrFail(lineNumGeom, "LineNumbers", panelStyle);
            setTextBodyOrFail(lineNumSpid, lineNumBody, "line-number");
            members.add(lineNumSpid);

            // ---- code panel
            TextBody codeBody = CompoundShapeTools.buildCodeBody(
                lines, language, bodyProps, palette, fontSize);
            ShapeGeometry codeGeom = new ShapeGeometry(
                requestedX + lineNumWidth, contentTop, codeWidth, contentHeight);
            int codeSpid = addShapeOrFail(codeGeom, "Code", panelStyle);
            setTextBodyOrFail(codeSpid, codeBody, "code");
            members.add(codeSpid);

            // ---- group -- partial-success acceptable here, see comment below
            ExecutionResult<Integer> groupResult = orchestrator.groupShapes(slideNumber, members);
            if (groupResult != null && groupResult.getData().isPresent()) {
                this.groupSpid = groupResult.getData().get();
                // Tag the group so synthesize_slide_script can recognise
                // this compound primitive on parse-back and emit a single
                // CreateCodeBoxSpec instead of decomposing into AddShape +
                // SetText for each panel. Failure is non-fatal: an
                // un-tagged group still works as a code box, it just
                // won't round-trip through the synthesizer.
                try {
                    orchestrator.updateShapeName(slideNumber, groupSpid, tagFor(language, options));
                } catch (Exception e) {
                    java.util.logging.Logger.getLogger(CreateCodeBoxCommand.class.getName())
                        .warning("Failed to tag code box group " + groupSpid
                            + " (compound shape will not round-trip via synthesizer): "
                            + e.getMessage());
                }
            }
            // If grouping fails the panels are still useful as siblings;
            // groupSpid stays null and undo just removes the children.

            executed = true;
        } catch (RuntimeException e) {
            // Roll back any SPIDs we already allocated. Errors during
            // rollback are swallowed (best-effort) so the caller sees
            // the original failure, not a confusing rollback error.
            rollbackChildren();
            allocatedSpids.clear();
            throw e;
        }
    }

    /**
     * The rounded frame, three dots and the file path along the top strip.
     * Returns their SPIDs, back to front.
     */
    private List<Integer> addFrame(long width, long height, CompoundShapeTools.Palette palette, FontSize fontSize) {
        List<Integer> spids = new ArrayList<>();
        ShapeStyle frameStyle = ShapeStyle.of(ShapeFill.solid(palette.background()),
            palette.border() != null
                ? com.excudo.core.model.ShapeLine.solid((int) com.excudo.core.model.units.Emu.pixels(1).value(), com.excudo.core.model.TextColor.hex(palette.border()))
                : com.excudo.core.model.ShapeLine.noLine(),
            ThemeStyleRef.NONE);
        int frame = addShapeOrFail(SlideShape.ShapeType.ROUNDED_RECTANGLE,
            new ShapeGeometry(requestedX, requestedY, width, height), "Frame", frameStyle);
        long radius = 76200; // 8px
        check(orchestrator.updateShapeAdjustments(slideNumber, frame,
            java.util.Map.of("adj", (long) com.excudo.core.model.units.Percent.fraction(Math.min(0.5, radius / (double) Math.min(width, height))).thousandths())),
            "frame corners");
        spids.add(frame);

        long dot = 76200, gap = 57150, dotY = requestedY + (STRIP_EMU - dot) / 2;
        for (int i = 0; i < 3; i++) {
            spids.add(addShapeOrFail(SlideShape.ShapeType.ELLIPSE,
                new ShapeGeometry(requestedX + 114300 + i * (dot + gap), dotY, dot, dot), "Dot " + (i + 1),
                ShapeStyle.of(ShapeFill.solid("484F58"), com.excudo.core.model.ShapeLine.noLine(), ThemeStyleRef.NONE)));
        }

        if (options.title() != null) {
            long titleX = requestedX + 114300 + 3 * (dot + gap) + gap;
            int title = addShapeOrFail(SlideShape.ShapeType.RECTANGLE,
                new ShapeGeometry(titleX, requestedY, requestedX + width - titleX - INSET_EMU, STRIP_EMU), "Title",
                ShapeStyle.textBox());
            BodyProperties strip = BodyProperties.builder().wrap("none").autofit(AutofitType.NONE)
                .leftInset(0).rightInset(0).topInset(0).bottomInset(0).verticalAlignment("ctr").build();
            setTextBodyOrFail(title, TextBody.builder().bodyProperties(strip)
                .addParagraph(com.excudo.core.model.TextParagraph.builder().alignment("l")
                    .addRun(com.excudo.core.model.TextRun.builder(options.title())
                        .fontSize(fontSize.scaled(0.7)).fontFamily(FONT_MONO).hexColor(palette.muted()).build())
                    .build())
                .build(), "title");
            spids.add(title);
        }
        return spids;
    }

    private void check(ExecutionResult<?> r, String what) {
        if (r == null || !r.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Failed to set the " + what + (r != null ? ": " + r.getMessage() : ""));
        }
    }

    private int addShapeOrFail(ShapeGeometry geom, String name, ShapeStyle style) {
        return addShapeOrFail(SlideShape.ShapeType.RECTANGLE, geom, name, style);
    }

    private int addShapeOrFail(SlideShape.ShapeType type, ShapeGeometry geom, String name, ShapeStyle style) {
        ExecutionResult<Integer> r = orchestrator.addShape(
            slideNumber, type, geom, "", name, style);
        if (r == null || r.getData().isEmpty()) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Failed to create " + name + " panel"
                + (r != null ? ": " + r.getMessage() : ""));
        }
        int spid = r.getData().get();
        allocatedSpids.add(spid);
        return spid;
    }

    private void setTextBodyOrFail(int spid, TextBody body, String label) {
        ExecutionResult<Void> r = orchestrator.setTextBody(slideNumber, spid, body);
        if (r == null || !r.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Failed to set " + label + " text body"
                + (r != null ? ": " + r.getMessage() : ""));
        }
    }

    @Override
    public void undo() {
        if (!executed) {
            throw new CommandExecutionException(getDescription(), UndoCommand.NAME,
                "Command has not been executed");
        }
        // Remove the group first so the spTree stays well-formed --
        // ungrouping happens implicitly when the group is removed.
        if (groupSpid != null) {
            orchestrator.removeShape(slideNumber, groupSpid);
            groupSpid = null;
        }
        rollbackChildren();
        executed = false;
    }

    @Override
    public boolean canUndo() {
        return executed;
    }

    @Override
    public boolean isExecuted() {
        return executed;
    }

    @Override
    public String getDescription() {
        return "Create code box on slide " + slideNumber
            + " (" + language + ", " + lineCount + " lines)";
    }

    /** Public accessor for {@link com.excudo.core.llm.ToolDispatcher}'s
     *  {@code create_code_box} tool result string. Null when not yet
     *  executed or when grouping failed and the panels are siblings. */
    public Integer getGroupSpid() {
        return groupSpid;
    }

    /** SPIDs the command allocated, in creation order. Useful for the
     *  partial-success reporting path when grouping fails. */
    public List<Integer> getAllocatedSpids() {
        return List.copyOf(allocatedSpids);
    }

    public int getLineCount() {
        return lineCount;
    }

    public String getLanguage() {
        return language;
    }

    /** Best-effort rollback: remove every child SPID we allocated. */
    private void rollbackChildren() {
        for (int i = allocatedSpids.size() - 1; i >= 0; i--) {
            int spid = allocatedSpids.get(i);
            try {
                orchestrator.removeShape(slideNumber, spid);
            } catch (RuntimeException rollbackEx) {
                // Swallow -- the original failure (or the user's undo)
                // is what the caller should see, not a cleanup error.
            }
        }
        allocatedSpids.clear();
    }

    private static FontData resolveMonoFont() {
        try {
            Path fontPath = FontResolver.resolve(FONT_MONO, false, false);
            if (fontPath != null) {
                return TrueTypeFontParser.parse(fontPath);
            }
        } catch (Exception ignored) {
            // Fall back to character-count estimation
        }
        return null;
    }
}
