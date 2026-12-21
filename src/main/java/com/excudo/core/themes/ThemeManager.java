package com.excudo.core.themes;

import com.excudo.core.model.PPTXDocument;
import com.excudo.core.model.PartNames;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import com.excudo.core.utils.ComponentLogger;
import com.excudo.core.utils.Logger;
import java.util.List;
import java.util.Map;

/**
 * Theme color / font / format-scheme resolution for one presentation.
 *
 * <p>Each open deck has its own instance ({@link #forDocument}), attached
 * to the document itself, so two open decks never see each other's theme.
 * The parsed theme refreshes automatically when the deck revision changes
 * (any theme, master, or layout edit), so callers never initialize or
 * invalidate it. Colors are returned as {@link HexColor} to keep JavaFX out
 * of core.
 */
public final class ThemeManager {

    private static final ComponentLogger logger = Logger.console();
    private static final ThemeManager NO_DOCUMENT = new ThemeManager(null, PartNames.FIRST_MASTER);

    /** A deck's resolvers, one per master: each master has its own theme. */
    private static final class PerMaster {
        final Map<String, ThemeManager> managers = new java.util.concurrent.ConcurrentHashMap<>();
    }

    private final PPTXDocument document;
    private final String masterPart;
    private ThemeParser theme;
    private String themePart;
    private Map<String, String> clrMap = Map.of();
    private Map<String, TextLevelStyle[]> textStyles = Map.of();
    private long parsedAtDeckRevision = Long.MIN_VALUE;

    private ThemeManager(PPTXDocument document, String masterPart) {
        this.document = document;
        this.masterPart = masterPart;
    }

    /**
     * The resolver for the deck's first master (never null; for a null
     * document it reports no theme loaded). Use {@link #forSlide} when there
     * is a slide: its master may be another, with another theme.
     */
    public static ThemeManager forDocument(PPTXDocument document) {
        return forMaster(document, PartNames.FIRST_MASTER);
    }

    /** The resolver for the theme of the slide's own master. */
    public static ThemeManager forSlide(PPTXDocument document, int slideNumber) {
        if (document == null) return NO_DOCUMENT;
        return forMaster(document, PartNames.masterOfSlide(document, slideNumber));
    }

    private static ThemeManager forMaster(PPTXDocument document, String masterPart) {
        if (document == null) return NO_DOCUMENT;
        return document.derived(PerMaster.class, PerMaster::new).managers
            .computeIfAbsent(masterPart, part -> new ThemeManager(document, part));
    }

    /** The parsed theme, re-parsed when the deck has changed since last time. */
    private synchronized ThemeParser theme() {
        if (document == null) return null;
        long revision = document.getDeckRevision();
        if (revision != parsedAtDeckRevision) {
            String related = PartNames.related(document, masterPart, com.excudo.core.utils.XMLConstants.RelTypes.THEME);
            themePart = related != null ? related : "ppt/theme/theme1.xml";
            theme = parseTheme(document, themePart);
            clrMap = readClrMap(document.getXmlPart(masterPart));
            textStyles = readTextStyles(document.getXmlPart(masterPart));
            parsedAtDeckRevision = revision;
        }
        return theme;
    }

    private static ThemeParser parseTheme(PPTXDocument pptxDocument, String themePartName) {
        try {
            Document themeDom = pptxDocument.getXmlPart(themePartName);
            if (themeDom != null) {
                ThemeParser parser = new ThemeParser();
                if (parser.parseTheme(themeDom)) return parser;
            }
        } catch (Exception e) {
            logger.warn("Failed to parse theme from PPTXDocument: " + e.getMessage());
        }
        return null;
    }

    /** The master's p:clrMap: which theme colour each of bg1, tx1 and the rest stands for. */
    private static Map<String, String> readClrMap(Document master) {
        Map<String, String> map = new java.util.LinkedHashMap<>();
        Element el = master == null ? null : com.excudo.core.utils.Dom.descendant(master.getDocumentElement(), "clrMap");
        if (el == null) return map;
        org.w3c.dom.NamedNodeMap attrs = el.getAttributes();
        for (int i = 0; i < attrs.getLength(); i++) {
            if (!attrs.item(i).getNodeName().startsWith("xmlns")) map.put(attrs.item(i).getNodeName(), attrs.item(i).getNodeValue());
        }
        return map;
    }

    /**
     * The master's text styles: "titleStyle", "bodyStyle" and "otherStyle",
     * nine levels each (a level the master doesn't set is null). Empty when
     * the master has none.
     */
    public Map<String, TextLevelStyle[]> getTextStyles() {
        theme();
        return textStyles;
    }

    private static Map<String, TextLevelStyle[]> readTextStyles(Document master) {
        Map<String, TextLevelStyle[]> styles = new java.util.LinkedHashMap<>();
        Element txStyles = master == null ? null : com.excudo.core.utils.Dom.descendant(master.getDocumentElement(),
            com.excudo.core.utils.XMLConstants.PRESENTATION_NS, "txStyles");
        if (txStyles == null) return styles;
        try {
            for (String name : new String[] {"titleStyle", "bodyStyle", "otherStyle"}) styles.put(name, parseTextStyle(txStyles, name));
        } catch (RuntimeException e) {
            logger.error("Failed to read master styles: {}", e.getMessage());
        }
        return styles;
    }

    private static TextLevelStyle[] parseTextStyle(Element txStyles, String localName) {
        TextLevelStyle[] levels = new TextLevelStyle[9];
        Element styleEl = com.excudo.core.utils.Dom.descendant(txStyles, com.excudo.core.utils.XMLConstants.PRESENTATION_NS, localName);
        if (styleEl == null) return levels;

        for (int i = 0; i < 9; i++) {
            Element lvlPPr = com.excudo.core.utils.Dom.descendant(styleEl, com.excudo.core.utils.XMLConstants.DRAWING_NS, "lvl" + (i + 1) + "pPr");
            if (lvlPPr == null) continue;

            TextLevelStyle.Builder b = TextLevelStyle.builder(i);

            // Parse margin and indent from lvlPPr attributes
            String marL = lvlPPr.getAttribute("marL");
            if (!marL.isEmpty()) b.marginLeft(Integer.parseInt(marL));
            String indentAttr = lvlPPr.getAttribute("indent");
            if (!indentAttr.isEmpty()) b.indent(Integer.parseInt(indentAttr));
            String algn = lvlPPr.getAttribute("algn");
            if (!algn.isEmpty()) b.alignment(algn);

            // Parse bullet
            Element buChar = com.excudo.core.utils.Dom.descendant(lvlPPr, com.excudo.core.utils.XMLConstants.DRAWING_NS, "buChar");
            if (buChar != null) {
                String bulletChar = buChar.getAttribute("char");
                Element buFont = com.excudo.core.utils.Dom.descendant(lvlPPr, com.excudo.core.utils.XMLConstants.DRAWING_NS, "buFont");
                String bulletFont = buFont != null ? buFont.getAttribute("typeface") : null;
                b.bullet(bulletChar, bulletFont);
            } else {
                b.noBullet();
            }

            // Parse defRPr
            Element defRPr = com.excudo.core.utils.Dom.descendant(lvlPPr, com.excudo.core.utils.XMLConstants.DRAWING_NS, "defRPr");
            if (defRPr != null) {
                String sz = defRPr.getAttribute("sz");
                if (!sz.isEmpty()) b.fontSize(com.excudo.core.model.units.FontSize.ooxml(sz));
                String boldAttr = defRPr.getAttribute("b");
                b.bold("1".equals(boldAttr));

                // Parse color from solidFill
                Element solidFill = com.excudo.core.utils.Dom.descendant(defRPr, com.excudo.core.utils.XMLConstants.DRAWING_NS, "solidFill");
                if (solidFill != null) {
                    Element schemeClr = com.excudo.core.utils.Dom.descendant(solidFill, com.excudo.core.utils.XMLConstants.DRAWING_NS, "schemeClr");
                    if (schemeClr != null) {
                        b.colorRef(schemeClr.getAttribute("val"));
                    }
                    Element srgbClr = com.excudo.core.utils.Dom.descendant(solidFill, com.excudo.core.utils.XMLConstants.DRAWING_NS, "srgbClr");
                    if (srgbClr != null) {
                        b.hexColor(srgbClr.getAttribute("val"));
                    }
                }
            }

            levels[i] = b.build();
        }
        return levels;
    }


    /** The master this resolver reads. */
    public String getMasterPart() {
        return masterPart;
    }

    /** The theme part the master uses. */
    public String getThemePart() {
        theme();
        return themePart;
    }

    /** The master's colour map (tx1 -> dk1 and so on); empty when it has none. */
    public Map<String, String> getClrMap() {
        theme();
        return clrMap;
    }

    private ThemeParser requireTheme() {
        ThemeParser t = theme();
        if (t == null) {
            throw new IllegalStateException("No theme loaded for this presentation.");
        }
        return t;
    }

    /** Theme color by scheme name (accent1, dk1, ...). */
    public HexColor getThemeColor(String colorName) {
        return requireTheme().getThemeColor(colorName);
    }

    /** Theme font by name or alias (major / minor / +mj-lt ...). */
    public String getThemeFont(String fontReference) {
        return requireTheme().getThemeFont(fontReference);
    }

    /**
     * Resolve a fill style from the theme's fmtScheme.
     * @param idx fill reference index (1-3 for fills, 1001-1003 for bg fills)
     * @param phColorHex resolved scheme color to substitute for phClr
     */
    public ResolvedFill resolveFillStyle(int idx, String phColorHex) {
        return parsedFmtScheme().resolveFillByIndex(idx, phColorHex);
    }

    /**
     * Resolve a line style from the theme's fmtScheme.
     * @param idx line reference index (1-3)
     * @param phColorHex resolved scheme color to substitute for phClr
     */
    public FmtSchemeResolver.ResolvedLineStyle resolveLineStyle(int idx, String phColorHex) {
        return parsedFmtScheme().resolveLineByIndex(idx, phColorHex);
    }

    /**
     * Resolve an effect style's outer shadow from the theme's fmtScheme.
     * @return the shadow, or null when the style has no outer shadow
     */
    public FmtSchemeResolver.ResolvedShadow resolveEffectStyle(int idx, String phColorHex) {
        return parsedFmtScheme().resolveEffectByIndex(idx, phColorHex);
    }

    private FmtSchemeResolver parsedFmtScheme() {
        FmtSchemeResolver resolver = requireTheme().getFmtSchemeResolver();
        if (!resolver.isParsed()) {
            throw new IllegalStateException("fmtScheme not parsed from theme.");
        }
        return resolver;
    }

    /** The theme's name, or "Default (No Theme Loaded)". */
    public String getCurrentThemeName() {
        ThemeParser t = theme();
        return t != null ? t.getThemeName() : "Default (No Theme Loaded)";
    }

    public boolean isThemeLoaded() {
        ThemeParser t = theme();
        return t != null && t.isThemeLoaded();
    }

    /** Theme summary for debugging. */
    public String getThemeInfo() {
        ThemeParser t = theme();
        if (t == null) return "No theme loaded";

        StringBuilder info = new StringBuilder();
        info.append("Theme: ").append(t.getThemeName()).append("\n");
        info.append("Colors: ").append(t.getColorScheme().size()).append("\n");
        info.append("Fonts: ").append(t.getFontScheme().size()).append("\n");
        Map<String, String> colors = t.getColorScheme();
        for (String colorName : new String[]{"accent1", "accent2", "dk1", "lt1"}) {
            if (colors.containsKey(colorName)) {
                info.append(colorName).append(": ").append(colors.get(colorName)).append("\n");
            }
        }
        return info.toString();
    }

    /** All bundled themes (the theme library, not tied to any deck). */
    public static List<ThemeDefinition> getAvailableThemes() {
        return ThemeLoader.getAll();
    }
}
