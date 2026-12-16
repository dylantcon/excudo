package com.excudo.core.commands.mutating.deck;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.commands.meta.ExportLibraryCommand;
import com.excudo.core.components.LibraryEntry;
import com.excudo.core.components.LibraryStore;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.model.PartSnapshot;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Bring components and slide scripts into the deck from a library file
 * (export-library) or straight from another deck or template, with the
 * components they use.
 */
public class ImportLibraryCommand implements Command, ReportsNotes {

    static final Parameter<String> FILENAME = Parameter.ofString("filename")
        .description("Where they are: a library (.xml) or a deck or template (.pptx, .potx)").required().build();
    static final Parameter<String> NAMES = Parameter.ofString("names")
        .description("Components and slide scripts to import, comma-separated; all of them if left out")
        .required(false).build();
    static final Parameter<Boolean> REPLACE = Parameter.ofBool("replace")
        .description("Replace what the deck already has under the same name, when it differs").required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Import components and slide scripts from a library or another deck")
        .llmEnabled(true)
        .llmDescription("Bring components (define-component) and slide scripts (save-slide-script) into this deck "
            + "from an .xml library made by export-library, or from another .pptx or .potx. Each brings the "
            + "components it uses. A name the deck already has with a different definition is refused unless "
            + "replace is true.")
        .parameter(FILENAME).parameter(NAMES).parameter(REPLACE)
        .example("import-library abar.xml")
        .example("import-library other-deck.pptx --names layer-map --replace true")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(ImportLibraryCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new ImportLibraryCommand(p.get(FILENAME), ExportLibraryCommand.names(p.opt(NAMES).orElse(null)),
            p.opt(REPLACE).orElse(false), ctx.orchestrator());
    }

    private final String filename;
    private final List<String> names;
    private final boolean replace;
    private final PPTXOrchestrator orchestrator;
    private final List<String> notes = new ArrayList<>();
    private PartSnapshot before;
    private boolean executed;

    public ImportLibraryCommand(String filename, List<String> names, boolean replace, PPTXOrchestrator orchestrator) {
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
            LibraryStore.Library there = LibraryStore.readFile(file);
            // Read now, so a later export to it can tell if someone else writes it meanwhile
            if (file.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".xml")) {
                com.excudo.core.utils.FileStamps.remember(file);
            }
            if (there.isEmpty()) throw new IllegalArgumentException(file.getName() + " has no components or slide scripts");
            List<LibraryEntry> chosen = ExportLibraryCommand.pick(there.all(), names, file.getName());
            Set<String> missing = new TreeSet<>();
            List<LibraryEntry> bringing = there.withWhatTheyUse(chosen, missing);
            LibraryStore.Library here = LibraryStore.read(doc);
            missing.removeAll(here.components().keySet());
            if (!missing.isEmpty()) {
                throw new IllegalArgumentException("What's being imported uses " + String.join(", ", missing)
                    + ", which neither " + file.getName() + " nor the deck has");
            }

            // The same definition the deck has already is left alone; a different one is a clash
            List<LibraryEntry> toPut = new ArrayList<>();
            List<String> same = new ArrayList<>();
            List<String> clashes = new ArrayList<>();
            for (LibraryEntry e : bringing) {
                LibraryEntry mine = here.entry(e.name());
                if (mine == null) toPut.add(e);
                else if (mine.equals(e)) same.add(e.name());
                else {
                    clashes.add(e.name());
                    toPut.add(e);
                }
            }
            if (!replace && !clashes.isEmpty()) {
                throw new IllegalArgumentException("The deck already has a different " + String.join(", ", clashes)
                    + "; pass replace true to replace " + (clashes.size() == 1 ? "it" : "them")
                    + ", or names to import the others");
            }

            before = PartSnapshot.of(doc, LibraryStore::touches);
            // What's used goes in before what uses it
            List<LibraryEntry> pending = new ArrayList<>(toPut);
            Set<String> present = new TreeSet<>(here.components().keySet());
            while (!pending.isEmpty()) {
                LibraryEntry next = pending.stream().filter(e -> present.containsAll(withoutSelf(e))).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Components that use each other can't be imported: "
                        + String.join(", ", pending.stream().map(LibraryEntry::name).toList())));
                LibraryStore.put(doc, ctx.getRelationshipManager(), next);
                present.add(next.name());
                pending.remove(next);
            }
            notes.add("NOTE: import-library: " + (toPut.isEmpty() ? "nothing new"
                    : String.join(", ", toPut.stream().map(this::describe).toList()))
                + (clashes.isEmpty() ? "" : "; replaced " + String.join(", ", clashes))
                + (same.isEmpty() ? "" : "; the deck already had " + String.join(", ", same))
                + ". Place components with place-component, run slide scripts with run_slide_script.");
            executed = true;
        } catch (RuntimeException e) {
            undoIfStarted();
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        } catch (Exception e) {
            undoIfStarted();
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    private static Set<String> withoutSelf(LibraryEntry e) {
        Set<String> uses = new TreeSet<>(e.uses());
        uses.remove(e.name());
        return uses;
    }

    private String describe(LibraryEntry e) {
        return e.kind().toLowerCase(java.util.Locale.ROOT) + " " + e.name()
            + (e.params().isEmpty() ? "" : " (" + String.join(", ", e.params().keySet()) + ")");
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
    @Override public String getDescription() { return "Import library from " + filename; }
    @Override public List<String> getNotes() { return List.copyOf(notes); }
}
