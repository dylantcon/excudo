package com.excudo.core.model;

import java.util.Locale;

/**
 * The deck's slide size (p:sldSz in presentation.xml), in EMU. Places that
 * assumed one fixed size, some of them 4:3, take it from here instead.
 */
public record SlideSize(long width, long height) {

    /** 16:9, PowerPoint's default and Excudo's themes'. */
    public static final SlideSize WIDESCREEN = new SlideSize(12192000L, 6858000L);

    /** The deck's size, or widescreen when there's no deck or it doesn't say. */
    public static SlideSize of(PPTXDocument document) {
        if (document == null) return WIDESCREEN;
        try {
            org.w3c.dom.Document pres = document.getPresentationXml();
            if (pres == null) return WIDESCREEN;
            org.w3c.dom.NodeList sz = pres.getElementsByTagNameNS("*", "sldSz");
            if (sz.getLength() == 0) return WIDESCREEN;
            org.w3c.dom.Element e = (org.w3c.dom.Element) sz.item(0);
            return new SlideSize(Long.parseLong(e.getAttribute("cx")), Long.parseLong(e.getAttribute("cy")));
        } catch (RuntimeException e) {
            return WIDESCREEN;
        }
    }

    /** "12192000 x 6858000 EMU (13.33 x 7.5 in)". */
    public String describe() {
        return String.format(Locale.US, "%d x %d EMU (%s x %s in)", width, height,
            inches(width), inches(height));
    }

    private static String inches(long emu) {
        String s = String.format(Locale.US, "%.2f", new com.excudo.core.model.units.Emu(emu).inches());
        return s.replaceAll("\\.?0+$", "");
    }
}
