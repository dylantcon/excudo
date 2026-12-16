package com.excudo.core.model;

/**
 * Complete styling specification for a shape.
 * Nullable fields = inherit from theme / use defaults.
 *
 * When all fields are null, the shape gets a default {@code <p:style>} matching
 * PowerPoint's insert-shape behavior (accent1 fill, accent1 line with shade).
 */
public final class ShapeStyle {

    private final ShapeFill fill;        // null = no direct fill (theme decides)
    private final ShapeLine line;        // null = no direct line (theme decides)
    private final ThemeStyleRef themeStyle; // null = generate default
    /** The preset geometry's adjust values (a:avLst gd), such as a rounded
     *  rectangle's corner ("adj"). Empty = the preset's defaults. */
    private final java.util.SortedMap<String, Long> adjustments;
    /** Its glow (set-glow), or null for none. */
    private final ShapeGlow glow;

    private ShapeStyle(ShapeFill fill, ShapeLine line, ThemeStyleRef themeStyle) {
        this(fill, line, themeStyle, null);
    }

    private ShapeStyle(ShapeFill fill, ShapeLine line, ThemeStyleRef themeStyle,
                       java.util.Map<String, Long> adjustments) {
        this(fill, line, themeStyle, adjustments, null);
    }

    private ShapeStyle(ShapeFill fill, ShapeLine line, ThemeStyleRef themeStyle,
                       java.util.Map<String, Long> adjustments, ShapeGlow glow) {
        this.glow = glow;
        this.fill = fill;
        this.line = line;
        this.themeStyle = themeStyle;
        this.adjustments = adjustments == null || adjustments.isEmpty()
            ? java.util.Collections.emptySortedMap()
            : java.util.Collections.unmodifiableSortedMap(new java.util.TreeMap<>(adjustments));
    }

    /** A copy with these preset adjust values (replacing any it had). */
    public ShapeStyle withAdjustments(java.util.Map<String, Long> adjustments) {
        return new ShapeStyle(fill, line, themeStyle, adjustments, glow);
    }

    /** A copy with this glow (null for none). */
    public ShapeStyle withGlow(ShapeGlow glow) {
        return new ShapeStyle(fill, line, themeStyle, adjustments, glow);
    }

    public ShapeGlow getGlow() { return glow; }

    public java.util.SortedMap<String, Long> getAdjustments() { return adjustments; }

    /** Default shape style -- theme-based accent1 fill/line, no direct overrides. */
    public static ShapeStyle defaultStyle() {
        return new ShapeStyle(null, null, null);
    }

    /**
     * Text box style: noFill, no line, and NO p:style element emitted.
     * Matches oracle pattern where text boxes inherit default text color (dk1/black)
     * from the slide master rather than getting a themed style with accent1 line + lt1 font.
     */
    public static ShapeStyle textBox() {
        return new ShapeStyle(ShapeFill.noFill(), null, ThemeStyleRef.NONE);
    }

    /** Style with only a direct fill, theme defaults for everything else. */
    public static ShapeStyle withFill(ShapeFill fill) {
        return new ShapeStyle(fill, null, null);
    }

    /** Style with direct fill and line, theme defaults for style ref. */
    public static ShapeStyle withFillAndLine(ShapeFill fill, ShapeLine line) {
        return new ShapeStyle(fill, line, null);
    }

    /** Fully specified style. */
    public static ShapeStyle of(ShapeFill fill, ShapeLine line, ThemeStyleRef themeStyle) {
        return new ShapeStyle(fill, line, themeStyle);
    }

    public ShapeFill getFill() { return fill; }
    public ShapeLine getLine() { return line; }
    public ThemeStyleRef getThemeStyle() { return themeStyle; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ShapeStyle that)) return false;
        return java.util.Objects.equals(fill, that.fill)
            && java.util.Objects.equals(line, that.line)
            && java.util.Objects.equals(themeStyle, that.themeStyle)
            && adjustments.equals(that.adjustments)
            && java.util.Objects.equals(glow, that.glow);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(fill, line, themeStyle, adjustments, glow);
    }
}
