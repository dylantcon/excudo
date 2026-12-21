package com.excudo.core.rendering;

import com.excudo.core.utils.Dom;
import com.excudo.core.model.MediaElement;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.model.PartNames;
import com.excudo.core.model.SlideBackground;
import com.excudo.core.themes.HexColor;
import com.excudo.core.themes.ResolvedFill;
import com.excudo.core.themes.ThemeManager;
import com.excudo.core.utils.XMLConstants;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.Map;

/**
 * Resolves a slide's {@link SlideBackground} purely from a
 * {@link PPTXDocument} — no orchestrator dependency. Exists so the
 * render pipeline (which holds the document but not necessarily the
 * orchestrator) can compute the same typed background the orchestrator
 * exposes, without plumbing a new argument through every builder site.
 *
 * <p>Walks slide p:bg -> layout p:bg -> master p:bg, then follows any
 * bgRef through the theme's fmtScheme. Returns null if no background is
 * defined. (The layout step was missing, so a layout's own background --
 * a dark section-header layout, say -- was ignored.)
 */
public final class SlideBackgroundResolver {

    private static final String PNS = XMLConstants.PRESENTATION_NS;
    private static final String ANS = XMLConstants.DRAWING_NS;

    private SlideBackgroundResolver() {}

    /**
     * Resolve the slide's effective background.
     *
     * @param doc         the presentation
     * @param slideNumber 1-based slide index
     * @param clrMap      master's color map (tx1 -> dk1, bg1 -> lt1, etc.)
     *                    used to resolve bgRef scheme colors
     * @return typed {@link SlideBackground}, or null when none is defined
     */
    public static SlideBackground resolve(PPTXDocument doc, int slideNumber,
                                           Map<String, String> clrMap) {
        if (doc == null) return null;
        // The slide's own master and its theme: a deck can have several
        ThemeManager theme = ThemeManager.forSlide(doc, slideNumber);
        Map<String, String> colours = theme.getClrMap().isEmpty() ? clrMap : theme.getClrMap();
        String layout = PartNames.layoutOfSlide(doc, slideNumber);
        for (Document dom : new Document[] {
                doc.getSlideDocument(slideNumber),
                layout == null ? null : doc.getXmlPart(layout),
                doc.getXmlPart(theme.getMasterPart())}) {
            SlideBackground bg = dom == null ? null : extract(doc, theme, dom, colours);
            if (bg != null) return bg;
        }
        return null;
    }

    /** One colour standing for the background: itself, or a gradient's first stop; null for a picture or none. */
    public static String solidHex(SlideBackground background) {
        if (background instanceof SlideBackground.Solid solid) return solid.hex();
        if (background instanceof SlideBackground.Gradient gradient && !gradient.stops().isEmpty()) {
            return gradient.stops().get(0).hex();
        }
        return null;
    }

    private static SlideBackground extract(PPTXDocument doc, ThemeManager theme, Document dom,
                                            Map<String, String> clrMap) {
        // Per PML: p:bg is a child of p:cSld (not the root). The same
        // layout applies across sld / sldLayout / sldMaster.
        Element cSld = Dom.child(dom.getDocumentElement(), PNS, "cSld");
        if (cSld == null) return null;
        Element bg = Dom.child(cSld, PNS, "bg");
        if (bg == null) return null;

        // bgPr > solidFill (srgbClr / schemeClr)
        Element bgPr = Dom.child(bg, PNS, "bgPr");
        if (bgPr != null) {
            String hex = extractBgPrSolidHex(theme, bgPr, clrMap);
            if (hex != null) return new SlideBackground.Solid(hex);
        }

        Element bgRef = Dom.child(bg, PNS, "bgRef");
        if (bgRef == null) return null;

        int idx = 0;
        try { idx = Integer.parseInt(bgRef.getAttribute("idx")); }
        catch (NumberFormatException ignored) {}
        if (idx <= 0 || !theme.isThemeLoaded()) return null;

        Element scheme = Dom.child(bgRef, ANS, "schemeClr");
        if (scheme == null || !scheme.hasAttribute("val")) return null;

        String colorName = scheme.getAttribute("val");
        String resolvedName = clrMap != null ? clrMap.getOrDefault(colorName, colorName) : colorName;
        HexColor phColor = theme.getThemeColor(resolvedName);

        ResolvedFill fill = theme.resolveFillStyle(idx, phColor.withHash());
        if (fill instanceof ResolvedFill.BlipFill blip && blip.relId() != null) {
            SlideBackground.BlipImage img = loadBlipImage(doc, theme, blip);
            if (img != null) return img;
        }
        if (fill instanceof ResolvedFill.SolidFill solid) {
            return new SlideBackground.Solid(solid.hex());
        }
        if (fill instanceof ResolvedFill.GradientFill grad && !grad.stops().isEmpty()) {
            // Full gradient, not a first-stop collapse: the renderer
            // paints the real ramp.
            java.util.List<SlideBackground.Gradient.GradientStop> stops =
                new java.util.ArrayList<>(grad.stops().size());
            for (ResolvedFill.GradientStop gs : grad.stops()) {
                stops.add(new SlideBackground.Gradient.GradientStop(
                    gs.position(), gs.hex(), gs.alpha()));
            }
            return new SlideBackground.Gradient(stops, grad.angleDegrees(),
                grad.type() == ResolvedFill.GradientType.PATH);
        }
        return new SlideBackground.Solid(phColor.withHash());
    }

    private static String extractBgPrSolidHex(ThemeManager theme, Element bgPr, Map<String, String> clrMap) {
        Element solidFill = Dom.child(bgPr, ANS, "solidFill");
        if (solidFill == null) return null;
        Element srgb = Dom.child(solidFill, ANS, "srgbClr");
        if (srgb != null && srgb.hasAttribute("val")) {
            return "#" + srgb.getAttribute("val");
        }
        Element scheme = Dom.child(solidFill, ANS, "schemeClr");
        if (scheme != null && scheme.hasAttribute("val")) {
            String colorName = scheme.getAttribute("val");
            String resolved = clrMap != null ? clrMap.getOrDefault(colorName, colorName) : colorName;
            return theme.getThemeColor(resolved).withHash();
        }
        return null;
    }

    /** Resolve the blip's relId via the theme's rels part, pull bytes
     *  out of the document's media store, and assemble a BlipImage. */
    private static SlideBackground.BlipImage loadBlipImage(PPTXDocument doc, ThemeManager theme,
                                                            ResolvedFill.BlipFill blip) {
        String partName = PartNames.relatedById(doc, theme.getThemePart(), blip.relId());
        if (partName == null) return null;
        MediaElement media = doc.getMediaPart(partName);
        if (media == null || media.getData() == null || media.getData().length == 0) {
            return null;
        }
        String shadow = null;
        String highlight = null;
        if (blip.duotoneHexes().size() >= 2) {
            shadow = blip.duotoneHexes().get(0);
            highlight = blip.duotoneHexes().get(1);
        }
        return new SlideBackground.BlipImage(partName, media.getMimeType(),
            media.getData(), shadow, highlight);
    }

}
