package com.excudo.core.llm;

import com.excudo.core.commands.CommandFactory;
import com.excudo.core.commands.CommandInvoker;
import com.excudo.core.orchestration.PPTXOrchestratorImpl;
import com.excudo.core.orchestration.PresentationScaffolder;
import org.junit.Test;

import static org.junit.Assert.*;

/**
 * The contrast check measured text against a see-through card as if the card
 * were opaque: a blue heading on an 18% blue card over the dark slide was
 * "1.8:1, nearly invisible" though it read clearly. The card is now blended
 * with what's under it first.
 */
public class TranslucentFillContrastTest {

    @Test
    public void textOnAFaintCardIsMeasuredAgainstTheBlend() throws Exception {
        String out = slideWithCard(18);
        assertFalse("blue on an 18% blue card over the dark slide reads fine: " + out, out.contains("contrast"));
    }

    @Test
    public void anOpaqueCardIsStillMeasuredAsItIs() throws Exception {
        String out = slideWithCard(100);
        assertTrue("blue on solid blue is unreadable: " + out, out.contains("contrast, slide 1:"));
    }

    private static String slideWithCard(int alpha) throws Exception {
        PPTXOrchestratorImpl orchestrator = new PPTXOrchestratorImpl();
        orchestrator.initialize(PresentationScaffolder.scaffoldDocument("excudo"));
        orchestrator.createSlide(1, "Cards", "slideLayout7");
        ToolDispatcher dispatcher = new ToolDispatcher(orchestrator, new CommandFactory(orchestrator), new com.excudo.test.utils.UndoRedoCheckingInvoker(orchestrator));
        return ShapeUnitsTest.run(dispatcher, "["
            + "{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"RECTANGLE\",\"x\":914400,\"y\":914400,"
            + "\"width\":5000000,\"height\":3000000,\"fillColor\":\"58A6FF\",\"fillAlpha\":" + alpha + "},"
            + "{\"type\":\"add-shape\",\"slideNumber\":1,\"shapeType\":\"TEXT_BOX\",\"text\":\"Heading\","
            + "\"x\":1200000,\"y\":1200000,\"width\":4000000,\"height\":800000,\"fontColor\":\"58A6FF\",\"fontSize\":28}"
            + "]");
    }
}
