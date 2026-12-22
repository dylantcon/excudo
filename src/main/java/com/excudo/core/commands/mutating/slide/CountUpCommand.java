package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.commands.AnimationParameterRequirement;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.CreatesShapes;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.model.AnimationBinding;
import com.excudo.core.model.ShapeRegistry;
import com.excudo.core.model.SlideShape;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.results.ExecutionResult;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Make a number in a text shape count up to its value.
 *
 * <p>PowerPoint has no counter effect, so the count is frames: copies of the
 * shape showing the values on the way, shown and hidden in turn on a fixed
 * time step, then the shape itself appears. The frames wait below the slide,
 * so a still view shows only the number, and are all brought onto it, still
 * hidden, just before the count.
 * The values follow the easing (ease-out: big jumps first, settling on the
 * value). Every frame keeps the shape's formatting; only the digits change.
 */
public class CountUpCommand extends AbstractCommand implements CreatesShapes, ReportsNotes {

    /** A frame's name, so layout checks know it lies on its numeral by design. */
    public static final String TAG_PREFIX = com.excudo.core.metrics.LayoutValidator.COUNT_UP_TAG;

    /** A number as people write it: 687, 3,387, 12.5, 1,204.75. */
    private static final Pattern NUMBER = Pattern.compile("\\d{1,3}(?:,\\d{3})+(?:\\.\\d+)?|\\d+(?:\\.\\d+)?");
    private static final int MAX_FRAMES = 40;

    /**
     * How long before the count the frames are moved onto the number. Moved as they
     * appeared, they could be seen on the way: PowerPoint may repaint during a move, however short.
     */
    private static final int LEAD_MS = 100;

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    static final Parameter<Integer> SPID = Parameter.ofInt("spid")
        .spid().description("Text shape holding the number, already showing its final value")
        .llmName("targetSpid").required().build();
    static final Parameter<Double> FROM = Parameter.ofDouble("from")
        .description("Value to count from (default 0)").defaultValue("0").build();
    static final Parameter<Integer> DURATION = Parameter.ofInt("duration")
        .description("How long the count takes, in milliseconds (default 1200)")
        .llmName("durationMs").defaultValue("1200").build();
    static final Parameter<Integer> DELAY = Parameter.ofInt("delay")
        .description("Wait before counting, in milliseconds (default 0)")
        .llmName("delayMs").defaultValue("0").build();
    static final Parameter<Integer> FRAMES = Parameter.ofInt("frames")
        .description("Values shown on the way (default 15, at most " + MAX_FRAMES + "); more is smoother, "
            + "and adds a shape and two effects each")
        .defaultValue("15").build();
    static final Parameter<String> EASING = Parameter.ofString("easing")
        .description("ease-out (default): fast, then settling on the value; linear: even steps")
        .validValues("ease-out", "linear").defaultValue("ease-out").build();
    static final Parameter<String> TRIGGER = Parameter.ofString("trigger")
        .description("When the count starts: with-previous (default; as the slide's first animation it "
            + "starts when the slide opens), on-click, or after-previous")
        .validValues("with-previous", "on-click", "after-previous").defaultValue("with-previous").build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Count a number up to its value")
        .llmEnabled(true)
        .llmDescription("Animate a number counting up to the value a text shape shows (687, 3,387, $1.2M, 99.9%): "
            + "write the final value in the shape first. Text around the number stays as it is. Adds frames "
            + "(copies stacked on the shape) and their effects; the result names the first effect's id, to "
            + "start other effects with it via add-animation withAnimationId.")
        .parameter(SLIDE).parameter(SPID).parameter(FROM).parameter(DURATION).parameter(DELAY)
        .parameter(FRAMES).parameter(EASING).parameter(TRIGGER)
        .example("count-up 3 7")
        .example("count-up 3 7 --duration 2000 --trigger on-click")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(CountUpCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new CountUpCommand(p.get(SLIDE), p.get(SPID), p.get(FROM), p.get(DURATION), p.get(DELAY),
            p.get(FRAMES), p.get(EASING), p.get(TRIGGER), ctx.orchestrator());
    }

    private final int slideNumber;
    private final int spid;
    private final double from;
    private final int durationMs;
    private final int delayMs;
    private final int frames;
    private final boolean easeOut;
    private final String trigger;
    private final PPTXOrchestrator orchestrator;

    private final List<Command> done = new ArrayList<>();
    private final List<Integer> frameSpids = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();

    public CountUpCommand(int slideNumber, int spid, double from, int durationMs, int delayMs, int frames,
                          String easing, String trigger, PPTXOrchestrator orchestrator) {
        if (durationMs < 100) throw new IllegalArgumentException("durationMs must be at least 100");
        if (delayMs < 0) throw new IllegalArgumentException("delayMs can't be negative");
        if (frames < 2 || frames > MAX_FRAMES) {
            throw new IllegalArgumentException("frames must be 2 to " + MAX_FRAMES);
        }
        this.slideNumber = slideNumber;
        this.spid = spid;
        this.from = from;
        this.durationMs = durationMs;
        this.delayMs = delayMs;
        this.frames = frames;
        this.easeOut = !"linear".equals(easing);
        this.trigger = trigger;
        this.orchestrator = orchestrator;
    }

    /** The number in a shape's text and how it's written. */
    record Numeral(String text, int start, int end, BigDecimal value, boolean grouped, int decimals) {

        static Numeral in(String text) {
            Matcher m = NUMBER.matcher(text);
            if (!m.find()) return null;
            String digits = m.group();
            int dot = digits.indexOf('.');
            return new Numeral(text, m.start(), m.end(), new BigDecimal(digits.replace(",", "")),
                digits.contains(","), dot < 0 ? 0 : digits.length() - dot - 1);
        }

        String format(BigDecimal v) {
            DecimalFormat f = new DecimalFormat(grouped ? "#,##0" : "0", DecimalFormatSymbols.getInstance(Locale.US));
            f.setMinimumFractionDigits(decimals);
            f.setMaximumFractionDigits(decimals);
            f.setRoundingMode(RoundingMode.HALF_UP);
            return f.format(v);
        }
    }

    /** The values the frames show, in order, each different from the one before and from the end value. */
    List<String> frameValues(Numeral n) {
        List<String> values = new ArrayList<>();
        String last = n.format(n.value());
        double to = n.value().doubleValue();
        for (int k = 0; k < frames; k++) {
            double t = (double) k / frames;
            double eased = easeOut ? 1 - Math.pow(1 - t, 3) : t;
            String v = n.format(BigDecimal.valueOf(from + (to - from) * eased));
            boolean repeat = !values.isEmpty() && values.get(values.size() - 1).equals(v);
            if (!repeat && !v.equals(last)) values.add(v);
        }
        return values;
    }

    @Override
    protected Undo apply() throws Exception {
        try {
            ShapeRegistry registry = orchestrator.getShapeRegistry(slideNumber).getData()
                .orElseThrow(() -> new IllegalArgumentException("Slide " + slideNumber + " not found"));
            SlideShape shape = registry.getShape(spid);
            if (shape == null) throw new IllegalArgumentException("No shape with SPID " + spid + " on slide " + slideNumber);
            if (shape.getType() == SlideShape.ShapeType.GROUP) {
                throw new IllegalArgumentException("SPID " + spid + " is a group: pass the text shape holding the number");
            }
            List<Element> texts = textNodes(shape.getXmlElement());
            Element holder = null;
            Numeral numeral = null;
            for (Element t : texts) {
                numeral = Numeral.in(t.getTextContent());
                if (numeral != null) {
                    holder = t;
                    break;
                }
            }
            if (numeral == null) {
                throw new IllegalArgumentException("SPID " + spid + " has no number in its text: write the final value first");
            }
            int holderIndex = texts.indexOf(holder);
            List<String> values = frameValues(numeral);
            if (values.isEmpty()) {
                throw new IllegalArgumentException("nothing to count: from " + numeral.format(BigDecimal.valueOf(from))
                    + " to " + numeral.format(numeral.value()) + " is no change");
            }

            // Every frame shows for the same time, each starting where the one before
            // it ends; the shape itself appears as the last goes, at durationMs
            double step = (double) durationMs / values.size();
            // Each effect goes right after the one before, so the click lists them in time order
            String with = AnimationParameterRequirement.TRIGGER_WITH_PREVIOUS;
            Integer first = null, last = null;
            for (String value : values) addFrame(shape, holderIndex, numeral, value);
            int movedAt = Math.max(0, delayMs - LEAD_MS), start = movedAt + LEAD_MS;
            for (int k = 0; k < values.size(); k++) {
                last = animate(frameSpids.get(k), "in", k == 0 ? trigger : with, start + (int) Math.round(k * step), last);
                if (first == null) first = last;
                last = animate(frameSpids.get(k), "out", with, start + (int) Math.round((k + 1) * step), last);
            }
            last = animate(spid, "in", with, start + (int) Math.round(values.size() * step), last);
            // The moves play first but are listed last: a shape is hidden from the
            // start only if the first of its effects in the list brings it in
            for (int frame : frameSpids) last = bringIn(frame, movedAt, last);

            notes.add("NOTE: count-up: " + values.size() + " frames from " + values.get(0) + " to "
                + numeral.format(numeral.value()) + " (SPIDs " + frameSpids.get(0) + "-"
                + frameSpids.get(frameSpids.size() - 1) + "); its first effect is animation id " + first
                + ": start other effects with it via withAnimationId " + first + ".");
        } catch (CommandExecutionException e) {
            rollback();
            throw e;
        } catch (RuntimeException e) {
            rollback();
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
        return this::revert;
    }

    /** A copy of the shape on top of it showing {@code value}; its SPID. */
    private int addFrame(SlideShape shape, int holderIndex, Numeral numeral, String value) {
        ExecutionResult<Integer> r = orchestrator.duplicateShape(slideNumber, spid, 0, 0);
        int frame = r.getData().orElseThrow(() -> new IllegalStateException("couldn't copy SPID " + spid
            + ": " + r.getMessage()));
        done.add(new UndoOnly(() -> orchestrator.removeShape(slideNumber, frame)));
        frameSpids.add(frame);

        SlideShape copy = orchestrator.getShapeRegistry(slideNumber).getData()
            .map(reg -> reg.getShape(frame)).orElse(null);
        if (copy == null || copy.getXmlElement() == null) throw new IllegalStateException("the copy of SPID " + spid + " is missing");
        Element xml = (Element) copy.getXmlElement().cloneNode(true);
        Element text = textNodes(xml).get(holderIndex);
        String t = numeral.text();
        text.setTextContent(t.substring(0, numeral.start()) + value + t.substring(numeral.end()));
        NodeList names = xml.getElementsByTagNameNS("*", "cNvPr");
        if (names.getLength() > 0) ((Element) names.item(0)).setAttribute("name", TAG_PREFIX);
        park(xml);
        check(orchestrator.restoreShape(slideNumber, xml));
        tuckUnder(frame);
        return frame;
    }

    /**
     * Put a frame well below the slide, by its own stored offset (which in a
     * group is in the group's coordinates, not the slide's). A still view (a
     * thumbnail, a PDF, a printout) draws every shape whatever its animation,
     * so frames left on the number were all drawn on top of it. Off the slide
     * they aren't drawn; in playback they're brought in before the count.
     *
     * <p>Two slides down from the number: moving the number, or the group
     * it's in, anywhere on the slide leaves its frames off it.
     */
    private void park(Element frameXml) {
        Element off = com.excudo.core.utils.Dom.descendant(com.excudo.core.utils.Dom.descendant(frameXml, "xfrm"), "off");
        if (off == null) throw new IllegalStateException("a frame has no position to park");
        long y = Long.parseLong(off.getAttribute("y"));
        off.setAttribute("y", String.valueOf(y + 2 * MotionPaths.slideSize(orchestrator).height()));
    }

    /** Move a parked frame onto the number, in an instant, {@code atMs} into the count; returns the effect's id. */
    private Integer bringIn(int frame, int atMs, Integer withId) {
        String with = AnimationParameterRequirement.TRIGGER_WITH_PREVIOUS;
        Map<String, String> params = new HashMap<>();
        params.put(AnimationBinding.PARAM_DELAY_MS, String.valueOf(atMs));
        params.put(AnimationBinding.PARAM_DURATION_MS, "1");
        params.put(AnimationBinding.PARAM_LINEAR, "true");
        params.put(AnimationBinding.PARAM_WITH_ANIMATION_ID, String.valueOf(withId));
        params.put(AnimationBinding.PARAM_MOTION_PATH, MotionPaths.travel(orchestrator, slideNumber, frame, spid, null, false));
        AddAnimationCommand move = new AddAnimationCommand(slideNumber, frame,
            com.excudo.core.model.AnimationType.MOTION_CUSTOM.getUserFriendlyName(), "in", with, with,
            orchestrator, null, params);
        move.execute();
        done.add(move);
        if (move.getTimingNodeId() == null) throw new IllegalStateException("a frame's move wasn't added");
        return move.getTimingNodeId();
    }

    /**
     * Move a new frame (on top of the shape's siblings) to just under the shape. In
     * playback the shape is hidden until the count ends, so this changes
     * nothing there; a still view (a thumbnail, a PDF, render_slide) shows
     * the shape's real value instead of the last frame's.
     */
    private void tuckUnder(int frame) {
        // Counted among their siblings: the slide's whole list has what's inside
        // groups too, and stepping back that far put frames behind everything
        int own = StackPosition.indexOf(orchestrator, slideNumber, spid);
        if (own < 0) throw new IllegalStateException("SPID " + spid + " isn't on the slide any more");
        for (int at = StackPosition.indexOf(orchestrator, slideNumber, frame); at > own; at--) {
            check(orchestrator.reorderShape(slideNumber, frame, "SEND_BACKWARD"));
        }
    }

    /** Appear or vanish at {@code atMs} into the count; returns the effect's id. */
    private Integer animate(int target, String direction, String when, int atMs, Integer withId) {
        Map<String, String> params = new HashMap<>();
        params.put(AnimationBinding.PARAM_DELAY_MS, String.valueOf(atMs));
        if (withId != null) params.put(AnimationBinding.PARAM_WITH_ANIMATION_ID, String.valueOf(withId));
        AddAnimationCommand effect = new AddAnimationCommand(slideNumber, target, "appear", direction, when, when,
            orchestrator, null, params);
        effect.execute();
        done.add(effect);
        if (effect.getTimingNodeId() == null) throw new IllegalStateException("an effect wasn't added");
        return effect.getTimingNodeId();
    }

    private static List<Element> textNodes(Element shape) {
        List<Element> out = new ArrayList<>();
        if (shape == null) return out;
        NodeList ts = shape.getElementsByTagNameNS("*", "t");
        for (int i = 0; i < ts.getLength(); i++) {
            Element t = (Element) ts.item(i);
            if ("r".equals(t.getParentNode().getLocalName())) out.add(t);
        }
        return out;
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
        frameSpids.clear();
    }

    private void revert() {
        rollback();
        notes.clear();
    }

    @Override
    public String getDescription() {
        return "Count up SPID " + spid + " on slide " + slideNumber;
    }

    @Override
    public List<Integer> getCreatedSpids() {
        return List.copyOf(frameSpids);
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
