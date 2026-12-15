package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.model.TransitionType;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.results.ExecutionResult;

/**
 * Command for setting a slide transition effect.
 *
 * <p>Self-registers via {@link com.excudo.core.commands.CommandClassRegistry}:
 * the canonical name {@code set-transition} derives from the class name.
 */
public class SetTransitionCommand implements Command {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    // Custom parser: TransitionType.parseType accepts fuzzy tokens (fade,
    // wipe-left, push-down, dissolve, ...) -- folded into the key so the
    // factory body stays pure construction.
    static final Parameter<TransitionType> TYPE = Parameter.of("type", TransitionType::parseType)
        .description("Transition type")
        .validValues(java.util.Arrays.stream(com.excudo.core.model.TransitionType.values())
            .map(com.excudo.core.model.TransitionType::getUserFriendlyName).toArray(String[]::new))
        .llmName("transitionType").required().build();
    static final Parameter<String> SPEED = Parameter.ofString("speed")
        .description("Transition speed")
        .validValues("slow", "med", "fast")
        .required(false).build();
    static final Parameter<Integer> ADVANCE = Parameter.ofInt("advance")
        .description("Auto-advance time in milliseconds (e.g., 5000 = 5 seconds)")
        .llmName("advanceMs")
        .required(false).build();

    static final Parameter<Integer> DURATION = Parameter.ofInt("duration")
        .description("For morph: how long it takes, in milliseconds (default 2000)")
        .llmName("durationMs").required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Set a slide transition effect")
        .llmEnabled(true)
        .llmDescription("Set slide transition effect. morph animates from the slide before: shapes with "
            + "the same name on both slides move, resize and recolour into place, so give them the same "
            + "name (rename-shape); a cloned slide (run_slide_script) keeps the names.")
        .parameter(SLIDE)
        .parameter(TYPE)
        .parameter(SPEED)
        .parameter(ADVANCE)
        .parameter(DURATION)
        .example("set-transition 1 fade")
        .example("set-transition 3 wipe-left --speed slow --advance 5000")
        .example("set-transition 4 morph --duration 1000")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(SetTransitionCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        if (p.opt(DURATION).isPresent() && !p.get(TYPE).isMorph()) {
            throw new IllegalArgumentException("durationMs is for morph; other transitions take speed (slow, med, fast)");
        }
        if (p.opt(DURATION).isPresent() && p.get(DURATION) <= 0) {
            throw new IllegalArgumentException("durationMs must be above 0");
        }
        return new SetTransitionCommand(p.get(SLIDE), p.get(TYPE),
            p.opt(SPEED).orElse(null), p.opt(ADVANCE).orElse(null), ctx.orchestrator())
            .withDuration(p.opt(DURATION).orElse(null));
    }

    private final int slideNumber;
    private final TransitionType transitionType;
    private final String speed;
    private final Integer advanceTimeMs;
    private final PPTXOrchestrator orchestrator;
    private boolean executed = false;
    private Integer durationMs;
    /** The slide's own transition before this one (a copy), or null if it had none. */
    private org.w3c.dom.Element previous;

    private org.w3c.dom.Document slideDocument() {
        return orchestrator.getContext().map(c -> c.getDocument().getSlideDocument(slideNumber)).orElse(null);
    }

    /** A copy of the slide-level transition: a p:transition, or the mc:AlternateContent wrapping one. */
    private org.w3c.dom.Element currentTransition() {
        org.w3c.dom.Document slide = slideDocument();
        if (slide == null || slide.getDocumentElement() == null) return null;
        for (org.w3c.dom.Node n = slide.getDocumentElement().getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof org.w3c.dom.Element e)) continue;
            boolean plain = "transition".equals(e.getLocalName());
            boolean wrapped = "AlternateContent".equals(e.getLocalName())
                && e.getElementsByTagNameNS(com.excudo.core.utils.XMLConstants.PRESENTATION_NS, "transition").getLength() > 0;
            if (plain || wrapped) return (org.w3c.dom.Element) e.cloneNode(true);
        }
        return null;
    }

    /** Morph's length in ms; null for PowerPoint's default. */
    public SetTransitionCommand withDuration(Integer durationMs) {
        this.durationMs = durationMs;
        return this;
    }

    public SetTransitionCommand(int slideNumber, TransitionType transitionType,
                                String speed, Integer advanceTimeMs,
                                PPTXOrchestrator orchestrator) {
        if (orchestrator == null) {
            throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        }
        this.slideNumber = slideNumber;
        this.transitionType = transitionType;
        this.speed = speed;
        this.advanceTimeMs = advanceTimeMs;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) {
            throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        }
        previous = currentTransition();
        ExecutionResult<Void> result = orchestrator.setTransition(slideNumber, transitionType, speed, advanceTimeMs, durationMs);
        if (!result.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "execute", result.getMessage());
        }
        executed = true;
    }

    @Override
    public void undo() {
        if (!executed) {
            throw new CommandExecutionException(getDescription(), "undo", "Not yet executed");
        }
        ExecutionResult<Void> result = orchestrator.removeTransition(slideNumber);
        if (!result.isSuccess()) {
            throw new CommandExecutionException(getDescription(), "undo", result.getMessage());
        }
        // Put back the transition it replaced, not just none
        if (previous != null) {
            org.w3c.dom.Document slide = slideDocument();
            org.w3c.dom.Element sld = slide.getDocumentElement();
            org.w3c.dom.Node restored = slide.importNode(previous, true);
            org.w3c.dom.Node timing = null;
            for (org.w3c.dom.Node n = sld.getFirstChild(); n != null; n = n.getNextSibling()) {
                if ("timing".equals(n.getLocalName())) timing = n;
            }
            sld.insertBefore(restored, timing);
            orchestrator.getContext().ifPresent(c -> c.getDocument().markSlideDirty(slideNumber));
        }
        executed = false;
    }

    @Override
    public boolean canUndo() { return executed; }

    @Override
    public boolean isExecuted() { return executed; }

    @Override
    public String getDescription() {
        return "Set " + transitionType.getUserFriendlyName() + " transition on slide " + slideNumber;
    }
}
