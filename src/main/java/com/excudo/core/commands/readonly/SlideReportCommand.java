package com.excudo.core.commands.readonly;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.commands.CommandExecutionException;
import com.excudo.core.orchestration.SlideMetadata;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.commands.CommandDisplay;

import java.util.Optional;

/**
 * A read-only command that prints a report on one slide. It says so, and
 * stops, when no deck is loaded, the slide doesn't exist or can't be read.
 */
public abstract class SlideReportCommand extends AbstractCommand {

    protected final PPTXOrchestrator orchestrator;
    protected final CommandDisplay display;
    protected final int slideNumber;

    protected SlideReportCommand(PPTXOrchestrator orchestrator, CommandDisplay display, int slideNumber) {
        if (orchestrator == null) throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        if (display == null) throw new IllegalArgumentException("CommandDisplay cannot be null");
        if (slideNumber < 1) throw new IllegalArgumentException("Slide number must be positive");
        this.orchestrator = orchestrator;
        this.display = display;
        this.slideNumber = slideNumber;
    }

    /** Print the report on a slide that exists. */
    protected abstract void report(SlideMetadata slide) throws Exception;

    @Override
    protected final Undo apply() {
        if (orchestrator.getContext().isEmpty()) {
            display.displayError("No presentation loaded. Use 'load <filename>' to open a presentation.");
            return null;
        }
        int slideCount = orchestrator.getPresentationMetadata().getSlideCount();
        if (slideNumber > slideCount) {
            display.displayError(String.format("Slide %d does not exist. Presentation has %d slides.", slideNumber, slideCount));
            return null;
        }
        Optional<SlideMetadata> slide = orchestrator.getSlideMetadata(slideNumber);
        if (slide.isEmpty()) {
            display.displayError(String.format("Unable to read metadata for slide %d", slideNumber));
            return null;
        }
        try {
            report(slide.get());
        } catch (CommandExecutionException e) {
            throw e;
        } catch (Exception e) {
            throw new CommandExecutionException(getDescription(), "execute", "Failed: " + e.getMessage(), e);
        }
        return null;
    }
}
