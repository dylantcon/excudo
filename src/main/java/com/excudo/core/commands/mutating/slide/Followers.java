package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.model.ShapeRegistry;
import com.excudo.core.model.SlideShape;
import com.excudo.core.orchestration.PPTXOrchestrator;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * What goes with shapes when they're moved or resized, though it isn't part
 * of them: the routed arrows joined to them, and the highlight steps lying on
 * their code boxes. Found before the shapes change; brought along after.
 */
final class Followers {

    /** A highlight step and the lines of the code box it lies on, as they were. */
    private record Step(int spid, ShapeGeometry was, int box, HighlightCodeCommand.Lines lines) {}

    private final PPTXOrchestrator orchestrator;
    private final int slide;
    private final List<Integer> arrows;
    private final List<Step> steps = new ArrayList<>();

    private Followers(PPTXOrchestrator orchestrator, int slide, Collection<Integer> moving) {
        this.orchestrator = orchestrator;
        this.slide = slide;
        this.arrows = RoutedArrows.joinedTo(orchestrator, slide, moving);
        ShapeRegistry registry = orchestrator.getShapeRegistry(slide).getData().orElse(null);
        if (registry == null) return;
        for (SlideShape box : registry.getAllShapes()) {
            if (CreateCodeBoxCommand.languageFromTag(box.getName()) == null || box.getGeometry() == null) continue;
            if (!RoutedArrows.within(registry, box.getSpid(), moving)) continue;
            HighlightCodeCommand.Lines lines = HighlightCodeCommand.Lines.of(registry, box.getSpid());
            if (lines == null) continue;
            for (SlideShape step : HighlightCodeCommand.stepsOn(registry, box.getGeometry())) {
                // A step that's moving anyway (grouped with its box, or picked as well) is left to that
                if (RoutedArrows.within(registry, step.getSpid(), moving)) continue;
                steps.add(new Step(step.getSpid(), step.getGeometry(), box.getSpid(), lines));
            }
        }
    }

    /** What goes with {@code moving}. Ask before the shapes change. */
    static Followers of(PPTXOrchestrator orchestrator, int slide, Collection<Integer> moving) {
        return new Followers(orchestrator, slide, moving);
    }

    /**
     * Bring everything along, now that the shapes have changed. Returns how
     * to put it back; run that before putting the shapes themselves back.
     */
    AbstractCommand.Undo follow(List<String> notes) {
        AbstractCommand.Undo arrowsBack = RoutedArrows.reroute(orchestrator, slide, arrows, notes);
        List<Step> carried = new ArrayList<>();
        ShapeRegistry registry = orchestrator.getShapeRegistry(slide).getData().orElse(null);
        for (Step step : steps) {
            HighlightCodeCommand.Lines now = registry == null ? null : HighlightCodeCommand.Lines.of(registry, step.box());
            if (now == null || now.sameAs(step.lines())) continue;
            // Lines keep their height whatever the box's size, so a step goes down with the
            // first line and is stretched only sideways, to the lines' new width
            ShapeGeometry g = step.was();
            double wider = (double) now.width() / Math.max(1, step.lines().width());
            ShapeGeometry there = new ShapeGeometry(
                now.left() + Math.round((g.getX() - step.lines().left()) * wider),
                g.getY() + now.top() - step.lines().top(),
                Math.round(g.getWidth() * wider), g.getHeight(), g.getRotation());
            if (orchestrator.updateShapeGeometry(slide, step.spid(), there).isSuccess()) carried.add(step);
        }
        return () -> {
            for (Step step : carried) orchestrator.updateShapeGeometry(slide, step.spid(), step.was());
            arrowsBack.run();
        };
    }
}
