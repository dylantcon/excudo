package com.excudo.core.commands.meta;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.components.LibraryEntry;
import com.excudo.core.components.LibraryStore;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;

import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Write the deck's library (components and slide scripts) to a library file:
 * the same XML the deck keeps them in, on its own, for import-library to
 * bring into another deck. What's exported brings the components it uses.
 */
public class ExportLibraryCommand implements Command, ReportsNotes {

    static final Parameter<String> FILENAME = Parameter.ofString("filename")
        .description("Library file to write (.xml); replaced if it exists").required().build();
    static final Parameter<String> NAMES = Parameter.ofString("names")
        .description("Components and slide scripts to export, comma-separated; all of them if left out")
        .required(false).build();
    static final Parameter<Boolean> OVERWRITE = Parameter.ofBool("overwrite")
        .description("Write even though the file changed on disk since this session read or wrote it, "
            + "replacing those changes").required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Export the deck's components and slide scripts to a library file")
        .llmEnabled(true)
        .llmDescription("Write components (define-component) and slide scripts (save-slide-script) to an .xml "
            + "library, so other decks can use them: import-library reads it, or reads another deck directly. "
            + "Whatever is exported brings the components it uses. Replaces the file, but refuses one "
            + "someone else changed since this session read or wrote it, unless overwrite is true.")
        .parameter(FILENAME).parameter(NAMES).parameter(OVERWRITE)
        .example("export-library abar.xml")
        .example("export-library abar.xml --names layer-map,project-tile")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(ExportLibraryCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new ExportLibraryCommand(p.get(FILENAME), names(p.opt(NAMES).orElse(null)), ctx.orchestrator())
            .withOverwrite(p.opt(OVERWRITE).orElse(false));
    }

    /** "a, b" or ["a","b"] to [a, b]; empty for none. */
    public static List<String> names(String given) {
        List<String> out = new ArrayList<>();
        if (given == null || given.isBlank()) return out;
        String s = given.trim();
        if (s.startsWith("[")) {
            com.google.gson.JsonParser.parseString(s).getAsJsonArray().forEach(e -> out.add(e.getAsString()));
        } else {
            for (String n : s.split(",")) if (!n.isBlank()) out.add(n.trim());
        }
        return out;
    }

    /** The named ones from {@code all}, in the order named; all of them if none are named. */
    public static List<LibraryEntry> pick(Map<String, LibraryEntry> all, List<String> names, String where) {
        if (names.isEmpty()) return new ArrayList<>(all.values());
        Map<String, LibraryEntry> out = new LinkedHashMap<>();
        for (String n : names) {
            LibraryEntry d = all.get(LibraryEntry.normalizeName(n));
            if (d == null) {
                throw new IllegalArgumentException(where + " has no component or slide script named '" + n + "'"
                    + (all.isEmpty() ? "" : "; it has " + String.join(", ", all.keySet())));
            }
            out.put(d.name(), d);
        }
        return new ArrayList<>(out.values());
    }

    private final String filename;
    private final List<String> names;
    private final PPTXOrchestrator orchestrator;
    private final List<String> notes = new ArrayList<>();
    private boolean executed;
    private boolean overwrite;

    public ExportLibraryCommand withOverwrite(boolean overwrite) {
        this.overwrite = overwrite;
        return this;
    }

    public ExportLibraryCommand(String filename, List<String> names, PPTXOrchestrator orchestrator) {
        this.filename = filename;
        this.names = names == null ? List.of() : List.copyOf(names);
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            if (!filename.toLowerCase(java.util.Locale.ROOT).endsWith(".xml")) {
                throw new IllegalArgumentException("A component library is an .xml file, not " + filename);
            }
            var ctx = orchestrator.getContext().orElseThrow(() -> new IllegalStateException("No presentation open"));
            LibraryStore.Library library = LibraryStore.read(ctx.getDocument());
            if (library.isEmpty()) {
                throw new IllegalArgumentException("The deck's library is empty; add to it with define-component or "
                    + "save-slide-script");
            }
            List<LibraryEntry> chosen = library.withWhatTheyUse(pick(library.all(), names, "The deck"),
                new java.util.TreeSet<>());
            File file = new File(filename);
            if (!overwrite && com.excudo.core.utils.FileStamps.changedSince(file)) {
                throw new IllegalArgumentException(file.getAbsolutePath() + " changed on disk since this session read "
                    + "or wrote it: someone else has written to it. Exporting would replace their changes. Export "
                    + "under another name, or pass overwrite: true to replace them.");
            }
            if (file.getAbsoluteFile().getParentFile() != null) file.getAbsoluteFile().getParentFile().mkdirs();
            var t = TransformerFactory.newInstance().newTransformer();
            t.setOutputProperty(OutputKeys.INDENT, "yes");
            t.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            t.transform(new DOMSource(LibraryStore.library(chosen)), new StreamResult(file));
            com.excudo.core.utils.FileStamps.remember(file);
            notes.add("NOTE: export-library: wrote " + String.join(", ", chosen.stream().map(LibraryEntry::name).toList())
                + " to " + file.getAbsolutePath() + "; import-library brings them into another deck.");
            executed = true;
        } catch (RuntimeException e) {
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    /** Writing a file isn't undone, as with save. */
    @Override public void undo() { throw new CommandExecutionException(getDescription(), "undo", "Exporting can't be undone"); }
    @Override public boolean canUndo() { return false; }
    @Override public boolean isExecuted() { return executed; }
    @Override public String getDescription() { return "Export library to " + filename; }
    @Override public List<String> getNotes() { return List.copyOf(notes); }
}
