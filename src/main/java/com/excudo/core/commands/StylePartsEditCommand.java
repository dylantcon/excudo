package com.excudo.core.commands;

import com.excudo.core.orchestration.PPTXOrchestrator;

/**
 * A command that edits the deck's masters, layouts or theme: those parts
 * are copied before the edit, put back if it fails, and put back on undo.
 */
public abstract class StylePartsEditCommand extends AbstractCommand {

    protected final PPTXOrchestrator orchestrator;

    protected StylePartsEditCommand(PPTXOrchestrator orchestrator) {
        if (orchestrator == null) throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        this.orchestrator = orchestrator;
    }

    /** Make the edit; throw if it fails. */
    protected abstract void edit();

    @Override
    protected final Undo apply() {
        StylePartsUndo before = StylePartsUndo.take(orchestrator);
        try {
            edit();
        } catch (RuntimeException e) {
            if (before != null) before.restore();
            throw e;
        }
        return before == null ? null : before::restore;
    }
}
