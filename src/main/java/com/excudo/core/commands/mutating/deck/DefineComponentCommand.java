package com.excudo.core.commands.mutating.deck;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.components.ComponentDefinition;
import com.excudo.core.components.ComponentStore;
import com.excudo.core.components.Components;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.model.PartSnapshot;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Make a group on a slide reusable: a component, kept in the deck, that
 * place-component stamps out with its own values.
 */
public class DefineComponentCommand implements Command, ReportsNotes {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide the example group is on").llmName("slideNumber").required().build();
    static final Parameter<Integer> GROUP = Parameter.ofInt("group")
        .spid().description("The example: a group of the shapes that make up one of these").llmName("targetSpid")
        .required().build();
    static final Parameter<String> COMPONENT = Parameter.ofString("name")
        .description("What to call it (project-tile); defining a name again replaces it").required().build();
    static final Parameter<String> PARAMS = Parameter.ofString("params")
        .description("What varies, as a JSON object: parameter name to a shape id and property, or a list of them, "
            + "e.g. {\"title\":\"12.text\",\"hue\":[\"10.fill\",\"11.line\"]}. Properties: text, fill, line, fontColor.")
        .required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Define a reusable component from a group")
        .llmEnabled(true)
        .llmDescription("Turn a group you built into a component kept in the deck, so the same design can be placed "
            + "again and again with place-component, only the parameters changing (a tile's title and colour, a "
            + "badge's count). Build one example, group it, then define it here, naming what varies.")
        .parameter(SLIDE).parameter(GROUP).parameter(COMPONENT).parameter(PARAMS)
        .example("define-component 1 6 project-tile --params {\"title\":\"3.text\",\"hue\":\"2.fill\"}")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(DefineComponentCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new DefineComponentCommand(p.get(SLIDE), p.get(GROUP), p.get(COMPONENT),
            parseParams(p.opt(PARAMS).orElse("{}")), ctx.orchestrator());
    }

    /** {"title":"12.text","hue":["10.fill","11.line"]} */
    static Map<String, List<String>> parseParams(String json) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(json.isBlank() ? "{}" : json);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("params must be a JSON object, like {\"title\":\"12.text\"}");
        }
        if (!parsed.isJsonObject()) throw new IllegalArgumentException("params must be a JSON object, like {\"title\":\"12.text\"}");
        for (Map.Entry<String, JsonElement> e : ((JsonObject) parsed).entrySet()) {
            List<String> bs = new ArrayList<>();
            if (e.getValue().isJsonArray()) e.getValue().getAsJsonArray().forEach(b -> bs.add(b.getAsString()));
            else bs.add(e.getValue().getAsString());
            out.put(e.getKey(), bs);
        }
        return out;
    }

    private final int slideNumber;
    private final int groupSpid;
    private final String name;
    private final Map<String, List<String>> params;
    private final PPTXOrchestrator orchestrator;
    private final List<String> notes = new ArrayList<>();
    private PartSnapshot before;
    private boolean executed;

    public DefineComponentCommand(int slideNumber, int groupSpid, String name, Map<String, List<String>> params,
                                  PPTXOrchestrator orchestrator) {
        this.slideNumber = slideNumber;
        this.groupSpid = groupSpid;
        this.name = ComponentDefinition.normalizeName(name);
        this.params = params;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            var ctx = orchestrator.getContext().orElseThrow(() -> new IllegalStateException("No presentation open"));
            PPTXDocument doc = ctx.getDocument();
            ComponentDefinition def = Components.define(orchestrator, slideNumber, groupSpid, name, params);
            boolean replacing = ComponentStore.list(doc).containsKey(def.name());
            before = PartSnapshot.of(doc, DefineComponentCommand::touches);
            ComponentStore.put(doc, ctx.getRelationshipManager(), def);
            notes.add("NOTE: define-component: " + def.name() + (replacing ? " replaced" : " defined")
                + (def.params().isEmpty() ? " with no parameters" : ", parameters " + String.join(", ", def.params().keySet()))
                + "; place it with place-component.");
            executed = true;
        } catch (RuntimeException e) {
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    /** Parts a definition can create or change. */
    private static boolean touches(String part) {
        return part.startsWith("ppt/tags/") || part.equals("ppt/presentation.xml")
            || part.equals("ppt/_rels/presentation.xml.rels") || part.equals("[Content_Types].xml");
    }

    @Override
    public void undo() {
        if (!executed) throw new CommandExecutionException(getDescription(), "undo", "Not executed");
        before.restore();
        try {
            orchestrator.getContext().ifPresent(c -> {
                try {
                    c.getRelationshipManager().resyncReservedRIds();
                } catch (Exception ignored) {
                    // the rels are back as they were; resync is housekeeping
                }
            });
        } finally {
            notes.clear();
            executed = false;
        }
    }

    @Override public boolean canUndo() { return executed; }
    @Override public boolean isExecuted() { return executed; }
    @Override public String getDescription() { return "Define component " + name + " from SPID " + groupSpid; }
    @Override public List<String> getNotes() { return List.copyOf(notes); }
}
