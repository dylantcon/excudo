package com.excudo.xml.shapes;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import com.excudo.core.model.SlideShape;

/**
 * Concrete ShapeFactory implementation for basic geometric shapes.
 * Handles rectangle, ellipse, triangle, diamond, and other basic shapes
 * that only require preset geometry without complex adjustments.
 * 
 * This factory leverages the OOXML preset values stored in ShapeType enum
 * to eliminate hardcoded shape type assumptions.
 */
public class BasicShapeFactory extends AbstractShapeFactory {
    
    
    /**
     * Create preset geometry for basic shapes.
     * Uses the OOXML preset value stored in the ShapeType enum.
     * 
     * @param document The XML document
     * @param shapeType The shape type
     * @return The preset geometry element
     */
    @Override
    public Element createPresetGeometry(Document document, SlideShape.ShapeType shapeType) {
        // Validate that this factory supports the shape type
        if (!supportsShapeType(shapeType)) {
            throw new IllegalArgumentException("BasicShapeFactory does not support shape type: " + shapeType);
        }
        
        // Get the OOXML preset value from the enum
        String prstValue = shapeType.getOoxmlPreset();
        
        // Handle shapes without OOXML preset (should not happen for basic shapes)
        if (prstValue == null || prstValue.trim().isEmpty()) {
            throw new IllegalStateException("Shape type " + shapeType + " has no OOXML preset value");
        }
        
        // Create basic preset geometry with the correct prst value
        return createBasicPresetGeometry(document, prstValue);
    }
    
    /**
     * Get the shape types supported by this factory.
     * 
     * @return Array of supported basic shape types
     */
    @Override
    public SlideShape.ShapeType[] getSupportedShapeTypes() {
        // Every shape with an OOXML preset: all this factory writes is its
        // prstGeom, so the enum is the one list (a second one here fell out
        // of step, and new presets were refused)
        return java.util.Arrays.stream(SlideShape.ShapeType.values())
            .filter(SlideShape.ShapeType::hasOoxmlPreset)
            .toArray(SlideShape.ShapeType[]::new);
    }
    
    /**
     * Check if shape type is supported by this factory.
     * Optimized lookup for basic shapes.
     * 
     * @param shapeType The shape type to check
     * @return true if this factory can create the shape type
     */
    @Override
    public boolean supportsShapeType(SlideShape.ShapeType shapeType) {
        return shapeType != null && shapeType.hasOoxmlPreset();
    }
}