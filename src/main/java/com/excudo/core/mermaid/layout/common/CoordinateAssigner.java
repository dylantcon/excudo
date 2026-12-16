package com.excudo.core.mermaid.layout.common;

import com.excudo.core.mermaid.ast.DiagramEdge;
import com.excudo.core.mermaid.ast.DiagramGraph;
import com.excudo.core.mermaid.ast.DiagramNode;
import com.excudo.core.mermaid.ast.Direction;
import com.excudo.core.mermaid.layout.LayoutConfig;
import com.excudo.core.mermaid.layout.PositionedNode;

import java.util.ArrayList;
import java.util.List;

/**
 * Assigns X/Y coordinates to nodes based on rank layers and configuration.
 * Supports all four directions (TB, BT, LR, RL).
 *
 * <p>Nodes are sized to their text: the largest font from
 * {@link #MAX_FONT_PT} down to {@link #MIN_FONT_PT} at which every label
 * fits its node and the diagram fits the box. The layers and the nodes in
 * each layer are then spread over the whole box and centred in it. Nodes
 * used to have a fixed 1.5" size that only ever shrank, so a diagram sat in
 * a corner of a large box and its text was cut off.
 */
public class CoordinateAssigner {

    private CoordinateAssigner() {}

    static final int MAX_FONT_PT = 16;
    static final int MIN_FONT_PT = 9;
    /** Average character width as a share of the font size; generous, so text isn't clipped. */
    private static final double CHAR_WIDTH_EM = 0.58;
    private static final double LINE_HEIGHT_EM = 1.25;
    /** A label is wrapped at this many characters a line when there's room for more. */
    private static final int WRAP_CHARS = 22;
    private static final long EMU_PER_PT = com.excudo.core.model.units.Emu.PER_POINT;
    private static final long INCH = com.excudo.core.model.units.Emu.PER_INCH;
    /** Text inset inside a node: OOXML's 0.1" left/right and 0.05" top/bottom, plus slack. */
    private static final long PAD_X = 2 * 91440 + 91440;
    private static final long PAD_Y = 2 * 45720 + 45720;
    private static final long MIN_NODE_W = INCH;
    private static final long MIN_NODE_H = (long) (0.55 * INCH);

    /**
     * Assign coordinates to all nodes.
     *
     * @param layers Nodes grouped by rank (from RankAssigner)
     * @param graph  The diagram graph (for node lookups)
     * @param config Layout configuration with bounding box and gaps; the chosen font size is set on it
     * @param direction Flow direction
     * @return List of positioned nodes
     */
    public static List<PositionedNode> assign(List<List<String>> layers, DiagramGraph graph,
                                               LayoutConfig config, Direction direction) {
        boolean vertical = (direction == Direction.TB || direction == Direction.BT);
        int layerCount = Math.max(1, layers.size());
        int maxNodesInLayer = Math.max(1, layers.stream().mapToInt(List::size).max().orElse(1));
        boolean edgeLabels = graph.edges().stream()
            .map(DiagramEdge::label).anyMatch(l -> l != null && !l.isBlank());

        long flowAvail = Math.max(1, (vertical ? config.boundingHeight() : config.boundingWidth()) - 2 * config.margin());
        long crossAvail = Math.max(1, (vertical ? config.boundingWidth() : config.boundingHeight()) - 2 * config.margin());
        // Edge labels sit in the gaps between layers, so those need room:
        // flowing across, as wide as the longest label (at the label font)
        int longestEdgeLabel = graph.edges().stream().map(DiagramEdge::label)
            .filter(l -> l != null && !l.isBlank()).mapToInt(String::length).max().orElse(0);
        long minCrossGap = (long) (0.2 * INCH);

        List<String> labels = new ArrayList<>();
        for (List<String> layer : layers) {
            for (String id : layer) {
                DiagramNode node = graph.getNode(id);
                if (node != null) labels.add(node.label() != null ? node.label() : id);
            }
        }

        // The largest font at which the diagram fits
        long nodeW = 0, nodeH = 0, minFlowGap = 0;
        int font = MAX_FONT_PT;
        for (; font >= MIN_FONT_PT; font--) {
            minFlowGap = minFlowGap(edgeLabels, vertical, longestEdgeLabel, font);
            long[] size = nodeSize(labels, font);
            nodeW = size[0];
            nodeH = size[1];
            long nodeFlow = vertical ? nodeH : nodeW, nodeCross = vertical ? nodeW : nodeH;
            boolean fitsFlow = layerCount * nodeFlow + (layerCount - 1) * minFlowGap <= flowAvail;
            boolean fitsCross = maxNodesInLayer * nodeCross + (maxNodesInLayer - 1) * minCrossGap <= crossAvail;
            if (fitsFlow && fitsCross) break;
        }
        font = Math.max(font, MIN_FONT_PT);
        minFlowGap = minFlowGap(edgeLabels, vertical, longestEdgeLabel, font);
        config.fontSizePt(font);

        // Still too big at the smallest font: squeeze the nodes to fit
        long nodeFlow = vertical ? nodeH : nodeW, nodeCross = vertical ? nodeW : nodeH;
        long flowGap = minFlowGap, crossGap = minCrossGap;
        if (layerCount * nodeFlow + (layerCount - 1) * flowGap > flowAvail) {
            flowGap = Math.min(flowGap, (long) (0.15 * INCH));
            nodeFlow = Math.max(1, (flowAvail - (layerCount - 1) * flowGap) / layerCount);
        }
        if (maxNodesInLayer * nodeCross + (maxNodesInLayer - 1) * crossGap > crossAvail) {
            crossGap = Math.min(crossGap, (long) (0.1 * INCH));
            nodeCross = Math.max(1, (crossAvail - (maxNodesInLayer - 1) * crossGap) / maxNodesInLayer);
        }

        // Spread over the box: wider gaps, up to a limit so a small diagram
        // in a big box doesn't fly apart, then centre what's left
        if (layerCount > 1) {
            long spare = (flowAvail - layerCount * nodeFlow) / (layerCount - 1);
            flowGap = Math.max(flowGap, Math.min(spare, Math.max(minFlowGap, 2 * nodeFlow)));
        }
        if (maxNodesInLayer > 1) {
            long spare = (crossAvail - maxNodesInLayer * nodeCross) / (maxNodesInLayer - 1);
            crossGap = Math.max(crossGap, Math.min(spare, nodeCross));
        }
        long flowExtent = layerCount * nodeFlow + (layerCount - 1) * flowGap;
        long flowStart = (vertical ? config.boundingY() : config.boundingX()) + config.margin()
            + Math.max(0, (flowAvail - flowExtent) / 2);
        long crossStart = (vertical ? config.boundingX() : config.boundingY()) + config.margin();

        List<PositionedNode> result = new ArrayList<>();
        for (int layerIdx = 0; layerIdx < layers.size(); layerIdx++) {
            List<String> layer = layers.get(layerIdx);
            int nodesInLayer = layer.size();
            long layerCross = nodesInLayer * nodeCross + (nodesInLayer - 1) * crossGap;
            long layerCrossStart = crossStart + Math.max(0, (crossAvail - layerCross) / 2);
            boolean reversed = direction == Direction.BT || direction == Direction.RL;
            int effectiveLayer = reversed ? (layers.size() - 1 - layerIdx) : layerIdx;
            long flowPos = flowStart + effectiveLayer * (nodeFlow + flowGap);

            for (int nodeIdx = 0; nodeIdx < nodesInLayer; nodeIdx++) {
                DiagramNode node = graph.getNode(layer.get(nodeIdx));
                if (node == null) continue;
                long crossPos = layerCrossStart + nodeIdx * (nodeCross + crossGap);
                long x = vertical ? crossPos : flowPos;
                long y = vertical ? flowPos : crossPos;
                long w = vertical ? nodeCross : nodeFlow;
                long h = vertical ? nodeFlow : nodeCross;
                result.add(new PositionedNode(node, x, y, w, h));
            }
        }
        return result;
    }

    /** The least gap between layers: room for an edge label, which is set 2pt smaller than nodes. */
    static long minFlowGap(boolean edgeLabels, boolean vertical, int longestEdgeLabel, int fontPt) {
        if (!edgeLabels) return (long) (0.4 * INCH);
        if (vertical) return (long) (0.5 * INCH);
        long text = Math.round(longestEdgeLabel * CHAR_WIDTH_EM * Math.max(8, fontPt - 2) * EMU_PER_PT);
        return Math.max((long) (0.6 * INCH), text + 2 * 45720 + 2 * 45720);
    }

    /** Width and height of a node that holds every label at this font size. */
    static long[] nodeSize(List<String> labels, int fontPt) {
        double charW = CHAR_WIDTH_EM * fontPt * EMU_PER_PT;
        double lineH = LINE_HEIGHT_EM * fontPt * EMU_PER_PT;
        int longestWord = 1, longestLine = 1;
        for (String label : labels) {
            for (String line : lines(label)) {
                longestLine = Math.max(longestLine, line.length());
                for (String word : line.split("\\s+")) longestWord = Math.max(longestWord, word.length());
            }
        }
        int perLine = Math.max(longestWord, Math.min(longestLine, WRAP_CHARS));
        long w = Math.max(MIN_NODE_W, Math.round(perLine * charW) + PAD_X);
        int maxLines = 1;
        for (String label : labels) maxLines = Math.max(maxLines, wrappedLines(label, perLine));
        long h = Math.max(MIN_NODE_H, Math.round(maxLines * lineH) + PAD_Y);
        return new long[] {w, h};
    }

    private static String[] lines(String label) {
        return label.replace("<br>", "\n").replace("<br/>", "\n").split("\\\\n|\n");
    }

    /** Lines a label takes wrapped greedily at {@code perLine} characters. */
    static int wrappedLines(String label, int perLine) {
        int total = 0;
        for (String line : lines(label)) {
            int count = 1, used = 0;
            for (String word : line.trim().split("\\s+")) {
                int len = word.length();
                if (used == 0) {
                    used = len;
                } else if (used + 1 + len <= perLine) {
                    used += 1 + len;
                } else {
                    count++;
                    used = len;
                }
            }
            total += count;
        }
        return total;
    }
}
