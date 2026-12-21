package com.excudo.core.commands;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.utils.Dom;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/**
 * A slide's animation timing as it was, for undo. It keeps a copy, and puts
 * that back into whatever timing the slide has when asked: the same element
 * if there is one (so nothing holding it goes stale), a new one if the slide
 * has none, and none if it had none.
 *
 * <p>Commands used to keep the timing element itself and put it back. When
 * two of them were undone in a row (a failed batch being rolled back), one
 * swapped in a new element and the other re-inserted the old one, leaving
 * the slide with two timings: every effect twice, ids repeated.
 */
public final class SlideTimingUndo {

    private final PPTXOrchestrator orchestrator;
    private final int slide;
    private final Element copy;

    private SlideTimingUndo(PPTXOrchestrator orchestrator, int slide, Element copy) {
        this.orchestrator = orchestrator;
        this.slide = slide;
        this.copy = copy;
    }

    /** The slide's timing as it is now. */
    public static SlideTimingUndo of(PPTXOrchestrator orchestrator, int slide) {
        Element timing = timingOf(dom(orchestrator, slide));
        return new SlideTimingUndo(orchestrator, slide, timing == null ? null : (Element) timing.cloneNode(true));
    }

    public void restore() {
        Document dom = dom(orchestrator, slide);
        if (dom == null) return;
        Element root = dom.getDocumentElement();
        Element current = timingOf(dom);
        if (copy == null) {
            if (current != null) root.removeChild(current);
        } else if (current != null) {
            ElementUndo.overwrite(current, copy);
        } else {
            // p:timing sits after p:transition and before p:extLst
            Node before = Dom.child(root, "extLst");
            root.insertBefore(dom.importNode(copy, true), before);
        }
        orchestrator.getContext().ifPresent(c -> c.getDocument().markSlideDirty(slide));
    }

    /** The slide's p:timing, or null. */
    public static Element timingOf(Document slide) {
        return slide == null ? null : Dom.child(slide.getDocumentElement(), "timing");
    }

    private static Document dom(PPTXOrchestrator orchestrator, int slide) {
        return orchestrator.getContext().map(c -> c.getDocument().getSlideDocument(slide)).orElse(null);
    }
}
