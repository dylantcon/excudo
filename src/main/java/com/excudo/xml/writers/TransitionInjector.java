package com.excudo.xml.writers;

import com.excudo.core.model.TransitionType;
import com.excudo.core.utils.XMLConstants;
import com.excudo.exceptions.XMLParsingException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Injects and removes slide transition elements in PPTX slide XML.
 *
 * Transitions are placed as children of p:sld, after p:clrMapOvr and before p:timing.
 * Structure:
 * <pre>
 *   &lt;p:transition spd="med"&gt;
 *     &lt;p:fade/&gt;
 *   &lt;/p:transition&gt;
 * </pre>
 */
public final class TransitionInjector {

    private static final String P = XMLConstants.PRESENTATION_NS;

    private TransitionInjector() {}

    /**
     * Set a transition on a slide document. Replaces any existing transition.
     *
     * @param document    the slide DOM document
     * @param type        the transition type
     * @param speed       transition speed: "slow", "med", or "fast" (null defaults to "med")
     * @param advanceTimeMs auto-advance time in milliseconds (null for manual advance only)
     * @param durationMs  explicit duration in milliseconds (null uses speed default)
     */
    public static void setTransition(Document document, TransitionType type,
                                      String speed, Integer advanceTimeMs, Integer durationMs) throws XMLParsingException {
        if (type == TransitionType.NONE) {
            removeTransition(document);
            return;
        }

        // Remove any existing transition first
        removeTransition(document);

        Element sld = document.getDocumentElement();
        if (sld == null) {
            throw new XMLParsingException("Slide document has no root element");
        }

        if (type.isMorph()) {
            insert(sld, morph(document, type, speed, advanceTimeMs, durationMs));
            return;
        }

        // Build p:transition element
        Element transition = document.createElementNS(P, "p:transition");
        transition.setAttribute("spd", speed != null ? speed : "med");
        if (durationMs != null) {
            transition.setAttribute("dur", String.valueOf(durationMs));
        }
        if (advanceTimeMs != null) {
            transition.setAttribute("advTm", String.valueOf(advanceTimeMs));
        }

        // Add child transition type element
        String xmlElementName = type.getXmlElementName();
        if (xmlElementName != null) {
            Element typeEl = document.createElementNS(P, xmlElementName);
            if (type.getAttributeName() != null) {
                typeEl.setAttribute(type.getAttributeName(), type.getAttributeValue());
            }
            transition.appendChild(typeEl);
        }

        insert(sld, transition);
    }

    /** After p:clrMapOvr, before p:timing. */
    private static void insert(Element sld, Element transition) {
        Element timing = findChildElement(sld, "p:timing");
        if (timing != null) {
            sld.insertBefore(transition, timing);
        } else {
            sld.appendChild(transition);
        }
    }

    private static final String MC = "http://schemas.openxmlformats.org/markup-compatibility/2006";
    private static final String P14 = "http://schemas.microsoft.com/office/powerpoint/2010/main";
    private static final String P159 = "http://schemas.microsoft.com/office/powerpoint/2015/09/main";
    private static final String XMLNS = "http://www.w3.org/2000/xmlns/";

    /**
     * Morph as PowerPoint writes it: in an mc:AlternateContent whose Choice
     * needs p159, with p14:dur for its length, and a fade for readers
     * without Morph.
     */
    private static Element morph(Document document, TransitionType type, String speed,
                                 Integer advanceTimeMs, Integer durationMs) {
        Element ac = document.createElementNS(MC, "mc:AlternateContent");
        ac.setAttributeNS(XMLNS, "xmlns:mc", MC);
        Element choice = document.createElementNS(MC, "mc:Choice");
        choice.setAttributeNS(XMLNS, "xmlns:p159", P159);
        choice.setAttribute("Requires", "p159");
        Element t = document.createElementNS(P, "p:transition");
        t.setAttribute("spd", speed != null ? speed : "slow");
        t.setAttributeNS(XMLNS, "xmlns:p14", P14);
        t.setAttributeNS(P14, "p14:dur", String.valueOf(durationMs != null ? durationMs : 2000));
        if (advanceTimeMs != null) t.setAttribute("advTm", String.valueOf(advanceTimeMs));
        Element m = document.createElementNS(P159, "p159:morph");
        m.setAttribute("option", type.getAttributeValue());
        t.appendChild(m);
        choice.appendChild(t);
        ac.appendChild(choice);

        Element fallback = document.createElementNS(MC, "mc:Fallback");
        Element ft = document.createElementNS(P, "p:transition");
        ft.setAttribute("spd", speed != null ? speed : "slow");
        if (advanceTimeMs != null) ft.setAttribute("advTm", String.valueOf(advanceTimeMs));
        ft.appendChild(document.createElementNS(P, "p:fade"));
        fallback.appendChild(ft);
        ac.appendChild(fallback);
        return ac;
    }

    /**
     * Remove any transition from a slide document.
     */
    public static void removeTransition(Document document) {
        Element sld = document.getDocumentElement();
        if (sld == null) return;

        // A transition PowerPoint wrapped in mc:AlternateContent goes with its wrapper
        NodeList transitions = sld.getElementsByTagNameNS(P, "transition");
        java.util.Set<org.w3c.dom.Node> tops = new java.util.LinkedHashSet<>();
        for (int i = 0; i < transitions.getLength(); i++) {
            org.w3c.dom.Node top = transitions.item(i);
            while (top.getParentNode() != null && top.getParentNode() != sld) top = top.getParentNode();
            if (top.getParentNode() == sld) tops.add(top);
        }
        for (org.w3c.dom.Node top : tops) sld.removeChild(top);
    }

    /**
     * Check if a slide document has a transition.
     */
    public static boolean hasTransition(Document document) {
        Element sld = document.getDocumentElement();
        if (sld == null) return false;
        return sld.getElementsByTagNameNS(P, "transition").getLength() > 0;
    }

    private static Element findChildElement(Element parent, String qualifiedName) {
        NodeList children = parent.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            if (children.item(i) instanceof Element) {
                Element el = (Element) children.item(i);
                if (qualifiedName.equals(el.getTagName())) {
                    return el;
                }
            }
        }
        return null;
    }
}
