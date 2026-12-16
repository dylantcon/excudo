package com.excudo.core.components;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Something kept in a deck's library: a slide script (the CommandSpec JSON
 * synthesize_slide_script makes) with named parameters that point into it.
 * A {@link ComponentDefinition} is one that makes a single group and is
 * placed where it's wanted; a {@link StoredScript} builds a slide.
 */
public sealed interface LibraryEntry permits ComponentDefinition, StoredScript {

    String name();

    /** Parameter name to the places it sets, in the order they were given. */
    Map<String, List<Binding>> params();

    /** The script, as JSON. */
    String script();

    /** What the kind is called in messages: "Component", "Slide script". */
    String kind();

    Element toXml(Document owner);

    /** The script's specs, parsed (a fresh copy to edit). */
    default JsonArray specs() {
        return JsonParser.parseString(script()).getAsJsonArray();
    }

    /** The components the script places: what it needs in the deck to run. */
    default Set<String> uses() {
        Set<String> out = new TreeSet<>();
        for (JsonElement e : specs()) {
            JsonObject o = e.getAsJsonObject();
            if ("PlaceComponentSpec".equals(o.get("_type").getAsString())) out.add(o.get("componentName").getAsString());
        }
        return out;
    }

    /**
     * One place a parameter sets: a shape in the source (by its id there, the
     * specs' sourceSpidHint / spid) and a property of it, or for a component
     * placed in the script, one of that component's parameters.
     */
    record Binding(int spid, String property) {

        /** Properties of a shape a parameter can set. */
        public static final Set<String> SHAPE_PROPERTIES = Set.of("text", "fill", "line", "fontColor");

        /** "12.text", or "7.title" for a component's parameter */
        public static Binding parse(String spec) {
            String s = spec == null ? "" : spec.trim();
            int dot = s.indexOf('.');
            if (dot <= 0 || dot == s.length() - 1) {
                throw new IllegalArgumentException("A parameter binding looks like 12.text (shape id, then one of "
                    + String.join(", ", SHAPE_PROPERTIES) + ", or a component's parameter), not '" + spec + "'");
            }
            try {
                return new Binding(Integer.parseInt(s.substring(0, dot)), s.substring(dot + 1));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("'" + spec + "' doesn't start with a shape id");
            }
        }

        @Override
        public String toString() {
            return spid + "." + property;
        }
    }

    // ========== Stored form, shared by both kinds ==========

    /** The {@code <param>}s, {@code <uses>} and {@code <steps>} of an entry, appended to {@code e}. */
    static void writeBody(LibraryEntry entry, Document owner, Element e) {
        entry.params().forEach((k, bs) -> {
            Element p = owner.createElementNS(LibraryStore.NS, "param");
            p.setAttribute("name", k);
            for (Binding b : bs) {
                Element x = owner.createElementNS(LibraryStore.NS, "binds");
                x.setAttribute("spid", Integer.toString(b.spid()));
                x.setAttribute("property", b.property());
                p.appendChild(x);
            }
            e.appendChild(p);
        });
        // Written so other tools can see what an entry needs; read back from the steps
        for (String c : entry.uses()) {
            Element u = owner.createElementNS(LibraryStore.NS, "uses");
            u.setAttribute("component", c);
            e.appendChild(u);
        }
        Element steps = owner.createElementNS(LibraryStore.NS, "steps");
        steps.setTextContent(entry.script());
        e.appendChild(steps);
    }

    /** What {@link #writeBody} wrote: the params, and the steps (checked to be a JSON array). */
    record Body(Map<String, List<Binding>> params, String script) {
        static Body read(Element e) {
            Map<String, List<Binding>> params = new LinkedHashMap<>();
            String script = null;
            for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
                if (!(n instanceof Element c)) continue;
                if ("param".equals(c.getLocalName())) {
                    List<Binding> bs = new ArrayList<>();
                    for (Node m = c.getFirstChild(); m != null; m = m.getNextSibling()) {
                        if (m instanceof Element b && "binds".equals(b.getLocalName())) {
                            bs.add(Binding.parse(b.getAttribute("spid") + "." + b.getAttribute("property")));
                        }
                    }
                    params.put(c.getAttribute("name"), bs);
                } else if ("steps".equals(c.getLocalName())) {
                    script = c.getTextContent();
                }
            }
            String name = e.getAttribute("name");
            if (script == null) throw new IllegalArgumentException(name + " has no steps");
            try {
                JsonParser.parseString(script).getAsJsonArray(); // fail here, not when it's used
            } catch (RuntimeException ex) {
                throw new IllegalArgumentException(name + "'s steps aren't a JSON array of specs");
            }
            return new Body(params, script);
        }
    }

    /** Lower case, words joined by hyphens: "Project Tile" and "projectTile" are project-tile. */
    static String normalizeName(String name) {
        String n = name == null ? "" : name.trim().replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9]+", "-")
            .replaceAll("^-+|-+$", "");
        if (n.isEmpty()) throw new IllegalArgumentException("A name is needed");
        return n;
    }

    static Map<String, List<Binding>> copy(Map<String, List<Binding>> params) {
        return params == null ? Map.of() : java.util.Collections.unmodifiableMap(new LinkedHashMap<>(params));
    }
}
