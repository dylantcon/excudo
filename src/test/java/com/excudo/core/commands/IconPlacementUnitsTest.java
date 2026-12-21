package com.excudo.core.commands;

import com.excudo.core.commands.mutating.slide.EnhancedContentCommand;
import com.excudo.core.commands.mutating.slide.InjectIconCommand;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import com.excudo.core.parsing.CommandParameters;
import org.junit.Test;

import java.util.Map;

import static org.junit.Assert.*;

/** The icon commands took bare EMU numbers, so "1in" failed and 72 meant 72 EMU. */
public class IconPlacementUnitsTest {

    private static final long INCH = 914400L;

    @Test
    public void anIconsPlaceAndSizeTakeUnits() throws Exception {
        PPTXOrchestratorImpl orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "One", "slideLayout7");
        Map<String, String> where = Map.of("slide", "1", "keyword", "lock",
            "x", "1in", "y", "72", "width", "0.5in", "height", "457200");

        InjectIconCommand inject = (InjectIconCommand) CommandClassRegistry.createFromParameters(
            new CommandParameters(InjectIconCommand.NAME, where), new CommandContext(orchestrator, null));
        assertPlaced(inject.getPlacementOptions());

        EnhancedContentCommand enhanced = (EnhancedContentCommand) CommandClassRegistry.createFromParameters(
            new CommandParameters(EnhancedContentCommand.NAME, where), new CommandContext(orchestrator, null));
        assertPlaced(enhanced.getGeometry());
    }

    private static void assertPlaced(Map<String, Object> placement) {
        assertEquals("inches", INCH, ((Number) placement.get("x")).longValue());
        assertEquals("a small bare number is points", INCH, ((Number) placement.get("y")).longValue());
        assertEquals(INCH / 2, ((Number) placement.get("width")).longValue());
        assertEquals("a large bare number is EMU", INCH / 2, ((Number) placement.get("height")).longValue());
    }
}
