package com.excudo.core.commands.mutating.deck;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.commands.meta.ExportComponentsCommand;
import com.excudo.core.components.ComponentDefinition;
import com.excudo.core.components.ComponentStore;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.model.PartSnapshot;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Bring components into the deck from a library file (export-components) or
 * straight from another deck or template.
 */
public class ImportComponentsCommand implements Command, ReportsNotes {

    static final Parameter<String> FILENAME = Parameter.ofString("filename")
        .description("Where they are: a library (.xml) or a deck or template (.pptx, .potx)").required().build();
    static final Parameter<String> NAMES = Parameter.ofString("names")
        .description("Components to import, comma-separated; all of them if left out").required(false).build();
    static final Parameter<Boolean> REPLACE = Parameter.ofBool("replace")
        .description("Replace components the deck already has with the same name").required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Import components from a library or another deck")
        .llmEnabled(true)
        .llmDescription("Bring components (define-component) into this deck from an .xml library made by "
            + "export-components, or from another .pptx or .potx, so place-component can place them here. "
            + "A name the deck already has is refused unless replace is true.")
        .parameter(FILENAME).parameter(NAMES).parameter(REPLACE)
        .example("import-components tiles.xml")
        .example("import-components other-deck.pptx --names project-tile --replace true")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(ImportComponentsCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new ImportComponentsCommand(p.get(FILENAME), ExportComponentsCommand.names(p.opt(NAMES).orElse(null)),
            p.opt(REPLACE).orElse(false), ctx.orchestrator());
    }

    private final String filename;
    private final List<String> names;
    private final boolean replace;
    private final PPTXOrchestrator orchestrator;
    private final List<String> notes = new ArrayList<>();
    private PartSnapshot before;
    private boolean executed;

    public ImportComponentsCommand(String filename, List<String> names, boolean replace, PPTXOrchestrator orchestrator) {
        this.filename = filename;
        this.names = names == null ? List.of() : List.copyOf(names);
        this.replace = replace;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            var ctx = orchestrator.getContext().orElseThrow(() -> new IllegalStateException("No presentation open"));
            PPTXDocument doc = ctx.getDocument();
            File file = new File(filename);
            Map<String, ComponentDefinition> there = ComponentStore.readFile(file);
            // Read now, so a later export to it can tell if someone else writes it meanwhile
            if (file.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".xml")) {
                com.excudo.core.utils.FileStamps.remember(file);
            }
            if (there.isEmpty()) throw new IllegalArgumentException(file.getName() + " has no components");
            List<ComponentDefinition> chosen = ExportComponentsCommand.pick(there, names, file.getName());
            Map<String, ComponentDefinition> here = ComponentStore.list(doc);
            List<String> clashes = chosen.stream().map(ComponentDefinition::name).filter(here::containsKey).toList();
            if (!replace && !clashes.isEmpty()) {
                throw new IllegalArgumentException("The deck already has " + String.join(", ", clashes)
                    + "; pass replace true to replace " + (clashes.size() == 1 ? "it" : "them")
                    + ", or names to import the others");
            }
            before = PartSnapshot.of(doc, ComponentStore::touches);
            for (ComponentDefinition d : chosen) ComponentStore.put(doc, ctx.getRelationshipManager(), d);
            notes.add("NOTE: import-components: " + String.join(", ", chosen.stream().map(this::describe).toList())
                + (clashes.isEmpty() ? "" : "; replaced " + String.join(", ", clashes))
                + ". Place with place-component.");
            executed = true;
        } catch (RuntimeException e) {
            undoIfStarted();
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        } catch (Exception e) {
            undoIfStarted();
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    private String describe(ComponentDefinition d) {
        return d.name() + (d.params().isEmpty() ? "" : " (" + String.join(", ", d.params().keySet()) + ")");
    }

    private void undoIfStarted() {
        if (before != null) {
            before.restore();
            resync();
            before = null;
        }
    }

    private void resync() {
        orchestrator.getContext().ifPresent(c -> {
            try {
                c.getRelationshipManager().resyncReservedRIds();
            } catch (Exception ignored) {
                // the rels are back as they were; resync is housekeeping
            }
        });
    }

    @Override
    public void undo() {
        if (!executed) throw new CommandExecutionException(getDescription(), "undo", "Not executed");
        before.restore();
        resync();
        notes.clear();
        executed = false;
    }

    @Override public boolean canUndo() { return executed; }
    @Override public boolean isExecuted() { return executed; }
    @Override public String getDescription() { return "Import components from " + filename; }
    @Override public List<String> getNotes() { return List.copyOf(notes); }
}
