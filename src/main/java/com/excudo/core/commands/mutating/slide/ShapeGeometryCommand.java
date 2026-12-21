package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.model.ShapeRegistry;
import com.excudo.core.model.SlideShape;
import com.excudo.core.orchestration.PPTXOrchestrator;

/**
 * A command that changes where a shape is, how big, or its angle: it works
 * out the new geometry from the current one, and undo puts the old one back.
 */
abstract class ShapeGeometryCommand extends AbstractCommand implements com.excudo.core.commands.ReportsNotes {

    private final java.util.List<String> notes = new java.util.ArrayList<>();

    @Override
    public java.util.List<String> getNotes() { return java.util.List.copyOf(notes); }

    protected final PPTXOrchestrator orchestrator;
    protected final int slideNumber;
    protected final int spid;

    protected ShapeGeometryCommand(int slideNumber, int spid, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        if (slideNumber <= 0) throw new IllegalArgumentException("Slide number must be positive");
        if (spid <= 0) throw new IllegalArgumentException("SPID must be positive");
        this.slideNumber = slideNumber;
        this.spid = spid;
        this.orchestrator = orchestrator;
    }

    /** The shape's new geometry, given its current one. */
    protected abstract ShapeGeometry reshape(ShapeGeometry current);

    @Override
    protected final Undo apply() {
        ShapeRegistry registry = check(orchestrator.getShapeRegistry(slideNumber), "Failed to get shape registry");
        if (registry == null) throw new CommandExecutionException(getDescription(), "execute", "Shape registry is empty");
        SlideShape shape = registry.getShape(spid);
        if (shape == null) {
            throw new CommandExecutionException(getDescription(), "execute", "Shape with SPID " + spid + " not found");
        }
        ShapeGeometry original = shape.getGeometry();
        notes.clear();
        // Routed arrows on this shape (or on shapes inside it, for a group) follow it
        java.util.List<Integer> arrows = RoutedArrows.joinedTo(orchestrator, slideNumber, java.util.List.of(spid));
        check(orchestrator.updateShapeGeometry(slideNumber, spid, reshape(original)), "Failed to change the shape");
        Undo arrowsBack = RoutedArrows.reroute(orchestrator, slideNumber, arrows, notes);
        return () -> {
            arrowsBack.run();
            check(orchestrator.updateShapeGeometry(slideNumber, spid, original), "Failed to restore the shape");
        };
    }

    public int getSlideNumber() { return slideNumber; }
    public int getSpid() { return spid; }
}
