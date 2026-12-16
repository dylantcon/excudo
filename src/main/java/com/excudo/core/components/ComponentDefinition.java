package com.excudo.core.components;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.util.List;
import java.util.Map;

/**
 * A reusable grouping of shapes: the slide script synthesis makes of one
 * group, with named parameters that point at properties of its shapes.
 *
 * <p>The script keeps the positions the example had; placing it runs the
 * script and moves the new group from {@link #originX}/{@link #originY} to
 * where it's wanted.
 */
public record ComponentDefinition(String name, int sourceGroupSpid, long originX, long originY,
                                  long width, long height, Map<String, List<Binding>> params,
                                  String script) implements LibraryEntry {

    public ComponentDefinition {
        name = normalizeName(name);
        params = LibraryEntry.copy(params);
    }

    /** Lower case, words joined by hyphens: "Project Tile" is project-tile. */
    public static String normalizeName(String name) {
        return LibraryEntry.normalizeName(name);
    }

    @Override public String kind() { return "Component"; }

    /**
     * {@code <component name width height originX originY sourceGroupSpid>}
     * with its params, uses and steps.
     */
    @Override
    public Element toXml(Document owner) {
        Element c = owner.createElementNS(LibraryStore.NS, "component");
        c.setAttribute("name", name);
        c.setAttribute("width", Long.toString(width));
        c.setAttribute("height", Long.toString(height));
        c.setAttribute("originX", Long.toString(originX));
        c.setAttribute("originY", Long.toString(originY));
        c.setAttribute("sourceGroupSpid", Integer.toString(sourceGroupSpid));
        LibraryEntry.writeBody(this, owner, c);
        return c;
    }

    public static ComponentDefinition fromXml(Element c) {
        Body b = Body.read(c);
        String name = c.getAttribute("name");
        try {
            return new ComponentDefinition(name, Integer.parseInt(c.getAttribute("sourceGroupSpid")),
                Long.parseLong(c.getAttribute("originX")), Long.parseLong(c.getAttribute("originY")),
                Long.parseLong(c.getAttribute("width")), Long.parseLong(c.getAttribute("height")), b.params(), b.script());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Component " + name + " is missing a size, origin or group id");
        }
    }
}
