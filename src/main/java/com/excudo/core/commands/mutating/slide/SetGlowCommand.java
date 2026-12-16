package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.commands.ShapeCommandFactory;
import com.excudo.core.model.SlideShape;
import com.excudo.core.model.TextColor;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * A soft glow around a shape (PowerPoint's Glow): {@code <a:glow rad>} with
 * its colour in the shape's effect list, as PowerPoint writes it. On a
 * group, each shape inside gets it, as PowerPoint does (a group has no
 * effects of its own). It follows what the shape paints: around a filled
 * shape, along a line.
 */
public class SetGlowCommand implements Command, ReportsNotes {

    private static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String P = "http://schemas.openxmlformats.org/presentationml/2006/main";
    /** a:effectLst's children, in schema order. */
    private static final List<String> EFFECTS = List.of("blur", "fillOverlay", "glow", "innerShdw", "outerShdw",
        "prstShdw", "reflection", "softEdge");

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide the shape is on").llmName("slideNumber").required().build();
    static final Parameter<Integer> TARGET = Parameter.ofInt("spid")
        .spid().description("The shape, or a group to glow every shape in").llmName("targetSpid").required().build();
    static final Parameter<String> COLOR = Parameter.ofString("color")
        .description("Glow colour: hex (58A6FF) or a theme colour (accent1); 'none' removes the glow")
        .required().build();
    static final Parameter<Long> RADIUS = Parameter.ofUnit("radius")
        .description("How far the glow reaches beyond the shape (default 8pt)").required(false).build();
    static final Parameter<Integer> OPACITY = Parameter.ofInt("opacity")
        .description("How strong, in percent (default 60)").required(false).build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Give a shape or group a soft glow")
        .llmEnabled(true)
        .llmDescription("A soft glow around a shape, or along a line or arrow (a glowing wire): PowerPoint's Glow "
            + "effect. On a group, every shape in it glows. color 'none' removes it. To make something glow on a "
            + "click, or glow briefly, use pulse-glow instead.")
        .parameter(SLIDE).parameter(TARGET).parameter(COLOR).parameter(RADIUS).parameter(OPACITY)
        .example("set-glow 1 5 58A6FF --radius 10pt --opacity 60")
        .example("set-glow 1 5 none")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(SetGlowCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new SetGlowCommand(p.get(SLIDE), p.get(TARGET), p.get(COLOR), p.opt(RADIUS).orElse(null),
            p.opt(OPACITY).orElse(null), ctx.orchestrator());
    }

    private final int slideNumber;
    private final int spid;
    private final String color;
    private final long radius;
    private final int opacity;
    private final PPTXOrchestrator orchestrator;
    private final List<String> notes = new ArrayList<>();
    private final List<Element[]> before = new ArrayList<>();
    private boolean executed;
    private int shapes;

    public SetGlowCommand(int slideNumber, int spid, String color, Long radius, Integer opacity,
                          PPTXOrchestrator orchestrator) {
        this.slideNumber = slideNumber;
        this.spid = spid;
        this.color = color == null ? "" : color.trim();
        this.radius = radius == null ? 8 * com.excudo.core.model.units.Emu.PER_POINT : radius;
        this.opacity = opacity == null ? 60 : opacity;
        this.orchestrator = orchestrator;
    }

    private boolean removing() {
        return color.equalsIgnoreCase("none");
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            String c = removing() ? null : ShapeCommandFactory.normalizeColor(color);
            if (!removing() && c == null) {
                throw new IllegalArgumentException("color is a hex colour (58A6FF), a theme colour (accent1) or none, not '"
                    + color + "'");
            }
            if (radius <= 0) throw new IllegalArgumentException("radius must be more than 0");
            if (opacity < 1 || opacity > 100) throw new IllegalArgumentException("opacity is a percent from 1 to 100");
            Element target = orchestrator.getShapeRegistry(slideNumber).getData()
                .map(r -> r.getShape(spid)).map(SlideShape::getXmlElement)
                .orElseThrow(() -> new IllegalArgumentException("No shape with SPID " + spid + " on slide " + slideNumber));
            shapes = 0;
            apply(target, c);
            if (shapes == 0) throw new IllegalArgumentException("SPID " + spid + " has nothing that can glow");
            orchestrator.getContext().orElseThrow().getDocument().markSlideDirty(slideNumber);
            notes.add("NOTE: set-glow: " + (removing() ? "no glow on " : "glow on ") + "SPID " + spid
                + (shapes > 1 ? " (" + shapes + " shapes)" : "") + ".");
            executed = true;
        } catch (RuntimeException e) {
            restore();
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    private void apply(Element shape, String c) {
        switch (shape.getLocalName()) {
            case "grpSp" -> {
                for (Node n = shape.getFirstChild(); n != null; n = n.getNextSibling()) {
                    if (n instanceof Element e && P.equals(e.getNamespaceURI())
                            && Set.of("sp", "cxnSp", "pic", "grpSp").contains(e.getLocalName())) {
                        apply(e, c);
                    }
                }
            }
            case "sp", "cxnSp", "pic" -> {
                Element spPr = child(shape, P, "spPr");
                if (spPr == null) return;
                shapes++;
                keep(spPr);
                Element effectLst = child(spPr, A, "effectLst");
                Element glow = effectLst == null ? null : child(effectLst, A, "glow");
                if (removing()) {
                    if (glow != null) effectLst.removeChild(glow);
                    return;
                }
                Document owner = spPr.getOwnerDocument();
                if (effectLst == null) {
                    effectLst = owner.createElementNS(A, "a:effectLst");
                    spPr.insertBefore(effectLst, first(spPr, "scene3d", "sp3d", "extLst"));
                }
                if (glow != null) effectLst.removeChild(glow);
                glow = owner.createElementNS(A, "a:glow");
                glow.setAttribute("rad", Long.toString(radius));
                Element clr = owner.createElementNS(A, TextColor.isSchemeName(c) ? "a:schemeClr" : "a:srgbClr");
                clr.setAttribute("val", TextColor.isSchemeName(c) ? TextColor.schemeName(c) : c);
                if (opacity < 100) {
                    Element alpha = owner.createElementNS(A, "a:alpha");
                    alpha.setAttribute("val", Integer.toString(opacity * 1000));
                    clr.appendChild(alpha);
                }
                glow.appendChild(clr);
                // In schema order: after blur and fillOverlay, before the shadows
                Node beforeNode = null;
                for (Node n = effectLst.getFirstChild(); n != null && beforeNode == null; n = n.getNextSibling()) {
                    if (n instanceof Element e && EFFECTS.indexOf(e.getLocalName()) > EFFECTS.indexOf("glow")) beforeNode = e;
                }
                effectLst.insertBefore(glow, beforeNode);
            }
            default -> { }
        }
    }

    private static Node first(Element parent, String... names) {
        Set<String> wanted = Set.of(names);
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && wanted.contains(e.getLocalName())) return e;
        }
        return null;
    }

    private static Element child(Element parent, String ns, String name) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && ns.equals(e.getNamespaceURI()) && name.equals(e.getLocalName())) return e;
        }
        return null;
    }

    private void keep(Element e) {
        for (Element[] k : before) if (k[0] == e) return;
        before.add(new Element[] {e, (Element) e.cloneNode(true)});
    }

    /** Each changed element gets its children back, in place. */
    private void restore() {
        for (Element[] k : before) {
            Element e = k[0];
            while (e.getFirstChild() != null) e.removeChild(e.getFirstChild());
            for (Node n = k[1].getFirstChild(); n != null; n = n.getNextSibling()) e.appendChild(n.cloneNode(true));
        }
        before.clear();
        orchestrator.getContext().ifPresent(c -> c.getDocument().markSlideDirty(slideNumber));
    }

    @Override
    public void undo() {
        if (!executed) throw new CommandExecutionException(getDescription(), "undo", "Not executed");
        restore();
        notes.clear();
        executed = false;
    }

    @Override public boolean canUndo() { return executed; }
    @Override public boolean isExecuted() { return executed; }
    @Override public String getDescription() { return (removing() ? "Remove glow from" : "Glow on") + " SPID " + spid; }
    @Override public List<String> getNotes() { return List.copyOf(notes); }
}
