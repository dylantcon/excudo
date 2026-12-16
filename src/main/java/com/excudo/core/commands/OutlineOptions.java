package com.excudo.core.commands;

import com.excudo.core.introspection.ShapeStyleReader;
import com.excudo.core.model.ShapeLine;
import com.excudo.core.model.ShapeStyle;
import com.excudo.core.model.SlideShape;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.results.ExecutionResult;

import java.util.Map;

/**
 * Outline and corner options shared by add-shape and set-style: line width,
 * dash, arrowheads and corner radius. Each is merged into what the shape
 * already has, so setting a width keeps the line's colour.
 */
public record OutlineOptions(Long lineWidthEmu, String dash, String headEnd, String tailEnd, Long cornerRadiusEmu) {

    public static final Parameter<Long> LINE_WIDTH = Parameter.ofUnit("line-width")
        .description("Outline thickness: 1.5pt, 2px, or a bare number (points under 10000, else EMU). 0 removes the outline")
        .llmName("lineWidth").required(false).build();
    public static final Parameter<String> LINE_DASH = Parameter.ofString("line-dash", OutlineOptions::dashStyle)
        .description("Outline pattern: solid, dash, dot, lgDash, dashDot, sysDash, sysDot (and the other OOXML presets)")
        .llmName("lineDash").required(false).build();
    public static final Parameter<String> HEAD_END = Parameter.ofString("head-end", OutlineOptions::endType)
        .description("Arrowhead at the line's start: none, triangle, stealth, arrow, diamond, oval")
        .llmName("headEnd").required(false).build();
    public static final Parameter<String> TAIL_END = Parameter.ofString("tail-end", OutlineOptions::endType)
        .description("Arrowhead at the line's end: none, triangle, stealth, arrow, diamond, oval")
        .llmName("tailEnd").required(false).build();
    public static final Parameter<Long> CORNER_RADIUS = Parameter.ofUnit("corner-radius")
        .description("Corner radius of a rounded rectangle, e.g. 8px or 6pt")
        .llmName("cornerRadius").required(false).build();

    /** Rounded presets and the adjust value that sets their corner. */
    private static final Map<String, String> CORNER_ADJUST = Map.of(
        "roundRect", "adj", "round1Rect", "adj", "round2SameRect", "adj1",
        "round2DiagRect", "adj1", "snipRoundRect", "adj1");

    public static OutlineOptions from(CommandParameters p) {
        return new OutlineOptions(p.opt(LINE_WIDTH).orElse(null), p.opt(LINE_DASH).orElse(null),
            p.opt(HEAD_END).orElse(null), p.opt(TAIL_END).orElse(null), p.opt(CORNER_RADIUS).orElse(null));
    }

    public boolean isEmpty() {
        return lineWidthEmu == null && dash == null && headEnd == null && tailEnd == null && cornerRadiusEmu == null;
    }

    private boolean touchesLine() {
        return lineWidthEmu != null || dash != null || headEnd != null || tailEnd != null;
    }

    /** Apply to a shape that exists; throws with the reason if it can't. */
    public void applyTo(PPTXOrchestrator orchestrator, int slideNumber, int spid) {
        if (touchesLine()) {
            ShapeStyle current = new ShapeStyleReader(orchestrator).read(slideNumber, spid);
            ShapeLine line = current != null && current.getLine() != null && !current.getLine().isNone()
                ? current.getLine() : ShapeLine.inherited();
            if (lineWidthEmu != null && lineWidthEmu == 0) {
                line = ShapeLine.noLine();
            } else {
                if (lineWidthEmu != null) line = line.withWidthEMU(Math.toIntExact(lineWidthEmu));
                if (dash != null) line = line.withDashStyle(dash);
                if (headEnd != null || tailEnd != null) {
                    line = line.withEnds(headEnd != null ? headEnd : line.getHeadEnd(),
                                         tailEnd != null ? tailEnd : line.getTailEnd());
                }
            }
            check(orchestrator.updateShapeLine(slideNumber, spid, line));
        }
        if (cornerRadiusEmu != null) {
            SlideShape shape = orchestrator.getShapeRegistry(slideNumber).getData()
                .map(r -> r.getShape(spid)).orElse(null);
            if (shape == null) throw new IllegalArgumentException("Shape with SPID " + spid + " not found");
            String adjust = CORNER_ADJUST.get(shape.getType().getOoxmlPreset());
            if (adjust == null) {
                throw new IllegalArgumentException("cornerRadius needs a rounded shape, such as ROUNDED_RECTANGLE; SPID "
                    + spid + " is " + shape.getType());
            }
            // The adjust value is the radius as a share of the shorter side, in 100000ths, at most half
            long shorter = Math.min(shape.getGeometry().getWidth(), shape.getGeometry().getHeight());
            long value = shorter <= 0 ? 0
                : com.excudo.core.model.units.Percent.fraction(Math.min(0.5, cornerRadiusEmu / (double) shorter)).thousandths();
            check(orchestrator.updateShapeAdjustments(slideNumber, spid, Map.of(adjust, value)));
        }
    }

    private static void check(ExecutionResult<?> result) {
        if (result == null || !result.isSuccess()) {
            throw new IllegalStateException(result == null ? "no result" : result.getMessage());
        }
    }

    static String dashStyle(String raw) {
        if (raw == null || raw.isBlank()) return null;
        for (String d : ShapeLine.DASH_STYLES) if (d.equalsIgnoreCase(raw.trim())) return d;
        if (raw.trim().equalsIgnoreCase("dashed")) return "dash";
        if (raw.trim().equalsIgnoreCase("dotted")) return "sysDot";
        throw new IllegalArgumentException("Unknown line dash '" + raw + "'. Use one of " + ShapeLine.DASH_STYLES);
    }

    static String endType(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String v = raw.trim().toLowerCase();
        if (ShapeLine.END_TYPES.contains(v)) return v;
        throw new IllegalArgumentException("Unknown arrowhead '" + raw + "'. Use one of " + ShapeLine.END_TYPES);
    }
}
