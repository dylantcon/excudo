package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.commands.ReportsNotes;
import com.excudo.core.introspection.TextRunInspector;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.model.SlideShape;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dim a shape, or a group and everything in it: every colour it shows
 * (fills, outlines, text) and every picture becomes {@code opacity} percent
 * as opaque as it was. OOXML has no opacity on a group, so this is what
 * PowerPoint does too: alpha on each child's colours, after writing out the
 * colours they inherit (from the shape style, or the text styles), since an
 * inherited colour has nowhere to carry alpha.
 *
 * <p>Relative to the shape as designed: a 20%-opaque fill dimmed to 25% is
 * 5% opaque, so a dimmed diagram keeps its look, only fainter. The level is
 * kept in a shape tag (EXCUDO.DIM), so dimming to 50 after 25 lands at
 * half, and 100 brings it back.
 */
public class DimCommand implements Command, ReportsNotes {

    private static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String P = "http://schemas.openxmlformats.org/presentationml/2006/main";
    private static final Set<String> COLORS = Set.of("srgbClr", "schemeClr", "sysClr", "prstClr", "hslClr", "scrgbClr");
    private static final Set<String> FILLS = Set.of("noFill", "solidFill", "gradFill", "blipFill", "pattFill", "grpFill");

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide the shape is on").llmName("slideNumber").required().build();
    static final Parameter<Integer> TARGET = Parameter.ofInt("spid")
        .spid().description("The shape or group to dim").llmName("targetSpid").required().build();
    static final Parameter<Integer> OPACITY = Parameter.ofInt("opacity")
        .description("How opaque it ends up, in percent of how it was designed: 25 leaves a quarter, 100 undims it")
        .required().build();

    /** The shape tag holding how dimmed a shape is (percent; absent when not dimmed). */
    public static final String TAG = "EXCUDO.DIM";

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Dim a shape or a whole group")
        .llmEnabled(true)
        .llmDescription("Make a shape, or a group and everything in it, fainter: its fills, outlines, text and "
            + "pictures all become opacity percent as opaque as designed (25 for 'the rest at 25%'; dimming again "
            + "to 100 brings it back). For dimming on "
            + "a click instead, use add-animation with animationType transparency (transparency 75 leaves 25%).")
        .parameter(SLIDE).parameter(TARGET).parameter(OPACITY)
        .example("dim 1 12 25")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(DimCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new DimCommand(p.get(SLIDE), p.get(TARGET), p.get(OPACITY), ctx.orchestrator());
    }

    private final int slideNumber;
    private final int spid;
    private final int opacity;
    private final PPTXOrchestrator orchestrator;
    private final List<String> notes = new ArrayList<>();
    /** Each element changed, and a copy of it as it was, to put its children back. */
    private final List<Element[]> before = new ArrayList<>();
    /** The tags parts, rels and content types, which the dim level's tag can change. */
    private com.excudo.core.model.PartSnapshot parts;
    private boolean executed;
    /** This dim's level over the shape's current one. */
    private double factor;

    // While dimming
    private PPTXDocument doc;
    private Map<String, String> clrMap;
    private int shapes;
    private int skipped;

    public DimCommand(int slideNumber, int spid, int opacity, PPTXOrchestrator orchestrator) {
        this.slideNumber = slideNumber;
        this.spid = spid;
        this.opacity = opacity;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            if (opacity < 1 || opacity > 100) {
                throw new IllegalArgumentException("opacity is a percent from 1 to 100 (25 leaves a quarter, 100 undims), not "
                    + opacity);
            }
            doc = orchestrator.getContext().orElseThrow(() -> new IllegalStateException("No presentation open")).getDocument();
            clrMap = orchestrator.getClrMap();
            Element target = orchestrator.getShapeRegistry(slideNumber).getData()
                .map(r -> r.getShape(spid)).map(SlideShape::getXmlElement)
                .orElseThrow(() -> new IllegalArgumentException("No shape with SPID " + spid + " on slide " + slideNumber));
            var ctx = orchestrator.getContext().get();
            String recorded = com.excudo.core.components.ShapeTags.read(doc, slideNumber, target).get(TAG);
            double current = recorded == null ? 100 : Double.parseDouble(recorded);
            if (Math.abs(current - opacity) < 1e-9) {
                notes.add("NOTE: dim: SPID " + spid + " is already at " + opacity + "%; nothing changed.");
                executed = true;
                return;
            }
            factor = opacity / current;
            shapes = 0;
            skipped = 0;
            parts = com.excudo.core.model.PartSnapshot.of(doc, n -> n.startsWith("ppt/tags/")
                || n.equals("ppt/slides/_rels/slide" + slideNumber + ".xml.rels") || n.equals("[Content_Types].xml"));
            dim(target);
            Element nv = firstNv(target);
            if (nv != null) keep(nv);
            com.excudo.core.components.ShapeTags.set(doc, ctx.getRelationshipManager(), slideNumber, target, TAG,
                opacity == 100 ? null : Integer.toString(opacity));
            doc.markSlideDirty(slideNumber);
            notes.add("NOTE: dim: SPID " + spid + (opacity == 100 ? " back to full opacity" : " at " + opacity + "% of its opacity")
                + (shapes > 1 ? " (" + shapes + " shapes)" : "")
                + (skipped > 0 ? "; " + skipped + " table or chart" + (skipped == 1 ? "" : "s") + " inside left as "
                    + (skipped == 1 ? "it was" : "they were") : "") + ".");
            executed = true;
        } catch (Exception e) {
            restore();
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    /** The shape's p:nvSpPr / p:nvGrpSpPr / ..., where its tags reference lives. */
    private static Element firstNv(Element shape) {
        for (Node n = shape.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && e.getLocalName() != null && e.getLocalName().startsWith("nv")) return e;
        }
        return null;
    }

    private void dim(Element shape) {
        switch (shape.getLocalName()) {
            case "grpSp" -> {
                Element grpSpPr = child(shape, P, "grpSpPr");
                if (grpSpPr != null) {
                    keep(grpSpPr);
                    dimFill(grpSpPr);
                }
                for (Node n = shape.getFirstChild(); n != null; n = n.getNextSibling()) {
                    if (n instanceof Element e && P.equals(e.getNamespaceURI())
                            && Set.of("sp", "cxnSp", "pic", "grpSp", "graphicFrame").contains(e.getLocalName())) {
                        dim(e);
                    }
                }
            }
            case "sp", "cxnSp" -> {
                shapes++;
                Element spPr = child(shape, P, "spPr");
                Element style = child(shape, P, "style");
                if (spPr != null) {
                    keep(spPr);
                    if (!dimFill(spPr) && factor < 1) fromStyle(spPr, style, "fillRef", fillPosition(spPr));
                    Element ln = child(spPr, A, "ln");
                    if ((ln == null || !dimFill(ln)) && factor < 1) {
                        Element styleColor = styleColor(style, "lnRef");
                        if (styleColor != null) {
                            if (ln == null) {
                                ln = spPr.getOwnerDocument().createElementNS(A, "a:ln");
                                spPr.insertBefore(ln, first(spPr, "effectLst", "effectDag", "scene3d", "sp3d", "extLst"));
                            }
                            ln.insertBefore(solid(spPr.getOwnerDocument(), styleColor), ln.getFirstChild());
                        }
                    }
                }
                dimText(shape, style);
            }
            case "pic" -> {
                shapes++;
                Element blipFill = child(shape, P, "blipFill");
                Element blip = blipFill == null ? null : child(blipFill, A, "blip");
                if (blip != null) {
                    keep(blipFill);
                    Element mod = child(blip, A, "alphaModFix");
                    if (mod == null) {
                        mod = blip.getOwnerDocument().createElementNS(A, "a:alphaModFix");
                        blip.insertBefore(mod, blip.getFirstChild());
                    }
                    int amt = scaled(mod.hasAttribute("amt") ? Integer.parseInt(mod.getAttribute("amt")) : 100000);
                    if (amt >= 100000) blip.removeChild(mod);
                    else mod.setAttribute("amt", Integer.toString(amt));
                }
                Element spPr = child(shape, P, "spPr");
                Element ln = spPr == null ? null : child(spPr, A, "ln");
                if (ln != null) {
                    keep(spPr);
                    dimFill(ln);
                }
            }
            default -> skipped++;
        }
    }

    /** Text: each run's colour, written out first where it's inherited. */
    private void dimText(Element shape, Element style) {
        Element txBody = child(shape, P, "txBody");
        if (txBody == null) return;
        keep(txBody);
        // Where inherited colours come from: the shape style's fontRef (kept as the theme colour it names,
        // as PowerPoint does), else what the text styles resolve to
        Element fontRefColor = child(shape, P, "nvSpPr") != null && isPlaceholder(shape) ? null : styleColor(style, "fontRef");
        List<TextRunInspector.RunReport> runs = TextRunInspector.inspect(doc, slideNumber, shape, clrMap);
        int i = 0;
        Document owner = shape.getOwnerDocument();
        for (Element p : children(txBody, A, "p")) {
            for (Element r : children(p, A, "r")) {
                TextRunInspector.RunReport report = i < runs.size() ? runs.get(i) : null;
                i++;
                Element rPr = child(r, A, "rPr");
                if (rPr == null) {
                    rPr = owner.createElementNS(A, "a:rPr");
                    r.insertBefore(rPr, r.getFirstChild());
                }
                if (dimFill(rPr) || factor >= 1) continue;
                Element color = null;
                if (fontRefColor != null && report != null && "shape style fontRef".equals(report.color().source())) {
                    color = (Element) fontRefColor.cloneNode(true);
                } else if (report != null && report.color().value() != null && report.color().value().matches("#[0-9A-Fa-f]{6}")) {
                    color = owner.createElementNS(A, "a:srgbClr");
                    color.setAttribute("val", report.color().value().substring(1).toUpperCase(java.util.Locale.ROOT));
                }
                if (color == null) continue;
                Element fill = owner.createElementNS(A, "a:solidFill");
                fill.appendChild(color);
                alpha(color);
                // In a:rPr the fill follows a:ln, before effects, fonts and links
                Element ln = child(rPr, A, "ln");
                rPr.insertBefore(fill, ln != null ? ln.getNextSibling() : rPr.getFirstChild());
            }
        }
    }

    /** Dim the fill among {@code holder}'s children; false if it has none to say what it is. */
    private boolean dimFill(Element holder) {
        for (Node n = holder.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element e) || !A.equals(e.getNamespaceURI()) || !FILLS.contains(e.getLocalName())) continue;
            switch (e.getLocalName()) {
                case "solidFill" -> colorsIn(e);
                case "gradFill" -> {
                    Element gsLst = child(e, A, "gsLst");
                    if (gsLst != null) for (Element gs : children(gsLst, A, "gs")) colorsIn(gs);
                }
                case "pattFill" -> {
                    for (String k : List.of("fgClr", "bgClr")) {
                        Element c = child(e, A, k);
                        if (c != null) colorsIn(c);
                    }
                }
                default -> { } // noFill: nothing to see; blipFill and grpFill: dimmed where they're drawn from
            }
            return true;
        }
        return false;
    }

    private void colorsIn(Element holder) {
        for (Node n = holder.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element c && A.equals(c.getNamespaceURI()) && COLORS.contains(c.getLocalName())) alpha(c);
        }
    }

    /** The colour's alpha (100% when it has none) times the opacity. */
    private void alpha(Element color) {
        Element a = child(color, A, "alpha");
        int now = a != null && a.hasAttribute("val") ? Integer.parseInt(a.getAttribute("val")) : 100000;
        int next = scaled(now);
        if (next >= 100000) {
            // Fully opaque again: no alpha, as it was before it was dimmed
            if (a != null) color.removeChild(a);
            return;
        }
        if (a == null) {
            a = color.getOwnerDocument().createElementNS(A, "a:alpha");
            color.appendChild(a);
        }
        a.setAttribute("val", Integer.toString(next));
    }

    private int scaled(int value) {
        return (int) Math.round(value * factor);
    }

    /** A fill the shape takes from its style, written into spPr as PowerPoint does, then dimmed. */
    private void fromStyle(Element spPr, Element style, String ref, Node before) {
        Element color = styleColor(style, ref);
        if (color != null) spPr.insertBefore(solid(spPr.getOwnerDocument(), color), before);
    }

    private Element solid(Document owner, Element color) {
        Element fill = owner.createElementNS(A, "a:solidFill");
        Element c = (Element) owner.importNode(color, true);
        fill.appendChild(c);
        alpha(c);
        return fill;
    }

    /** The colour a style reference names, or null when it names none (idx 0: no fill or line). */
    private static Element styleColor(Element style, String ref) {
        Element r = style == null ? null : child(style, A, ref);
        if (r == null || "0".equals(r.getAttribute("idx"))) return null;
        for (Node n = r.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element c && A.equals(c.getNamespaceURI()) && COLORS.contains(c.getLocalName())) return c;
        }
        return null;
    }

    /** Where a fill goes in spPr: after the geometry, before the outline and effects. */
    private static Node fillPosition(Element spPr) {
        return first(spPr, "ln", "effectLst", "effectDag", "scene3d", "sp3d", "extLst");
    }

    private static Node first(Element parent, String... names) {
        Set<String> wanted = Set.of(names);
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && wanted.contains(e.getLocalName())) return e;
        }
        return null;
    }

    private static boolean isPlaceholder(Element shape) {
        Element nv = child(shape, P, "nvSpPr");
        Element nvPr = nv == null ? null : child(nv, P, "nvPr");
        return nvPr != null && child(nvPr, P, "ph") != null;
    }

    // ========== Undo ==========

    private void keep(Element e) {
        for (Element[] k : before) if (k[0] == e) return;
        before.add(new Element[] {e, (Element) e.cloneNode(true)});
    }

    /** Each changed element gets its children back; the elements themselves stay, so nothing holding them goes stale. */
    private void restore() {
        for (Element[] k : before) {
            Element e = k[0];
            while (e.getFirstChild() != null) e.removeChild(e.getFirstChild());
            for (Node n = k[1].getFirstChild(); n != null; n = n.getNextSibling()) e.appendChild(n.cloneNode(true));
        }
        before.clear();
        if (parts != null) {
            parts.restore();
            parts = null;
            orchestrator.getContext().ifPresent(c -> {
                try {
                    c.getRelationshipManager().resyncReservedRIds();
                } catch (Exception ignored) {
                    // the rels are back as they were; resync is housekeeping
                }
            });
        }
        if (doc != null) doc.markSlideDirty(slideNumber);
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
    @Override public String getDescription() { return "Dim SPID " + spid + " to " + opacity + "%"; }
    @Override public List<String> getNotes() { return List.copyOf(notes); }

    // ========== DOM ==========

    private static Element child(Element parent, String ns, String name) {
        if (parent == null) return null;
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && ns.equals(e.getNamespaceURI()) && name.equals(e.getLocalName())) return e;
        }
        return null;
    }

    private static List<Element> children(Element parent, String ns, String name) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && ns.equals(e.getNamespaceURI()) && name.equals(e.getLocalName())) out.add(e);
        }
        return out;
    }
}
