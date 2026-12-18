package com.excudo.core.commands;

import com.excudo.core.orchestration.PPTXOrchestrator;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/**
 * A command that edits inside one element of a slide (its timing, a
 * shape): the element is copied before the edit, and undo puts its
 * contents back in place, so nothing holding the element goes stale.
 */
public abstract class SlideElementEditCommand extends AbstractCommand {

    protected final PPTXOrchestrator orchestrator;
    protected final int slideNumber;

    protected SlideElementEditCommand(int slideNumber, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        if (slideNumber <= 0) throw new IllegalArgumentException("Slide number must be positive");
        this.slideNumber = slideNumber;
        this.orchestrator = orchestrator;
    }

    /** The element the edit changes, as it is now; null when there is none. */
    protected abstract Element target();

    /** Make the edit; throw if it fails. */
    protected abstract void edit();

    /** The slide's DOM, or null. */
    protected final Document slide() {
        return orchestrator.getContext().map(c -> c.getDocument()).map(d -> d.getSlideDocument(slideNumber)).orElse(null);
    }

    @Override
    protected final Undo apply() {
        ElementUndo before = ElementUndo.of(target());
        edit();
        return () -> {
            if (before == null) return;
            before.restore();
            orchestrator.getContext().ifPresent(c -> c.getDocument().markSlideDirty(slideNumber));
        };
    }
}
