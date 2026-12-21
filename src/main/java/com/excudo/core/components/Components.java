package com.excudo.core.components;

import com.excudo.core.commands.ShapeCommandFactory;
import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.model.SlideShape;
import com.excudo.core.model.TextColor;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.synthesis.ScriptSynthesizer;
import com.excudo.core.synthesis.ShapeSnapshot;
import com.excudo.core.synthesis.SlideState;
import com.excudo.core.synthesis.SlideStateBuilder;
import com.excudo.core.synthesis.SlideStateDiffer;
import com.excudo.core.synthesis.spec.CommandSpecJson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Defining a component from a group on a slide, and filling in a
 * definition's parameters. Both work on slide scripts: a definition is what
 * the synthesizer makes of the group's shapes alone, and a placement is that
 * script with values written into it, run like any slide script.
 */
public final class Components {

    private Components() {}

    /**
     * The definition of the group {@code groupSpid} on {@code slide}:
     * the script for it and its shapes (diffed against an empty slide, so
     * nothing else comes along) and {@code params}, parameter name to
     * bindings such as "12.text".
     */
    public static ComponentDefinition define(PPTXOrchestrator orchestrator, int slide, int groupSpid, String name,
                                             Map<String, List<String>> params) {
        SlideStateBuilder states = new SlideStateBuilder(orchestrator);
        SlideState current = states.current(slide);
        ShapeSnapshot group = current.shapes().get(groupSpid);
        if (group == null) throw new IllegalArgumentException("No shape with SPID " + groupSpid + " on slide " + slide);
        if (group.type() != SlideShape.ShapeType.GROUP) {
            throw new IllegalArgumentException("SPID " + groupSpid + " isn't a group: group the shapes first (group-shapes)");
        }

        // The group and everything inside it, at any depth
        Map<Integer, ShapeSnapshot> mine = new HashMap<>();
        // Without its own tags: defined from an instance, it's a new design, not a placement of the old one
        mine.put(groupSpid, new ShapeSnapshot(group.spid(), group.name(), group.type(), group.geometry(), group.style(),
            group.textBody(), group.isTextBox(), group.parentGroupSpid(), group.connectorAttachment(), group.blipRef(),
            Map.of()));
        boolean grew = true;
        while (grew) {
            grew = false;
            for (ShapeSnapshot s : current.shapes().values()) {
                if (!mine.containsKey(s.spid()) && s.parentGroupSpid() != null && mine.containsKey(s.parentGroupSpid())) {
                    mine.put(s.spid(), s);
                    grew = true;
                }
            }
        }
        SlideState empty = new SlideState(slide, Map.of(), List.of(), null, current.baseline());
        SlideState only = new SlideState(slide, mine, List.of(), null, current.baseline());
        String script = CommandSpecJson.toJsonArray(
            ScriptSynthesizer.synthesize(SlideStateDiffer.diff(empty, only), slide,
                LibraryStore.componentNames(orchestrator)).script().topologicalOrder());

        Map<String, List<LibraryEntry.Binding>> bindings = bindings(script, params,
            spid -> mine.containsKey(spid) && spid != groupSpid, "group " + groupSpid,
            LibraryStore.components(orchestrator.getContext().orElseThrow().getDocument()));
        ShapeGeometry g = group.geometry();
        return new ComponentDefinition(name, groupSpid, g.getX(), g.getY(), g.getWidth(), g.getHeight(), bindings, script);
    }

    /** Tag names an instance carries (upper case, as stored). */
    public static final String TAG_COMPONENT = "EXCUDO.COMPONENT";
    public static final String TAG_VALUES = "EXCUDO.VALUES";
    public static final String TAG_FINGERPRINT = "EXCUDO.FINGERPRINT";
    /** The version of the definition the instance was placed from (see {@link #version}). */
    public static final String TAG_DEFINITION = "EXCUDO.DEFINITION";

    /**
     * What the shapes inside a group look like, as a hash: each shape's type,
     * position relative to the group, size, style and text, in the order they
     * were made, nesting included; ids and names left out. An instance records
     * it when placed, so synthesis can tell one still as it was placed (and
     * place it again) from one someone has edited (copied shape by shape).
     * Moving the whole group changes nothing here.
     */
    public static String fingerprint(Map<Integer, ShapeSnapshot> shapes, int groupSpid) {
        ShapeSnapshot group = shapes.get(groupSpid);
        if (group == null) return "";
        List<ShapeSnapshot> inside = new ArrayList<>();
        java.util.Set<Integer> mine = new java.util.HashSet<>(List.of(groupSpid));
        boolean grew = true;
        while (grew) {
            grew = false;
            for (ShapeSnapshot s : shapes.values()) {
                if (!mine.contains(s.spid()) && s.parentGroupSpid() != null && mine.contains(s.parentGroupSpid())) {
                    mine.add(s.spid());
                    inside.add(s);
                    grew = true;
                }
            }
        }
        inside.sort(java.util.Comparator.comparingInt(ShapeSnapshot::spid));
        Map<Integer, Integer> position = new HashMap<>();
        for (int i = 0; i < inside.size(); i++) position.put(inside.get(i).spid(), i);
        com.google.gson.Gson gson = CommandSpecJson.gson();
        JsonArray all = new JsonArray();
        for (ShapeSnapshot s : inside) {
            JsonObject o = new JsonObject();
            o.addProperty("type", s.type().name());
            o.addProperty("in", s.parentGroupSpid() == groupSpid ? -1 : position.getOrDefault(s.parentGroupSpid(), -2));
            if (s.geometry() != null) {
                JsonObject g = gson.toJsonTree(s.geometry()).getAsJsonObject();
                g.addProperty("x", s.geometry().getX() - group.geometry().getX());
                g.addProperty("y", s.geometry().getY() - group.geometry().getY());
                o.add("geometry", g);
            }
            if (s.style() != null) o.add("style", gson.toJsonTree(s.style()));
            if (s.textBody() != null) o.add("text", gson.toJsonTree(s.textBody()));
            o.addProperty("isTextBox", s.isTextBox());
            all.add(o);
        }
        return hash(all.toString());
    }

    /**
     * Which version of its definition a component is at, as a hash of what
     * placing it does. An instance records it when placed, so update-instances
     * can tell one already at the current definition from one placed before
     * the component was defined again.
     */
    public static String version(ComponentDefinition def) {
        return hash(def.script() + "|" + new java.util.TreeMap<>(def.params()) + "|" + def.width() + "x" + def.height());
    }

    private static String hash(String text) {
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(hash, 0, 12);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A slide as a stored script: what synthesize_slide_script makes of it
     * (its changes from its layout), with {@code params}, parameter name to
     * bindings such as "12.text", or "7.title" for a parameter of the
     * component instance 7. Synthesis warnings go in {@code warnings}.
     */
    public static StoredScript saveScript(PPTXOrchestrator orchestrator, int slide, String name,
                                          Map<String, List<String>> params, List<String> warnings) {
        SlideStateBuilder states = new SlideStateBuilder(orchestrator);
        SlideState current = states.current(slide);
        SlideState baseline = states.baseline(slide);
        if (current == null || baseline == null) throw new IllegalArgumentException("No slide " + slide);
        var result = ScriptSynthesizer.synthesize(SlideStateDiffer.diff(baseline, current), slide,
            LibraryStore.componentNames(orchestrator));
        warnings.addAll(result.warnings());
        String script = CommandSpecJson.toJsonArray(result.script().topologicalOrder());
        if (JsonParser.parseString(script).getAsJsonArray().isEmpty()) {
            throw new IllegalArgumentException("Slide " + slide + " has nothing on it beyond its layout to store");
        }
        return new StoredScript(name, bindings(script, params, current.shapes()::containsKey, "slide " + slide,
            LibraryStore.components(orchestrator.getContext().orElseThrow().getDocument())), script);
    }

    /**
     * Parse and check bindings against the script they point into: each names
     * a shape {@code inScope} accepts and something the script lets a value
     * set there: a property of a shape it makes or writes text into, or a
     * parameter of a component it places.
     */
    private static Map<String, List<LibraryEntry.Binding>> bindings(String script, Map<String, List<String>> params,
            java.util.function.IntPredicate inScope, String where, Map<String, ComponentDefinition> components) {
        JsonArray specs = JsonParser.parseString(script).getAsJsonArray();
        Map<String, List<LibraryEntry.Binding>> out = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> e : params.entrySet()) {
            List<LibraryEntry.Binding> bs = new ArrayList<>();
            for (String raw : e.getValue()) {
                LibraryEntry.Binding b = LibraryEntry.Binding.parse(raw);
                String prefix = "Parameter " + e.getKey() + ": ";
                if (!inScope.test(b.spid())) throw new IllegalArgumentException(prefix + "SPID " + b.spid() + " isn't a shape in " + where);
                JsonObject placed = placeSpec(specs, b.spid());
                if (placed != null) {
                    String component = placed.get("componentName").getAsString();
                    ComponentDefinition d = components.get(component);
                    if (d == null || !d.params().containsKey(LibraryEntry.normalizeName(b.property()))) {
                        throw new IllegalArgumentException(prefix + "SPID " + b.spid() + " is component " + component
                            + ", which has no parameter '" + b.property() + "'"
                            + (d == null || d.params().isEmpty() ? "" : "; it has " + String.join(", ", d.params().keySet())));
                    }
                    b = new LibraryEntry.Binding(b.spid(), LibraryEntry.normalizeName(b.property()));
                } else if (!LibraryEntry.Binding.SHAPE_PROPERTIES.contains(b.property())) {
                    throw new IllegalArgumentException(prefix + "'" + b.property() + "' isn't a property a parameter can set; "
                        + "use one of " + String.join(", ", LibraryEntry.Binding.SHAPE_PROPERTIES)
                        + ", or bind to a placed component's parameter");
                } else if (connectorSpec(specs, b.spid()) != null) {
                    if (!b.property().equals("line")) {
                        throw new IllegalArgumentException(prefix + "SPID " + b.spid() + " is a connector: a parameter "
                            + "can set its line, not its " + b.property());
                    }
                } else if (addShapeSpec(specs, b.spid()) == null
                        && !(List.of("text", "fontColor").contains(b.property()) && setTextSpec(specs, b.spid()) != null)) {
                    throw new IllegalArgumentException(prefix + "the script doesn't make SPID " + b.spid()
                        + " or write its text, so there's no " + b.property() + " to set");
                }
                bs.add(b);
            }
            out.put(LibraryEntry.normalizeName(e.getKey()), bs);
        }
        return out;
    }

    /**
     * The entry's script with {@code values} written in. A parameter
     * left out keeps the example's value; one the definition doesn't have
     * is refused.
     */
    public static String fill(LibraryEntry def, Map<String, String> values) {
        JsonArray specs = def.specs();
        for (Map.Entry<String, String> v : values.entrySet()) {
            String param = LibraryEntry.normalizeName(v.getKey());
            List<LibraryEntry.Binding> bs = def.params().get(param);
            if (bs == null) {
                throw new IllegalArgumentException(def.kind() + " " + def.name() + " has no parameter '" + v.getKey() + "'"
                    + (def.params().isEmpty() ? "" : "; it has " + String.join(", ", def.params().keySet())));
            }
            for (LibraryEntry.Binding b : bs) set(specs, b, v.getValue());
        }
        return specs.toString();
    }

    private static void set(JsonArray specs, LibraryEntry.Binding b, String value) {
        JsonObject placed = placeSpec(specs, b.spid());
        if (placed != null) {
            // A component placed in the script: the value is one of its own
            child(placed, "values").addProperty(b.property(), value);
            return;
        }
        JsonObject connector = connectorSpec(specs, b.spid());
        if (connector != null) {
            JsonObject color = color(value);
            // Both say it: the plain colour (hex only) and the full line
            connector.remove("lineColor");
            if (color.has("hex")) connector.add("lineColor", color.get("hex"));
            JsonObject line = child(connector, "line");
            line.remove("none");
            line.add("color", color);
            return;
        }
        JsonObject add = addShapeSpec(specs, b.spid());
        if (add == null && !b.property().equals("text") && !b.property().equals("fontColor")) {
            throw new IllegalArgumentException("The script doesn't make SPID " + b.spid());
        }
        switch (b.property()) {
            case "text" -> {
                if (add != null) add.addProperty("text", value);
                JsonObject text = setTextSpec(specs, b.spid());
                if (text != null) replaceText(text.getAsJsonObject("textBody"), value);
            }
            case "fill" -> {
                JsonObject style = child(add, "style");
                JsonObject fill = child(style, "fill");
                fill.addProperty("type", "SOLID");
                fill.add("color", color(value));
            }
            case "line" -> {
                JsonObject line = child(child(add, "style"), "line");
                line.remove("none");
                line.add("color", color(value));
            }
            case "fontColor" -> {
                JsonObject text = setTextSpec(specs, b.spid());
                if (text == null) throw new IllegalArgumentException("SPID " + b.spid() + " has no text to colour");
                for (JsonElement p : text.getAsJsonObject("textBody").getAsJsonArray("paragraphs")) {
                    for (JsonElement r : p.getAsJsonObject().getAsJsonArray("runs")) {
                        r.getAsJsonObject().add("color", color(value));
                    }
                }
            }
            default -> throw new IllegalArgumentException("Unknown property " + b.property());
        }
    }

    /** The new text, a paragraph per line, each in the first paragraph's and first run's format. */
    private static void replaceText(JsonObject body, String value) {
        JsonArray paragraphs = body.getAsJsonArray("paragraphs");
        JsonObject firstPara = paragraphs.size() > 0 ? paragraphs.get(0).getAsJsonObject() : new JsonObject();
        JsonArray firstRuns = firstPara.has("runs") ? firstPara.getAsJsonArray("runs") : new JsonArray();
        JsonObject firstRun = firstRuns.size() > 0 ? firstRuns.get(0).getAsJsonObject() : new JsonObject();
        JsonArray out = new JsonArray();
        for (String line : value.split("\n", -1)) {
            JsonObject p = firstPara.deepCopy();
            JsonObject r = firstRun.deepCopy();
            r.addProperty("text", line);
            JsonArray runs = new JsonArray();
            runs.add(r);
            p.add("runs", runs);
            out.add(p);
        }
        body.add("paragraphs", out);
    }

    private static JsonObject color(String raw) {
        String c = ShapeCommandFactory.normalizeColor(raw);
        if (c == null) throw new IllegalArgumentException("A colour is needed, not '" + raw + "'");
        JsonObject o = new JsonObject();
        o.add(TextColor.isSchemeName(c) ? "scheme" : "hex", new JsonPrimitive(c));
        return o;
    }

    private static JsonObject child(JsonObject o, String key) {
        if (!o.has(key) || !o.get(key).isJsonObject()) o.add(key, new JsonObject());
        return o.getAsJsonObject(key);
    }

    static JsonObject addShapeSpec(JsonArray specs, int spid) {
        return making(specs, "AddShapeSpec", spid);
    }

    private static JsonObject connectorSpec(JsonArray specs, int spid) {
        return making(specs, "AddConnectorSpec", spid);
    }

    private static JsonObject placeSpec(JsonArray specs, int spid) {
        return making(specs, "PlaceComponentSpec", spid);
    }

    /** The spec of that type that makes the source's shape {@code spid}, or null. */
    private static JsonObject making(JsonArray specs, String type, int spid) {
        for (JsonElement e : specs) {
            JsonObject o = e.getAsJsonObject();
            if (type.equals(o.get("_type").getAsString()) && o.has("sourceSpidHint")
                    && o.get("sourceSpidHint").getAsInt() == spid) {
                return o;
            }
        }
        return null;
    }

    private static JsonObject setTextSpec(JsonArray specs, int spid) {
        for (JsonElement e : specs) {
            JsonObject o = e.getAsJsonObject();
            if ("SetTextSpec".equals(o.get("_type").getAsString()) && o.get("spid").getAsInt() == spid) return o;
        }
        return null;
    }
}
