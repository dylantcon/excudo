package com.excudo.core.commands;

import com.excudo.core.model.PartSnapshot;
import com.excudo.core.orchestration.PPTXOrchestrator;

/**
 * Undo for commands that edit the deck's styling (masters, layouts, theme,
 * object defaults): the parts they can change, as they were, put back exactly.
 * Slides themselves aren't included (their shapes are held by the registry and
 * must stay the same objects), but their relationships are, since a layout
 * change can re-point slides. A restored style part tells the deck to restyle
 * what's drawn from it, as any edit of one does.
 */
public final class StylePartsUndo {

    private final PartSnapshot before;
    private final PPTXOrchestrator orchestrator;

    private StylePartsUndo(PartSnapshot before, PPTXOrchestrator orchestrator) {
        this.before = before;
        this.orchestrator = orchestrator;
    }

    /** The style parts as they are now; null with no deck open (the command will fail anyway). */
    public static StylePartsUndo take(PPTXOrchestrator orchestrator) {
        var ctx = orchestrator.getContext();
        if (ctx.isEmpty() || ctx.get().getDocument() == null) return null;
        return new StylePartsUndo(PartSnapshot.of(ctx.get().getDocument(), StylePartsUndo::covers), orchestrator);
    }

    static boolean covers(String part) {
        return part.startsWith("ppt/slideMasters/") || part.startsWith("ppt/slideLayouts/")
            || part.startsWith("ppt/theme/") || part.startsWith("ppt/slides/_rels/")
            || part.equals("ppt/presentation.xml") || part.equals("ppt/_rels/presentation.xml.rels")
            || part.equals("[Content_Types].xml");
    }

    /** Put them back. */
    public void restore() {
        before.restore();
        orchestrator.getContext().ifPresent(c -> {
            try {
                c.getRelationshipManager().resyncReservedRIds();
            } catch (Exception ignored) {
                // the rels are back as they were; resync is housekeeping
            }
        });
    }
}
