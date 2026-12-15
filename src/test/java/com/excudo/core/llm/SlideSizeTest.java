package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.metrics.LayoutIssue;
import com.excudo.core.metrics.LayoutValidator;
import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.model.SlideShape;
import com.excudo.core.model.SlideSize;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

/** Checks and descriptions use the deck's slide size, not a fixed one (some were 4:3). */
public class SlideSizeTest {

    @Test
    public void theOverviewGivesTheDecksSize() throws Exception {
        PPTXOrchestratorImpl orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "One", "slideLayout7");
        ToolDispatcher dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator),
            new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator));
        String overview = dispatcher.dispatch("get_presentation_overview", "{}");
        assertTrue(overview, overview.contains("Slide size: 12192000 x 6858000 EMU (13.33 x 7.5 in)"));
        assertEquals(SlideSize.WIDESCREEN, SlideSize.of(orchestrator.getContext().get().getDocument()));
    }

    @Test
    public void offSlideIsJudgedAgainstTheGivenSize() {
        SlideShape right = new SlideShape(2, "Right", SlideShape.ShapeType.RECTANGLE, "",
            new ShapeGeometry(10 * 914400L, 914400L, 914400L, 914400L), null);
        boolean offOn43 = new LayoutValidator(9144000L, 6858000L).validate(List.of(right)).stream()
            .anyMatch(i -> i.getType() == LayoutIssue.Type.OFF_SLIDE);
        boolean offOn169 = new LayoutValidator().validate(List.of(right)).stream()
            .anyMatch(i -> i.getType() == LayoutIssue.Type.OFF_SLIDE);
        assertTrue("past 10in is off a 4:3 slide", offOn43);
        assertFalse("but on a 16:9 one", offOn169);
    }
}
