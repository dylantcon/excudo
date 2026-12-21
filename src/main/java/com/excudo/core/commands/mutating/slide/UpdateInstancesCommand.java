package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.CreatesShapes;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.components.ComponentDefinition;
import com.excudo.core.components.Components;
import com.excudo.core.components.LibraryStore;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.model.SlideShape;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.synthesis.ShapeSnapshot;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Bring a component's placed instances up to its current definition.
 *
 * <p>An instance is a group that records which component it is, the values
 * it was placed with and how it looked then. Each one still as it was placed
 * is replaced by a new one from the definition as it is now: same place,
 * same values, same position in the stack, and effects on the group move to
 * the new one. One that has been changed since, or that has effects or
 * connectors on shapes inside it, is left alone and named, unless forced:
 * replacing it would lose that work.
 */
public class UpdateInstancesCommand extends AbstractCommand implements CreatesShapes, ReportsNotes {

    static final Parameter<String> COMPONENT = Parameter.ofString("name")
        .description("The component whose instances to update").required().build();
    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Only this slide; every slide when left out").llmName("slideNumber").required(false).build();
    static final Parameter<Boolean> FORCE = Parameter.ofBool("force")
        .description("Also replace instances changed since they were placed, or with effects or connectors on "
            + "shapes inside them: those changes, effects and attachments are lost").required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Update a component's placed instances to its current definition")
        .llmEnabled(true)
        .llmDescription("After define-component changes a component, bring the instances already placed up to it. "
            + "Each keeps its place, its values, its position in the stack and effects on its group; its SPID "
            + "changes (the result lists old and new). An instance edited since it was placed, or with effects or "
            + "connectors on shapes inside it, is skipped and listed: force replaces those too.")
        .parameter(COMPONENT).parameter(SLIDE).parameter(FORCE)
        .example("update-instances project-tile")
        .example("update-instances project-tile --slide 3 --force true")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(UpdateInstancesCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new UpdateInstancesCommand(p.get(COMPONENT), p.opt(SLIDE).orElse(null),
            p.opt(FORCE).orElse(false), ctx.orchestrator());
    }

    private final String component;
    private final Integer onlySlide;
    private final boolean force;
    private final PPTXOrchestrator orchestrator;

    private final List<Step> done = new ArrayList<>();
    private final List<Integer> created = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();

    /** One thing done, and how to take it back. */
    private record Step(Undo undo) {}

    public UpdateInstancesCommand(String component, Integer onlySlide, boolean force, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        this.component = ComponentDefinition.normalizeName(component);
        this.onlySlide = onlySlide;
        this.force = force;
        this.orchestrator = orchestrator;
    }

    @Override
    protected Undo apply() {
        done.clear();
        created.clear();
        notes.clear();
        PPTXDocument doc = orchestrator.getContext()
            .orElseThrow(() -> new CommandExecutionException(getDescription(), "execute", "No presentation open")).getDocument();
        // Refuses a name the deck doesn't have
        String current = Components.version(LibraryStore.component(doc, component));
        List<String> updated = new ArrayList<>(), skipped = new ArrayList<>();
        int upToDate = 0;
        try {
            for (int slide : onlySlide != null ? List.of(onlySlide) : doc.getSlideNumbers()) {
                // Each replacement changes the slide, so look again after every one
                Set<Integer> seen = new HashSet<>();
                while (true) {
                    Map<Integer, ShapeSnapshot> shapes = new com.excudo.core.synthesis.SlideStateBuilder(orchestrator)
                        .current(slide).shapes();
                    ShapeSnapshot next = null;
                    for (ShapeSnapshot s : shapes.values()) {
                        if (s.type() == SlideShape.ShapeType.GROUP && !seen.contains(s.spid()) && !created.contains(s.spid())
                                && component.equals(s.tags().get(Components.TAG_COMPONENT))
                                && (next == null || s.spid() < next.spid())) next = s;
                    }
                    if (next == null) break;
                    seen.add(next.spid());
                    // Placed from the definition as it is now and not touched since: nothing to do
                    if (current.equals(next.tags().get(Components.TAG_DEFINITION))
                            && Objects.equals(next.tags().get(Components.TAG_FINGERPRINT), Components.fingerprint(shapes, next.spid()))) {
                        upToDate++;
                        continue;
                    }
                    String why = force ? (next.parentGroupSpid() != null ? "it's inside another group" : null)
                        : reasonToLeave(slide, next, shapes);
                    if (why != null) {
                        skipped.add("slide " + slide + " SPID " + next.spid() + " (" + why + ")");
                        continue;
                    }
                    int mark = done.size(), made = created.size();
                    try {
                        int fresh = replace(slide, next);
                        updated.add("slide " + slide + " SPID " + next.spid() + " -> " + fresh);
                    } catch (RuntimeException e) {
                        rollbackTo(mark);
                        while (created.size() > made) created.remove(created.size() - 1);
                        skipped.add("slide " + slide + " SPID " + next.spid() + " (" + e.getMessage() + ")");
                    }
                }
            }
        } catch (RuntimeException e) {
            rollbackTo(0);
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
        if (updated.isEmpty() && skipped.isEmpty()) {
            notes.add("NOTE: update-instances: " + (upToDate == 0 ? "no instance of " + component
                : "all " + upToDate + " of " + component + " already as defined")
                + (onlySlide != null ? " on slide " + onlySlide : " in the deck") + ".");
        }
        if (!updated.isEmpty()) {
            notes.add("NOTE: update-instances: " + updated.size() + " of " + component + " updated: " + String.join(", ", updated) + ".");
        }
        if (!skipped.isEmpty()) {
            notes.add("NOTE: update-instances: " + skipped.size() + " left as they were: " + String.join(", ", skipped)
                + (force ? "." : ". force: true replaces them too, losing those changes."));
        }
        return done.isEmpty() ? null : () -> rollbackTo(0);
    }

    /** Why this instance shouldn't be replaced without being asked to, or null. */
    private String reasonToLeave(int slide, ShapeSnapshot group, Map<Integer, ShapeSnapshot> shapes) {
        if (group.parentGroupSpid() != null) return "it's inside another group";
        if (!Objects.equals(group.tags().get(Components.TAG_FINGERPRINT), Components.fingerprint(shapes, group.spid()))) {
            return "changed since it was placed";
        }
        Set<Integer> inside = inside(shapes, group.spid());
        for (int spid : timingTargets(slide)) {
            if (inside.contains(spid)) return "SPID " + spid + " inside it has an effect";
        }
        for (ShapeSnapshot s : shapes.values()) {
            var at = s.connectorAttachment();
            if (at == null) continue;
            if ((at.startSpid() != null && inside.contains(at.startSpid())) || (at.endSpid() != null && inside.contains(at.endSpid()))) {
                return "connector SPID " + s.spid() + " is attached to a shape inside it";
            }
        }
        return null;
    }

    /** Put a new instance where this one is and take this one away; returns the new group's id. */
    private int replace(int slide, ShapeSnapshot old) {
        int index = StackPosition.indexOf(orchestrator, slide, old.spid());
        Map<String, String> values = PlaceComponentCommand.parseValues(old.tags().getOrDefault(Components.TAG_VALUES, "{}"));
        PlaceComponentCommand place = new PlaceComponentCommand(slide, component,
            old.geometry().getX(), old.geometry().getY(), values, orchestrator);
        place.execute();
        done.add(new Step(place::undo));
        int fresh = place.getCreatedSpids().get(0);
        created.add(fresh);

        // What pointed at the old group points at the new one: effects, and routed arrows
        Element timing = timingOf(slide);
        // A copy, not a hold on the element: undoing the removal below puts a new timing element in its place
        Element timingBefore = timing == null ? null : (Element) timing.cloneNode(true);
        if (timing != null) {
            NodeList all = timing.getElementsByTagNameNS("*", "*");
            for (int i = 0; i < all.getLength(); i++) {
                Element e = (Element) all.item(i);
                if (String.valueOf(old.spid()).equals(e.getAttribute("spid"))) e.setAttribute("spid", String.valueOf(fresh));
            }
            dirty(slide);
            done.add(new Step(() -> {
                Element now = timingOf(slide);
                if (now != null) now.getParentNode().replaceChild(timingBefore.cloneNode(true), now);
                dirty(slide);
            }));
        }
        List<Integer> arrows = new ArrayList<>();
        for (SlideShape s : orchestrator.getShapeRegistry(slide).getData().orElseThrow().getAllShapes()) {
            RoutedArrows.Route route = s == null ? null : RoutedArrows.Route.of(s.getName());
            if (route == null || (route.from() != old.spid() && route.to() != old.spid())) continue;
            String before = s.getName();
            int arrow = s.getSpid();
            check(orchestrator.updateShapeName(slide, arrow, new RoutedArrows.Route(
                route.from() == old.spid() ? fresh : route.from(), route.to() == old.spid() ? fresh : route.to(),
                route.radius(), route.clearance()).name()));
            done.add(new Step(() -> check(orchestrator.updateShapeName(slide, arrow, before))));
            arrows.add(arrow);
        }

        RemoveShapeCommand remove = new RemoveShapeCommand(slide, old.spid(), orchestrator);
        remove.execute();
        done.add(new Step(remove::undo));
        if (index >= 0) check(StackPosition.moveTo(orchestrator, slide, fresh, index));
        // The new one may be another size: arrows to it are drawn again
        done.add(new Step(RoutedArrows.reroute(orchestrator, slide, arrows, notes)));
        return fresh;
    }

    private Set<Integer> timingTargets(int slide) {
        Set<Integer> spids = new HashSet<>();
        Element timing = timingOf(slide);
        if (timing == null) return spids;
        NodeList all = timing.getElementsByTagNameNS("*", "*");
        for (int i = 0; i < all.getLength(); i++) {
            String spid = ((Element) all.item(i)).getAttribute("spid");
            if (!spid.isEmpty()) {
                try { spids.add(Integer.parseInt(spid)); } catch (NumberFormatException ignored) { /* not a shape id */ }
            }
        }
        return spids;
    }

    private Element timingOf(int slide) {
        org.w3c.dom.Document dom = orchestrator.getContext().map(c -> c.getDocument().getSlideDocument(slide)).orElse(null);
        return dom == null ? null : com.excudo.core.utils.Dom.child(dom.getDocumentElement(), "timing");
    }

    private void dirty(int slide) {
        orchestrator.getContext().ifPresent(c -> c.getDocument().markSlideDirty(slide));
    }

    /** The shapes inside a group, at any depth. */
    private static Set<Integer> inside(Map<Integer, ShapeSnapshot> shapes, int group) {
        Set<Integer> mine = new HashSet<>();
        boolean grew = true;
        while (grew) {
            grew = false;
            for (ShapeSnapshot s : shapes.values()) {
                Integer parent = s.parentGroupSpid();
                if (parent != null && (parent == group || mine.contains(parent)) && mine.add(s.spid())) grew = true;
            }
        }
        return mine;
    }

    private static void check(com.excudo.core.results.ExecutionResult<?> r) {
        if (r == null || !r.isSuccess()) throw new IllegalStateException(r == null ? "failed" : r.getMessage());
    }

    /** Take back what was done after the first {@code mark} steps, newest first. */
    private void rollbackTo(int mark) {
        RuntimeException first = null;
        while (done.size() > mark) {
            Step step = done.remove(done.size() - 1);
            try {
                step.undo().run();
            } catch (Exception e) {
                if (first == null) first = e instanceof RuntimeException r ? r : new IllegalStateException(e.getMessage(), e);
            }
        }
        if (mark == 0) created.clear();
        if (first != null) throw first;
    }

    @Override public List<Integer> getCreatedSpids() { return List.copyOf(created); }
    @Override public List<String> getNotes() { return List.copyOf(notes); }

    @Override
    public String getDescription() {
        return "Update instances of " + component + (onlySlide != null ? " on slide " + onlySlide : "");
    }
}
