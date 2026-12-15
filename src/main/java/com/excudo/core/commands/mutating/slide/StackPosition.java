package com.excudo.core.commands.mutating.slide;

import com.excudo.core.model.SlideShape;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.results.ExecutionResult;

import java.util.Set;

/**
 * Where a shape sits in the stack among its sibling shapes, and putting it
 * back there: for undoing commands that move shapes in z-order.
 */
final class StackPosition {

    private static final Set<String> SHAPES = Set.of("sp", "grpSp", "cxnSp", "pic", "graphicFrame", "contentPart");

    private StackPosition() {}

    /** The shape's index among its sibling shapes, back to front, or -1 if it isn't found. */
    static int indexOf(PPTXOrchestrator orchestrator, int slide, int spid) {
        ExecutionResult<com.excudo.core.model.ShapeRegistry> registry = orchestrator.getShapeRegistry(slide);
        if (registry == null) return -1;
        org.w3c.dom.Element shape = registry.getData()
            .map(r -> r.getShape(spid)).map(SlideShape::getXmlElement).orElse(null);
        if (shape == null || shape.getParentNode() == null) return -1;
        int index = 0;
        for (org.w3c.dom.Node n = shape.getParentNode().getFirstChild(); n != null && n != shape; n = n.getNextSibling()) {
            if (n instanceof org.w3c.dom.Element e && SHAPES.contains(e.getLocalName())) index++;
        }
        return index;
    }

    /** Move the shape to that index among its siblings: to the back, then forward. */
    static ExecutionResult<Void> moveTo(PPTXOrchestrator orchestrator, int slide, int spid, int index) {
        ExecutionResult<Void> result = orchestrator.reorderShape(slide, spid, "SEND_BACK");
        for (int i = 0; i < index && result.isSuccess(); i++) {
            result = orchestrator.reorderShape(slide, spid, "BRING_FORWARD");
        }
        return result;
    }
}
