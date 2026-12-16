package com.excudo.view.rendering.shapes;

import com.excudo.core.metrics.MeasuredText;
import com.excudo.core.metrics.TextBodyExtractor;
import com.excudo.core.metrics.TextMeasurer;
import com.excudo.core.model.*;
import com.excudo.view.rendering.*;
import com.excudo.core.rendering.surface.RenderSurface;
import com.excudo.core.rendering.surface.SurfaceFont;
import com.excudo.core.rendering.surface.SurfacePaint;
import com.excudo.view.rendering.text.TextPainter;
import javafx.geometry.Rectangle2D;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * Renders placeholder shapes (title, body, subtitle, etc.).
 * Geometry comes from SlideRenderContext layout or the shape's own xfrm.
 * Text extracted via TextBodyExtractor, measured via TextMeasurer, painted via TextPainter.
 */
public class PlaceholderRenderer implements ModelShapeRenderer {

    @Override
    public void render(SlideShape shape, RenderingContext ctx, SlideRenderContext slideCtx) {
        if (shape.getXmlElement() == null) return;

        CoordinateMapper mapper = ctx.getZoomedCoordinateMapper();

        // 1. Resolve geometry: layout placeholder bounds or explicit xfrm
        Rectangle2D boundsPixels = resolveBounds(shape, mapper, slideCtx);
        if (boundsPixels == null || boundsPixels.getWidth() <= 0 || boundsPixels.getHeight() <= 0) {
            return; // No geometry -- can't render
        }

        // 2. Draw placeholder fill (usually transparent for placeholders)
        SurfacePaint fill = ShapeStyleExtractor.resolveFillColor(shape, slideCtx, ctx.getSurface());
        if (fill != SurfacePaint.Transparent.INSTANCE) {
            RenderSurface surface = ctx.getSurface();
            surface.setFill(fill);
            surface.fillRect(boundsPixels.getMinX(), boundsPixels.getMinY(),
                             boundsPixels.getWidth(), boundsPixels.getHeight());
        }

        // 3. Extract and paint text
        String phType = getPlaceholderType(shape.getXmlElement());
        String phIdx = getPlaceholderIndex(shape.getXmlElement());
        TextBody textBody = TextBodyExtractor.extractFromShape(shape.getXmlElement());
        if (textBody != null && !textBody.getParagraphs().isEmpty()) {
            // Round-trip pixel width back to EMU for TextMeasurer. Divide
            // by the composite scale (canvas-fit * user-zoom) to recover
            // the real EMU width -- not just zoomLevel, which omits the
            // canvas-fit factor and made TextMeasurer think the text box
            // was ~2x narrower than reality on resized canvases, forcing
            // aggressive line breaks that looked like justification.
            long widthEmu = pixelsToEmu(boundsPixels.getWidth() / mapper.getEffectiveScale());
            try {
                // Placeholder lstStyle chain: shape lstStyle > layout
                // placeholder lstStyle > master txStyles (> theme). One
                // source drives both measurement and painting.
                com.excudo.core.metrics.TextStyleSource styles =
                    com.excudo.view.rendering.text.LstStyleResolver.forShape(
                        slideCtx, phType, phIdx, shape.getXmlElement());
                MeasuredText measured = TextMeasurer.measure(textBody, widthEmu, styles);
                TextPainter.paint(textBody, measured, boundsPixels, ctx, slideCtx, phType, styles);
            } catch (Exception e) {
                // Fallback: render raw text at bounds origin
                RenderSurface surface = ctx.getSurface();
                surface.setFill(SurfacePaint.Solid.rgb(255, 0, 0));
                surface.setFont(SurfaceFont.of("System", 12));
                surface.fillText("Text render error: " + e.getMessage(),
                    boundsPixels.getMinX() + 5, boundsPixels.getMinY() + 20);
            }
        }
    }

    @Override
    public boolean canRender(SlideShape.ShapeType type) {
        return type == SlideShape.ShapeType.PLACEHOLDER;
    }

    /**
     * Resolve pixel bounds for a placeholder shape.
     * Priority: shape's own a:xfrm > layout placeholder geometry > null.
     */
    private Rectangle2D resolveBounds(SlideShape shape, CoordinateMapper mapper, SlideRenderContext slideCtx) {
        // First try explicit geometry on the shape
        if (shape.getGeometry() != null) {
            ShapeGeometry g = shape.getGeometry();
            if (g.getWidth() > 0 && g.getHeight() > 0) {
                return mapper.mapToCanvas(g.getX(), g.getY(), g.getWidth(), g.getHeight());
            }
        }

        // Fall back to layout placeholder geometry
        if (slideCtx != null && shape.getXmlElement() != null) {
            String phType = getPlaceholderType(shape.getXmlElement());
            String phIdx = getPlaceholderIndex(shape.getXmlElement());

            PlaceholderGeometry geom = null;
            if (phType != null && !phType.isEmpty()) {
                geom = slideCtx.getPlaceholderGeometry(phType);
            }
            if (geom == null && phIdx != null && !phIdx.isEmpty()) {
                geom = slideCtx.getPlaceholderGeometryByIndex(phIdx);
            }
            if (geom != null) {
                return mapper.mapToCanvas(geom.getX(), geom.getY(),
                    geom.getWidth(), geom.getHeight());
            }
        }

        return null;
    }

    private String getPlaceholderType(Element shapeElement) {
        NodeList phList = shapeElement.getElementsByTagName("p:ph");
        if (phList.getLength() > 0) {
            return ((Element) phList.item(0)).getAttribute("type");
        }
        return null;
    }

    private String getPlaceholderIndex(Element shapeElement) {
        NodeList phList = shapeElement.getElementsByTagName("p:ph");
        if (phList.getLength() > 0) {
            return ((Element) phList.item(0)).getAttribute("idx");
        }
        return null;
    }

    private static long pixelsToEmu(double pixels) {
        return com.excudo.core.model.units.Emu.pixels(pixels).value();
    }
}
