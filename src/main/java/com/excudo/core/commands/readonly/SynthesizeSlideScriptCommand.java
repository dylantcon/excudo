package com.excudo.core.commands.readonly;

import com.excudo.core.commands.AbstractCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.synthesis.ScriptSynthesizer;
import com.excudo.core.synthesis.SlideState;
import com.excudo.core.synthesis.SlideStateBuilder;
import com.excudo.core.synthesis.SlideStateDiff;
import com.excudo.core.synthesis.SlideStateDiffer;
import com.excudo.core.synthesis.spec.CommandSpec;
import com.excudo.core.synthesis.spec.CommandSpecJson;

import java.util.List;

/**
 * Reverse-engineer the minimum DAG of canonical commands that, applied
 * to a slide's layout baseline, produces the slide's current state.
 * Read-only: {@link #execute()} captures the synthesized output on the
 * command instance; {@link #getScriptJson()}, {@link #getScriptSummary()},
 * and {@link #getWarnings()} surface it to callers.
 *
 * <p>Implements {@link Command} so it's invocable uniformly from the
 * MCP tool surface, console, and (later) the GUI. Undo is a no-op
 * because nothing was mutated; the executed flag toggles off so the
 * command can be re-executed if the slide state changed.
 *
 * <p>Pair with {@link RunSlideScriptCommand} for the clone-with-overrides
 * workflow: synthesize slide S, edit specs by index, run the edited
 * JSON on a fresh target slide.
 */
public class SynthesizeSlideScriptCommand extends AbstractCommand {

    private final int slideNumber;
    private final PPTXOrchestrator orchestrator;

    private String scriptJson = null;
    private String scriptSummary = null;
    private List<String> warnings = List.of();
    private int specCount = 0;

    public SynthesizeSlideScriptCommand(int slideNumber, PPTXOrchestrator orchestrator) {
        if (orchestrator == null) {
            throw new IllegalArgumentException("PPTXOrchestrator cannot be null");
        }
        if (slideNumber <= 0) {
            throw new IllegalArgumentException("Slide number must be positive");
        }
        this.slideNumber = slideNumber;
        this.orchestrator = orchestrator;
    }

    @Override
    protected Undo apply() throws Exception {
        SlideStateBuilder builder = new SlideStateBuilder(orchestrator);
        SlideState current = builder.current(slideNumber);
        SlideState baseline = builder.baseline(slideNumber);
        if (current == null || baseline == null) {
            throw new CommandExecutionException(getDescription(), "execute",
                "Could not resolve SlideState for slide " + slideNumber);
        }
        SlideStateDiff diff = SlideStateDiffer.diff(baseline, current);
        ScriptSynthesizer.Result result = ScriptSynthesizer.synthesize(diff, slideNumber,
            com.excudo.core.components.LibraryStore.componentNames(orchestrator));

        List<CommandSpec> order = result.script().topologicalOrder();
        specCount = order.size();
        scriptJson = CommandSpecJson.toJsonArray(order);
        scriptSummary = buildSummary(order);
        warnings = List.copyOf(result.warnings());
        return this::revert;
    }

    private void revert() {
        // Read-only. Flip state so the command can be re-run if the
        // slide has since mutated.
        scriptJson = null;
        scriptSummary = null;
        warnings = List.of();
        specCount = 0;
    }

    @Override
    public String getDescription() {
        return "SynthesizeSlideScript(slide=" + slideNumber + ")";
    }

    /** JSON array of {@link CommandSpec} objects, ready to feed
     *  {@link RunSlideScriptCommand}. Null until {@link #execute}
     *  completes. */
    public String getScriptJson() { return scriptJson; }

    /** Human-readable indexed summary of the specs. Null until
     *  {@link #execute} completes. */
    public String getScriptSummary() { return scriptSummary; }

    public List<String> getWarnings() { return warnings; }

    public int getSpecCount() { return specCount; }

    private static String buildSummary(List<CommandSpec> order) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < order.size(); i++) {
            sb.append('[').append(i).append("] ").append(com.excudo.core.synthesis.spec.SpecSummary.of(order.get(i))).append('\n');
        }
        return sb.toString();
    }

}
