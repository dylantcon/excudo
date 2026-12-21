package com.excudo.core.commands;

import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * Undo for a command that edits inside one element of a slide (its timing, a
 * shape's text body): the element's children as they were, put back in the
 * same element, so nothing holding the element (the shape registry) goes stale.
 */
public final class ElementUndo {

    private final Element element;
    private final Element copy;

    private ElementUndo(Element element) {
        this.element = element;
        this.copy = (Element) element.cloneNode(true);
    }

    /** The element as it is now; null when there's none (nothing to put back). */
    public static ElementUndo of(Element element) {
        return element == null ? null : new ElementUndo(element);
    }

    public void restore() {
        overwrite(element, copy);
    }

    /** Make {@code element}'s children and attributes those of {@code source}, keeping the element itself. */
    public static void overwrite(Element element, Element source) {
        while (element.getFirstChild() != null) element.removeChild(element.getFirstChild());
        for (Node n = source.getFirstChild(); n != null; n = n.getNextSibling()) {
            element.appendChild(element.getOwnerDocument().importNode(n, true));
        }
        var attrs = element.getAttributes();
        while (attrs.getLength() > 0) element.removeAttributeNode((org.w3c.dom.Attr) attrs.item(0));
        var saved = source.getAttributes();
        for (int i = 0; i < saved.getLength(); i++) {
            org.w3c.dom.Attr a = (org.w3c.dom.Attr) saved.item(i);
            element.setAttributeNodeNS((org.w3c.dom.Attr) element.getOwnerDocument().importNode(a, true));
        }
    }

    /** Copies of several elements, each kept once, the first time it's about to change. */
    public static final class Many {
        private final java.util.List<ElementUndo> kept = new java.util.ArrayList<>();

        public void keep(Element element) {
            for (ElementUndo u : kept) if (u.element == element) return;
            kept.add(new ElementUndo(element));
        }

        public void restore() {
            for (ElementUndo u : kept) u.restore();
            kept.clear();
        }
    }
}
