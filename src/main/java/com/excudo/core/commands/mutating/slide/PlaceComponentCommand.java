package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.CreatesShapes;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.components.ComponentDefinition;
import com.excudo.core.components.ComponentStore;
import com.excudo.core.components.Components;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Place a component: run its slide script with these values on a slide,
 * and move the group it makes to where it's wanted. The group is an ordinary
 * PowerPoint group, named for its component and values so it can be found
 * (and, synthesized, placed again rather than copied shape by shape).
 */
public class PlaceComponentCommand implements Command, CreatesShapes, ReportsNotes {

    /** An instance's name: this, the component, then |param=value pairs. */
    public static final String TAG_PREFIX = "excudo:component:";

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide to place it on").llmName("slideNumber").required().build();
    static final Parameter<String> COMPONENT = Parameter.ofString("name")
        .description("The component (define-component made it; get_presentation_overview lists them)").required().build();
    static final Parameter<Long> X = Parameter.ofUnit("x")
        .description("Left edge: EMU, or with a unit (1in, 72pt, 96px); default where the example was").required(false).build();
    static final Parameter<Long> Y = Parameter.ofUnit("y")
        .description("Top edge; default where the example was").required(false).build();
    static final Parameter<String> VALUES = Parameter.ofString("values")
        .description("Parameter values as a JSON object, e.g. {\"title\":\"Domain\",\"hue\":\"F0883E\"}; one left out "
            + "keeps the example's").required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Place a component on a slide")
        .llmEnabled(true)
        .llmDescription("Place a component (made with define-component) on a slide at x, y, with its parameters set. "
            + "It arrives as an ordinary group; the result gives its SPID.")
        .parameter(SLIDE).parameter(COMPONENT).parameter(X).parameter(Y).parameter(VALUES)
        .example("place-component 2 project-tile --x 1in --y 2in --values {\"title\":\"Domain\",\"hue\":\"F0883E\"}")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(PlaceComponentCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new PlaceComponentCommand(p.get(SLIDE), p.get(COMPONENT), p.opt(X).orElse(null), p.opt(Y).orElse(null),
            parseValues(p.opt(VALUES).orElse("{}")), ctx.orchestrator());
    }

    static Map<String, String> parseValues(String json) {
        Map<String, String> out = new LinkedHashMap<>();
        JsonElement parsed;
        try {
            parsed = JsonParser.parseString(json.isBlank() ? "{}" : json);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("values must be a JSON object, like {\"title\":\"Domain\"}");
        }
        if (!parsed.isJsonObject()) throw new IllegalArgumentException("values must be a JSON object, like {\"title\":\"Domain\"}");
        for (Map.Entry<String, JsonElement> e : ((JsonObject) parsed).entrySet()) out.put(e.getKey(), e.getValue().getAsString());
        return out;
    }

    private final int slideNumber;
    private final String component;
    private final Long x;
    private final Long y;
    private final Map<String, String> values;
    private final PPTXOrchestrator orchestrator;

    private final List<Command> done = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private Integer groupSpid;
    private boolean executed;

    public PlaceComponentCommand(int slideNumber, String component, Long x, Long y, Map<String, String> values,
                                 PPTXOrchestrator orchestrator) {
        this.slideNumber = slideNumber;
        this.component = ComponentDefinition.normalizeName(component);
        this.x = x;
        this.y = y;
        this.values = values == null ? Map.of() : values;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            ComponentDefinition def = ComponentStore.get(
                orchestrator.getContext().orElseThrow(() -> new IllegalStateException("No presentation open")).getDocument(),
                component);
            RunSlideScriptCommand run = new RunSlideScriptCommand(slideNumber, Components.fill(def, values), orchestrator, null);
            run.execute();
            done.add(run);
            groupSpid = run.getSpidMap().get(def.sourceGroupSpid());
            if (groupSpid == null) throw new IllegalStateException("the component's group wasn't made");
            long tx = x != null ? x : def.originX(), ty = y != null ? y : def.originY();
            if (tx != def.originX() || ty != def.originY()) {
                MoveShapeCommand move = new MoveShapeCommand(slideNumber, groupSpid, tx, ty, orchestrator);
                move.execute();
                done.add(move);
            }
            var renamed = orchestrator.updateShapeName(slideNumber, groupSpid, tag(def.name(), values));
            if (renamed == null || !renamed.isSuccess()) throw new IllegalStateException("couldn't name the group");
            notes.add("NOTE: place-component: " + def.name() + " is group SPID " + groupSpid + ".");
            executed = true;
        } catch (RuntimeException e) {
            rollback();
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    /** "excudo:component:project-tile|hue=F0883E|title=Domain" (values URL-encoded). */
    public static String tag(String component, Map<String, String> values) {
        StringBuilder sb = new StringBuilder(TAG_PREFIX).append(component);
        new java.util.TreeMap<>(values).forEach((k, v) -> sb.append('|').append(ComponentDefinition.normalizeName(k))
            .append('=').append(URLEncoder.encode(v, StandardCharsets.UTF_8)));
        return sb.toString();
    }

    /** The component an instance's name says it is, or null. */
    public static String componentOf(String groupName) {
        if (groupName == null || !groupName.startsWith(TAG_PREFIX)) return null;
        String rest = groupName.substring(TAG_PREFIX.length());
        int bar = rest.indexOf('|');
        return bar < 0 ? rest : rest.substring(0, bar);
    }

    /** The values an instance's name records. */
    public static Map<String, String> valuesOf(String groupName) {
        Map<String, String> out = new LinkedHashMap<>();
        if (componentOf(groupName) == null) return out;
        String[] parts = groupName.substring(TAG_PREFIX.length()).split("\\|");
        for (int i = 1; i < parts.length; i++) {
            int eq = parts[i].indexOf('=');
            if (eq > 0) out.put(parts[i].substring(0, eq), URLDecoder.decode(parts[i].substring(eq + 1), StandardCharsets.UTF_8));
        }
        return out;
    }

    private void rollback() {
        for (int i = done.size() - 1; i >= 0; i--) {
            try {
                done.get(i).undo();
            } catch (RuntimeException ignored) {
                // best effort: the original failure is what the caller should see
            }
        }
        done.clear();
        groupSpid = null;
    }

    @Override
    public void undo() {
        if (!executed) throw new CommandExecutionException(getDescription(), "undo", "Not executed");
        rollback();
        notes.clear();
        executed = false;
    }

    @Override public boolean canUndo() { return executed; }
    @Override public boolean isExecuted() { return executed; }
    @Override public String getDescription() { return "Place component " + component + " on slide " + slideNumber; }
    @Override public List<Integer> getCreatedSpids() { return groupSpid == null ? List.of() : List.of(groupSpid); }
    @Override public List<String> getNotes() { return List.copyOf(notes); }
}
