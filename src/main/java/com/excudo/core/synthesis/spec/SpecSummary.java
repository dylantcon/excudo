package com.excudo.core.synthesis.spec;

/** A one-line summary of a script step, the same wherever steps are listed. */
public final class SpecSummary {

    private SpecSummary() {}

    public static String of(CommandSpec s) {
        return switch (s) {
            case CommandSpec.AddShapeSpec a ->
                String.format("AddShape type=%s name=%s geom=(%d,%d %dx%d)",
                    a.shapeType(), a.name(),
                    a.geometry().getX(), a.geometry().getY(),
                    a.geometry().getWidth(), a.geometry().getHeight());
            case CommandSpec.RemoveShapeSpec r ->
                "RemoveShape spid=" + r.spid();
            case CommandSpec.MoveSpec m ->
                String.format("Move spid=%d to (%d, %d)", m.spid(), m.newX(), m.newY());
            case CommandSpec.ResizeSpec r ->
                String.format("Resize spid=%d to %dx%d", r.spid(), r.newWidth(), r.newHeight());
            case CommandSpec.RotateSpec r ->
                String.format("Rotate spid=%d to %.2f deg", r.spid(), r.newRotationDegrees());
            case CommandSpec.SetShapeTagsSpec t ->
                "SetShapeTags spid=" + t.spid() + " " + t.tags().keySet();
            case CommandSpec.RenameShapeSpec r ->
                "Rename spid=" + r.spid() + " to \"" + r.newName() + "\"";
            case CommandSpec.SetTextSpec st ->
                "SetText spid=" + st.spid() + " ("
                    + st.textBody().getParagraphs().size() + " paragraphs)";
            case CommandSpec.SetShapeStyleSpec ss ->
                "SetShapeStyle spid=" + ss.spid();
            case CommandSpec.SetTextBoxFlagSpec tb ->
                "SetTextBoxFlag spid=" + tb.spid() + " " + tb.flag();
            case CommandSpec.SetRunFormatSpec rf ->
                String.format("SetRunFormat spid=%d para=%d run=%d",
                    rf.spid(), rf.paragraphIdx(), rf.runIdx());
            case CommandSpec.ReorderSpec r ->
                "Reorder spid=" + r.spid() + " " + r.direction();
            case CommandSpec.AddAnimationSpec a ->
                String.format("AddAnimation target=%d type=%s",
                    a.binding().getTargetSpid(), a.binding().getAnimationType());
            case CommandSpec.RemoveAnimationSpec r ->
                "RemoveAnimation cTn=" + r.timingNodeId();
            case CommandSpec.SetAnimationTimingSpec t ->
                "SetAnimationTiming cTn=" + t.timingNodeId();
            case CommandSpec.SetTransitionSpec tt ->
                "SetTransition " + tt.transitionType() + " " + tt.speed();
            case CommandSpec.ClearTransitionSpec c -> "ClearTransition";
            case CommandSpec.CreateGroupSpec g ->
                "CreateGroup children=" + g.childSpids();
            case CommandSpec.UngroupSpec u ->
                "Ungroup spid=" + u.groupSpid();
            case CommandSpec.AddToGroupSpec a ->
                "AddToGroup group=" + a.groupSpid() + " child=" + a.childSpid();
            case CommandSpec.DetachFromGroupSpec d ->
                "DetachFromGroup child=" + d.childSpid();
            case CommandSpec.CreateCodeBoxSpec c ->
                "CreateCodeBox lang=" + c.language();
            case CommandSpec.PlaceComponentSpec p ->
                "PlaceComponent " + p.componentName() + " values=" + p.values();
            case CommandSpec.CreateDiagramSpec d ->
                "CreateDiagram mermaidSource=("
                    + d.mermaidSource().length() + " chars)";
            case CommandSpec.AddConnectorSpec c ->
                String.format("AddConnector type=%s start=%s end=%s",
                    c.connectorType(),
                    c.startSpid() != null ? c.startSpid() + ":" + c.startIdx() : "free",
                    c.endSpid()   != null ? c.endSpid()   + ":" + c.endIdx()   : "free");
            case CommandSpec.AddPictureSpec p ->
                "AddPicture media=" + p.blipRef().mediaPartName()
                    + " geom=(" + p.geometry().getX() + "," + p.geometry().getY()
                    + " " + p.geometry().getWidth() + "x" + p.geometry().getHeight() + ")";
        };
    }
}
