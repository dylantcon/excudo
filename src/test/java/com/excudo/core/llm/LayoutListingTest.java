package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import org.junit.Test;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

/**
 * get_available_layouts listed each placeholder twice (the parser keeps it
 * under its type and its idx), and Comparison's headers looked like bodies.
 */
public class LayoutListingTest {

    @Test
    public void eachPlaceholderIsListedOnceWithItsIdx() throws Exception {
        PPTXOrchestratorImpl orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        String out = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator))
            .dispatch("get_available_layouts", "{}");

        String comparison = out.substring(out.indexOf("slideLayout5 - Comparison"), out.indexOf("slideLayout6"));
        assertTrue(comparison, comparison.contains("body idx=1"));
        assertTrue(comparison, comparison.contains("obj idx=2"));
        assertTrue(comparison, comparison.contains("body idx=3"));
        assertTrue(comparison, comparison.contains("obj idx=4"));

        String layout = null;
        Set<String> seen = new HashSet<>();
        for (String line : out.split("\n")) {
            if (line.startsWith("  slideLayout")) { layout = line; seen.clear(); continue; }
            if (line.startsWith("    ")) {
                assertTrue("listed twice in " + layout + ": " + line, seen.add(line.trim()));
            }
        }
    }
}
