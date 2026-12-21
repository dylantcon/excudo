package com.excudo.core.utils;

import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.List;

/**
 * Finding elements in a DOM. A name may carry a prefix ("a:avLst") or not
 * ("avLst"); either way it's matched against each element's local name,
 * which for an element made without a namespace is its tag after the
 * colon. The overloads taking a namespace match it too. A null parent
 * has no children.
 */
public final class Dom {

    private Dom() {}

    /** The element's name without its prefix; null for a node that isn't an element. */
    public static String localName(Node n) {
        if (n == null || n.getNodeType() != Node.ELEMENT_NODE) return null;
        if (n.getLocalName() != null) return n.getLocalName();
        String tag = n.getNodeName();
        return tag.substring(tag.indexOf(':') + 1);
    }

    /** Every child element, in order. */
    public static List<Element> children(Element parent) {
        List<Element> out = new ArrayList<>();
        if (parent == null) return out;
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) out.add(e);
        }
        return out;
    }

    /** The child elements named {@code name}, in order. */
    public static List<Element> children(Element parent, String name) {
        String local = local(name);
        List<Element> out = new ArrayList<>();
        for (Element e : children(parent)) if (local.equals(localName(e))) out.add(e);
        return out;
    }

    /** The child elements named {@code name} in namespace {@code ns}, in order. */
    public static List<Element> children(Element parent, String ns, String name) {
        String local = local(name);
        List<Element> out = new ArrayList<>();
        for (Element e : children(parent)) if (ns.equals(e.getNamespaceURI()) && local.equals(e.getLocalName())) out.add(e);
        return out;
    }

    /** The first child element named {@code name}, or null. */
    public static Element child(Element parent, String name) {
        String local = local(name);
        if (parent == null) return null;
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && local.equals(localName(e))) return e;
        }
        return null;
    }

    /** The first child element named {@code name} in namespace {@code ns}, or null. */
    public static Element child(Element parent, String ns, String name) {
        String local = local(name);
        if (parent == null) return null;
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && ns.equals(e.getNamespaceURI()) && local.equals(e.getLocalName())) return e;
        }
        return null;
    }

    /** The first element below {@code parent}, at any depth, named {@code name}, or null. */
    public static Element descendant(Element parent, String name) {
        String local = local(name);
        if (parent == null) return null;
        NodeList all = parent.getElementsByTagName("*");
        for (int i = 0; i < all.getLength(); i++) {
            if (local.equals(localName(all.item(i)))) return (Element) all.item(i);
        }
        return null;
    }

    /** The first element below {@code parent}, at any depth, named {@code name} in namespace {@code ns}, or null. */
    public static Element descendant(Element parent, String ns, String name) {
        if (parent == null) return null;
        NodeList l = parent.getElementsByTagNameNS(ns, local(name));
        return l.getLength() == 0 ? null : (Element) l.item(0);
    }

    /** The node as XML text, without an XML declaration. */
    public static String toXml(Node node) {
        try {
            java.io.StringWriter writer = new java.io.StringWriter();
            javax.xml.transform.Transformer t = javax.xml.transform.TransformerFactory.newInstance().newTransformer();
            t.setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION, "yes");
            t.transform(new javax.xml.transform.dom.DOMSource(node), new javax.xml.transform.stream.StreamResult(writer));
            return writer.toString();
        } catch (javax.xml.transform.TransformerException e) {
            throw new IllegalStateException("couldn't write the XML: " + e.getMessage(), e);
        }
    }

    private static String local(String name) {
        return name.substring(name.indexOf(':') + 1);
    }
}
