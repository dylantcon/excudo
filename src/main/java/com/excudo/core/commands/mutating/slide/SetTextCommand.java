package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.TextBodyJsonParser;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.model.TextBody;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.results.ExecutionResult;

/**
 * GoF Command that replaces a shape's text body with a richly-formatted TextBody.
 * Supports undo by capturing the original shape element before modification.
 *
 * <p>Self-registers via {@link com.excudo.core.commands.CommandClassRegistry}:
 * the canonical name {@code set-text} derives from the class name.
 */
public class SetTextCommand extends com.excudo.core.commands.ShapeEditCommand {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    static final Parameter<Integer> SPID = Parameter.ofInt("spid")
        .spid().description("Shape ID").llmName("targetSpid").required().build();
    // JSON body parsed straight into the typed TextBody by the key's parser.
    static final Parameter<TextBody> JSON = Parameter.of("json", TextBodyJsonParser::parse)
        .description("JSON array of paragraphs, each with its runs").llmName("paragraphs").required().variableLength(true).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Set rich text body on a shape from JSON")
        .llmEnabled(true)
        .llmDescription("Replace a shape's text with paragraphs of differently formatted runs, for what "
            + "markdown can't say: a colour, size or font per run, highlight, alignment, spacing. paragraphs is a "
            + "JSON array: [{\"algn\":\"l\",\"runs\":[{\"text\":\"FAIL \",\"color\":\"F85149\",\"b\":true},"
            + "{\"text\":\"Each_project_uses...\",\"color\":\"E6EDF3\",\"font\":\"Consolas\",\"sz\":16}]}]. "
            + "Run keys: text, b, i, u, sz (points), color (hex) or schemeColor, font, highlight. Paragraph keys: "
            + "runs, algn (l, ctr, r), lvl, bullet, spcBef, spcAft, lnSpc.")
        .parameter(SLIDE)
        .parameter(SPID)
        .parameter(JSON)
        .example("set-text 1 3 '[{\"runs\":[{\"text\":\"Bold\",\"b\":true}]}]'")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(SetTextCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new SetTextCommand(p.get(SLIDE), p.get(SPID), p.get(JSON), ctx.orchestrator());
    }

    private final TextBody textBody;

    public SetTextCommand(int slideNumber, int spid, TextBody textBody, PPTXOrchestrator orchestrator) {
        super(slideNumber, spid, orchestrator);
        if (textBody == null) throw new IllegalArgumentException("TextBody cannot be null");
        this.textBody = textBody;
    }

    @Override
    protected ExecutionResult<?> edit() {
        return orchestrator.setTextBody(slideNumber, spid, textBody);
    }

    @Override
    public String getDescription() {
        return String.format("Set rich text on SPID %d slide %d (%d paragraphs)", spid, slideNumber, textBody.getParagraphs().size());
    }
}
