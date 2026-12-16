package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.components.ShapeTags;
import com.excudo.core.model.PPTXDocument;
import com.excudo.core.model.PartSnapshot;
import com.excudo.core.model.SlideShape;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Give a shape exactly these shape tags (PowerPoint's Shape.Tags). What a
 * slide script's SetShapeTagsSpec runs, so a copied shape keeps what was
 * recorded on it.
 */
public class SetShapeTagsCommand implements Command {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide the shape is on").llmName("slideNumber").required().build();
    static final Parameter<Integer> TARGET = Parameter.ofInt("spid")
        .spid().description("The shape").llmName("targetSpid").required().build();
    static final Parameter<String> TAGS = Parameter.ofString("tags")
        .description("The tags, as a JSON object of name to value; {} removes them all").required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Set a shape's tags (PowerPoint's Shape.Tags)")
        .parameter(SLIDE).parameter(TARGET).parameter(TAGS)
        .example("set-shape-tags 1 5 {\"EXCUDO.DIM\":\"25\"}")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(SetShapeTagsCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        Map<String, String> tags = new LinkedHashMap<>();
        com.google.gson.JsonParser.parseString(p.get(TAGS)).getAsJsonObject().entrySet()
            .forEach(e -> tags.put(e.getKey(), e.getValue().getAsString()));
        return new SetShapeTagsCommand(p.get(SLIDE), p.get(TARGET), tags, ctx.orchestrator());
    }

    private final int slideNumber;
    private final int spid;
    private final Map<String, String> tags;
    private final PPTXOrchestrator orchestrator;
    private PartSnapshot parts;
    private Element nv;
    private Element nvBefore;
    private boolean executed;

    public SetShapeTagsCommand(int slideNumber, int spid, Map<String, String> tags, PPTXOrchestrator orchestrator) {
        this.slideNumber = slideNumber;
        this.spid = spid;
        this.tags = tags == null ? Map.of() : tags;
        this.orchestrator = orchestrator;
    }

    @Override
    public void execute() {
        if (executed) throw new CommandExecutionException(getDescription(), "execute", "Already executed");
        try {
            var ctx = orchestrator.getContext().orElseThrow(() -> new IllegalStateException("No presentation open"));
            PPTXDocument doc = ctx.getDocument();
            Element shape = orchestrator.getShapeRegistry(slideNumber).getData()
                .map(r -> r.getShape(spid)).map(SlideShape::getXmlElement)
                .orElseThrow(() -> new IllegalArgumentException("No shape with SPID " + spid + " on slide " + slideNumber));
            parts = PartSnapshot.of(doc, n -> n.startsWith("ppt/tags/")
                || n.equals("ppt/slides/_rels/slide" + slideNumber + ".xml.rels") || n.equals("[Content_Types].xml"));
            for (Node n = shape.getFirstChild(); n != null && nv == null; n = n.getNextSibling()) {
                if (n instanceof Element e && e.getLocalName() != null && e.getLocalName().startsWith("nv")) nv = e;
            }
            if (nv != null) nvBefore = (Element) nv.cloneNode(true);
            Map<String, String> now = ShapeTags.read(doc, slideNumber, shape);
            Map<String, String> wanted = new LinkedHashMap<>();
            tags.forEach((k, v) -> wanted.put(k.toUpperCase(java.util.Locale.ROOT), v));
            for (String k : now.keySet()) {
                if (!wanted.containsKey(k)) ShapeTags.set(doc, ctx.getRelationshipManager(), slideNumber, shape, k, null);
            }
            for (Map.Entry<String, String> e : wanted.entrySet()) {
                if (!e.getValue().equals(now.get(e.getKey()))) {
                    ShapeTags.set(doc, ctx.getRelationshipManager(), slideNumber, shape, e.getKey(), e.getValue());
                }
            }
            doc.markSlideDirty(slideNumber);
            executed = true;
        } catch (Exception e) {
            restore();
            throw new CommandExecutionException(getDescription(), "execute", e.getMessage(), e);
        }
    }

    /** The tags parts as they were, and the shape's reference to them, in the same elements. */
    private void restore() {
        if (nv != null && nvBefore != null) {
            while (nv.getFirstChild() != null) nv.removeChild(nv.getFirstChild());
            for (Node n = nvBefore.getFirstChild(); n != null; n = n.getNextSibling()) nv.appendChild(n.cloneNode(true));
        }
        if (parts != null) parts.restore();
        orchestrator.getContext().ifPresent(c -> {
            try {
                c.getRelationshipManager().resyncReservedRIds();
            } catch (Exception ignored) {
                // the rels are back as they were; resync is housekeeping
            }
            c.getDocument().markSlideDirty(slideNumber);
        });
        parts = null;
        nv = null;
        nvBefore = null;
    }

    @Override
    public void undo() {
        if (!executed) throw new CommandExecutionException(getDescription(), "undo", "Not executed");
        restore();
        executed = false;
    }

    @Override public boolean canUndo() { return executed; }
    @Override public boolean isExecuted() { return executed; }
    @Override public String getDescription() { return "Set tags " + tags.keySet() + " on SPID " + spid; }
}
