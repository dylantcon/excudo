package com.excudo.core.components;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A reusable grouping of shapes: a slide script (the CommandSpec JSON that
 * synthesize_slide_script produces) for one group, with named parameters
 * that point at properties of the group's shapes.
 *
 * <p>The script keeps the positions the example had; placing it runs the
 * script and moves the new group from {@link #originX}/{@link #originY} to
 * where it's wanted. A parameter is a list of bindings: which shape (by its
 * id in the example, the specs' sourceSpidHint / spid) and which property.
 */
public record ComponentDefinition(String name, int sourceGroupSpid, long originX, long originY,
                                  long width, long height, Map<String, List<Binding>> params,
                                  String script) {

    /** Properties a parameter can set. */
    public static final Set<String> PROPERTIES = Set.of("text", "fill", "line", "fontColor");

    /** One property of one shape in the example. */
    public record Binding(int spid, String property) {
        /** "12.text" */
        public static Binding parse(String spec) {
            String s = spec == null ? "" : spec.trim();
            int dot = s.indexOf('.');
            if (dot <= 0) throw new IllegalArgumentException("A parameter binding looks like 12.text (shape id, then "
                + "one of " + String.join(", ", PROPERTIES) + "), not '" + spec + "'");
            int spid;
            try {
                spid = Integer.parseInt(s.substring(0, dot));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("'" + spec + "' doesn't start with a shape id");
            }
            String property = s.substring(dot + 1);
            if (!PROPERTIES.contains(property)) {
                throw new IllegalArgumentException("'" + property + "' isn't a property a parameter can set; use one of "
                    + String.join(", ", PROPERTIES));
            }
            return new Binding(spid, property);
        }

        @Override
        public String toString() {
            return spid + "." + property;
        }
    }

    public ComponentDefinition {
        name = normalizeName(name);
        // In the order given: the order the agent described the component in
        params = params == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(params));
    }

    /** Lower case, words joined by hyphens: "Project Tile" is project-tile. */
    public static String normalizeName(String name) {
        String n = name == null ? "" : name.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
            .replaceAll("^-+|-+$", "");
        if (n.isEmpty()) throw new IllegalArgumentException("A component needs a name");
        return n;
    }

    /** The script's specs, parsed (a fresh copy to edit). */
    public JsonArray specs() {
        return JsonParser.parseString(script).getAsJsonArray();
    }

    // ========== Stored form ==========

    private static final Gson GSON = new Gson();

    public String toJson() {
        JsonObject o = new JsonObject();
        o.addProperty("name", name);
        o.addProperty("sourceGroupSpid", sourceGroupSpid);
        o.addProperty("originX", originX);
        o.addProperty("originY", originY);
        o.addProperty("width", width);
        o.addProperty("height", height);
        JsonObject ps = new JsonObject();
        params.forEach((k, bs) -> {
            JsonArray a = new JsonArray();
            bs.forEach(b -> a.add(b.toString()));
            ps.add(k, a);
        });
        o.add("params", ps);
        o.add("script", JsonParser.parseString(script));
        return GSON.toJson(o);
    }

    public static ComponentDefinition fromJson(String json) {
        JsonObject o = JsonParser.parseString(json).getAsJsonObject();
        Map<String, List<Binding>> params = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("params").entrySet()) {
            List<Binding> bs = new ArrayList<>();
            e.getValue().getAsJsonArray().forEach(b -> bs.add(Binding.parse(b.getAsString())));
            params.put(e.getKey(), bs);
        }
        return new ComponentDefinition(o.get("name").getAsString(), o.get("sourceGroupSpid").getAsInt(),
            o.get("originX").getAsLong(), o.get("originY").getAsLong(), o.get("width").getAsLong(),
            o.get("height").getAsLong(), params, GSON.toJson(o.get("script")));
    }
}
