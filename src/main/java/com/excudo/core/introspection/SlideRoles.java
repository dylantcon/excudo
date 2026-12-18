package com.excudo.core.introspection;

import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.model.SlideShape;

import java.util.ArrayList;
import java.util.List;

/**
 * Guesses at what a slide's shapes are for: which is the title and
 * subtitle, which carry content, which are visuals, and where each sits.
 * Used to describe a slide to a model.
 */
public final class SlideRoles {

    private SlideRoles() {}

    /** A set of shapes that seem to work together. */
    public record Group(String id, String description, List<SlideShape> shapes) {}

    /** The title group (title and subtitle), the content group and the visual group, each when not empty. */
    public static List<Group> groups(List<SlideShape> shapes) {
        List<Group> groups = new ArrayList<>();
        SlideShape titleShape = findTitleShape(shapes);
        if (titleShape != null) {
            List<SlideShape> titleGroup = new ArrayList<>();
            titleGroup.add(titleShape);
            SlideShape subtitleShape = findSubtitleShape(shapes, titleShape);
            if (subtitleShape != null) titleGroup.add(subtitleShape);
            groups.add(new Group("title-group", "Title and subtitle elements", titleGroup));
        }
        List<SlideShape> content = shapes.stream().filter(s -> s.hasText() && !isLikelyTitle(s)).toList();
        if (!content.isEmpty()) groups.add(new Group("content-group", "Main content shapes", content));
        List<SlideShape> visual = shapes.stream()
            .filter(s -> s.getType() == SlideShape.ShapeType.PICTURE
                || (s.getType() == SlideShape.ShapeType.RECTANGLE && !s.hasText()))
            .toList();
        if (!visual.isEmpty()) groups.add(new Group("visual-group", "Visual and decorative elements", visual));
        return groups;
    }

    /**
     * Categorize a shape's position on the slide
     */
    public static String region(ShapeGeometry geometry) {
        // Convert EMUs to approximate percentages for positioning
        // Assuming standard slide dimensions
        long slideWidth = 9144000;  // 10 inches in EMUs
        long slideHeight = 6858000; // 7.5 inches in EMUs
        
        double xPercent = (double) geometry.getX() / slideWidth;
        double yPercent = (double) geometry.getY() / slideHeight;
        
        String horizontal = xPercent < 0.33 ? "left" : (xPercent < 0.67 ? "center" : "right");
        String vertical = yPercent < 0.33 ? "top" : (yPercent < 0.67 ? "middle" : "bottom");
        
        return vertical + "-" + horizontal;
    }

    /**
     * Find the most likely title shape
     */
    private static SlideShape findTitleShape(List<SlideShape> shapes) {
        return shapes.stream()
            .filter(SlideRoles::isLikelyTitle)
            .min((a, b) -> {
                // Prefer shapes higher on the slide
                if (a.getGeometry() != null && b.getGeometry() != null) {
                    return Long.compare(a.getGeometry().getY(), b.getGeometry().getY());
                }
                return 0;
            })
            .orElse(null);
    }

    /**
     * Find the most likely subtitle shape
     */
    private static SlideShape findSubtitleShape(List<SlideShape> shapes, SlideShape titleShape) {
        if (titleShape == null || titleShape.getGeometry() == null) return null;
        
        return shapes.stream()
            .filter(s -> s != titleShape && s.hasText() && s.getGeometry() != null)
            .filter(s -> s.getGeometry().getY() > titleShape.getGeometry().getY()) // Below title
            .filter(s -> Math.abs(s.getGeometry().getX() - titleShape.getGeometry().getX()) < 1000000) // Similar X position
            .min((a, b) -> Long.compare(a.getGeometry().getY(), b.getGeometry().getY())) // Closest to title
            .orElse(null);
    }

    /**
     * Heuristic to identify title-like shapes
     */
    private static boolean isLikelyTitle(SlideShape shape) {
        if (!shape.hasText()) return false;
        
        String name = shape.getName();
        if (name != null) {
            String lowerName = name.toLowerCase();
            if (lowerName.contains("title") || lowerName.contains("header")) {
                return true;
            }
        }
        
        String text = shape.getTextContent();
        if (text != null) {
            String lowerText = text.toLowerCase();
            if (lowerText.contains("click to add title") || 
                lowerText.contains("title") && text.length() < 50) {
                return true;
            }
        }
        
        // Position-based heuristic: shapes in the top third are more likely to be titles
        if (shape.getGeometry() != null) {
            return shape.getGeometry().getY() < 2000000; // Top ~2.2 inches
        }
        
        return false;
    }
}
