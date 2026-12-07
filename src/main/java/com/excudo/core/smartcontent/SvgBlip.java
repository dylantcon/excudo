package com.excudo.core.smartcontent;

import com.excudo.core.utils.XMLConstants;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * A picture's SVG, stored as PowerPoint stores one: the blip keeps its PNG
 * (r:embed, for older viewers) and carries the SVG in an extension that
 * current PowerPoint draws instead.
 *
 * <pre>{@code
 * <a:blip r:embed="rId2"><a:extLst>
 *   <a:ext uri="{96DAC541-7B7A-43D3-8B79-37D633B846F1}">
 *     <asvg:svgBlip xmlns:asvg="http://schemas.microsoft.com/office/drawing/2016/SVG/main" r:embed="rId3"/>
 *   </a:ext></a:extLst></a:blip>
 * }</pre>
 */
public final class SvgBlip {

    public static final String EXT_URI = "{96DAC541-7B7A-43D3-8B79-37D633B846F1}";
    public static final String ASVG_NS = "http://schemas.microsoft.com/office/drawing/2016/SVG/main";
    private static final String A = XMLConstants.DRAWING_NS;
    private static final String R = XMLConstants.RELATIONSHIPS_NS;

    private SvgBlip() {}

    /** The picture with this shape id on the slide, or null. */
    public static Element picture(Document slide, int spid) {
        NodeList pics = slide.getElementsByTagNameNS(XMLConstants.PRESENTATION_NS, "pic");
        for (int i = 0; i < pics.getLength(); i++) {
            Element pic = (Element) pics.item(i);
            NodeList ids = pic.getElementsByTagNameNS(XMLConstants.PRESENTATION_NS, "cNvPr");
            if (ids.getLength() > 0 && String.valueOf(spid).equals(((Element) ids.item(0)).getAttribute("id"))) return pic;
        }
        return null;
    }

    public static Element blip(Element pic) {
        NodeList blips = pic.getElementsByTagNameNS(A, "blip");
        return blips.getLength() == 0 ? null : (Element) blips.item(0);
    }

    /** The relationship id of the PNG. */
    public static String pngRelId(Element blip) {
        return blip.getAttributeNS(R, "embed");
    }

    public static void setPngRelId(Element blip, String rId) {
        blip.setAttributeNS(R, "r:embed", rId);
    }

    /** The relationship id of the SVG, or null when the picture has none. */
    public static String svgRelId(Element blip) {
        Element svgBlip = svgBlip(blip);
        if (svgBlip == null) return null;
        String rId = svgBlip.getAttributeNS(R, "embed");
        return rId.isEmpty() ? null : rId;
    }

    /** Point the picture's SVG at this relationship, adding the extension if it has none. */
    public static void setSvgRelId(Element blip, String rId) {
        Element svgBlip = svgBlip(blip);
        if (svgBlip == null) {
            Document d = blip.getOwnerDocument();
            Element extLst = child(blip, "extLst");
            if (extLst == null) {
                extLst = d.createElementNS(A, "a:extLst");
                blip.appendChild(extLst);
            }
            Element ext = d.createElementNS(A, "a:ext");
            ext.setAttribute("uri", EXT_URI);
            extLst.appendChild(ext);
            svgBlip = d.createElementNS(ASVG_NS, "asvg:svgBlip");
            svgBlip.setAttributeNS("http://www.w3.org/2000/xmlns/", "xmlns:asvg", ASVG_NS);
            ext.appendChild(svgBlip);
        }
        svgBlip.setAttributeNS(R, "r:embed", rId);
    }

    private static Element svgBlip(Element blip) {
        NodeList found = blip.getElementsByTagNameNS(ASVG_NS, "svgBlip");
        return found.getLength() == 0 ? null : (Element) found.item(0);
    }

    private static Element child(Element parent, String localName) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && A.equals(e.getNamespaceURI()) && localName.equals(e.getLocalName())) return e;
        }
        return null;
    }
}
