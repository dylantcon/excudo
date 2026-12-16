package com.excudo.core.mermaid.emitter;

import com.excudo.core.mermaid.ast.DiagramEdge;
import com.excudo.core.mermaid.ast.Direction;
import com.excudo.core.mermaid.ast.Subgraph;
import com.excudo.core.mermaid.layout.PositionedDiagram;
import com.excudo.core.mermaid.layout.PositionedEdge;
import com.excudo.core.mermaid.layout.PositionedNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Emits OOXML shape and connector specifications from a positioned diagram.
 */
public class OOXMLEmitter {

    private OOXMLEmitter() {}

    /** Padding around subgraph bounding boxes in EMUs (~0.15 inch). */
    private static final long SUBGRAPH_PADDING = 137160;
    /** Edge label text box size in EMUs. */
    private static final long LABEL_WIDTH = com.excudo.core.model.units.Emu.PER_INCH;
    private static final long LABEL_HEIGHT = 342900;  // ~0.375 inch

    public static DiagramOutput emit(PositionedDiagram diagram) {
        return emit(diagram, List.of());
    }

    public static DiagramOutput emit(PositionedDiagram diagram, List<Subgraph> subgraphs) {
        List<ShapeSpec> shapes = new ArrayList<>();
        List<ConnectorSpec> connectors = new ArrayList<>();
        List<ShapeSpec> labelShapes = new ArrayList<>();

        // Emit subgraph bounding boxes (behind nodes)
        for (Subgraph sub : subgraphs) {
            ShapeSpec subShape = computeSubgraphShape(sub, diagram);
            if (subShape != null) {
                shapes.add(subShape);
            }
        }

        // Emit shapes
        for (PositionedNode pn : diagram.nodes()) {
            String preset = ShapeHintMapper.toOoxmlPreset(pn.node().shapeHint());
            shapes.add(new ShapeSpec(
                pn.node().id(),
                preset,
                pn.node().label(),
                pn.x(), pn.y(),
                pn.width(), pn.height(),
                null, null
            ));
        }

        // Emit connectors
        for (PositionedEdge pe : diagram.edges()) {
            DiagramEdge edge = pe.edge();
            EdgeTypeMapper.ConnectorStyle style = EdgeTypeMapper.toConnectorStyle(
                edge.edgeType(), edge.bidirectional());

            // Compute connector geometry from source/target positions
            PositionedNode src = findNode(diagram, edge.fromId());
            PositionedNode tgt = findNode(diagram, edge.toId());

            int[] indices = isBackEdge(src, tgt, diagram.direction())
                ? backEdgeIndices(diagram.direction())
                : getConnectionIndices(diagram.direction());
            int srcIdx = indices[0];
            int tgtIdx = indices[1];

            // Connector position: bounding box + flip flags from connection points
            ConnectorGeometry connGeom = computeConnectorGeometry(src, tgt, srcIdx, tgtIdx);

            connectors.add(new ConnectorSpec(
                edge.fromId(),
                edge.toId(),
                style.connectorType(),
                style.headEnd(),
                style.tailEnd(),
                style.lineStyle(),
                null,
                srcIdx,
                tgtIdx,
                connGeom.x, connGeom.y,
                connGeom.width, connGeom.height,
                connGeom.flipH, connGeom.flipV,
                edge.label()
            ));

            // Emit edge label as a text box on the connector, in the gap
            // just past the source. Gaps between layers never hold a node;
            // the connector's midpoint did when the edge skipped a layer.
            if (edge.label() != null && !edge.label().isBlank()) {
                long[] srcPt = connectionPoint(src, srcIdx);
                long[] tgtPt = connectionPoint(tgt, tgtIdx);
                boolean isVertical = (diagram.direction() == Direction.TB || diagram.direction() == Direction.BT);
                long[] box = labelBox(diagram, src, srcPt, tgtPt, isVertical, edge.label());
                labelShapes.add(new ShapeSpec(
                    "label_" + edge.fromId() + "_" + edge.toId(),
                    "rect",
                    edge.label(),
                    box[0], box[1], box[2], box[3],
                    null, null
                ));
            }
        }

        return new DiagramOutput(shapes, connectors, labelShapes);
    }

    /**
     * Compute bounding box for a subgraph based on its child node positions.
     * Returns null if the subgraph has no positioned children.
     */
    private static ShapeSpec computeSubgraphShape(Subgraph sub, PositionedDiagram diagram) {
        long minX = Long.MAX_VALUE, minY = Long.MAX_VALUE;
        long maxX = Long.MIN_VALUE, maxY = Long.MIN_VALUE;
        int found = 0;

        for (String childId : sub.childNodeIds()) {
            PositionedNode pn = findNodeOrNull(diagram, childId);
            if (pn == null) continue;
            found++;
            minX = Math.min(minX, pn.x());
            minY = Math.min(minY, pn.y());
            maxX = Math.max(maxX, pn.x() + pn.width());
            maxY = Math.max(maxY, pn.y() + pn.height());
        }

        if (found == 0) return null;

        // Add padding and space for label at top
        long labelSpace = 228600; // ~0.25 inch for subgraph title
        return new ShapeSpec(
            "subgraph_" + sub.id(),
            "roundRect",
            sub.label(),
            minX - SUBGRAPH_PADDING,
            minY - SUBGRAPH_PADDING - labelSpace,
            (maxX - minX) + 2 * SUBGRAPH_PADDING,
            (maxY - minY) + 2 * SUBGRAPH_PADDING + labelSpace,
            null,
            "BFBFBF"
        );
    }

    private static PositionedNode findNode(PositionedDiagram diagram, String nodeId) {
        for (PositionedNode pn : diagram.nodes()) {
            if (pn.node().id().equals(nodeId)) return pn;
        }
        throw new IllegalStateException("Node not found in positioned diagram: " + nodeId);
    }

    private static PositionedNode findNodeOrNull(PositionedDiagram diagram, String nodeId) {
        for (PositionedNode pn : diagram.nodes()) {
            if (pn.node().id().equals(nodeId)) return pn;
        }
        return null;
    }

    /**
     * Connection point indices per OOXML standard:
     *   idx=0: top, idx=1: left, idx=2: bottom, idx=3: right
     */
    /** An edge to an earlier layer, against the flow (a loop back). */
    private static boolean isBackEdge(PositionedNode src, PositionedNode tgt, Direction direction) {
        return switch (direction) {
            case TB -> tgt.y() < src.y();
            case BT -> tgt.y() > src.y();
            case LR -> tgt.x() < src.x();
            case RL -> tgt.x() > src.x();
        };
    }

    /**
     * A loop back leaves and enters on the side, not through the flow
     * ends: from the bottom of a lower node to the top of a higher one, the
     * line crossed both nodes' text.
     */
    private static int[] backEdgeIndices(Direction direction) {
        return switch (direction) {
            case TB, BT -> new int[]{3, 3};  // right side -> right side
            case LR, RL -> new int[]{2, 2};  // bottom -> bottom
        };
    }

    private static int[] getConnectionIndices(Direction direction) {
        return switch (direction) {
            case TB -> new int[]{2, 0};  // source bottom -> target top
            case BT -> new int[]{0, 2};  // source top -> target bottom
            case LR -> new int[]{3, 1};  // source right -> target left
            case RL -> new int[]{1, 3};  // source left -> target right
        };
    }

    private record ConnectorGeometry(long x, long y, long width, long height, boolean flipH, boolean flipV) {}

    /**
     * Compute connector bounding box and flip flags from connection points.
     *
     * OOXML connectors use (x, y) as the top-left of a bounding box with positive (cx, cy).
     * The flip attributes control which corner the line starts from:
     *   - No flip: start at top-left, end at bottom-right
     *   - flipH: start at top-right, end at bottom-left
     *   - flipV: start at bottom-left, end at top-right
     *   - Both: start at bottom-right, end at top-left
     *
     * For a TD flowchart, the source exit is bottom-center and target entry is top-center.
     * If the target is to the LEFT of the source, the connector goes right-to-left: flipH.
     */
    private static ConnectorGeometry computeConnectorGeometry(
            PositionedNode src, PositionedNode tgt, int srcIdx, int tgtIdx) {

        long[] srcPt = connectionPoint(src, srcIdx);
        long[] tgtPt = connectionPoint(tgt, tgtIdx);

        // Bounding box: always top-left origin with positive extents
        long minX = Math.min(srcPt[0], tgtPt[0]);
        long minY = Math.min(srcPt[1], tgtPt[1]);
        long w = Math.abs(srcPt[0] - tgtPt[0]);
        long h = Math.abs(srcPt[1] - tgtPt[1]);

        // Flip detection: the default connector direction is top-left -> bottom-right.
        // If the source point is to the RIGHT of the target, the line goes right-to-left: flipH.
        // If the source point is BELOW the target, the line goes bottom-to-top: flipV.
        boolean flipH = srcPt[0] > tgtPt[0];
        boolean flipV = srcPt[1] > tgtPt[1];

        return new ConnectorGeometry(minX, minY, w, h, flipH, flipV);
    }

    /**
     * Where an edge's label goes: centred on the connector in the gap between
     * the source and the next layer toward the target, as wide (or, flowing
     * down, as tall) as that gap allows. {x, y, width, height}.
     */
    static long[] labelBox(PositionedDiagram diagram, PositionedNode src, long[] srcPt, long[] tgtPt,
                           boolean vertical, String text) {
        int f = vertical ? 1 : 0; // the flow axis
        boolean forward = tgtPt[f] >= srcPt[f];
        long srcEdge = forward ? flowEnd(src, vertical) : flowStart(src, vertical);
        // The nearest layer edge past the source, toward the target
        long gapEnd = tgtPt[f];
        for (PositionedNode n : diagram.nodes()) {
            long near = forward ? flowStart(n, vertical) : flowEnd(n, vertical);
            if (forward ? near > srcEdge && near < gapEnd : near < srcEdge && near > gapEnd) gapEnd = near;
        }
        long gapLo = Math.min(srcEdge, gapEnd), gapHi = Math.max(srcEdge, gapEnd);
        long centreFlow = (gapLo + gapHi) / 2;
        double t = tgtPt[f] == srcPt[f] ? 0.5 : (double) (centreFlow - srcPt[f]) / (tgtPt[f] - srcPt[f]);
        long centreCross = Math.round(srcPt[1 - f] + t * (tgtPt[1 - f] - srcPt[1 - f]));
        long inset = 45720;
        long flowSize = Math.max(LABEL_HEIGHT, gapHi - gapLo - 2 * inset);
        if (vertical) {
            // As wide as the text (about 12pt), so the box hides no more
            // of the lines around it than it must
            long textW = com.excudo.core.model.units.Emu.points(text.length() * 0.58 * 12).value() + 4 * inset;
            long w = Math.max(457200, Math.min(textW, Math.max(LABEL_WIDTH, src.width())));
            long h = Math.min(flowSize, LABEL_HEIGHT);
            return new long[] {centreCross - w / 2, centreFlow - h / 2, w, h};
        }
        long w = flowSize;
        return new long[] {centreFlow - w / 2, centreCross - LABEL_HEIGHT / 2, w, LABEL_HEIGHT};
    }

    private static long flowStart(PositionedNode n, boolean vertical) {
        return vertical ? n.y() : n.x();
    }

    private static long flowEnd(PositionedNode n, boolean vertical) {
        return vertical ? n.y() + n.height() : n.x() + n.width();
    }

    /**
     * Get the absolute position of a connection point on a shape.
     */
    private static long[] connectionPoint(PositionedNode node, int idx) {
        return switch (idx) {
            case 0 -> new long[]{node.x() + node.width() / 2, node.y()};          // top center
            case 1 -> new long[]{node.x(), node.y() + node.height() / 2};         // left center
            case 2 -> new long[]{node.x() + node.width() / 2, node.y() + node.height()};  // bottom center
            case 3 -> new long[]{node.x() + node.width(), node.y() + node.height() / 2};  // right center
            default -> new long[]{node.x() + node.width() / 2, node.y() + node.height() / 2}; // center
        };
    }
}
