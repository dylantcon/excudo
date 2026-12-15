package com.excudo.core.commands.mutating.notes;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.results.ExecutionResult;

/**
 * GoF Command for adding speaker notes to a slide.
 *
 * Creates or updates notes on the specified slide, handling all OOXML
 * plumbing: notes slide XML, relationships, and content type registration.
 *
 * <p>Self-registers via {@link com.excudo.core.commands.CommandClassRegistry}:
 * the canonical name {@code add-notes} derives from the class name.
 */
public class AddNotesCommand implements Command {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    static final Parameter<String> TEXT = Parameter.ofString("text")
        .description("Notes text; each line becomes a paragraph").required().variableLength(true).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Set a slide's speaker notes, replacing any it has")
        .llmEnabled(true)
        .parameter(SLIDE)
        .parameter(TEXT)
        .example("add-notes 1 \"Speaker notes for slide 1\"")
        .example("add-notes --slide 2 --text \"Key talking points for this slide\"")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(AddNotesCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new AddNotesCommand(p.get(SLIDE), p.get(TEXT), ctx.orchestrator());
    }

    private final int slideNumber;
    private final String notesText;
    private final PPTXOrchestrator orchestrator;
    private boolean executed = false;
    /** The notes before this command; null when the slide had none. */
    private String previousNotes;

    public AddNotesCommand(int slideNumber, String notesText, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        if (notesText == null || notesText.isEmpty()) throw new IllegalArgumentException("Notes text cannot be empty");
        if (slideNumber <= 0) throw new IllegalArgumentException("Slide number must be positive");
        this.slideNumber = slideNumber;
        this.notesText = notesText;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            previousNotes = orchestrator.getContext()
                .map(c -> c.getDocument())
                .filter(d -> d != null && d.hasSlide(slideNumber))
                .map(d -> com.excudo.xml.writers.SpeakerNotesWriter.getNotes(d, slideNumber))
                .orElse(null);
            snapshot = orchestrator.getContext().map(c -> c.getDocument())
                .map(d -> com.excudo.core.model.PartSnapshot.of(d, AddNotesCommand::notesMayTouch)).orElse(null);
            ExecutionResult<Void> result = orchestrator.addNotes(slideNumber, notesText);
            if (result.isSuccess()) {
                executed = true;
            } else {
                throw new CommandExecutionException(getDescription(), "execute", "Failed: " + result.getMessage());
            }
        } catch (CommandExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    @Override
    public void undo() {
        if (!executed) throw new CommandExecutionException(getDescription(), "undo", "Not executed");
        // Back to the parts as they were: a slide that had no notes loses its notes
        // slide, and a deck that had no notes master loses the one made for it
        if (snapshot != null) {
            snapshot.restore();
        } else {
            ExecutionResult<Void> result = orchestrator.addNotes(slideNumber, previousNotes == null ? "" : previousNotes);
            if (!result.isSuccess()) {
                throw new CommandExecutionException(getDescription(), "undo", "Failed: " + result.getMessage());
            }
        }
        executed = false;
    }

    private com.excudo.core.model.PartSnapshot snapshot;

    /** Parts adding notes can create or change. */
    private static boolean notesMayTouch(String part) {
        return part.startsWith("ppt/notesSlides/") || part.startsWith("ppt/notesMasters/")
            || part.startsWith("ppt/theme/") || part.startsWith("ppt/slides/_rels/")
            || part.equals("ppt/presentation.xml") || part.equals("ppt/_rels/presentation.xml.rels")
            || part.equals("[Content_Types].xml");
    }

    @Override
    public boolean canUndo() { return executed; }

    @Override
    public String getDescription() {
        return String.format("Add notes to slide %d: \"%s\"", slideNumber,
            notesText.length() > 50 ? notesText.substring(0, 50) + "..." : notesText);
    }

    @Override
    public boolean isExecuted() { return executed; }

    public int getSlideNumber() { return slideNumber; }
}
