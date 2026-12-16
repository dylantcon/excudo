package com.excudo.core.commands.mutating.deck;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.commands.meta.ExportLibraryCommand;
import com.excudo.core.components.Components;
import com.excudo.core.components.LibraryEntry;
import com.excudo.core.components.LibraryStore;
import com.excudo.core.components.ShapeTags;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.model.PartSnapshot;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Take components or slide scripts out of the deck's library. Shapes already
 * placed stay as they are: an instance of a removed component is an ordinary
 * group from then on (synthesis copies it shape by shape), until the
 * component comes back.
 */
public class RemoveFromLibraryCommand implements Command, ReportsNotes {

    static final Parameter<String> NAMES = Parameter.ofString("names")
        .description("Components and slide scripts to remove, comma-separated").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Remove components or slide scripts from the deck's library")
        .llmEnabled(true)
        .llmDescription("Take components (define-component) or slide scripts (save-slide-script) out of the deck. "
            + "A component something else in the library uses is refused until that goes too (name both). "
            + "Shapes already placed stay; instances of a removed component become ordinary groups.")
        .parameter(NAMES)
        .example("remove-from-library layer-map")
        .example("remove-from-library layer-map,project-tile")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(RemoveFromLibraryCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new RemoveFromLibraryCommand(ExportLibraryCommand.names(p.get(NAMES)), ctx.orchestrator());
    }

    private final List<String> names;
    private final PPTXOrchestrator orchestrator;
    private final List<String> notes = new ArrayList<>();
    private PartSnapshot before;
    private boolean executed;

    public RemoveFromLibraryCommand(List<String> names, PPTXOrchestrator orchestrator) {
        this.names = names == null ? List.of() : List.copyOf(names);
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            if (names.isEmpty()) throw new IllegalArgumentException("Name what to remove");
            var ctx = orchestrator.getContext().orElseThrow(() -> new IllegalStateException("No presentation open"));
            PPTXDocument doc = ctx.getDocument();
            LibraryStore.Library library = LibraryStore.read(doc);
            List<LibraryEntry> going = ExportLibraryCommand.pick(library.all(), names, "The deck");
            Set<String> gone = new TreeSet<>();
            going.forEach(e -> gone.add(e.name()));

            // Nothing staying may need what's going
            Map<String, List<String>> neededBy = new TreeMap<>();
            for (LibraryEntry e : library.all().values()) {
                if (gone.contains(e.name())) continue;
                for (String c : e.uses()) {
                    if (gone.contains(c)) neededBy.computeIfAbsent(c, k -> new ArrayList<>()).add(e.name());
                }
            }
            if (!neededBy.isEmpty()) {
                List<String> why = new ArrayList<>();
                neededBy.forEach((c, users) -> why.add(String.join(", ", users) + " " + (users.size() == 1 ? "uses " : "use ") + c));
                throw new IllegalArgumentException(String.join("; ", why)
                    + ". Remove " + (neededBy.values().stream().mapToInt(List::size).sum() == 1 ? "it" : "them")
                    + " too, or first");
            }

            before = PartSnapshot.of(doc, LibraryStore::touches);
            LibraryStore.remove(doc, gone);
            Map<String, Integer> placed = placedInstances(doc, gone);
            notes.add("NOTE: remove-from-library: removed " + String.join(", ", going.stream()
                .map(e -> e.kind().toLowerCase(java.util.Locale.ROOT) + " " + e.name()).toList()) + "."
                + (placed.isEmpty() ? "" : " Already placed: " + String.join(", ", placed.entrySet().stream()
                    .map(p -> p.getValue() + " " + p.getKey()).toList())
                    + "; they stay on their slides as ordinary groups (import or define the component again to "
                    + "make them instances again)."));
            executed = true;
        } catch (RuntimeException e) {
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    /** How many instances of each of these components the slides have. */
    private static Map<String, Integer> placedInstances(PPTXDocument doc, Set<String> components) {
        Map<String, Integer> out = new TreeMap<>();
        for (int slide : doc.getSlideNumbers()) {
            NodeList groups = doc.getSlideDocument(slide).getElementsByTagNameNS("*", "grpSp");
            for (int i = 0; i < groups.getLength(); i++) {
                String c = ShapeTags.read(doc, slide, (Element) groups.item(i)).get(Components.TAG_COMPONENT);
                if (c != null && components.contains(c)) out.merge(c, 1, Integer::sum);
            }
        }
        return out;
    }

    @Override
    public void undo() {
        if (!executed) throw new CommandExecutionException(getDescription(), "undo", "Not executed");
        before.restore();
        notes.clear();
        executed = false;
    }

    @Override public boolean canUndo() { return executed; }
    @Override public boolean isExecuted() { return executed; }
    @Override public String getDescription() { return "Remove " + String.join(", ", names) + " from the library"; }
    @Override public List<String> getNotes() { return List.copyOf(notes); }
}
