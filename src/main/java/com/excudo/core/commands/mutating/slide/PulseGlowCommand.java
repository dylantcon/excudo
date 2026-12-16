package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.AnimationParameterRequirement;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.CreatesShapes;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.metrics.LayoutValidator;
import com.excudo.core.model.AnimationBinding;
import com.excudo.core.model.SlideShape;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Make a shape glow on a click: PowerPoint can't animate a glow, so a copy
 * of the shape with the glow (set-glow) sits directly behind it, hidden,
 * and fades in, then back out unless it should stay lit. The copy is named
 * {@link LayoutValidator#GLOW_TAG} so layout checks know it overlaps by
 * design.
 */
public class PulseGlowCommand implements Command, CreatesShapes, ReportsNotes {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide the shape is on").llmName("slideNumber").required().build();
    static final Parameter<Integer> TARGET = Parameter.ofInt("spid")
        .spid().description("The shape (or group) to glow").llmName("targetSpid").required().build();
    static final Parameter<String> COLOR = Parameter.ofString("color")
        .description("Glow colour: hex (58A6FF) or a theme colour (accent1)").required().build();
    static final Parameter<Long> RADIUS = Parameter.ofUnit("radius")
        .description("How far the glow reaches (default 10pt)").required(false).build();
    static final Parameter<Integer> OPACITY = Parameter.ofInt("opacity")
        .description("How strong, in percent (default 80)").required(false).build();
    static final Parameter<Boolean> STAY = Parameter.ofBool("stay")
        .description("Stay lit instead of fading back out (default false: a brief pulse)").required(false).build();
    static final Parameter<Integer> DURATION = Parameter.ofInt("duration")
        .description("Milliseconds to fade in (default 300); fading out takes twice as long").required(false).build();
    static final Parameter<Integer> HOLD = Parameter.ofInt("hold")
        .description("Milliseconds it stays lit before fading out (default 300)").required(false).build();
    static final Parameter<Integer> DELAY = Parameter.ofInt("delay")
        .description("Milliseconds to wait after the trigger before it starts (default 0)").llmName("delayMs")
        .required(false).build();
    static final Parameter<String> TRIGGER = Parameter.ofString("trigger")
        .description("When it glows: on-click (default), with-previous or after-previous")
        .validValues("on-click", "with-previous", "after-previous").defaultValue("on-click").build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Make a shape glow on a click, briefly or to stay lit")
        .llmEnabled(true)
        .llmDescription("A shape (or a line, or a group) glows on a click: by default a brief pulse that fades in "
            + "and back out ('the locked slots glow briefly'); stay true keeps it lit ('the Concurrency bin glows'). "
            + "For a pulse sweeping across several shapes, pulse each with trigger after-previous (or with-previous "
            + "and rising delayMs). For a glow that's always there, use set-glow.")
        .parameter(SLIDE).parameter(TARGET).parameter(COLOR).parameter(RADIUS).parameter(OPACITY).parameter(STAY)
        .parameter(DURATION).parameter(HOLD).parameter(DELAY).parameter(TRIGGER)
        .example("pulse-glow 1 5 58A6FF")
        .example("pulse-glow 1 5 3FB950 --stay true")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(PulseGlowCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new PulseGlowCommand(p.get(SLIDE), p.get(TARGET), p.get(COLOR), p.opt(RADIUS).orElse(null),
            p.opt(OPACITY).orElse(80), p.opt(STAY).orElse(false), p.opt(DURATION).orElse(300),
            p.opt(HOLD).orElse(300), p.opt(DELAY).orElse(0), p.get(TRIGGER), ctx.orchestrator());
    }

    private final int slideNumber;
    private final int spid;
    private final String color;
    private final Long radius;
    private final int opacity;
    private final boolean stay;
    private final int durationMs;
    private final int holdMs;
    private final int delayMs;
    private final String trigger;
    private final PPTXOrchestrator orchestrator;
    private final List<Command> done = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private Integer copy;
    private boolean executed;

    public PulseGlowCommand(int slideNumber, int spid, String color, Long radius, int opacity, boolean stay,
                            int durationMs, int holdMs, int delayMs, String trigger, PPTXOrchestrator orchestrator) {
        this.slideNumber = slideNumber;
        this.spid = spid;
        this.color = color;
        this.radius = radius == null ? 10 * com.excudo.core.model.units.Emu.PER_POINT : radius;
        this.opacity = opacity;
        this.stay = stay;
        this.durationMs = durationMs;
        this.holdMs = holdMs;
        this.delayMs = delayMs;
        this.trigger = trigger == null ? AnimationParameterRequirement.TRIGGER_ON_CLICK : trigger;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            if (durationMs < 1 || holdMs < 0 || delayMs < 0) {
                throw new IllegalArgumentException("duration must be above 0, and hold and delay 0 or more");
            }
            Element target = element(spid);
            if (target == null) throw new IllegalArgumentException("No shape with SPID " + spid + " on slide " + slideNumber);

            // The copy, in the same place, with nothing of the original's identity
            DuplicateShapeCommand dup = new DuplicateShapeCommand(slideNumber, spid, 0, 0, orchestrator);
            dup.execute();
            done.add(dup);
            copy = dup.getNewSpid();
            Element copyXml = element(copy);
            stripTags(copyXml);
            var renamed = orchestrator.updateShapeName(slideNumber, copy, LayoutValidator.GLOW_TAG + " " + spid);
            if (renamed == null || !renamed.isSuccess()) throw new IllegalStateException("couldn't name the glow");

            // Directly behind the shape (or the top-level group it's in), so only its glow shows
            Element top = target;
            while (top.getParentNode() instanceof Element p && "grpSp".equals(p.getLocalName())) top = p;
            int behind = StackPosition.indexOf(orchestrator, slideNumber, spidOf(top));
            var moved = StackPosition.moveTo(orchestrator, slideNumber, copy, behind);
            if (!moved.isSuccess()) throw new IllegalStateException("couldn't put the glow behind: " + moved.getMessage());

            SetGlowCommand glow = new SetGlowCommand(slideNumber, copy, color, radius, opacity, orchestrator);
            glow.execute();
            done.add(glow);

            Integer first = animate("fade", "in", trigger, delayMs, durationMs, null);
            if (!stay) {
                animate("fade", "out", AnimationParameterRequirement.TRIGGER_WITH_PREVIOUS,
                    delayMs + durationMs + holdMs, durationMs * 2, first);
            }
            notes.add("NOTE: pulse-glow: SPID " + spid + (stay ? " lights up" : " pulses") + " (the glow is SPID "
                + copy + ", behind it); its first effect is animation id " + first + ".");
            executed = true;
        } catch (CommandExecutionException e) {
            rollback();
            throw e;
        } catch (RuntimeException e) {
            rollback();
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    private Integer animate(String type, String direction, String when, int delay, int duration, Integer with) {
        Map<String, String> params = new HashMap<>();
        params.put(AnimationBinding.PARAM_DURATION_MS, String.valueOf(duration));
        params.put(AnimationBinding.PARAM_DELAY_MS, String.valueOf(delay));
        if (with != null) params.put(AnimationBinding.PARAM_WITH_ANIMATION_ID, String.valueOf(with));
        AddAnimationCommand effect = new AddAnimationCommand(slideNumber, copy, type, direction, when, when,
            orchestrator, null, params);
        effect.execute();
        done.add(effect);
        if (effect.getTimingNodeId() == null) throw new IllegalStateException("an effect wasn't added");
        return effect.getTimingNodeId();
    }

    /** A duplicate shares the original's tags part; the glow is no component instance and has no dim level. */
    private static void stripTags(Element shape) {
        if (shape == null) return;
        for (Node nv = shape.getFirstChild(); nv != null; nv = nv.getNextSibling()) {
            if (!(nv instanceof Element e) || e.getLocalName() == null || !e.getLocalName().startsWith("nv")) continue;
            for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (n instanceof Element nvPr && "nvPr".equals(nvPr.getLocalName())) {
                    for (Node c = nvPr.getFirstChild(); c != null; ) {
                        Node next = c.getNextSibling();
                        if (c instanceof Element ce && "custDataLst".equals(ce.getLocalName())) nvPr.removeChild(ce);
                        c = next;
                    }
                }
            }
        }
    }

    private Element element(int id) {
        return orchestrator.getShapeRegistry(slideNumber).getData()
            .map(r -> r.getShape(id)).map(SlideShape::getXmlElement).orElse(null);
    }

    private static int spidOf(Element shape) {
        org.w3c.dom.NodeList ids = shape.getElementsByTagNameNS("*", "cNvPr");
        return Integer.parseInt(((Element) ids.item(0)).getAttribute("id"));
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
        copy = null;
    }

    @Override
    public void undo() {
        if (!executed) throw new CommandExecutionException(getDescription(), "undo", "Not executed");
        rollback();
        notes.clear();
        executed = false;
    }

    @Override public boolean canUndo() { return executed; }
    @Override public boolean isExecuted() { return executed; }
    @Override public String getDescription() { return "Pulse a glow on SPID " + spid; }
    @Override public List<String> getNotes() { return List.copyOf(notes); }
    @Override public List<Integer> getCreatedSpids() { return copy == null ? List.of() : List.of(copy); }
}
