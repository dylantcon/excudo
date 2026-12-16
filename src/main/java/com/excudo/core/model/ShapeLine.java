package com.excudo.core.model;

/**
 * Line/border specification for a shape.
 * All fields nullable -- null means inherit from theme.
 */
public final class ShapeLine {

    /** Arrowhead types OOXML draws at a line's ends (a:headEnd / a:tailEnd @type). */
    public static final java.util.List<String> END_TYPES =
        java.util.List.of("none", "triangle", "stealth", "diamond", "oval", "arrow");

    /** Dash presets (a:prstDash @val). */
    public static final java.util.List<String> DASH_STYLES = java.util.List.of(
        "solid", "dot", "dash", "lgDash", "dashDot", "lgDashDot", "lgDashDotDot",
        "sysDot", "sysDash", "sysDashDot", "sysDashDotDot");

    private final Integer widthEMU;
    private final TextColor color;
    private final String dashStyle; // one of DASH_STYLES
    /** Optional opacity 0-100 (percent). Null = fully opaque (no a:alpha emitted). */
    private final Integer alphaPercent;
    /** No outline at all (a:ln with a:noFill), as opposed to an inherited one. */
    private final boolean none;
    /** Arrowheads at the start (head) and end (tail); null = none. */
    private final String headEnd;
    private final String tailEnd;

    private ShapeLine(Integer widthEMU, TextColor color, String dashStyle, Integer alphaPercent,
                      boolean none, String headEnd, String tailEnd) {
        this.widthEMU = widthEMU;
        this.color = color;
        this.dashStyle = dashStyle;
        this.alphaPercent = alphaPercent;
        this.none = none;
        this.headEnd = headEnd;
        this.tailEnd = tailEnd;
    }

    public static ShapeLine solid(int widthEMU, TextColor color) {
        return new ShapeLine(widthEMU, color, "solid", null, false, null, null);
    }

    public static ShapeLine of(int widthEMU, TextColor color, String dashStyle) {
        return new ShapeLine(widthEMU, color, dashStyle, null, false, null, null);
    }

    /** A line whose parts are all unset, to build on with the with* methods. */
    public static ShapeLine inherited() {
        return new ShapeLine(null, null, null, null, false, null, null);
    }

    /** No outline. */
    public static ShapeLine noLine() {
        return new ShapeLine(null, null, null, null, true, null, null);
    }

    /** Convenience: 1pt solid line with hex color */
    public static ShapeLine thin(String hexColor) {
        return new ShapeLine((int) com.excudo.core.model.units.Emu.PER_POINT, TextColor.hex(hexColor), "solid", null, false, null, null);
    }

    /** Return a copy of this line with the supplied alpha percent (0-100).
     *  Null clears the alpha channel (fully opaque, no a:alpha emitted). */
    public ShapeLine withAlphaPercent(Integer alphaPercent) {
        return new ShapeLine(widthEMU, color, dashStyle, alphaPercent, none, headEnd, tailEnd);
    }

    public ShapeLine withWidthEMU(Integer widthEMU) {
        return new ShapeLine(widthEMU, color, dashStyle, alphaPercent, false, headEnd, tailEnd);
    }

    public ShapeLine withColor(TextColor color) {
        return new ShapeLine(widthEMU, color, dashStyle, alphaPercent, false, headEnd, tailEnd);
    }

    public ShapeLine withDashStyle(String dashStyle) {
        return new ShapeLine(widthEMU, color, dashStyle, alphaPercent, false, headEnd, tailEnd);
    }

    /** Arrowheads; "none" or null clears an end. */
    public ShapeLine withEnds(String headEnd, String tailEnd) {
        return new ShapeLine(widthEMU, color, dashStyle, alphaPercent, none,
            "none".equals(headEnd) ? null : headEnd, "none".equals(tailEnd) ? null : tailEnd);
    }

    public Integer getWidthEMU() { return widthEMU; }
    public TextColor getColor() { return color; }
    public String getDashStyle() { return dashStyle; }
    public Integer getAlphaPercent() { return alphaPercent; }
    public boolean isNone() { return none; }
    public String getHeadEnd() { return headEnd; }
    public String getTailEnd() { return tailEnd; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ShapeLine that)) return false;
        return java.util.Objects.equals(widthEMU, that.widthEMU)
            && java.util.Objects.equals(color, that.color)
            && java.util.Objects.equals(dashStyle, that.dashStyle)
            && java.util.Objects.equals(alphaPercent, that.alphaPercent)
            && none == that.none
            && java.util.Objects.equals(headEnd, that.headEnd)
            && java.util.Objects.equals(tailEnd, that.tailEnd);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(widthEMU, color, dashStyle, alphaPercent, none, headEnd, tailEnd);
    }
}
