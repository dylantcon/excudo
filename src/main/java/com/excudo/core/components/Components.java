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
        mine.put(groupSpid, group);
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
            ScriptSynthesizer.synthesize(SlideStateDiffer.diff(empty, only), slide).script().topologicalOrder());

        Map<String, List<ComponentDefinition.Binding>> bindings = new LinkedHashMap<>();
        JsonArray specs = JsonParser.parseString(script).getAsJsonArray();
        for (Map.Entry<String, List<String>> e : params.entrySet()) {
            List<ComponentDefinition.Binding> bs = new ArrayList<>();
            for (String b : e.getValue()) {
                ComponentDefinition.Binding binding = ComponentDefinition.Binding.parse(b);
                if (!mine.containsKey(binding.spid()) || binding.spid() == groupSpid) {
                    throw new IllegalArgumentException("Parameter " + e.getKey() + ": SPID " + binding.spid()
                        + " isn't a shape in group " + groupSpid);
                }
                if (addShapeSpec(specs, binding.spid()) == null) {
                    throw new IllegalArgumentException("Parameter " + e.getKey() + ": SPID " + binding.spid()
                        + " isn't a shape a component can set " + binding.property() + " on");
                }
                bs.add(binding);
            }
            bindings.put(ComponentDefinition.normalizeName(e.getKey()), bs);
        }
        ShapeGeometry g = group.geometry();
        return new ComponentDefinition(name, groupSpid, g.getX(), g.getY(), g.getWidth(), g.getHeight(), bindings, script);
    }

    /** Tag names an instance carries (upper case, as stored). */
    public static final String TAG_COMPONENT = "EXCUDO.COMPONENT";
    public static final String TAG_VALUES = "EXCUDO.VALUES";
    public static final String TAG_FINGERPRINT = "EXCUDO.FINGERPRINT";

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
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                .digest(all.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(hash, 0, 12);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * The definition's script with {@code values} written in. A parameter
     * left out keeps the example's value; one the definition doesn't have
     * is refused.
     */
    public static String fill(ComponentDefinition def, Map<String, String> values) {
        JsonArray specs = def.specs();
        for (Map.Entry<String, String> v : values.entrySet()) {
            String param = ComponentDefinition.normalizeName(v.getKey());
            List<ComponentDefinition.Binding> bs = def.params().get(param);
            if (bs == null) {
                throw new IllegalArgumentException("Component " + def.name() + " has no parameter '" + v.getKey() + "'"
                    + (def.params().isEmpty() ? "" : "; it has " + String.join(", ", def.params().keySet())));
            }
            for (ComponentDefinition.Binding b : bs) set(specs, b, v.getValue());
        }
        return specs.toString();
    }

    private static void set(JsonArray specs, ComponentDefinition.Binding b, String value) {
        JsonObject add = addShapeSpec(specs, b.spid());
        switch (b.property()) {
            case "text" -> {
                add.addProperty("text", value);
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

    private static final Set<String> ADD_SPECS = Set.of("AddShapeSpec");

    static JsonObject addShapeSpec(JsonArray specs, int spid) {
        for (JsonElement e : specs) {
            JsonObject o = e.getAsJsonObject();
            if (ADD_SPECS.contains(o.get("_type").getAsString()) && o.has("sourceSpidHint")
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
