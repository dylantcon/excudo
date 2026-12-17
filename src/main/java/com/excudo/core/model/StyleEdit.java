package com.excudo.core.model;

/**
 * Changes to a shape's fill and outline: each part that isn't null is set,
 * and everything else about the shape stays exactly as it is. (A
 * {@link ShapeStyle} is the opposite: the whole look, replacing what was there.)
 *
 * <p>Colours are hex, a theme colour name, or "none"; opacities are percents;
 * an end of "none" takes the arrowhead off; a width of 0 takes the outline off.
 */
public record StyleEdit(String fillColor, Integer fillAlpha, String lineColor, Integer lineAlpha,
                        Long lineWidthEmu, String dash, String headEnd, String tailEnd) {

    public static final String NONE = "none";

    public boolean touchesFill() {
        return fillColor != null || fillAlpha != null;
    }

    public boolean touchesLine() {
        return lineColor != null || lineAlpha != null || lineWidthEmu != null || dash != null
            || headEnd != null || tailEnd != null;
    }

    public boolean isEmpty() {
        return !touchesFill() && !touchesLine();
    }
}
