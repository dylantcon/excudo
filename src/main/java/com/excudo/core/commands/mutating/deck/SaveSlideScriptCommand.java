package com.excudo.core.commands.mutating.deck;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.components.Components;
import com.excudo.core.components.LibraryStore;
import com.excudo.core.components.StoredScript;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.model.PartSnapshot;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Keep a slide's script in the deck's library, with parameters for what
 * changes between uses, so run_slide_script can build more slides like it
 * by name.
 */
public class SaveSlideScriptCommand implements Command, ReportsNotes {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("The slide to store").llmName("slideNumber").required().build();
    static final Parameter<String> SCRIPT = Parameter.ofString("name")
        .description("What to call it (layer-map); storing a name again replaces it").required().build();
    static final Parameter<String> PARAMS = Parameter.ofString("params")
        .description("What changes between uses, as a JSON object: parameter name to a shape id and property, or "
            + "a list of them, e.g. {\"heading\":\"2.text\",\"accent\":[\"5.fill\",\"6.line\"]}. Properties: text, "
            + "fill, line, fontColor; for a placed component, one of its parameters ({\"api\":\"9.title\"}).")
        .required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Store a slide's script in the deck, with parameters")
        .llmEnabled(true)
        .llmDescription("Keep what synthesize_slide_script makes of a slide in the deck's library, naming what "
            + "changes from one use to the next, so run_slide_script can build another slide like it by name with "
            + "new values. Components the slide places stay components. It travels with the deck, and "
            + "export-library / import-library carry it to others.")
        .parameter(SLIDE).parameter(SCRIPT).parameter(PARAMS)
        .example("save-slide-script 3 layer-map --params {\"heading\":\"2.text\"}")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(SaveSlideScriptCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new SaveSlideScriptCommand(p.get(SLIDE), p.get(SCRIPT),
            DefineComponentCommand.parseParams(p.opt(PARAMS).orElse("{}")), ctx.orchestrator());
    }

    private final int slideNumber;
    private final String name;
    private final Map<String, List<String>> params;
    private final PPTXOrchestrator orchestrator;
    private final List<String> notes = new ArrayList<>();
    private PartSnapshot before;
    private boolean executed;

    public SaveSlideScriptCommand(int slideNumber, String name, Map<String, List<String>> params,
                                  PPTXOrchestrator orchestrator) {
        this.slideNumber = slideNumber;
        this.name = name;
        this.params = params;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            var ctx = orchestrator.getContext().orElseThrow(() -> new IllegalStateException("No presentation open"));
            PPTXDocument doc = ctx.getDocument();
            List<String> warnings = new ArrayList<>();
            StoredScript script = Components.saveScript(orchestrator, slideNumber, name, params, warnings);
            boolean replacing = LibraryStore.read(doc).scripts().containsKey(script.name());
            before = PartSnapshot.of(doc, LibraryStore::touches);
            LibraryStore.put(doc, ctx.getRelationshipManager(), script);
            notes.add("NOTE: save-slide-script: " + script.name() + (replacing ? " replaced" : " stored") + ", "
                + script.specs().size() + " steps"
                + (script.params().isEmpty() ? "" : ", parameters " + String.join(", ", script.params().keySet()))
                + (script.uses().isEmpty() ? "" : ", uses " + String.join(", ", script.uses()))
                + "; run it with run_slide_script name " + script.name() + ".");
            for (String w : warnings) notes.add("WARNING: " + w);
            executed = true;
        } catch (RuntimeException e) {
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    @Override
    public void undo() {
        if (!executed) throw new CommandExecutionException(getDescription(), "undo", "Not executed");
        before.restore();
        orchestrator.getContext().ifPresent(c -> {
            try {
                c.getRelationshipManager().resyncReservedRIds();
            } catch (Exception ignored) {
                // the rels are back as they were; resync is housekeeping
            }
        });
        notes.clear();
        executed = false;
    }

    @Override public boolean canUndo() { return executed; }
    @Override public boolean isExecuted() { return executed; }
    @Override public String getDescription() { return "Save slide " + slideNumber + " as script " + name; }
    @Override public List<String> getNotes() { return List.copyOf(notes); }
}
