package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.model.units.FontSize;
import com.excudo.core.commands.AnimationParameterRequirement;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.CreatesShapes;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.commands.ShapeCommandFactory;
import com.excudo.core.geometry.UnitParser;
import com.excudo.core.llm.CompoundShapeTools;
import com.excudo.core.model.AnimationBinding;
import com.excudo.core.model.ShapeFill;
import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.model.ShapeLine;
import com.excudo.core.model.ShapeRegistry;
import com.excudo.core.model.ShapeStyle;
import com.excudo.core.model.SlideShape;
import com.excudo.core.model.ThemeStyleRef;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.results.ExecutionResult;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * Step through a code box: on a click, some lines keep full brightness, the
 * rest dim, and a bar marks the highlighted lines' left edge. Each call adds
 * one step; the step before it on the same box fades out in the same click.
 *
 * <p>PowerPoint can't dim some lines of a text box and not others, so a step
 * is a group of translucent masks in the box's background colour over the
 * other lines, plus the bars, faded in. Line n sits at the panel's top inset
 * plus n-1 line pitches, which is fixed because create_code_box writes every
 * line single-spaced.
 */
public class HighlightCodeCommand extends AbstractCommand implements CreatesShapes, ReportsNotes {

    /**
     * A step's name. Which box it belongs to is where it lies, not an id in
     * the name: a cloned slide gives the box a new SPID.
     */
    public static final String TAG_PREFIX = com.excudo.core.metrics.LayoutValidator.CODE_HIGHLIGHT_TAG;

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    static final Parameter<Integer> BOX = Parameter.ofInt("box")
        .spid().description("The code box's group SPID (from create_code_box)").llmName("targetSpid").required().build();
    static final Parameter<String> LINES = Parameter.ofString("lines")
        .description("Lines to highlight, counted from 1: \"4\", \"6-12\", \"3,9-10\"; \"none\" fades the last highlight out")
        .required().build();
    static final Parameter<Integer> DIM = Parameter.ofInt("dim")
        .description("How bright the other lines stay, in percent (default 35)").defaultValue("35").build();
    static final Parameter<String> BAR_COLOR = Parameter.ofString("bar-color", ShapeCommandFactory::normalizeColor)
        .description("Colour of the bar at the highlighted lines' left edge (default 58A6FF); \"none\" for no bar")
        .llmName("barColor").required(false).build();
    static final Parameter<String> TRIGGER = Parameter.ofString("trigger")
        .description("When the step plays: on-click (default), with-previous or after-previous")
        .validValues("on-click", "with-previous", "after-previous").defaultValue("on-click").build();
    static final Parameter<Integer> DURATION = Parameter.ofInt("duration")
        .description("Fade time in milliseconds (default 300)").llmName("durationMs").defaultValue("300").build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Highlight lines of a code box on a click")
        .llmEnabled(true)
        .llmDescription("Walk through a code box click by click: the given lines stay bright, the others dim, "
            + "and a blue bar marks them. Each call adds one step, in order; the step before it on the same box "
            + "fades out in the same click. The result names the step's animation id: add other effects to the "
            + "same click with add-animation withAnimationId.")
        .parameter(SLIDE).parameter(BOX).parameter(LINES).parameter(DIM).parameter(BAR_COLOR)
        .parameter(TRIGGER).parameter(DURATION)
        .example("highlight-code 1 12 3-5")
        .example("highlight-code 1 12 9 --bar-color 3FB950")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(HighlightCodeCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        String bar = p.opt(BAR_COLOR).orElse("58A6FF");
        return new HighlightCodeCommand(p.get(SLIDE), p.get(BOX), p.get(LINES), p.get(DIM),
            bar, p.get(TRIGGER), p.get(DURATION), ctx.orchestrator());
    }

    private final int slideNumber;
    private final int boxSpid;
    private final String lines;
    private final int dimPercent;
    private final String barColor;
    private final String trigger;
    private final int durationMs;
    private final PPTXOrchestrator orchestrator;

    private final List<Command> done = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private Integer stepSpid;

    public HighlightCodeCommand(int slideNumber, int boxSpid, String lines, int dimPercent, String barColor,
                                String trigger, int durationMs, PPTXOrchestrator orchestrator) {
        if (dimPercent < 0 || dimPercent > 100) throw new IllegalArgumentException("dim must be 0 to 100");
        this.slideNumber = slideNumber;
        this.boxSpid = boxSpid;
        this.lines = lines.trim();
        this.dimPercent = dimPercent;
        this.barColor = "none".equalsIgnoreCase(barColor) ? null : barColor;
        this.trigger = trigger;
        this.durationMs = durationMs;
        this.orchestrator = orchestrator;
    }

    @Override
    protected Undo apply() throws Exception {
        try {
            ShapeRegistry registry = orchestrator.getShapeRegistry(slideNumber).getData()
                .orElseThrow(() -> new IllegalArgumentException("Slide " + slideNumber + " not found"));
            SlideShape box = registry.getShape(boxSpid);
            String language = box != null ? CreateCodeBoxCommand.languageFromTag(box.getName()) : null;
            if (language == null) {
                throw new IllegalArgumentException("SPID " + boxSpid + " isn't a code box: pass the group SPID "
                    + "create_code_box returned");
            }
            Integer previous = latestStep(registry, box.getGeometry());

            Integer shown = null;
            if (!lines.equalsIgnoreCase("none")) {
                stepSpid = addStep(registry, box);
                shown = animate(stepSpid, "in", trigger, null);
                notes.add("NOTE: highlight-code: the step is SPID " + stepSpid + ", animation id " + shown
                    + "; add other effects to this click with withAnimationId " + shown + ".");
            }
            if (previous != null) {
                // Out with the old in the same click; on its own click when there's no new step
                animate(previous, "out", shown != null ? AnimationParameterRequirement.TRIGGER_WITH_PREVIOUS : trigger, shown);
            } else if (shown == null) {
                throw new IllegalArgumentException("SPID " + boxSpid + " has no highlight to fade out");
            }
        } catch (CommandExecutionException e) {
            rollback();
            throw e;
        } catch (RuntimeException e) {
            rollback();
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
        return this::revert;
    }

    /** The masks and bars for this step, grouped and named for the box; its SPID. */
    private int addStep(ShapeRegistry registry, SlideShape box) {
        Lines at = Lines.of(registry, boxSpid);
        if (at == null) {
            throw new IllegalArgumentException("code box " + boxSpid + " has lost its Code or LineNumbers panel");
        }
        SlideShape code = at.code();
        Element codeXml = code.getXmlElement();
        int lineCount = codeXml.getElementsByTagNameNS("*", "p").getLength();
        FontSize fontSize = firstFontSize(codeXml);
        long pitch = CreateCodeBoxCommand.linePitchEmu(fontSize);
        long inset = topInset(codeXml);

        TreeSet<Integer> lit = parseLines(lines, lineCount);
        ShapeGeometry g = code.getGeometry();
        long left = at.left(), width = at.width();
        long firstTop = at.top() + inset;
        long panelTop = at.top(), linesBottom = Math.min(g.getY() + g.getHeight(), firstTop + lineCount * pitch);

        String background = CompoundShapeTools.Palette.named(
            CreateCodeBoxCommand.optionsFromTag(box.getName(), null).style()).background();
        ShapeStyle mask = ShapeStyle.of(ShapeFill.solid(background).withAlphaPercent(100 - dimPercent),
            ShapeLine.noLine(), ThemeStyleRef.NONE);

        List<Integer> spids = new ArrayList<>();
        // Masks over each run of unlit lines; the first reaches the panel top, the last the last line
        int line = 1;
        while (line <= lineCount) {
            boolean on = lit.contains(line);
            int end = line;
            while (end + 1 <= lineCount && lit.contains(end + 1) == on) end++;
            long top = line == 1 ? panelTop : firstTop + (line - 1) * pitch;
            long bottom = end == lineCount ? linesBottom : firstTop + end * pitch;
            if (on && barColor != null) {
                spids.add(add(new ShapeGeometry(left, firstTop + (line - 1) * pitch, com.excudo.core.model.units.Emu.pixels(3).value(),
                    (end - line + 1) * pitch), "Bar", ShapeStyle.of(ShapeFill.solid(barColor), ShapeLine.noLine(),
                    ThemeStyleRef.NONE)));
            } else if (!on && bottom > top) {
                spids.add(add(new ShapeGeometry(left, top, width, bottom - top), "Dim", mask));
            }
            line = end + 1;
        }
        if (spids.isEmpty()) throw new IllegalArgumentException("nothing to draw for lines " + lines);

        String tag = TAG_PREFIX;
        int step;
        if (spids.size() == 1) {
            step = spids.get(0);
        } else {
            step = orchestrator.groupShapes(slideNumber, spids).getData()
                .orElseThrow(() -> new IllegalStateException("couldn't group the highlight"));
            done.add(new UndoOnly(() -> orchestrator.removeShape(slideNumber, step)));
        }
        check(orchestrator.updateShapeName(slideNumber, step, tag));
        return step;
    }

    private int add(ShapeGeometry geometry, String name, ShapeStyle style) {
        ExecutionResult<Integer> r = orchestrator.addShape(slideNumber, SlideShape.ShapeType.RECTANGLE,
            geometry, "", name, style);
        int spid = r.getData().orElseThrow(() -> new IllegalStateException("couldn't add the " + name + ": "
            + r.getMessage()));
        done.add(new UndoOnly(() -> orchestrator.removeShape(slideNumber, spid)));
        return spid;
    }

    /** Fade a step in or out; returns the animation's id. */
    private Integer animate(int spid, String direction, String when, Integer withId) {
        Map<String, String> params = new java.util.HashMap<>();
        params.put(AnimationBinding.PARAM_DURATION_MS, String.valueOf(durationMs));
        if (withId != null) params.put(AnimationBinding.PARAM_WITH_ANIMATION_ID, String.valueOf(withId));
        AddAnimationCommand fade = new AddAnimationCommand(slideNumber, spid, "fade", direction, when, when,
            orchestrator, null, params);
        fade.execute();
        done.add(fade);
        if (fade.getTimingNodeId() == null) throw new IllegalStateException("the fade wasn't added");
        return fade.getTimingNodeId();
    }

    /**
     * Where a code box's lines are: from the line numbers' left edge across to
     * the code's right, down from the code panel's top. Steps are drawn from it.
     */
    record Lines(long left, long top, long width, SlideShape code) {
        /** A box's lines, or null if it has lost a panel. */
        static Lines of(ShapeRegistry registry, int box) {
            SlideShape code = null, gutter = null;
            for (SlideShape s : registry.getAllShapes()) {
                if (registry.getParentSpid(s.getSpid()) != box) continue;
                if ("Code".equals(s.getName())) code = s;
                if ("LineNumbers".equals(s.getName())) gutter = s;
            }
            if (code == null || gutter == null || code.getGeometry() == null || gutter.getGeometry() == null) return null;
            ShapeGeometry g = code.getGeometry();
            long left = gutter.getGeometry().getX();
            return new Lines(left, g.getY(), g.getX() + g.getWidth() - left, code);
        }

        /** Whether the lines are in the same place and as wide. */
        boolean sameAs(Lines other) {
            return left == other.left && top == other.top && width == other.width;
        }
    }

    /** The box's most recent step, if any: the last step in the shape list that lies on the box. */
    private Integer latestStep(ShapeRegistry registry, ShapeGeometry box) {
        List<SlideShape> steps = stepsOn(registry, box);
        return steps.isEmpty() ? null : steps.get(steps.size() - 1).getSpid();
    }

    /** The steps lying on a box, in the order of the shape list. */
    static List<SlideShape> stepsOn(ShapeRegistry registry, ShapeGeometry box) {
        List<SlideShape> steps = new ArrayList<>();
        for (SlideShape s : registry.getAllShapes()) {
            if (!TAG_PREFIX.equals(s.getName()) || s.getGeometry() == null) continue;
            ShapeGeometry g = s.getGeometry();
            long slack = com.excudo.core.model.units.Emu.points(1).value(); // rounding in group transforms
            boolean on = g.getX() >= box.getX() - slack && g.getY() >= box.getY() - slack
                && g.getX() + g.getWidth() <= box.getX() + box.getWidth() + slack
                && g.getY() + g.getHeight() <= box.getY() + box.getHeight() + slack;
            if (on) steps.add(s);
        }
        return steps;
    }

    static TreeSet<Integer> parseLines(String spec, int lineCount) {
        TreeSet<Integer> lines = new TreeSet<>();
        for (String part : spec.split(",")) {
            String p = part.trim().replace('–', '-');
            if (p.isEmpty()) continue;
            String[] ends = p.split("-");
            try {
                int from = Integer.parseInt(ends[0].trim());
                int to = ends.length > 1 ? Integer.parseInt(ends[1].trim()) : from;
                if (from < 1 || to > lineCount || from > to) {
                    throw new IllegalArgumentException("lines " + p + " aren't within 1-" + lineCount);
                }
                for (int i = from; i <= to; i++) lines.add(i);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("lines must look like 4, 6-12 or 3,9-10, not '" + spec + "'");
            }
        }
        if (lines.isEmpty()) throw new IllegalArgumentException("no lines given");
        return lines;
    }

    private static FontSize firstFontSize(Element panel) {
        NodeList rprs = panel.getElementsByTagNameNS("*", "rPr");
        for (int i = 0; i < rprs.getLength(); i++) {
            FontSize sz = FontSize.ooxml(((Element) rprs.item(i)).getAttribute("sz"));
            if (sz != null) return sz;
        }
        return FontSize.points(12);
    }

    private static long topInset(Element panel) {
        NodeList bodies = panel.getElementsByTagNameNS("*", "bodyPr");
        if (bodies.getLength() == 0) return 45720;
        String tIns = ((Element) bodies.item(0)).getAttribute("tIns");
        return tIns.isEmpty() ? 45720 : Long.parseLong(tIns);
    }

    private static void check(ExecutionResult<?> r) {
        if (r == null || !r.isSuccess()) throw new IllegalStateException(r == null ? "failed" : r.getMessage());
    }

    private void rollback() {
        for (int i = done.size() - 1; i >= 0; i--) {
            try {
                done.get(i).undo();
            } catch (RuntimeException ignored) {
                // Best effort: the original failure is what the caller should see
            }
        }
        done.clear();
        stepSpid = null;
    }

    private void revert() {
        rollback();
        notes.clear();
    }

    @Override
    public String getDescription() {
        return "Highlight lines " + lines + " of code box " + boxSpid + " on slide " + slideNumber;
    }

    @Override
    public List<Integer> getCreatedSpids() {
        return stepSpid == null ? List.of() : List.of(stepSpid);
    }

    @Override
    public List<String> getNotes() {
        return List.copyOf(notes);
    }

    /** A step that's only ever undone (shapes this command added). */
    private record UndoOnly(Runnable action) implements Command {
        public void execute() {}
        public void undo() { action.run(); }
        public boolean canUndo() { return true; }
        public boolean isExecuted() { return true; }
        public String getDescription() { return "undo step"; }
    }
}
