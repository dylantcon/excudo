package com.excudo.core.commands.mutating.slide;

import com.excudo.core.commands.meta.UndoCommand;
import com.excudo.core.commands.Command;
import com.excudo.core.commands.CommandClassRegistry;
import com.excudo.core.commands.CommandContext;
import com.excudo.core.parsing.CommandParameters;
import com.excudo.core.parsing.CommandSchema;
import com.excudo.core.parsing.Parameter;
import com.excudo.core.commands.CommandExecutionException;

import com.excudo.core.model.ShapeGeometry;
import com.excudo.core.model.ShapeRegistry;
import com.excudo.core.model.SlideShape;
import com.excudo.core.orchestration.PPTXOrchestrator;
import com.excudo.core.results.ExecutionResult;

/**
 * GoF Command for rotating a shape. Position and size are preserved;
 * only the rotation attribute changes. Snapshot-based undo matches
 * the pattern in {@link MoveShapeCommand} and {@link ResizeShapeCommand}.
 *
 * <p>{@code newRotationDegrees} is in the user-facing degrees unit
 * (the ShapeGeometry convention). Storage at the OOXML layer is
 * 60000ths of a degree; the conversion happens here, not in the spec
 * layer, so CommandSpec records stay at the user-intent abstraction.
 */
public class RotateShapeCommand extends ShapeGeometryCommand {

    static final Parameter<Integer> SLIDE = Parameter.ofInt("slide")
        .slideNumber().description("Slide number").llmName("slideNumber").required().build();
    static final Parameter<Integer> SPID = Parameter.ofInt("spid")
        .spid().description("Shape ID").llmName("targetSpid").required().build();
    static final Parameter<Double> DEGREES = Parameter.ofDouble("degrees")
        .description("Rotation in degrees, clockwise; 0 is upright, negative turns anticlockwise")
        .required().build();

    public static final CommandSchema SCHEMA = CommandSchema.builder()
        .description("Rotate a shape to an angle about its centre")
        .llmEnabled(true)
        .llmDescription("Rotate a shape to an angle (degrees clockwise) about its centre. "
            + "Sets the angle; it doesn't add to the current one.")
        .parameter(SLIDE).parameter(SPID).parameter(DEGREES)
        .example("rotate-shape 1 5 -12")
        .build();

    public static final String NAME = CommandClassRegistry.nameOf(RotateShapeCommand.class);

    public static Command fromParameters(CommandParameters p, CommandContext ctx) {
        return new RotateShapeCommand(p.get(SLIDE), p.get(SPID), p.get(DEGREES), ctx.orchestrator());
    }

    private final double newRotationDegrees;

    public RotateShapeCommand(int slideNumber, int spid, double newRotationDegrees, PPTXOrchestrator orchestrator) {
        super(slideNumber, spid, orchestrator);
        this.newRotationDegrees = newRotationDegrees;
    }

    @Override
    protected ShapeGeometry reshape(ShapeGeometry g) {
        int raw = (int) com.excudo.core.model.units.Angle.degrees(newRotationDegrees).sixtyThousandths();
        return new ShapeGeometry(g.getX(), g.getY(), g.getWidth(), g.getHeight(), raw);
    }

    @Override
    public String getDescription() {
        return String.format("Rotate shape SPID %d on slide %d to %.2f degrees", spid, slideNumber, newRotationDegrees);
    }

    public double getNewRotationDegrees() { return newRotationDegrees; }
}
