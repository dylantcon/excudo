package com.excudo.core.metrics;

import com.excudo.core.geometry.ArrangeEngine;
import com.excudo.core.geometry.SATCollisionDetector;
import com.excudo.core.model.*;

import java.util.ArrayList;
import java.util.List;

/**
 * Validates entire slide layouts for common issues: text overflow, shape overlap,
 * shapes off-slide, and text too small to read.
 */
public final class LayoutValidator {

    private final long SLIDE_WIDTH;
    private final long SLIDE_HEIGHT;

    /** For a 16:9 slide. */
    public LayoutValidator() {
        this(ArrangeEngine.SLIDE_WIDTH, ArrangeEngine.SLIDE_HEIGHT);
    }

    /** For a slide this size, in EMU: off-slide checks used 16:9 whatever the deck's size. */
    public LayoutValidator(long slideWidth, long slideHeight) {
        this.SLIDE_WIDTH = slideWidth;
        this.SLIDE_HEIGHT = slideHeight;
        this.collisionDetector = new SATCollisionDetector();
    }
    private static final com.excudo.core.model.units.FontSize MIN_READABLE_FONT_SIZE = com.excudo.core.model.units.FontSize.points(8);

    private final SATCollisionDetector collisionDetector;

    /**
     * Validate all shapes on a slide and return detected issues.
     *
     * @param shapes list of shapes on the slide
     * @return list of layout issues (empty = valid)
     */
    public List<LayoutIssue> validate(List<SlideShape> shapes) {
        return validate(shapes, null);
    }

    /**
     * As {@link #validate(List)}, knowing the slide's grouping: a group isn't
     * reported as overlapping its own members, shapes grouped together were
     * composed to overlap, and a code highlight lies over its code on purpose.
     */
    public List<LayoutIssue> validate(List<SlideShape> shapes, com.excudo.core.model.ShapeRegistry registry) {
        this.registry = registry;
        List<LayoutIssue> issues = new ArrayList<>();

        for (SlideShape shape : shapes) {
            checkOffSlide(shape, issues);
            checkTextOverflow(shape, issues);
            checkTextTooSmall(shape, issues);
        }

        checkShapeOverlaps(shapes, issues);

        return issues;
    }

    private void checkOffSlide(SlideShape shape, List<LayoutIssue> issues) {
        ShapeGeometry geo = shape.getGeometry();
        if (geo == null) return;
        // count-up keeps its frames below the slide until each plays
        if (shape.getName() != null && shape.getName().startsWith(COUNT_UP_TAG)) return;

        long right = geo.getX() + geo.getWidth();
        long bottom = geo.getY() + geo.getHeight();

        if (geo.getX() < 0 || geo.getY() < 0 || right > SLIDE_WIDTH || bottom > SLIDE_HEIGHT) {
            issues.add(new LayoutIssue(
                LayoutIssue.Type.OFF_SLIDE,
                new int[]{shape.getSpid()},
                String.format("Shape '%s' (SPID %d) extends beyond slide boundaries. "
                    + "Bounds: (%d,%d)-(%d,%d), Slide: (0,0)-(%d,%d)",
                    shape.getName(), shape.getSpid(),
                    geo.getX(), geo.getY(), right, bottom,
                    SLIDE_WIDTH, SLIDE_HEIGHT),
                "Move or resize the shape to fit within the slide."
            ));
        }
    }

    private void checkTextOverflow(SlideShape shape, List<LayoutIssue> issues) {
        if (!shape.hasText() || shape.getGeometry() == null) return;

        // Extract text body from shape's XML element
        org.w3c.dom.Element xmlElement = shape.getXmlElement();
        if (xmlElement == null) return;

        TextBody body = TextBodyExtractor.extractFromShape(xmlElement);
        if (body == null) return;

        // The preset's text rectangle: less than the box in a rounded or sloped shape
        double[] in = com.excudo.core.geometry.TextArea.insets(shape.getGeometry());
        long shapeWidth = Math.round(shape.getGeometry().getWidth() - in[0] - in[2]);
        long shapeHeight = Math.round(shape.getGeometry().getHeight() - in[1] - in[3]);

        MeasuredText measured = TextMeasurer.measure(body, shapeWidth);
        if (measured.overflows(shapeHeight)) {
            long overflow = measured.getTotalHeightEmu() - shapeHeight;
            double overflowPt = new com.excudo.core.model.units.Emu(overflow).points();
            issues.add(new LayoutIssue(
                LayoutIssue.Type.TEXT_OVERFLOW,
                new int[]{shape.getSpid()},
                String.format("Text in '%s' (SPID %d) overflows by %.1f pt. "
                    + "Text needs %d EMU, shape height is %d EMU.",
                    shape.getName(), shape.getSpid(),
                    overflowPt, measured.getTotalHeightEmu(), shapeHeight),
                measured.getParagraphs().stream().anyMatch(p -> p.getLineWidths().size() > 1)
                    ? "It wraps: widen the shape (a rounded shape's corners take some of its width), reduce the "
                        + "insets with set-body-props, or use a smaller font size."
                    : "Reduce font size, shorten text, or increase shape height."
            ));
        }
    }

    private void checkTextTooSmall(SlideShape shape, List<LayoutIssue> issues) {
        if (!shape.hasText()) return;

        org.w3c.dom.Element xmlElement = shape.getXmlElement();
        if (xmlElement == null) return;

        TextBody body = TextBodyExtractor.extractFromShape(xmlElement);
        if (body == null) return;

        for (TextParagraph para : body.getParagraphs()) {
            for (TextRun run : para.getRuns()) {
                if (run.getSize() != null && run.getSize().compareTo(MIN_READABLE_FONT_SIZE) < 0) {
                    issues.add(new LayoutIssue(
                        LayoutIssue.Type.TEXT_TOO_SMALL,
                        new int[]{shape.getSpid()},
                        String.format("Text in '%s' (SPID %d) has font size %.1f pt, "
                            + "below minimum readable size of %.1f pt.",
                            shape.getName(), shape.getSpid(),
                            run.getSize().points(), MIN_READABLE_FONT_SIZE.points()),
                        "Increase font size to at least 8pt for readability."
                    ));
                    return; // One issue per shape is enough
                }
            }
        }
    }

    private com.excudo.core.model.ShapeRegistry registry;

    /** The outermost group a shape is in, or the shape itself. */
    private int topOf(SlideShape shape) {
        int spid = shape.getSpid();
        for (int guard = 0; guard < 16 && registry.getParentSpid(spid) != -1; guard++) {
            spid = registry.getParentSpid(spid);
        }
        return spid;
    }

    /**
     * Names of shapes that lie on others by design: highlight-code's steps,
     * count-up's frames, flow-along's dots and pulse-glow's glows.
     */
    public static final String CODE_HIGHLIGHT_TAG = "excudo:code_highlight";
    public static final String COUNT_UP_TAG = "excudo:count_up";
    public static final String FLOW_TAG = "excudo:flow";
    public static final String GLOW_TAG = "excudo:glow";
    /** A routed arrow, which carries what it joins (see add-connector's routed type). */
    public static final String ROUTE_TAG = "excudo:route";

    private boolean isOverlay(int topSpid) {
        SlideShape top = registry.getShape(topSpid);
        return top != null && top.getName() != null
            && (top.getName().startsWith(CODE_HIGHLIGHT_TAG) || top.getName().startsWith(COUNT_UP_TAG)
                || top.getName().startsWith(FLOW_TAG) || top.getName().startsWith(GLOW_TAG));
    }

    /** Pairs that overlap by design. */
    private boolean composed(SlideShape a, SlideShape b) {
        if (registry == null) return false;
        if (a.getType() == SlideShape.ShapeType.GROUP || b.getType() == SlideShape.ShapeType.GROUP) return true;
        int ta = topOf(a), tb = topOf(b);
        return ta == tb || isOverlay(ta) || isOverlay(tb);
    }

    private void checkShapeOverlaps(List<SlideShape> shapes, List<LayoutIssue> issues) {
        for (int i = 0; i < shapes.size(); i++) {
            SlideShape a = shapes.get(i);
            if (a.getGeometry() == null) continue;
            // A line drawn as a path (a routed arrow) runs between shapes, like a connector
            if (com.excudo.core.model.OpenPaths.isOpenPath(a.getXmlElement())) continue;

            for (int j = i + 1; j < shapes.size(); j++) {
                SlideShape b = shapes.get(j);
                if (b.getGeometry() == null) continue;
                if (com.excudo.core.model.OpenPaths.isOpenPath(b.getXmlElement())) continue;
                if (composed(a, b)) continue;

                if (collisionDetector.areShapesColliding(a, b)) {
                    issues.add(new LayoutIssue(
                        LayoutIssue.Type.SHAPE_OVERLAP,
                        new int[]{a.getSpid(), b.getSpid()},
                        String.format("Shapes '%s' (SPID %d) and '%s' (SPID %d) overlap.",
                            a.getName(), a.getSpid(), b.getName(), b.getSpid()),
                        "Reposition shapes to eliminate overlap."
                    ));
                }
            }
        }
    }
}
