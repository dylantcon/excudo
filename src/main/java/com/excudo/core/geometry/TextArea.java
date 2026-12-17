package com.excudo.core.geometry;

import com.excudo.core.model.ShapeGeometry;

import java.util.Map;

/**
 * Where a shape's text goes: a preset's own text rectangle, which for most
 * shapes is smaller than the shape (a rounded rectangle keeps text clear of
 * its corners, an ellipse or a chevron of its slopes). The text insets come
 * off this rectangle, not the shape's box, so a pill has less room than its
 * width suggests.
 */
public final class TextArea {

    private static final double[] NONE = {0, 0, 0, 0};

    private TextArea() {}

    /** How far the text rectangle is in from the shape's left, top, right and bottom, in EMU. */
    public static double[] insets(ShapeGeometry g) {
        if (g == null || g.getWidth() <= 0 || g.getHeight() <= 0) return NONE;
        GeometryDefinition def = g.getCustomGeometry();
        if (def == null) {
            if (g.getPresetName() == null || !PresetGeometryRegistry.contains(g.getPresetName())) return NONE;
            def = PresetGeometryRegistry.get(g.getPresetName());
        }
        if (def == null || def.getTextRect() == null) return NONE;
        GeometryDefinition.TextRect r = def.getTextRect();
        try {
            double w = g.getWidth(), h = g.getHeight();
            Map<String, Double> env = GuideEvaluator.evaluate(def, g.getAdjustValues(), w, h);
            double left = GuideEvaluator.resolve(r.left(), env), top = GuideEvaluator.resolve(r.top(), env);
            double right = GuideEvaluator.resolve(r.right(), env), bottom = GuideEvaluator.resolve(r.bottom(), env);
            // A freeform line's rectangle is empty: nothing to lay text out in
            if (right <= left || bottom <= top) return NONE;
            return g.isFlipH()
                ? new double[] {w - right, top, left, h - bottom}
                : new double[] {left, top, w - right, h - bottom};
        } catch (RuntimeException e) {
            return NONE;
        }
    }
}
