package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.ShapeCommandFactory;
import com.excudo.core.introspection.TextRunInspector;
import com.excudo.core.orchestration.OrchestrationContext;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.smartcontent.IconRecolorer;

/**
 * Recolour an icon already on a slide. Placed icons couldn't be recoloured,
 * so a black icon on a dark theme had to be deleted and redrawn from shapes.
 * Works on icons placed by enhanced-content, which keep their SVG.
 */
public class RecolorIconCommand implements Command {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    static final Parameter<Integer> SPID = Parameter.ofInt("spid")
        .spid().description("The icon's shape id").llmName("targetSpid").required().build();
    static final Parameter<String> COLOR = Parameter.ofString("color", ShapeCommandFactory::normalizeColor)
        .description("New colour: hex (FFFFFF) or theme colour (accent1)").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Recolour an icon placed with enhanced-content")
        .llmEnabled(true)
        .llmDescription("Recolour an icon already on a slide.")
        .parameter(SLIDE).parameter(SPID).parameter(COLOR)
        .example("recolor-icon 2 5 accent1")
        .example("recolor-icon --slide 2 --spid 5 --color FFFFFF")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(RecolorIconCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new RecolorIconCommand(p.get(SLIDE), p.get(SPID), p.get(COLOR), ctx.orchestrator());
    }

    private final int slideNumber;
    private final int spid;
    private final String color;
    private final PPTXOrchestrator orchestrator;
    private boolean executed = false;
    /** The colour before this command ("#RRGGBB"); null if the icon was never coloured. */
    private String previousColor;

    public RecolorIconCommand(int slideNumber, int spid, String color, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        this.slideNumber = slideNumber;
        this.spid = spid;
        this.color = color;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        previousColor = apply(color);
        executed = true;
    }

    @Override
    public void undo() {
        if (!canUndo()) throw new CommandExecutionException(getDescription(), "undo", "Nothing to undo");
        apply(previousColor);
        executed = false;
    }

    /** Recolour to a hex or theme colour; returns the colour the icon had. */
    private String apply(String spec) {
        OrchestrationContext ctx = orchestrator.getContext()
            .orElseThrow(() -> new CommandExecutionException(getDescription(), "execute", "No presentation loaded"));
        String hex = TextRunInspector.resolveColor(ctx.getDocument(), orchestrator.getClrMap(), spec);
        if (hex == null) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Couldn't resolve colour '" + spec + "' against this deck's theme");
        }
        try {
            return IconRecolorer.recolor(ctx.getDocument(), ctx.getRelationshipManager(), slideNumber, spid,
                hex.substring(1));
        } catch (IllegalArgumentException e) {
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage());
        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "execute", "Failed to recolour: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean canUndo() { return executed && previousColor != null; }

    @Override
    public String getDescription() {
        return "Recolour icon SPID " + spid + " on slide " + slideNumber + " to " + color;
    }

    @Override
    public boolean isExecuted() { return executed; }
}
