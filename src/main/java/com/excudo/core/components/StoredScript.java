package com.excudo.core.components;

import org.w3c.dom.Document;
import org.w3c.dom.Element;

import java.util.List;
import java.util.Map;

/**
 * A slide script kept in the deck's library (save-slide-script): what
 * synthesize_slide_script made of a slide, with parameters for what changes
 * from one use to the next. run_slide_script runs it by name with values.
 */
public record StoredScript(String name, Map<String, List<Binding>> params, String script) implements LibraryEntry {

    public StoredScript {
        name = LibraryEntry.normalizeName(name);
        params = LibraryEntry.copy(params);
    }

    @Override public String kind() { return "Slide script"; }

    @Override
    public Element toXml(Document owner) {
        Element e = owner.createElementNS(LibraryStore.NS, "slideScript");
        e.setAttribute("name", name);
        LibraryEntry.writeBody(this, owner, e);
        return e;
    }

    public static StoredScript fromXml(Element e) {
        Body b = Body.read(e);
        return new StoredScript(e.getAttribute("name"), b.params(), b.script());
    }
}
