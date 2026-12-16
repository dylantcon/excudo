package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.AnimationParameterRequirement;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.CreatesShapes;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.commands.ShapeCommandFactory;
import com.excudo.core.geometry.UnitParser;
import com.excudo.core.metrics.LayoutValidator;
import com.excudo.core.model.AnimationBinding;
import com.excudo.core.model.ShapeFill;
import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.model.ShapeLine;
import com.excudo.core.model.ShapeStyle;
import com.excudo.core.model.SlideShape;
import com.excudo.core.model.ThemeStyleRef;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.results.ExecutionResult;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Something flowing along a line: dots that travel a connector one after
 * another, on a loop.
 *
 * <p>PowerPoint can't animate a dashed line's offset, so a flow is drawn
 * as small dots, each appearing at the line's start and travelling it, an
 * even share of the trip apart, repeating. With bothWays every other dot
 * runs from the end to the start.
 */
public class FlowAlongCommand implements Command, CreatesShapes, ReportsNotes {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    static final Parameter<Integer> LINE = Parameter.ofInt("line")
        .spid().description("The connector or line to flow along").llmName("targetSpid").required().build();
    static final Parameter<Integer> DOTS = Parameter.ofInt("dots")
        .description("How many dots are on the line at once (default 3)").defaultValue("3").build();
    static final Parameter<Long> SIZE = Parameter.ofUnit("size")
        .description("Dot diameter (default 8px)").required(false).build();
    static final Parameter<String> COLOR = Parameter.ofString("color", ShapeCommandFactory::normalizeColor)
        .description("Dot colour (default 58A6FF)").required(false).build();
    static final Parameter<Integer> DURATION = Parameter.ofInt("duration")
        .description("How long one dot takes to travel the line, in milliseconds (default 1500)")
        .llmName("durationMs").defaultValue("1500").build();
    static final Parameter<String> REPEAT = Parameter.ofString("repeat")
        .description("Trips each dot makes: a number, or until-end (default) to flow until the slide ends")
        .defaultValue("until-end").build();
    static final Parameter<Boolean> BOTH_WAYS = Parameter.ofBool("bothWays")
        .description("Every other dot runs from the end to the start").llmName("bothWays").required(false).build();
    static final Parameter<String> TRIGGER = Parameter.ofString("trigger")
        .description("When the flow starts: on-click (default), with-previous (as the slide's first animation, "
            + "when it opens) or after-previous")
        .validValues("on-click", "with-previous", "after-previous").defaultValue("on-click").build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Make dots flow along a connector")
        .llmEnabled(true)
        .llmDescription("Show something flowing along a connector or line: dots travel it one after another, "
            + "on a loop (PowerPoint can't animate a dashed line, so this is how a flow is drawn). bothWays "
            + "sends every other dot back the other way. The result names the first effect's id, to start "
            + "other effects with it via add-animation withAnimationId.")
        .parameter(SLIDE).parameter(LINE).parameter(DOTS).parameter(SIZE).parameter(COLOR)
        .parameter(DURATION).parameter(REPEAT).parameter(BOTH_WAYS).parameter(TRIGGER)
        .example("flow-along 2 9")
        .example("flow-along 2 9 --dots 4 --bothWays true --trigger with-previous")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(FlowAlongCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new FlowAlongCommand(p.get(SLIDE), p.get(LINE), p.get(DOTS),
            p.opt(SIZE).orElse(com.excudo.core.model.units.Emu.pixels(8).value()), p.opt(COLOR).orElse("58A6FF"),
            p.get(DURATION), p.get(REPEAT), p.opt(BOTH_WAYS).orElse(false), p.get(TRIGGER), ctx.orchestrator());
    }

    private final int slideNumber;
    private final int lineSpid;
    private final int dots;
    private final long size;
    private final String color;
    private final int durationMs;
    private final String repeat;
    private final boolean bothWays;
    private final String trigger;
    private final PPTXOrchestrator orchestrator;

    private final List<Command> done = new ArrayList<>();
    private final List<Integer> dotSpids = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private boolean executed;

    public FlowAlongCommand(int slideNumber, int lineSpid, int dots, long size, String color, int durationMs,
                            String repeat, boolean bothWays, String trigger, PPTXOrchestrator orchestrator) {
        if (dots < 1 || dots > 12) throw new IllegalArgumentException("dots must be 1 to 12");
        if (size <= 0) throw new IllegalArgumentException("size must be above 0");
        if (durationMs < 100) throw new IllegalArgumentException("durationMs must be at least 100");
        this.slideNumber = slideNumber;
        this.lineSpid = lineSpid;
        this.dots = dots;
        this.size = size;
        this.color = color;
        this.durationMs = durationMs;
        this.repeat = repeat;
        this.bothWays = bothWays;
        this.trigger = trigger;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            String with = AnimationParameterRequirement.TRIGGER_WITH_PREVIOUS;
            Integer first = null, last = null;
            for (int i = 0; i < dots; i++) {
                boolean back = bothWays && i % 2 == 1;
                double[] at = MotionPaths.lineStart(orchestrator, slideNumber, lineSpid, back);
                int dot = addDot(at);
                String path = MotionPaths.travel(orchestrator, slideNumber, dot, null, lineSpid, back);
                // Each dot appears as it sets off, an even share of the trip after the one before
                int delay = (int) Math.round((double) durationMs * i / dots);
                last = animate(dot, "appear", "in", i == 0 ? trigger : with, delay, last, Map.of());
                if (first == null) first = last;
                Map<String, String> travel = new HashMap<>();
                travel.put(AnimationBinding.PARAM_MOTION_PATH, path);
                travel.put(AnimationBinding.PARAM_DURATION_MS, String.valueOf(durationMs));
                travel.put(AddAnimationCommand.PARAM_REPEAT, repeatCount());
                travel.put(AnimationBinding.PARAM_LINEAR, "true"); // a steady flow, not easing at each end
                last = animate(dot, "motion-custom", "in", with, delay, last, travel);
            }
            notes.add("NOTE: flow-along: " + dots + " dots (SPIDs " + dotSpids.get(0) + "-"
                + dotSpids.get(dotSpids.size() - 1) + "); its first effect is animation id " + first
                + ": start other effects with it via withAnimationId " + first + ".");
            executed = true;
        } catch (CommandExecutionException e) {
            rollback();
            throw e;
        } catch (RuntimeException e) {
            rollback();
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    private String repeatCount() {
        String v = repeat.trim().toLowerCase();
        if (v.equals("until-end") || v.equals("forever")) return "-1";
        try {
            int n = Integer.parseInt(v);
            if (n < 1) throw new NumberFormatException();
            return String.valueOf(n);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("repeat must be a number of trips or until-end, not '" + repeat + "'");
        }
    }

    private int addDot(double[] centre) {
        ShapeGeometry g = new ShapeGeometry(Math.round(centre[0] - size / 2.0), Math.round(centre[1] - size / 2.0),
            size, size, 0);
        ShapeStyle style = ShapeStyle.of(ShapeFill.solid(color), ShapeLine.noLine(), ThemeStyleRef.NONE);
        ExecutionResult<Integer> r = orchestrator.addShape(slideNumber, SlideShape.ShapeType.ELLIPSE, g, "",
            LayoutValidator.FLOW_TAG, style);
        int spid = r.getData().orElseThrow(() -> new IllegalStateException("couldn't add a dot: " + r.getMessage()));
        done.add(new UndoOnly(() -> orchestrator.removeShape(slideNumber, spid)));
        dotSpids.add(spid);
        return spid;
    }

    private Integer animate(int spid, String type, String direction, String when, int delayMs, Integer after,
                            Map<String, String> extra) {
        Map<String, String> params = new HashMap<>(extra);
        params.putIfAbsent(AnimationBinding.PARAM_DURATION_MS, "1");
        params.put(AnimationBinding.PARAM_DELAY_MS, String.valueOf(delayMs));
        if (after != null) params.put(AnimationBinding.PARAM_WITH_ANIMATION_ID, String.valueOf(after));
        AddAnimationCommand effect = new AddAnimationCommand(slideNumber, spid, type, direction, when, when,
            orchestrator, null, params);
        effect.execute();
        done.add(effect);
        if (effect.getTimingNodeId() == null) throw new IllegalStateException("an effect wasn't added");
        return effect.getTimingNodeId();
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
        dotSpids.clear();
    }

    @Override
    public void undo() {
        if (!executed) throw new CommandExecutionException(getDescription(), "undo", "Not executed");
        rollback();
        notes.clear();
        executed = false;
    }

    @Override
    public boolean canUndo() { return executed; }

    @Override
    public boolean isExecuted() { return executed; }

    @Override
    public String getDescription() {
        return "Flow along SPID " + lineSpid + " on slide " + slideNumber;
    }

    @Override
    public List<Integer> getCreatedSpids() {
        return List.copyOf(dotSpids);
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
