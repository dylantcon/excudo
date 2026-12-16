package com.excudo.core.components;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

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

    /**
     * The definition as XML, in {@link ComponentStore#NS}:
     * {@code <component name width height originX originY sourceGroupSpid>},
     * a {@code <param name>} with a {@code <binds spid property/>} per
     * binding, then the {@code <script>} (its JSON as text).
     */
    public Element toXml(Document owner) {
        Element c = owner.createElementNS(ComponentStore.NS, "component");
        c.setAttribute("name", name);
        c.setAttribute("width", Long.toString(width));
        c.setAttribute("height", Long.toString(height));
        c.setAttribute("originX", Long.toString(originX));
        c.setAttribute("originY", Long.toString(originY));
        c.setAttribute("sourceGroupSpid", Integer.toString(sourceGroupSpid));
        params.forEach((k, bs) -> {
            Element p = owner.createElementNS(ComponentStore.NS, "param");
            p.setAttribute("name", k);
            for (Binding b : bs) {
                Element e = owner.createElementNS(ComponentStore.NS, "binds");
                e.setAttribute("spid", Integer.toString(b.spid()));
                e.setAttribute("property", b.property());
                p.appendChild(e);
            }
            c.appendChild(p);
        });
        Element sc = owner.createElementNS(ComponentStore.NS, "script");
        sc.setTextContent(script);
        c.appendChild(sc);
        return c;
    }

    public static ComponentDefinition fromXml(Element c) {
        Map<String, List<Binding>> params = new LinkedHashMap<>();
        String script = null;
        for (Node n = c.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element e)) continue;
            if ("param".equals(e.getLocalName())) {
                List<Binding> bs = new ArrayList<>();
                for (Node m = e.getFirstChild(); m != null; m = m.getNextSibling()) {
                    if (m instanceof Element b && "binds".equals(b.getLocalName())) {
                        bs.add(Binding.parse(b.getAttribute("spid") + "." + b.getAttribute("property")));
                    }
                }
                params.put(e.getAttribute("name"), bs);
            } else if ("script".equals(e.getLocalName())) {
                script = e.getTextContent();
            }
        }
        String name = c.getAttribute("name");
        if (script == null) throw new IllegalArgumentException("Component " + name + " has no script");
        JsonParser.parseString(script).getAsJsonArray(); // fail here, not when it's placed
        try {
            return new ComponentDefinition(name, Integer.parseInt(c.getAttribute("sourceGroupSpid")),
                Long.parseLong(c.getAttribute("originX")), Long.parseLong(c.getAttribute("originY")),
                Long.parseLong(c.getAttribute("width")), Long.parseLong(c.getAttribute("height")), params, script);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Component " + name + " is missing a size, origin or group id");
        }
    }
}
