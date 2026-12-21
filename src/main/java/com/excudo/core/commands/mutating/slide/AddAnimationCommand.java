package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.commands.AnimationParameterRequirement;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.results.ExecutionResult;
import com.excudo.core.model.AnimationBinding;
import com.excudo.core.model.AnimationType;
import com.excudo.core.utils.ComponentLogger;
import com.excudo.core.utils.Logger;

import com.excudo.core.utils.FuzzyMatcher;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * GoF Command for adding animations to shapes.
 *
 * This command allows adding entrance/exit/emphasis animations to shapes with
 * undo capability by removing the added animation.
 *
 * <p>Self-registers via {@link com.excudo.core.commands.CommandClassRegistry}:
 * the canonical name {@code add-animation} derives from the class name. (The
 * legacy REPL/LLM name {@code add-animation} no longer resolves; payloads must
 * use {@code add-animation}.)
 */
public class AddAnimationCommand extends AbstractCommand {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    static final Parameter<Integer> SPID = Parameter.ofInt("spid")
        .spid().description("Shape ID to animate (must be valid existing SPID)")
        .llmName("targetSpid").required().build();
    static final Parameter<String> TYPE = Parameter.ofString("type")
        .description("Animation type (fade, fly, wipe, appear, split, zoom, motion-custom, etc.); "
            + "'draw' reveals a line or arrow from its start to its end; 'travel' moves a shape (toSpid, "
            + "alongSpid); 'shake' shakes it (amplitude, cycles)")
        .type(Parameter.ParameterType.ANIMATION_TYPE)
        .llmName("animationType").required().build();
    static final Parameter<String> DIRECTION = Parameter.ofString("direction")
        .description("Animation direction")
        .validValues("in", "out", "emphasis")
        .defaultValue("in").build();
    static final Parameter<String> TRIGGER = Parameter.ofString("trigger")
        .description("Animation trigger. As the slide's first animation, with-previous or "
            + "after-previous starts it when the slide opens, with no click")
        .validValues("on-click", "with-previous", "after-previous")
        .llmName("animationGroup")
        .defaultValue("on-click").build();
    static final Parameter<Integer> DURATION = Parameter.ofInt("duration")
        .description("Duration in milliseconds (e.g., 500 = 0.5 seconds). On transparency it is the time "
            + "the shape takes to dim, and without it the shape dims at once; either way it stays dim")
        .llmName("durationMs")
        .defaultValue("500").build();
    static final Parameter<Integer> DELAY = Parameter.ofInt("delay")
        .description("Delay before this animation starts, in milliseconds. Used with "
            + "with-previous to stagger effects (e.g. three shapes fading together with "
            + "delays 0/200/400 produces a wave instead of a simultaneous appear). "
            + "Default 0.")
        .llmName("delayMs")
        .defaultValue("0").build();
    static final Parameter<String> PATH = Parameter.ofString("path")
        .description("SVG-like motion path for motion-custom (e.g. 'M 0 0 L 0.25 0.25'), in fractions of the "
            + "slide. One that starts at 'M 0 0' moves the shape from where it is, after any earlier paths on it; "
            + "one that starts elsewhere is measured from where the shape is laid out, as PowerPoint reads it")
        .required(false).build();
    static final Parameter<Integer> PARAGRAPH_START = Parameter.ofInt("paragraphStart")
        .description("Start paragraph index (0-based) for paragraph-level targeting")
        .required(false).build();
    static final Parameter<Integer> PARAGRAPH_END = Parameter.ofInt("paragraphEnd")
        .description("End paragraph index (0-based, inclusive) for paragraph-level targeting. "
            + "A range wider than one paragraph is written as one effect per paragraph "
            + "(the rest with-previous), since PowerPoint can't play a single effect "
            + "over several paragraphs; each shows as its own row in get_slide_animations")
        .required(false).build();
    static final Parameter<Integer> TRANSPARENCY = Parameter.ofInt("transparency")
        .description("How see-through the transparency emphasis makes the shape, as a "
            + "percentage (25, 50, 75, 100): 25 leaves it 75% opaque, 100 makes it invisible. "
            + "Default 25.")
        .llmName("transparency")
        .validValues("25", "50", "75", "100")
        .required(false).build();

    static final Parameter<Integer> WITH_ANIMATION = Parameter.ofInt("withAnimationId")
        .description("Place this effect in the same click as the animation with this id "
            + "(the 'id' column of get_slide_animations; add-animation's result gives a new one's), right "
            + "after it: playing with it, or once it has finished when animationGroup is after-previous. "
            + "-1 names the effect added last, so a chain goes in one batch: each after the one before. "
            + "(Several effects all naming the same one each go right after it, the last sent first.) "
            + "Use to change what an existing click does without re-adding the slide.")
        .llmName("withAnimationId").required(false).build();
    static final Parameter<Integer> AFTER_ANIMATION = Parameter.ofInt("afterAnimationId")
        .description("Start a new click right after the click containing the animation with this id")
        .llmName("afterAnimationId").required(false).build();
    static final Parameter<Integer> BEFORE_ANIMATION = Parameter.ofInt("beforeAnimationId")
        .description("Start a new click right before the click containing the animation with this id")
        .llmName("beforeAnimationId").required(false).build();

    static final Parameter<String> EASING = Parameter.ofString("easing")
        .description("Speed curve: ease-out starts fast and settles (counters, things landing), "
            + "ease-in starts slow and speeds up (things leaving), ease-in-out does both "
            + "(moves between two places). Default linear.")
        .validValues(Easing.NAMES)
        .llmName("easing").required(false).build();
    static final Parameter<String> REPEAT = Parameter.ofString("repeat")
        .description("Play the effect this many times (2, 3, ...), or 'until-end' to keep "
            + "looping until the slide ends. Default once.")
        .llmName("repeat").required(false).build();
    static final Parameter<Boolean> AUTO_REVERSE = Parameter.ofBool("autoReverse")
        .description("Play forward, then backward, returning the shape to where it began "
            + "(each play takes twice durationMs).")
        .llmName("autoReverse").required(false).build();
    static final Parameter<String> TEXT_BY = Parameter.ofString("textBy")
        .description("Play over a text shape one letter or one word at a time; 'letter' with "
            + "appear is a typewriter.")
        .validValues("letter", "word")
        .llmName("textBy").required(false).build();
    static final Parameter<Integer> TEXT_DELAY = Parameter.ofInt("textDelayMs")
        .description("With textBy, ms between one letter or word and the next. Default 10% "
            + "of durationMs.")
        .llmName("textDelayMs").required(false).build();
    static final Parameter<Integer> DEGREES = Parameter.ofInt("degrees")
        .description("For spin: how far to turn, in degrees; negative turns counter-clockwise. "
            + "Default 360.")
        .llmName("degrees").required(false).build();
    static final Parameter<Integer> SCALE = Parameter.ofInt("scalePercent")
        .description("For grow-shrink and pulse: size to reach, as a percent of the "
            + "current size (150 grows by half, 80 shrinks). Default 150 for grow-shrink.")
        .llmName("scalePercent").required(false).build();
    static final Parameter<String> COLOR = Parameter.ofString("color")
        .description("For fill-color-change, line-color-change, font-color-change and "
            + "color-pulse: the color to change to, as hex (FF0000).")
        .llmName("color").required(false).build();

    static final Parameter<Boolean> REVERSE = Parameter.ofBool("reverse")
        .description("With alongSpid: travel the connector from its end to its start (an outline anticlockwise).")
        .llmName("reverse").required(false).build();
    static final Parameter<Long> AMPLITUDE = Parameter.ofUnit("amplitude")
        .description("For shake: how far each way (default 6px).")
        .llmName("amplitude").required(false).build();
    static final Parameter<Integer> CYCLES = Parameter.ofInt("cycles")
        .description("For shake: how many times side to side (default 3); durationMs is the whole shake.")
        .llmName("cycles").required(false).build();
    static final Parameter<Boolean> VERTICAL = Parameter.ofBool("vertical")
        .description("For shake: up and down instead of side to side.")
        .llmName("vertical").required(false).build();
    static final Parameter<Boolean> BOUNCE = Parameter.ofBool("bounce")
        .description("For fly-in and zoom entrances: overshoot and settle, as a drop that bounces or a "
            + "stamp that lands (zoom goes to 130% and back).")
        .llmName("bounce").required(false).build();
    static final Parameter<Integer> TO_SPID = Parameter.ofInt("toSpid")
        .description("For travel (or a motion type): move the shape in a straight line until its "
            + "centre is on this shape's centre.")
        .llmName("toSpid").required(false).build();
    static final Parameter<Integer> ALONG_SPID = Parameter.ofInt("alongSpid")
        .description("For travel (or a motion type): move the shape's centre along this connector "
            + "or line from its start to its end, bends and curves included; or once around "
            + "this shape's outline, clockwise, if it isn't a line. The shape jumps to the "
            + "route's start first if it isn't there.")
        .llmName("alongSpid").required(false).build();

    /** Speed curves, as PowerPoint's accel/decel percentages. */
    enum Easing {
        LINEAR(0, 0), EASE_IN(100, 0), EASE_OUT(0, 100), EASE_IN_OUT(50, 50);

        static final String[] NAMES = {"linear", "ease-in", "ease-out", "ease-in-out"};
        final int accel;
        final int decel;

        Easing(int accel, int decel) {
            this.accel = accel;
            this.decel = decel;
        }

        static Easing named(String name) {
            return valueOf(name.trim().toUpperCase().replace('-', '_'));
        }
    }

    /** Effect params that carry the binding's timing through a command, not kept as params. */
    static final String PARAM_ACCEL = "accel";
    static final String PARAM_DECEL = "decel";
    static final String PARAM_REPEAT = "repeatCount";
    static final String PARAM_AUTO_REVERSE = "autoReverse";
    private static final java.util.Set<String> TIMING_PARAMS = java.util.Set.of(
        PARAM_ACCEL, PARAM_DECEL, PARAM_REPEAT, PARAM_AUTO_REVERSE);

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Add animation to a shape")
        .llmEnabled(true)
        .llmDescription("Add animation to a shape. Appends to the end of the slide's sequence "
            + "unless withAnimationId / afterAnimationId / beforeAnimationId places it relative "
            + "to an existing animation (ids from get_slide_animations).")
        .parameter(SLIDE).parameter(SPID).parameter(TYPE)
        .parameter(DIRECTION).parameter(TRIGGER).parameter(DURATION).parameter(DELAY)
        .parameter(PATH).parameter(PARAGRAPH_START).parameter(PARAGRAPH_END).parameter(TRANSPARENCY)
        .parameter(WITH_ANIMATION).parameter(AFTER_ANIMATION).parameter(BEFORE_ANIMATION)
        .parameter(EASING).parameter(REPEAT).parameter(AUTO_REVERSE)
        .parameter(TEXT_BY).parameter(TEXT_DELAY)
        .parameter(DEGREES).parameter(SCALE).parameter(COLOR)
        .parameter(TO_SPID).parameter(ALONG_SPID).parameter(REVERSE).parameter(BOUNCE)
        .parameter(AMPLITUDE).parameter(CYCLES).parameter(VERTICAL)
        .example("add-animation 1 2 fade in on-click")
        .example("add-animation 1 2 fly-in-left in with-previous 1000")
        .example("add-animation 1 2 transparency emphasis on-click --transparency 50")
        .example("add-animation 1 2 spin emphasis on-click 2000 --degrees 720 --easing ease-in-out --repeat until-end")
        .example("add-animation 1 2 appear in on-click --textBy letter --textDelayMs 40")
        .example("add-animation 1 2 travel in on-click 1500 --alongSpid 9")
        .example("add-animation 4 4 fade in --paragraphStart 0 --paragraphEnd 0 --withAnimationId 57")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(AddAnimationCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        String cleanTrigger = normalizeTrigger(p.get(TRIGGER));

        Map<String, String> effectParams = new HashMap<>();
        int placements = 0;
        if (p.opt(WITH_ANIMATION).isPresent()) {
            placements++;
            effectParams.put(AnimationBinding.PARAM_WITH_ANIMATION_ID, String.valueOf(placedBy(p, WITH_ANIMATION, ctx)));
            // It joins that click: playing with that effect, or after it when asked to
            if (!AnimationParameterRequirement.TRIGGER_AFTER_PREVIOUS.equals(cleanTrigger)) {
                cleanTrigger = AnimationParameterRequirement.TRIGGER_WITH_PREVIOUS;
            }
        }
        if (p.opt(AFTER_ANIMATION).isPresent()) {
            placements++;
            effectParams.put(AnimationBinding.PARAM_AFTER_ANIMATION_ID, String.valueOf(placedBy(p, AFTER_ANIMATION, ctx)));
            cleanTrigger = AnimationParameterRequirement.TRIGGER_ON_CLICK; // it opens a new click
        }
        if (p.opt(BEFORE_ANIMATION).isPresent()) {
            placements++;
            effectParams.put(AnimationBinding.PARAM_BEFORE_ANIMATION_ID, String.valueOf(placedBy(p, BEFORE_ANIMATION, ctx)));
            cleanTrigger = AnimationParameterRequirement.TRIGGER_ON_CLICK;
        }
        if (placements > 1) {
            throw new IllegalArgumentException(
                "Use only one of withAnimationId, afterAnimationId, beforeAnimationId");
        }
        String animationGroup = determineGroup(cleanTrigger);
        // Where in the sequence the effect goes: a motion path sets off from where the shape is then
        com.excudo.core.introspection.SlideTimeline.Point at =
            p.opt(WITH_ANIMATION).isPresent() ? com.excudo.core.introspection.SlideTimeline.Point.with(placedBy(p, WITH_ANIMATION, ctx))
            : p.opt(AFTER_ANIMATION).isPresent() ? com.excudo.core.introspection.SlideTimeline.Point.afterClickOf(placedBy(p, AFTER_ANIMATION, ctx))
            : p.opt(BEFORE_ANIMATION).isPresent() ? com.excudo.core.introspection.SlideTimeline.Point.beforeClickOf(placedBy(p, BEFORE_ANIMATION, ctx))
            : com.excudo.core.introspection.SlideTimeline.Point.end();

        p.opt(PATH).filter(s -> !s.isBlank())
            .ifPresent(v -> effectParams.put(AnimationBinding.PARAM_MOTION_PATH, v));
        p.opt(TRANSPARENCY).ifPresent(v -> effectParams.put(AnimationBinding.PARAM_TRANSPARENCY, String.valueOf(v)));
        effectParams.put(AnimationBinding.PARAM_DELAY_MS, String.valueOf(p.get(DELAY)));
        String typeName = resolveTypeName(p.get(TYPE), p.get(SLIDE), p.get(SPID), ctx);
        // A transparency changes at once unless a time is asked for; everything else takes the default
        if (p.hasParameter(DURATION.getName()) || AnimationType.parseType(typeName) != AnimationType.TRANSPARENCY) {
            effectParams.put(AnimationBinding.PARAM_DURATION_MS, String.valueOf(p.get(DURATION)));
        }
        if (p.opt(TO_SPID).isPresent() || p.opt(ALONG_SPID).isPresent()) {
            if (p.opt(TO_SPID).isPresent() && p.opt(ALONG_SPID).isPresent()) {
                throw new IllegalArgumentException("Use toSpid or alongSpid, not both");
            }
            if (!AnimationType.parseType(typeName).isMotionPath()) {
                throw new IllegalArgumentException("toSpid and alongSpid move a shape: use animationType travel, not " + typeName);
            }
            if (p.opt(PATH).filter(v -> !v.isBlank()).isPresent()) {
                throw new IllegalArgumentException("Give path, or toSpid / alongSpid, not both");
            }
            effectParams.put(AnimationBinding.PARAM_MOTION_PATH, MotionPaths.travel(ctx.orchestrator(), p.get(SLIDE),
                p.get(SPID), p.opt(TO_SPID).orElse(null), p.opt(ALONG_SPID).orElse(null), p.opt(REVERSE).orElse(false), at));
        } else if (p.opt(REVERSE).orElse(false)) {
            throw new IllegalArgumentException("reverse goes with alongSpid");
        }
        if (p.get(TYPE).trim().equalsIgnoreCase("shake")) {
            effectParams.putIfAbsent(AnimationBinding.PARAM_LINEAR, "true");
            effectParams.put(AnimationBinding.PARAM_MOTION_PATH, MotionPaths.shake(ctx.orchestrator(),
                p.opt(AMPLITUDE).orElse(com.excudo.core.model.units.Emu.pixels(6).value()),
                p.opt(CYCLES).orElse(3), p.opt(VERTICAL).orElse(false)));
        } else if (p.opt(AMPLITUDE).isPresent() || p.opt(CYCLES).isPresent() || p.opt(VERTICAL).isPresent()) {
            throw new IllegalArgumentException("amplitude, cycles and vertical are for shake");
        }
        // A path of the caller's, or a shake, moves the shape from where it is: after its earlier paths
        if (effectParams.containsKey(AnimationBinding.PARAM_MOTION_PATH)
                && p.opt(TO_SPID).isEmpty() && p.opt(ALONG_SPID).isEmpty()) {
            effectParams.put(AnimationBinding.PARAM_MOTION_PATH, MotionPaths.continuing(
                effectParams.get(AnimationBinding.PARAM_MOTION_PATH),
                MotionPaths.movedSoFar(ctx.orchestrator(), p.get(SLIDE), p.get(SPID), at)));
        }
        putEffectOptions(p, AnimationType.parseType(typeName), effectParams);

        Integer pStart = p.opt(PARAGRAPH_START).orElse(null);
        Integer pEnd = p.opt(PARAGRAPH_END).orElse(null);
        boolean hasParagraphRange = pStart != null && pEnd != null;

        return new AddAnimationCommand(p.get(SLIDE), p.get(SPID), typeName, p.get(DIRECTION),
            cleanTrigger, animationGroup, ctx.orchestrator(), ctx.groupIdManager(),
            effectParams, hasParagraphRange ? pStart : null, hasParagraphRange ? pEnd : null);
    }

    /**
     * The id of the effect this one is placed by. -1 stands for the effect
     * added to the slide last (ids only go up, so the highest), which lets a
     * batch chain effects without knowing the ids they're about to be given.
     */
    private static int placedBy(CommandParameters p, Parameter<Integer> which, CommandContext ctx) {
        int id = p.opt(which).orElseThrow();
        if (id != -1) return id;
        org.w3c.dom.Document slide = ctx.orchestrator().getContext()
            .map(c -> c.getDocument().getSlideDocument(p.get(SLIDE))).orElse(null);
        int newest = -1;
        org.w3c.dom.NodeList cTns = slide == null ? null : slide.getElementsByTagNameNS("*", "cTn");
        for (int i = 0; cTns != null && i < cTns.getLength(); i++) {
            org.w3c.dom.Element cTn = (org.w3c.dom.Element) cTns.item(i);
            if (!cTn.hasAttribute("presetClass")) continue;
            try {
                newest = Math.max(newest, Integer.parseInt(cTn.getAttribute("id")));
            } catch (NumberFormatException ignored) {
                // no usable id: not one that can be named
            }
        }
        if (newest < 0) throw new IllegalArgumentException("-1 names the effect added last, and slide " + p.get(SLIDE) + " has none yet");
        return newest;
    }

    /**
     * The effect to add: "draw" becomes the wipe that starts at the line's
     * first end; a name that isn't an effect is refused rather than played
     * as a fade, which is what parsing alone falls back to.
     */
    private static String resolveTypeName(String name, int slide, int spid, CommandContext ctx) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.equalsIgnoreCase("travel") || trimmed.equalsIgnoreCase("shake")) {
            return AnimationType.MOTION_CUSTOM.getUserFriendlyName();
        }
        if (trimmed.equalsIgnoreCase("draw")) {
            return drawWipe(slide, spid, ctx.orchestrator()).getUserFriendlyName();
        }
        if (AnimationType.parseKnown(trimmed) != null) return trimmed;
        List<String> names = new java.util.ArrayList<>();
        for (AnimationType t : AnimationType.values()) names.add(t.getUserFriendlyName());
        names.add("draw");
        names.add("travel");
        names.add("shake");
        List<String> close = FuzzyMatcher.findTopMatches(trimmed.toLowerCase(), names, 3, 4);
        throw new IllegalArgumentException("'" + name + "' isn't an animation type"
            + (close.isEmpty() ? "" : "; did you mean " + String.join(", ", close) + "?")
            + " list_animation_types has them all.");
    }

    /**
     * The wipe that reveals a line from its start to its end. PowerPoint
     * wipes in slide space whatever the shape's flips or rotation, and a
     * wipe across a line's zero width shows it all at once, so the wipe
     * follows the larger of the line's two extents on the slide.
     */
    static AnimationType drawWipe(int slide, int spid, PPTXOrchestrator orchestrator) {
        com.excudo.core.model.SlideShape shape = orchestrator.getShapeRegistry(slide).getData()
            .map(r -> r.getShape(spid)).orElse(null);
        if (shape == null) throw new IllegalArgumentException("No shape with SPID " + spid + " on slide " + slide);
        org.w3c.dom.Element xml = shape.getXmlElement();
        // A line drawn as a path (a routed arrow) has no flips to say which way it
        // runs: its own first and last points do
        if (com.excudo.core.model.OpenPaths.isOpenPath(xml)) {
            double[] from = MotionPaths.lineStart(orchestrator, slide, spid, false);
            double[] to = MotionPaths.lineStart(orchestrator, slide, spid, true);
            double px = to[0] - from[0], py = to[1] - from[1];
            if (Math.abs(px) >= Math.abs(py)) return px >= 0 ? AnimationType.WIPE_LEFT : AnimationType.WIPE_RIGHT;
            return py >= 0 ? AnimationType.WIPE_DOWN : AnimationType.WIPE_UP;
        }
        org.w3c.dom.NodeList xfrms = xml == null ? null : xml.getElementsByTagNameNS("*", "xfrm");
        if (xfrms == null || xfrms.getLength() == 0) return AnimationType.WIPE_LEFT;
        org.w3c.dom.Element xfrm = (org.w3c.dom.Element) xfrms.item(0);
        org.w3c.dom.Element ext = null;
        for (org.w3c.dom.Node n = xfrm.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof org.w3c.dom.Element e && "ext".equals(e.getLocalName())) ext = e;
        }
        if (ext == null) return AnimationType.WIPE_LEFT;
        double w = Double.parseDouble(ext.getAttribute("cx")), h = Double.parseDouble(ext.getAttribute("cy"));
        // Start to end, before rotation: top-left to bottom-right, mirrored by the flips
        double dx = "1".equals(xfrm.getAttribute("flipH")) ? -w : w;
        double dy = "1".equals(xfrm.getAttribute("flipV")) ? -h : h;
        String rot = xfrm.getAttribute("rot");
        if (!rot.isEmpty()) {
            double a = com.excudo.core.model.units.Angle.ooxml(rot).radians();
            double rx = dx * Math.cos(a) - dy * Math.sin(a), ry = dx * Math.sin(a) + dy * Math.cos(a);
            dx = rx;
            dy = ry;
        }
        if (Math.abs(dx) >= Math.abs(dy)) return dx >= 0 ? AnimationType.WIPE_LEFT : AnimationType.WIPE_RIGHT;
        return dy >= 0 ? AnimationType.WIPE_DOWN : AnimationType.WIPE_UP;
    }

    /**
     * Timing and effect-specific options into effectParams, refusing an
     * option the effect doesn't use rather than ignoring it.
     */
    private static void putEffectOptions(CommandParameters p, AnimationType type,
                                         Map<String, String> effectParams) {
        p.opt(EASING).ifPresent(name -> {
            Easing e = Easing.named(name);
            if (e == Easing.LINEAR) effectParams.put(AnimationBinding.PARAM_LINEAR, "true");
            effectParams.put(PARAM_ACCEL, String.valueOf(e.accel));
            effectParams.put(PARAM_DECEL, String.valueOf(e.decel));
        });
        p.opt(REPEAT).filter(s -> !s.isBlank()).ifPresent(r -> {
            String v = r.trim().toLowerCase();
            if (v.equals("until-end") || v.equals("forever") || v.equals("indefinite")) {
                effectParams.put(PARAM_REPEAT, "-1");
                return;
            }
            int times;
            try {
                times = Integer.parseInt(v);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("repeat must be a number of times (2, 3, ...) or 'until-end', not '" + r + "'");
            }
            if (times < 1) throw new IllegalArgumentException("repeat must be at least 1, or 'until-end'");
            effectParams.put(PARAM_REPEAT, String.valueOf(times));
        });
        p.opt(AUTO_REVERSE).filter(Boolean::booleanValue)
            .ifPresent(v -> effectParams.put(PARAM_AUTO_REVERSE, "true"));
        if (p.opt(BOUNCE).orElse(false)) {
            boolean moves = type.getUserFriendlyName().startsWith("fly-in") || type == AnimationType.ZOOM;
            String direction = p.get(DIRECTION);
            if (!moves || "out".equals(direction) || "emphasis".equals(direction)) {
                throw new IllegalArgumentException("bounce is for fly-in and zoom entrances, not "
                    + type.getUserFriendlyName() + " " + direction);
            }
            effectParams.put(AnimationBinding.PARAM_BOUNCE, "true");
        }
        p.opt(TEXT_BY).ifPresent(by ->
            effectParams.put(AnimationBinding.PARAM_TEXT_BY, by.equals("letter") ? "lt" : "wd"));
        p.opt(TEXT_DELAY).ifPresent(ms -> {
            if (p.opt(TEXT_BY).isEmpty()) throw new IllegalArgumentException("textDelayMs needs textBy");
            if (ms < 0) throw new IllegalArgumentException("textDelayMs can't be negative");
            effectParams.put(AnimationBinding.PARAM_TEXT_DELAY_MS, String.valueOf(ms));
        });
        p.opt(DEGREES).ifPresent(d -> {
            if (type != AnimationType.SPIN) {
                throw new IllegalArgumentException("degrees is for spin, not " + type.getUserFriendlyName());
            }
            effectParams.put(AnimationBinding.PARAM_ROTATION_DEGREES, String.valueOf(d));
        });
        p.opt(SCALE).ifPresent(pct -> {
            if (type != AnimationType.GROW_SHRINK && type != AnimationType.PULSE) {
                throw new IllegalArgumentException("scalePercent is for grow-shrink and pulse, not " + type.getUserFriendlyName());
            }
            if (pct <= 0) throw new IllegalArgumentException("scalePercent must be above 0");
            effectParams.put(AnimationBinding.PARAM_SCALE_PERCENT, String.valueOf(pct));
        });
        p.opt(COLOR).filter(s -> !s.isBlank()).ifPresent(c -> {
            switch (type) {
                case FILL_COLOR_CHANGE, LINE_COLOR_CHANGE, FONT_COLOR_CHANGE, COLOR_PULSE -> { }
                default -> throw new IllegalArgumentException("color is for fill-color-change, "
                    + "line-color-change, font-color-change and color-pulse, not " + type.getUserFriendlyName());
            }
            String hex = c.trim().replaceFirst("^#", "").toUpperCase();
            if (!hex.matches("[0-9A-F]{6}")) {
                throw new IllegalArgumentException("color must be 6-digit hex like FF0000, not '" + c + "'");
            }
            effectParams.put(AnimationBinding.PARAM_COLOR, hex);
        });
    }

    /**
     * Normalize a user-typed trigger to the canonical internal token. Mirrors
     * what the legacy CommandFactory did before the class-registry migration.
     */
    private static String normalizeTrigger(String trigger) {
        if (trigger == null) return AnimationParameterRequirement.TRIGGER_ON_CLICK;
        String clean = trigger.toLowerCase().trim().replaceAll("[^a-z_0-9]", "");
        if (clean.matches("click\\d+")) return AnimationParameterRequirement.TRIGGER_ON_CLICK;
        switch (clean) {
            case "click": case "onclick": case "on_click":
                return AnimationParameterRequirement.TRIGGER_ON_CLICK;
            case "withprevious": case "with_previous":
                return AnimationParameterRequirement.TRIGGER_WITH_PREVIOUS;
            case "afterprevious": case "after_previous":
                return AnimationParameterRequirement.TRIGGER_AFTER_PREVIOUS;
            default: return clean;
        }
    }

    /** Trigger-based animation group selection (mirrors the legacy helper). */
    private static String determineGroup(String normalizedTrigger) {
        switch (normalizedTrigger) {
            case AnimationParameterRequirement.TRIGGER_ON_CLICK:
                return AnimationParameterRequirement.TRIGGER_ON_CLICK;
            case AnimationParameterRequirement.TRIGGER_WITH_PREVIOUS:
                return AnimationParameterRequirement.TRIGGER_WITH_PREVIOUS;
            case AnimationParameterRequirement.TRIGGER_AFTER_PREVIOUS:
                return AnimationParameterRequirement.TRIGGER_AFTER_PREVIOUS;
            default:
                return AnimationParameterRequirement.TRIGGER_ON_CLICK;
        }
    }

    private static final ComponentLogger logger = Logger.llm();

    private static final List<String> CANONICAL_TRIGGERS = Arrays.asList("on-click", "with-previous", "after-previous");

    private static final Map<String, String> ALIAS_MAP;
    static {
        ALIAS_MAP = new LinkedHashMap<>();
        ALIAS_MAP.put("onclick", "on-click");
        ALIAS_MAP.put("onclck", "on-click");
        ALIAS_MAP.put("click", "on-click");
        ALIAS_MAP.put("clck", "on-click");
        ALIAS_MAP.put("withprevious", "with-previous");
        ALIAS_MAP.put("withprev", "with-previous");
        ALIAS_MAP.put("with", "with-previous");
        ALIAS_MAP.put("afterprevious", "after-previous");
        ALIAS_MAP.put("afterprev", "after-previous");
        ALIAS_MAP.put("after", "after-previous");
    }
    
    private final int slideNumber;
    private final int spid;
    private final String animationType;
    private final String direction;
    private final String trigger;
    private final String animationGroup;
    private final Map<String, String> effectParams;
    private final Integer paragraphStart;
    private final Integer paragraphEnd;
    private final PPTXOrchestrator orchestrator;
    private final com.excudo.xml.writers.animations.GroupIdManager groupIdManager;
    private String addedAnimationId = null;

    /** DOM id of the factory-created cTn that serves as the handle for
     *  {@code removeAnimation} on undo. Captured in {@link #execute()} by
     *  diffing the set of {@code <p:cTn>} ids present before vs. after
     *  injection and picking the new one carrying a {@code presetID}
     *  attribute (the signal that identifies the animation preset root,
     *  not the intermediate container or bookkeeping nodes). */
    private Integer undoTimingNodeId = null;
    /** Puts the shape's following motion path back as it was before this one went in ahead of it. */
    private Runnable nextPathBack = null;

    /** Handles for the extra per-paragraph effects a multi-paragraph range
     *  was expanded into (see {@link #execute()}); removed on undo too. */
    private final java.util.List<Integer> extraUndoTimingNodeIds = new java.util.ArrayList<>();

    /**
     * Create an AddAnimationCommand with animation group and effectParams.
     *
     * @param slideNumber the slide number containing the shape
     * @param spid the SPID of the shape to animate
     * @param animationType the type of animation (fade, fly, etc.)
     * @param direction the animation direction (in, out, emphasis)
     * @param trigger the animation trigger (click, with_previous, after_previous)
     * @param animationGroup the animation group for coordination
     * @param orchestrator the PPTX orchestrator for execution
     * @param groupIdManager optional group ID manager
     * @param effectParams effect-specific parameters (rotation, scale, color, etc.)
     */
    public AddAnimationCommand(int slideNumber, int spid, String animationType, String direction,
                               String trigger, String animationGroup, PPTXOrchestrator orchestrator,
                               com.excudo.xml.writers.animations.GroupIdManager groupIdManager,
                               Map<String, String> effectParams,
                               Integer paragraphStart, Integer paragraphEnd) {
        if (orchestrator == null) {
            throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        }
        if (animationType == null || animationType.trim().isEmpty()) {
            throw new IllegalArgumentException("Animation type cannot be null or empty");
        }
        if (spid < 1) {
            throw new IllegalArgumentException("SPID must be positive");
        }
        if (slideNumber < 1) {
            throw new IllegalArgumentException("Slide number must be positive");
        }

        this.slideNumber = slideNumber;
        this.spid = spid;
        this.animationType = animationType.toLowerCase().trim();
        this.direction = direction != null ? direction.toLowerCase().trim() : "in";
        this.trigger = trigger != null ? trigger.toLowerCase().trim() : "click";
        this.animationGroup = animationGroup;
        this.effectParams = effectParams != null ? effectParams : Collections.emptyMap();
        this.paragraphStart = paragraphStart;
        this.paragraphEnd = paragraphEnd;
        this.orchestrator = orchestrator;
        this.groupIdManager = groupIdManager;

        com.excudo.core.utils.Logger.animation().debug("AddAnimationCommand: constructed with trigger='" + this.trigger + "', animationGroup='" + this.animationGroup + "'");
    }

    /**
     * Create an AddAnimationCommand with all params except paragraph targeting.
     */
    public AddAnimationCommand(int slideNumber, int spid, String animationType, String direction,
                               String trigger, String animationGroup, PPTXOrchestrator orchestrator,
                               com.excudo.xml.writers.animations.GroupIdManager groupIdManager,
                               Map<String, String> effectParams) {
        this(slideNumber, spid, animationType, direction, trigger, animationGroup, orchestrator, groupIdManager, effectParams, null, null);
    }

    /**
     * Create an AddAnimationCommand with animation group (no effectParams).
     */
    public AddAnimationCommand(int slideNumber, int spid, String animationType, String direction,
                               String trigger, String animationGroup, PPTXOrchestrator orchestrator,
                               com.excudo.xml.writers.animations.GroupIdManager groupIdManager) {
        this(slideNumber, spid, animationType, direction, trigger, animationGroup, orchestrator, groupIdManager, Collections.emptyMap(), null, null);
    }

    /**
     * Create an AddAnimationCommand without animation group.
     */
    public AddAnimationCommand(int slideNumber, int spid, String animationType,
                              String direction, String trigger, PPTXOrchestrator orchestrator) {
        this(slideNumber, spid, animationType, direction, trigger, deriveAnimationGroup(trigger), orchestrator, null, Collections.emptyMap(), null, null);
    }

    /**
     * Create an AddAnimationCommand directly from a pre-built
     * {@link AnimationBinding}. Used by the synthesizer's
     * {@code AddAnimationSpec} path where the binding has already been
     * composed and doesn't need to be reassembled from broken-down
     * strings. Trigger derivation matches the string-param constructor:
     * {@code clickTrigger} > 0 &rarr; on-click,
     * {@code clickTrigger} == 0 &rarr; with-previous,
     * {@code clickTrigger} == -1 &rarr; after-previous.
     */
    public static AddAnimationCommand fromBinding(int slideNumber, AnimationBinding binding,
            PPTXOrchestrator orchestrator,
            com.excudo.xml.writers.animations.GroupIdManager groupIdManager) {
        if (binding == null) {
            throw new IllegalArgumentException("AnimationBinding cannot be null");
        }
        String type = binding.getAnimationType().getUserFriendlyName();
        String direction = binding.isEmphasisAnimation() ? "emphasis"
            : (binding.isExitAnimation() ? "out" : "in");
        int ct = binding.getClickTrigger();
        String trigger = ct == 0 ? "with-previous" : (ct < 0 ? "after-previous" : "on-click");
        String animGroup = binding.getAnimationGroup() != null ? binding.getAnimationGroup() : trigger;
        Map<String, String> params = binding.getEffectParams() != null
            ? binding.getEffectParams() : Collections.emptyMap();
        if (binding.isCharacterRangeAnimation()) {
            // No constructor slot for a char range; thread it like durationMs
            params = new HashMap<>(params);
            params.put(AnimationBinding.PARAM_CHAR_START, String.valueOf(binding.getCharStart()));
            params.put(AnimationBinding.PARAM_CHAR_END, String.valueOf(binding.getCharEnd()));
        }
        // Timing has no constructor slot either; without it a cloned or
        // re-placed effect lost its easing, repeat and auto-reverse, and an
        // effect read from a file (no durationMs param) its duration
        params = new HashMap<>(params);
        if (binding.getAcceleration() > 0 || binding.getDeceleration() > 0) {
            params.put(PARAM_ACCEL, String.valueOf(binding.getAcceleration()));
            params.put(PARAM_DECEL, String.valueOf(binding.getDeceleration()));
        }
        if (binding.getRepeatCount() != 1) params.put(PARAM_REPEAT, String.valueOf(binding.getRepeatCount()));
        if (binding.isAutoReverse()) params.put(PARAM_AUTO_REVERSE, "true");
        if (binding.getMotionPath() != null && !params.containsKey(AnimationBinding.PARAM_MOTION_PATH)) {
            params.put(AnimationBinding.PARAM_MOTION_PATH, binding.getMotionPath());
        }
        if (!params.containsKey(AnimationBinding.PARAM_DURATION_MS) && isWholeNumber(binding.getDuration())) {
            params.put(AnimationBinding.PARAM_DURATION_MS, binding.getDuration());
        }
        if (!params.containsKey(AnimationBinding.PARAM_DELAY_MS) && isWholeNumber(binding.getDelay())) {
            params.put(AnimationBinding.PARAM_DELAY_MS, binding.getDelay());
        }
        Integer pStart = binding.getParagraphStart();
        Integer pEnd   = binding.getParagraphEnd();
        return new AddAnimationCommand(slideNumber, binding.getTargetSpid(), type, direction,
            trigger, animGroup, orchestrator, groupIdManager, params, pStart, pEnd);
    }
    
    private static boolean isWholeNumber(String s) {
        return s != null && s.matches("\\d+");
    }

    /**
     * Derive the animation group from the trigger value.
     * Maps CLI trigger values to proper animation group values.
     *
     * @param trigger the trigger value from CLI
     * @return the corresponding animation group
     */
    private static String deriveAnimationGroup(String trigger) {
        return resolveCanonicalTrigger(trigger);
    }
    
    /**
     * Execute the animation addition command.
     * 
     * @throws CommandExecutionException if the operation fails
     */
    @Override
    protected Undo apply() throws Exception {
        try {
            logger.debug("Adding animation to slide " + slideNumber + ", SPID " + spid + 
                        ", type: " + animationType + ", direction: " + direction + ", trigger: " + trigger);
            
            // Parse trigger using improved parsing logic
            int triggerValue = parseAnimationTrigger(trigger);
            
            // Build AnimationBinding using builder pattern. Duration defaults
            // to 500ms but can be overridden via the durationMs effectParam --
            // the schema declares it under add-animation's own `duration` key
            // (CommandFactory threads it into effectParams so we don't need
            // another constructor overload).
            int effectiveDuration = parseIntOrDefault(
                effectParams.get(AnimationBinding.PARAM_DURATION_MS), 500);
            AnimationBinding.Builder builder = AnimationBinding.builder()
                .target(spid)
                .type(animationType)
                .clickTrigger(triggerValue)
                .durationMs(effectiveDuration);
            // A transparency with no time asked for changes at once
            if (AnimationType.parseType(animationType) == AnimationType.TRANSPARENCY
                    && !effectParams.containsKey(AnimationBinding.PARAM_DURATION_MS)) {
                builder.duration(com.excudo.xml.writers.animations.EmphasisEffectFactory.AT_ONCE);
            }

            // Optional pre-start delay. Honors the schema's `delay` parameter
            // (llmName: delayMs). Used with with-previous to stagger effects.
            String delayValue = effectParams.get(AnimationBinding.PARAM_DELAY_MS);
            if (delayValue != null && !delayValue.isBlank()) {
                builder.delayMs(parseIntOrDefault(delayValue, 0));
            }
            
            // Set animation direction/type
            // An emphasis effect is one whatever direction it was given ("in" is only
            // the default): written as an entrance, it hides its shape until it plays
            switch (AnimationType.parseType(animationType).isEmphasis() ? "emphasis" : direction) {
                case "out":
                case "exit":
                    builder.exit();
                    break;
                case "emphasis":
                case "effect":
                    builder.emphasis();
                    break;
                case "in":
                case "entrance":
                default:
                    builder.entrance();
                    break;
            }
            
            // Set animation group if provided
            if (animationGroup != null && !animationGroup.trim().isEmpty()) {
                builder.animationGroup(animationGroup);
                logger.debug("DEBUG AddAnimationCommand: Set animationGroup on builder: '" + animationGroup + "'");
            } else {
                logger.debug("DEBUG AddAnimationCommand: No animationGroup provided (null or empty)");
            }

            // Forward effectParams into the binding; a threaded char range
            // becomes the binding's target instead of a param
            for (Map.Entry<String, String> entry : effectParams.entrySet()) {
                if (AnimationBinding.PARAM_CHAR_START.equals(entry.getKey())
                        || AnimationBinding.PARAM_CHAR_END.equals(entry.getKey())
                        || TIMING_PARAMS.contains(entry.getKey())) continue;
                builder.effectParam(entry.getKey(), entry.getValue());
            }
            String charStartValue = effectParams.get(AnimationBinding.PARAM_CHAR_START);
            String charEndValue = effectParams.get(AnimationBinding.PARAM_CHAR_END);
            if (charStartValue != null && charEndValue != null
                    && (paragraphStart == null || paragraphEnd == null)) {
                builder.charRange(parseIntOrDefault(charStartValue, 0), parseIntOrDefault(charEndValue, 0));
            }

            // Extract and apply motionPath from effectParams to the builder's dedicated field
            String motionPathValue = effectParams.get(AnimationBinding.PARAM_MOTION_PATH);
            if (motionPathValue != null && !motionPathValue.isBlank()) {
                builder.motionPath(motionPathValue);
            }

            // Extract and apply accel/decel from effectParams
            String repeatValue = effectParams.get(PARAM_REPEAT);
            if (repeatValue != null) builder.repeat(parseIntOrDefault(repeatValue, 1));
            if ("true".equals(effectParams.get(PARAM_AUTO_REVERSE))) builder.autoReverse(true);

            String accelValue = effectParams.get(PARAM_ACCEL);
            String decelValue = effectParams.get(PARAM_DECEL);
            if (accelValue != null || decelValue != null) {
                int accel = parseIntOrDefault(accelValue, 0);
                int decel = parseIntOrDefault(decelValue, 0);
                if (accel + decel > 100) {
                    throw new CommandExecutionException(getDescription(), "execute",
                        "accel(" + accel + ") + decel(" + decel + ") exceeds 100%");
                }
                builder.easing(accel, decel);
            }

            // Set paragraph-level targeting if specified. PowerPoint only ever
            // writes single-paragraph ranges (pRg st == end) and doesn't play
            // a multi-paragraph one correctly: the covered paragraphs show
            // from the start and their effects do nothing. So the first
            // paragraph takes the requested trigger and each further one is
            // added as its own with-previous effect, below.
            boolean expandRange = paragraphStart != null && paragraphEnd != null
                && paragraphEnd > paragraphStart;
            if (paragraphStart != null && paragraphEnd != null) {
                builder.paragraphRange(paragraphStart, expandRange ? paragraphStart : paragraphEnd);
            }

            AnimationBinding binding = builder.build();
            com.excudo.core.utils.Logger.animation().debug("AddAnimationCommand: Built binding with animationGroup: '" + binding.getAnimationGroup() + "'");

            // Snapshot the set of <p:cTn id=...> ids present BEFORE the
            // injection so we can identify the new preset-root cTn
            // afterwards. This is the handle used for undo; the tracking
            // string from addAnimation is opaque and can't drive removal.
            java.util.Set<Integer> preIds = captureTimingNodeIds(slideNumber);

            // Call the modern orchestrator method with session GroupIdManager
            ExecutionResult<String> result = orchestrator.addAnimation(slideNumber, binding, groupIdManager);

            if (result.isSuccess()) {
                addedAnimationId = result.getData().orElse(null);
                undoTimingNodeId = findNewPresetCTnId(slideNumber, preIds);
                // A move put among the shape's other moves: the one after it now starts where this one ends
                nextPathBack = undoTimingNodeId == null || !binding.getAnimationType().isMotionPath() ? null
                    : MotionPaths.rejoinNext(orchestrator, slideNumber, binding.getTargetSpid(), undoTimingNodeId);
                if (expandRange) {
                    try {
                        addRemainingParagraphs(binding);
                    } catch (CommandExecutionException e) {
                        // Don't leave part of the range behind
                        for (int i = extraUndoTimingNodeIds.size() - 1; i >= 0; i--) {
                            orchestrator.removeAnimation(slideNumber, extraUndoTimingNodeIds.get(i));
                        }
                        extraUndoTimingNodeIds.clear();
                        if (undoTimingNodeId != null) orchestrator.removeAnimation(slideNumber, undoTimingNodeId);
                        undoTimingNodeId = null;
                        throw e;
                    }
                }
                logger.debug("Successfully added animation with ID: " + addedAnimationId
                    + " (undo handle cTn id=" + undoTimingNodeId + ")");
            } else {
                logger.error("Animation addition failed: " + result.getMessage());
                throw new CommandExecutionException(
                    getDescription(), 
                    "execute", 
                    "Failed to add animation: " + result.getMessage()
                );
            }
            
        } catch (CommandExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new CommandExecutionException(
                getDescription(), 
                "execute", 
                "Failed to add animation: " + e.getMessage(),
                e
            );
        }
        return undoTimingNodeId != null ? this::revert : null;
    }
    
    private void revert() {

        try {
            if (nextPathBack != null) nextPathBack.run();
            nextPathBack = null;
            // Extra per-paragraph effects first (newest last in the tree)
            for (int i = extraUndoTimingNodeIds.size() - 1; i >= 0; i--) {
                ExecutionResult<Void> extra = orchestrator.removeAnimation(slideNumber, extraUndoTimingNodeIds.get(i));
                if (!extra.isSuccess()) {
                    throw new CommandExecutionException(getDescription(), "undo",
                        "removeAnimation failed: " + extra.getMessage());
                }
            }
            extraUndoTimingNodeIds.clear();

            ExecutionResult<Void> result = orchestrator.removeAnimation(slideNumber, undoTimingNodeId);
            if (!result.isSuccess()) {
                throw new CommandExecutionException(getDescription(), "undo",
                    "removeAnimation failed: " + result.getMessage());
            }
            logger.debug("Undid animation {} on slide {} (cTn id={})",
                addedAnimationId, slideNumber, undoTimingNodeId);

            addedAnimationId = null;
            undoTimingNodeId = null;

        } catch (CommandExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new CommandExecutionException(
                getDescription(),
                "undo",
                "Failed to undo animation addition: " + e.getMessage(),
                e
            );
        }
    }

    /**
     * Add paragraphStart+1..paragraphEnd as single-paragraph with-previous
     * copies of the first effect, so they play together on its trigger.
     */
    private void addRemainingParagraphs(AnimationBinding first) {
        Integer previousId = undoTimingNodeId;
        for (int p = paragraphStart + 1; p <= paragraphEnd; p++) {
            // Each follower joins the click of the effect before it (not the
            // slide's last click), so a placed add stays together
            AnimationBinding.Builder nb = AnimationBinding.builder(first).paragraph(p).withPrevious()
                .withoutEffectParam(AnimationBinding.PARAM_AFTER_ANIMATION_ID)
                .withoutEffectParam(AnimationBinding.PARAM_BEFORE_ANIMATION_ID);
            if (previousId != null) {
                nb.effectParam(AnimationBinding.PARAM_WITH_ANIMATION_ID, String.valueOf(previousId));
            }
            AnimationBinding next = nb.build();
            java.util.Set<Integer> before = captureTimingNodeIds(slideNumber);
            ExecutionResult<String> r = orchestrator.addAnimation(slideNumber, next, groupIdManager);
            if (!r.isSuccess()) {
                throw new CommandExecutionException(getDescription(), "execute",
                    "Failed to add animation for paragraph " + p + ": " + r.getMessage());
            }
            Integer id = findNewPresetCTnId(slideNumber, before);
            if (id != null) {
                extraUndoTimingNodeIds.add(id);
                previousId = id;
            }
        }
    }

    /** Collect every {@code <p:cTn id="N"/>} id currently present in the
     *  slide's timing tree. Used as a pre-injection baseline so the
     *  single new preset-root cTn can be identified after injection. */
    private java.util.Set<Integer> captureTimingNodeIds(int slide) {
        try {
            return new java.util.HashSet<>(timingNodes(slide).keySet());
        } catch (Exception e) {
            logger.debug("captureTimingNodeIds failed on slide " + slide + ": " + e.getMessage());
            return new java.util.HashSet<>();
        }
    }

    /** Every cTn on the slide that has a numeric id, by that id, in document order. */
    private java.util.Map<Integer, org.w3c.dom.Element> timingNodes(int slide) {
        java.util.Map<Integer, org.w3c.dom.Element> nodes = new java.util.LinkedHashMap<>();
        org.w3c.dom.Document dom = getSlideDom(slide);
        if (dom == null) return nodes;
        org.w3c.dom.NodeList all = dom.getElementsByTagNameNS(
            com.excudo.core.utils.XMLConstants.Namespaces.PML,
            com.excudo.core.utils.XMLConstants.Tags.Timing.C_TN);
        for (int i = 0; i < all.getLength(); i++) {
            org.w3c.dom.Element e = (org.w3c.dom.Element) all.item(i);
            try {
                nodes.putIfAbsent(Integer.parseInt(e.getAttribute(com.excudo.core.utils.XMLConstants.Attrs.Timing.ID)), e);
            } catch (NumberFormatException ignored) {
                // no id, or not a number: not a node an effect can be found by
            }
        }
        return nodes;
    }

    /** Find the single cTn id that is (a) present in the slide's timing
     *  tree now, (b) was not present before injection, and (c) carries a
     *  {@code presetID} attribute (distinguishes the animation preset
     *  root from the intermediate container and bookkeeping cTn nodes).
     *  Returns {@code null} if no such node is found -- caller falls back
     *  to a no-op undo and sets {@link #canUndo()} to false. */
    private Integer findNewPresetCTnId(int slide, java.util.Set<Integer> preIds) {
        try {
            for (var node : timingNodes(slide).entrySet()) {
                if (preIds.contains(node.getKey())) continue;
                if (!node.getValue().hasAttribute(com.excudo.core.utils.XMLConstants.Attrs.Timing.PRESET_ID)) continue;
                return node.getKey();
            }
        } catch (Exception e) {
            logger.debug("findNewPresetCTnId failed on slide " + slide + ": " + e.getMessage());
        }
        return null;
    }

    /** Fetch the current slide DOM through the orchestrator's document
     *  handle. Null if the orchestrator has no context or the slide does
     *  not exist in memory. */
    private org.w3c.dom.Document getSlideDom(int slide) {
        var ctxOpt = orchestrator.getContext();
        if (ctxOpt.isEmpty()) return null;
        com.excudo.core.model.PPTXDocument doc = ctxOpt.get().getDocument();
        if (doc == null) return null;
        return doc.getSlideDocument(slide);
    }
    
    /**
     * Get the description of this command.
     * 
     * @return description of the animation addition operation
     */
    @Override
    public String getDescription() {
        return String.format("Add %s animation (%s %s) to SPID %d on slide %d with trigger: %s", 
                           animationType, direction != null ? direction : "default", 
                           animationType, spid, slideNumber, trigger != null ? trigger : "click");
    }

    private static int parseIntOrDefault(String value, int defaultValue) {
        if (value == null || value.isBlank()) return defaultValue;
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * Parse animation trigger string to click sequence number.
     *
     * @param trigger the trigger string
     * @return click sequence number (1-based, 0=with-previous, -1=after-previous)
     */
    private int parseAnimationTrigger(String trigger) {
        String canonical = resolveCanonicalTrigger(trigger);

        switch (canonical) {
            case "with-previous":
                return 0;
            case "after-previous":
                return -1;
            case "on-click":
            default:
                break;
        }

        // Try to parse as click number from the raw input
        if (trigger != null) {
            String digits = trigger.replaceAll("[^0-9]", "");
            if (!digits.isEmpty()) {
                try {
                    int clickNum = Integer.parseInt(digits);
                    return Math.max(1, clickNum);
                } catch (NumberFormatException e) {
                    // fall through
                }
            }
        }

        return 1;
    }

    /**
     * Resolve a raw trigger string to one of the three canonical trigger values:
     * "on-click", "with-previous", or "after-previous".
     *
     * Uses exact alias lookup first, then Levenshtein fuzzy matching (max distance 3).
     * Defaults to "on-click" with a log warning if no match is found.
     *
     * @param trigger the raw trigger string
     * @return one of the canonical trigger strings
     */
    static String resolveCanonicalTrigger(String trigger) {
        if (trigger == null || trigger.trim().isEmpty()) {
            return "on-click";
        }

        String stripped = trigger.toLowerCase().trim().replaceAll("[^a-z]", "");

        // Check exact canonical match (stripped forms)
        for (String canonical : CANONICAL_TRIGGERS) {
            if (canonical.replaceAll("[^a-z]", "").equals(stripped)) {
                return canonical;
            }
        }

        // Check alias map
        String alias = ALIAS_MAP.get(stripped);
        if (alias != null) {
            return alias;
        }

        // Fuzzy match against stripped canonical forms + aliases
        Map<String, String> fuzzyPool = new LinkedHashMap<>();
        for (String canonical : CANONICAL_TRIGGERS) {
            fuzzyPool.put(canonical.replaceAll("[^a-z]", ""), canonical);
        }
        for (Map.Entry<String, String> entry : ALIAS_MAP.entrySet()) {
            fuzzyPool.put(entry.getKey(), entry.getValue());
        }

        String closestKey = FuzzyMatcher.findClosestMatch(stripped, fuzzyPool.keySet(), 3);
        if (closestKey != null) {
            return fuzzyPool.get(closestKey);
        }

        logger.warn("Unrecognized trigger '" + trigger + "', defaulting to 'on-click'");
        return "on-click";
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
     * Get the SPID.
     * 
     * @return the shape SPID
     */
    public int getSpid() {
        return spid;
    }
    
    /**
     * Get the animation type.
     * 
     * @return the animation type
     */
    public String getAnimationType() {
        return animationType;
    }
    
    /**
     * Get the animation direction.
     * 
     * @return the animation direction
     */
    public String getDirection() {
        return direction;
    }
    
    /**
     * Get the animation trigger.
     * 
     * @return the animation trigger
     */
    public String getTrigger() {
        return trigger;
    }
    
    /**
     * Get the animation group.
     * 
     * @return the animation group
     */
    public String getAnimationGroup() {
        return animationGroup;
    }
    
    /**
     * Get the added animation ID (available after execution).
     * 
     * @return the animation ID, or null if not executed
     */
    public String getAddedAnimationId() {
        return addedAnimationId;
    }

    /**
     * The effect's timing node id once executed: the id get_slide_animations
     * lists and withAnimationId takes. Null before execute.
     */
    public Integer getTimingNodeId() {
        return undoTimingNodeId;
    }
}
